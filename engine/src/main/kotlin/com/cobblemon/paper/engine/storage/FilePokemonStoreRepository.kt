/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.storage

import com.cobblemon.paper.engine.core.Identifier
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * Local JSON file implementation of [PokemonStoreRepository].
 *
 * Every player has one file (`<uuid>.json`) in [directory], written atomically
 * (temporary file, fsync, rename) and guarded by the same optimistic revision
 * checks as the MySQL backend. This lets the plugin run out of the box on hosts
 * without a database; MySQL remains available through `storage.type: mysql` or
 * `storage.type: auto` when a database is reachable.
 */
class FilePokemonStoreRepository private constructor(
    private val directory: Path,
    private val executor: ExecutorService,
) : PokemonStoreRepository {

    override fun load(owner: UUID): CompletableFuture<StoredPlayerStores> =
        submit { loadSync(owner) }

    override fun save(
        stores: StoredPlayerStores,
        playerName: String?,
    ): CompletableFuture<StoredPlayerStores> =
        submit { saveSync(stores) }

    override fun close() {
        executor.shutdown()
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow()
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            executor.shutdownNow()
        }
    }

    private fun <T> submit(task: () -> T): CompletableFuture<T> =
        try {
            CompletableFuture.supplyAsync(task, executor)
        } catch (e: RejectedExecutionException) {
            CompletableFuture.failedFuture(StorageUnavailableException("Storage is shut down", e))
        }

    private fun fileFor(owner: UUID): Path = directory.resolve("$owner.json")

    private fun loadSync(owner: UUID): StoredPlayerStores {
        val file = fileFor(owner)
        if (!Files.exists(file)) {
            return freshStores(owner)
        }
        return parseStores(readRoot(file, owner), owner)
    }

    private fun saveSync(stores: StoredPlayerStores): StoredPlayerStores {
        val file = fileFor(stores.owner)
        try {
            val current = if (Files.exists(file)) {
                parseStores(readRoot(file, stores.owner), stores.owner)
            } else {
                freshStores(stores.owner)
            }
            for (type in StoreType.entries) {
                val incoming = stores.store(type)
                val existing = current.store(type)
                if (incoming.revision != existing.revision) {
                    throw StorageConflictException(
                        incoming.uuid,
                        incoming.revision,
                        existing.revision,
                    )
                }
                if (incoming.uuid != existing.uuid) {
                    throw StorageException(
                        "Store ${incoming.uuid} does not match the saved ${type.name} store ${existing.uuid}"
                    )
                }
            }
            if (stores.pokedex.revision != current.pokedex.revision) {
                throw StorageConflictException(
                    stores.owner,
                    stores.pokedex.revision,
                    current.pokedex.revision,
                )
            }
            if (stores.pcBoxes.revision != current.pcBoxes.revision) {
                throw StorageConflictException(
                    stores.owner,
                    stores.pcBoxes.revision,
                    current.pcBoxes.revision,
                )
            }

            val saved = StoredPlayerStores(
                owner = stores.owner,
                party = stores.party.copy(revision = stores.party.revision + 1),
                pc = stores.pc.copy(revision = stores.pc.revision + 1),
                pokedex = stores.pokedex.copy(revision = stores.pokedex.revision + 1),
                pcBoxes = stores.pcBoxes.copy(revision = stores.pcBoxes.revision + 1),
            )
            writeAtomic(file, encodeStores(saved))
            return saved
        } catch (e: StorageException) {
            throw e
        } catch (e: IOException) {
            throw StorageUnavailableException(
                "Failed to save Pokémon stores for ${stores.owner} to ${file.parent}",
                e,
            )
        }
    }

    private fun writeAtomic(file: Path, root: JsonObject) {
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "${file.fileName}.", ".tmp")
        try {
            val bytes = GSON.toJson(root).toByteArray(StandardCharsets.UTF_8)
            FileChannel.open(
                temp,
                StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING,
            ).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) {
                    channel.write(buffer)
                }
                channel.force(true)
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Throwable) {
            try {
                Files.deleteIfExists(temp)
            } catch (cleanupError: IOException) {
                e.addSuppressed(cleanupError)
            }
            throw e
        }
    }

    private fun readRoot(file: Path, owner: UUID): JsonObject {
        val text = try {
            Files.readString(file, StandardCharsets.UTF_8)
        } catch (e: IOException) {
            throw StorageUnavailableException("Failed to read local storage file $file", e)
        }
        val element = try {
            JsonParser.parseString(text)
        } catch (e: JsonParseException) {
            throw StorageException("Local storage file $file is not valid JSON", e)
        }
        if (!element.isJsonObject) {
            throw StorageException("Local storage file $file is not a JSON object")
        }
        val root = element.asJsonObject
        val storedOwner = root.get("owner")
        if (storedOwner == null || storedOwner.isJsonNull) {
            throw StorageException("Local storage file $file is missing the owner")
        }
        if (!storedOwner.isJsonPrimitive || storedOwner.asString != owner.toString()) {
            throw StorageException("Local storage file $file belongs to ${storedOwner.asString}, not $owner")
        }
        return root
    }

    private fun parseStores(root: JsonObject, owner: UUID): StoredPlayerStores {
        val storesElement = root.get("stores")
        if (storesElement == null || storesElement.isJsonNull || !storesElement.isJsonObject) {
            throw StorageException("Local storage for $owner is missing the stores object")
        }
        val storesObject = storesElement.asJsonObject
        val party = parseStore(owner, StoreType.PARTY, storesObject.get("PARTY"))
        val pc = parseStore(owner, StoreType.PC, storesObject.get("PC"))
        val pokedex = parsePokedex(owner, root.get("pokedex"))
        val pcBoxes = parsePcBoxes(owner, root.get("pcBoxes"))
        return try {
            StoredPlayerStores(
                owner = owner,
                party = party,
                pc = pc,
                pokedex = pokedex,
                pcBoxes = pcBoxes,
            )
        } catch (e: IllegalArgumentException) {
            throw StorageException("Invalid local storage for $owner: ${e.message}", e)
        }
    }

    private fun parseStore(owner: UUID, type: StoreType, element: JsonElement?): StoredStore {
        val what = "${type.name} store"
        val obj = jsonObjectOrNull(element, what) ?: return freshStore(owner, type)
        val uuid = parseUuid(requireString(obj, "uuid", what), what)
        val position = optionalString(obj, "position", what)?.takeIf { it.isNotBlank() }
            ?: StorageSizes.defaultPosition(type)
        val capacity = optionalInt(obj, "capacity", what) ?: StorageSizes.capacityOf(type)
        val revision = optionalLong(obj, "revision", what) ?: 0L

        val slots = linkedMapOf<Int, StoredPokemon>()
        val slotsElement = obj.get("slots")
        if (slotsElement != null && !slotsElement.isJsonNull) {
            if (!slotsElement.isJsonArray) {
                throw StorageException("$what slots is not a JSON array")
            }
            for (slotElement in slotsElement.asJsonArray) {
                if (!slotElement.isJsonObject) {
                    throw StorageException("$what contains a slot that is not a JSON object")
                }
                val slotObject = slotElement.asJsonObject
                val slotIndex = requiredInt(slotObject, "slot", "$what slot")
                if (slots.containsKey(slotIndex)) {
                    throw StorageException("$what contains slot $slotIndex more than once")
                }
                slots[slotIndex] = parsePokemon(slotObject, "$what slot $slotIndex")
            }
        }
        return try {
            StoredStore(
                uuid = uuid,
                owner = owner,
                type = type,
                position = position,
                capacity = capacity,
                revision = revision,
                slots = slots,
            )
        } catch (e: IllegalArgumentException) {
            throw StorageException("Invalid $what for $owner: ${e.message}", e)
        }
    }

    private fun parsePokemon(obj: JsonObject, what: String): StoredPokemon {
        val uuid = parseUuid(requireString(obj, "uuid", what), what)
        val speciesName = requireString(obj, "species", what)
        val species = Identifier.tryParse(speciesName)
            ?: throw StorageException("$what has invalid species '$speciesName'")
        val form = requireString(obj, "form", what)
        val level = requiredInt(obj, "level", what)
        val payload = jsonObjectOrNull(obj.get("payload"), "$what payload")
            ?: throw StorageException("$what is missing the payload")
        val payloadVersion = optionalInt(obj, "payloadVersion", what)
            ?: StoredPokemon.CURRENT_PAYLOAD_VERSION
        return try {
            StoredPokemon(
                uuid = uuid,
                species = species,
                form = form,
                level = level,
                payload = payload,
                payloadVersion = payloadVersion,
            )
        } catch (e: IllegalArgumentException) {
            throw StorageException("Invalid $what: ${e.message}", e)
        }
    }

    private fun parsePokedex(owner: UUID, element: JsonElement?): StoredPokedex {
        val obj = jsonObjectOrNull(element, "pokedex") ?: return StoredPokedex(owner)
        val payload = jsonObjectOrNull(obj.get("payload"), "pokedex payload") ?: JsonObject()
        val payloadVersion = optionalInt(obj, "payloadVersion", "pokedex")
            ?: StoredPokedex.CURRENT_PAYLOAD_VERSION
        val revision = optionalLong(obj, "revision", "pokedex") ?: 0L
        return try {
            StoredPokedex(
                owner = owner,
                payload = payload,
                payloadVersion = payloadVersion,
                revision = revision,
            )
        } catch (e: IllegalArgumentException) {
            throw StorageException("Invalid pokedex for $owner: ${e.message}", e)
        }
    }

    private fun parsePcBoxes(owner: UUID, element: JsonElement?): StoredPcBoxes {
        val obj = jsonObjectOrNull(element, "pcBoxes") ?: return StoredPcBoxes(owner)
        val payload = jsonObjectOrNull(obj.get("payload"), "pcBoxes payload") ?: JsonObject()
        val payloadVersion = optionalInt(obj, "payloadVersion", "pcBoxes")
            ?: StoredPcBoxes.CURRENT_PAYLOAD_VERSION
        val revision = optionalLong(obj, "revision", "pcBoxes") ?: 0L
        return try {
            StoredPcBoxes(
                owner = owner,
                payload = payload,
                payloadVersion = payloadVersion,
                revision = revision,
            )
        } catch (e: IllegalArgumentException) {
            throw StorageException("Invalid pcBoxes for $owner: ${e.message}", e)
        }
    }

    private fun encodeStores(stores: StoredPlayerStores): JsonObject {
        val root = JsonObject()
        root.addProperty("version", FILE_VERSION)
        root.addProperty("owner", stores.owner.toString())
        val storesObject = JsonObject()
        for (type in StoreType.entries) {
            val store = stores.store(type)
            val obj = JsonObject()
            obj.addProperty("uuid", store.uuid.toString())
            obj.addProperty("position", store.position)
            obj.addProperty("capacity", store.capacity)
            obj.addProperty("revision", store.revision)
            val slots = JsonArray()
            store.slots.toSortedMap().forEach { (slotIndex, pokemon) ->
                val slot = JsonObject()
                slot.addProperty("slot", slotIndex)
                slot.addProperty("uuid", pokemon.uuid.toString())
                slot.addProperty("species", pokemon.species.toString())
                slot.addProperty("form", pokemon.form)
                slot.addProperty("level", pokemon.level)
                slot.add("payload", pokemon.payload)
                slot.addProperty("payloadVersion", pokemon.payloadVersion)
                slots.add(slot)
            }
            obj.add("slots", slots)
            storesObject.add(type.name, obj)
        }
        root.add("stores", storesObject)
        root.add(
            "pokedex",
            encodePayload(stores.pokedex.payload, stores.pokedex.payloadVersion, stores.pokedex.revision),
        )
        root.add(
            "pcBoxes",
            encodePayload(stores.pcBoxes.payload, stores.pcBoxes.payloadVersion, stores.pcBoxes.revision),
        )
        return root
    }

    private fun encodePayload(payload: JsonObject, payloadVersion: Int, revision: Long): JsonObject =
        JsonObject().apply {
            add("payload", payload)
            addProperty("payloadVersion", payloadVersion)
            addProperty("revision", revision)
        }

    private fun freshStores(owner: UUID): StoredPlayerStores = StoredPlayerStores(
        owner = owner,
        party = freshStore(owner, StoreType.PARTY),
        pc = freshStore(owner, StoreType.PC),
    )

    private fun freshStore(owner: UUID, type: StoreType): StoredStore = StoredStore(
        uuid = StorageSizes.defaultStoreUuid(owner, type),
        owner = owner,
        type = type,
        position = StorageSizes.defaultPosition(type),
        capacity = StorageSizes.capacityOf(type),
        revision = 0L,
    )

    private fun jsonObjectOrNull(element: JsonElement?, what: String): JsonObject? {
        if (element == null || element.isJsonNull) {
            return null
        }
        if (!element.isJsonObject) {
            throw StorageException("$what is not a JSON object")
        }
        return element.asJsonObject
    }

    private fun requireString(obj: JsonObject, name: String, what: String): String =
        optionalString(obj, name, what)
            ?: throw StorageException("$what is missing '$name'")

    private fun optionalString(obj: JsonObject, name: String, what: String): String? {
        val element = obj.get(name) ?: return null
        if (element.isJsonNull) {
            return null
        }
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isString) {
            throw StorageException("$what has a non-string '$name'")
        }
        return element.asString
    }

    private fun requiredInt(obj: JsonObject, name: String, what: String): Int =
        optionalInt(obj, name, what)
            ?: throw StorageException("$what is missing '$name'")

    private fun optionalInt(obj: JsonObject, name: String, what: String): Int? {
        val element = obj.get(name) ?: return null
        if (element.isJsonNull) {
            return null
        }
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
            throw StorageException("$what has a non-number '$name'")
        }
        val value = element.asNumber
        return try {
            val longValue = value.toLong()
            if (longValue < Int.MIN_VALUE || longValue > Int.MAX_VALUE) {
                throw StorageException("$what has an out-of-range '$name'")
            }
            longValue.toInt()
        } catch (e: NumberFormatException) {
            throw StorageException("$what has an invalid '$name'", e)
        }
    }

    private fun optionalLong(obj: JsonObject, name: String, what: String): Long? {
        val element = obj.get(name) ?: return null
        if (element.isJsonNull) {
            return null
        }
        if (!element.isJsonPrimitive || !element.asJsonPrimitive.isNumber) {
            throw StorageException("$what has a non-number '$name'")
        }
        return try {
            element.asNumber.toLong()
        } catch (e: NumberFormatException) {
            throw StorageException("$what has an invalid '$name'", e)
        }
    }

    private fun parseUuid(text: String, what: String): UUID =
        try {
            UUID.fromString(text)
        } catch (e: IllegalArgumentException) {
            throw StorageException("$what has invalid UUID '$text'", e)
        }

    companion object {
        private const val FILE_VERSION = 1
        private val GSON: Gson = GsonBuilder().disableHtmlEscaping().create()

        /**
         * Creates the storage directory (if needed) and opens the repository on
         * its own single worker thread, so saves are always serialized.
         */
        fun open(directory: Path): CompletableFuture<FilePokemonStoreRepository> {
            val executor = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "CobblemonPaper-FileStorage").apply { isDaemon = true }
            }
            val future = CompletableFuture.supplyAsync({
                try {
                    Files.createDirectories(directory)
                } catch (e: Exception) {
                    throw StorageUnavailableException(
                        "Could not create local storage directory $directory",
                        e,
                    )
                }
                FilePokemonStoreRepository(directory, executor)
            }, executor)
            future.whenComplete { _, error ->
                if (error != null) {
                    executor.shutdownNow()
                }
            }
            return future
        }
    }
}
