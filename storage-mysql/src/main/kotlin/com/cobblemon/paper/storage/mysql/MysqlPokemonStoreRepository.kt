/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.storage.mysql

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.storage.PokemonStoreRepository
import com.cobblemon.paper.engine.storage.StorageConflictException
import com.cobblemon.paper.engine.storage.StorageException
import com.cobblemon.paper.engine.storage.StorageSizes
import com.cobblemon.paper.engine.storage.StorageUnavailableException
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.engine.storage.StoredPcBoxes
import com.cobblemon.paper.engine.storage.StoredPokedex
import com.cobblemon.paper.engine.storage.StoredPlayerStores
import com.cobblemon.paper.engine.storage.StoredPokemon
import com.cobblemon.paper.engine.storage.StoredStore
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.sql.Connection
import java.sql.SQLException
import java.sql.SQLIntegrityConstraintViolationException
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * MySQL/HikariCP implementation of [PokemonStoreRepository]. Every JDBC call
 * runs on the repository's own executor; callers only ever see futures.
 *
 * A save is one transaction: both stores of the player are locked with
 * SELECT ... FOR UPDATE in a deterministic order, their revisions are checked,
 * the pokemon table, store_slots and stores are updated, and only then is the
 * transaction committed. A revision mismatch rolls everything back and fails
 * with [StorageConflictException].
 */
class MysqlPokemonStoreRepository private constructor(
    private val dataSource: HikariDataSource,
    private val executor: ExecutorService,
) : PokemonStoreRepository {

    override fun load(owner: UUID): CompletableFuture<StoredPlayerStores> =
        submit { loadSync(owner) }

    override fun save(
        stores: StoredPlayerStores,
        playerName: String?,
    ): CompletableFuture<StoredPlayerStores> =
        submit { saveSync(stores, playerName) }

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
        dataSource.close()
    }

    private fun <T> submit(task: () -> T): CompletableFuture<T> =
        try {
            CompletableFuture.supplyAsync(task, executor)
        } catch (e: RejectedExecutionException) {
            CompletableFuture.failedFuture(StorageUnavailableException("Storage is shut down", e))
        }

    private fun loadSync(owner: UUID): StoredPlayerStores {
        try {
            dataSource.connection.use { connection ->
                connection.autoCommit = false
                try {
                    val result = readStores(connection, owner)
                    connection.rollback()
                    return result
                } catch (e: Throwable) {
                    try {
                        connection.rollback()
                    } catch (rollbackError: SQLException) {
                        e.addSuppressed(rollbackError)
                    }
                    throw e
                } finally {
                    try {
                        connection.autoCommit = true
                    } catch (_: SQLException) {
                        // The connection is being returned to the pool and closed below.
                    }
                }
            }
        } catch (e: StorageException) {
            throw e
        } catch (e: SQLException) {
            if (isConstraintViolation(e)) {
                // Database invariants were violated (for example the same
                // Pokémon UUID referenced by two stores). The transaction was
                // rolled back; this is not a transient connection failure.
                throw StorageException("Store data violates a database constraint: ${e.message}", e)
            }
            throw StorageUnavailableException("Failed to load Pokémon stores for $owner", e)
        } catch (e: IllegalArgumentException) {
            throw StorageException("Invalid Pokémon storage row for $owner: ${e.message}", e)
        }
    }

    private fun readStores(connection: Connection, owner: UUID): StoredPlayerStores {
        val rows = linkedMapOf<StoreType, StoredStore>()
        connection.prepareStatement(SELECT_STORES_SQL).use { statement ->
            statement.setBytes(1, Uuids.toBytes(owner))
            statement.executeQuery().use { result ->
                while (result.next()) {
                    val storeUuid = Uuids.fromBytes(result.getBytes("store_uuid"))
                    val type = parseStoreType(result.getString("store_type"), owner)
                    if (rows.containsKey(type)) {
                        throw StorageException(
                            "Player $owner has more than one ${type.name} store (duplicate $storeUuid)"
                        )
                    }
                    rows[type] = StoredStore(
                        uuid = storeUuid,
                        owner = owner,
                        type = type,
                        position = StorageSizes.defaultPosition(type),
                        capacity = StorageSizes.capacityOf(type),
                        revision = result.getLong("revision"),
                    )
                }
            }
        }

        val slotsByStore = mutableMapOf<UUID, MutableMap<Int, StoredPokemon>>()
        val positionsByStore = mutableMapOf<UUID, MutableSet<String>>()
        val storeByUuid = rows.values.associateBy { it.uuid }
        if (storeByUuid.isNotEmpty()) {
            val placeholders = storeByUuid.keys.joinToString(", ") { "?" }
            val sql = SELECT_SLOTS_SQL.replace(":storeUuids", placeholders)
            connection.prepareStatement(sql).use { statement ->
                storeByUuid.keys.forEachIndexed { index, storeUuid ->
                    statement.setBytes(index + 1, Uuids.toBytes(storeUuid))
                }
                statement.executeQuery().use { result ->
                    while (result.next()) {
                        val storeUuid = Uuids.fromBytes(result.getBytes("store_uuid"))
                        val store = storeByUuid[storeUuid]
                            ?: throw StorageException("Slot row references unknown store $storeUuid")
                        val position = result.getString("position")
                        if (position.isNullOrBlank()) {
                            throw StorageException("Store $storeUuid has a blank slot position")
                        }
                        positionsByStore.getOrPut(storeUuid) { linkedSetOf() }.add(position)

                        val slotIndex = result.getInt("slot_index")
                        if (slotIndex !in 0 until store.capacity) {
                            throw StorageException(
                                "Store $storeUuid has slot index $slotIndex outside 0 until ${store.capacity}"
                            )
                        }
                        val pokemonUuidBytes = result.getBytes("pokemon_uuid") ?: continue
                        val pokemonUuid = Uuids.fromBytes(pokemonUuidBytes)
                        val speciesName = result.getString("species")
                            ?: throw StorageException(
                                "Store $storeUuid slot $slotIndex references missing Pokémon $pokemonUuid"
                            )
                        val form = result.getString("form")
                            ?: throw StorageException("Pokémon $pokemonUuid has a NULL form column")
                        val species = Identifier.tryParse(speciesName)
                            ?: throw StorageException(
                                "Pokémon $pokemonUuid has an invalid species '$speciesName'"
                            )
                        val storedPokemon = StoredPokemon(
                            uuid = pokemonUuid,
                            species = species,
                            form = form,
                            level = result.getInt("level"),
                            payload = parsePayload(result.getString("payload"), pokemonUuid),
                            payloadVersion = result.getInt("payload_version"),
                        )
                        slotsByStore.getOrPut(storeUuid) { linkedMapOf() }[slotIndex] = storedPokemon
                    }
                }
            }
        }

        return StoredPlayerStores(
            owner = owner,
            party = buildStore(owner, StoreType.PARTY, rows[StoreType.PARTY], slotsByStore, positionsByStore),
            pc = buildStore(owner, StoreType.PC, rows[StoreType.PC], slotsByStore, positionsByStore),
            pokedex = readPokedex(connection, owner),
            pcBoxes = readPcBoxes(connection, owner),
        )
    }

    private fun readPokedex(connection: Connection, owner: UUID): StoredPokedex {
        connection.prepareStatement(SELECT_POKEDEX_SQL).use { statement ->
            statement.setBytes(1, Uuids.toBytes(owner))
            statement.executeQuery().use { result ->
                if (!result.next()) {
                    return StoredPokedex(owner)
                }
                val payload = parsePokedexPayload(result.getString("payload"), owner)
                return StoredPokedex(
                    owner = owner,
                    payload = payload,
                    payloadVersion = result.getInt("payload_version"),
                    revision = result.getLong("revision"),
                )
            }
        }
    }

    private fun readPcBoxes(connection: Connection, owner: UUID): StoredPcBoxes {
        connection.prepareStatement(SELECT_PCBOXES_SQL).use { statement ->
            statement.setBytes(1, Uuids.toBytes(owner))
            statement.executeQuery().use { result ->
                if (!result.next()) {
                    return StoredPcBoxes(owner)
                }
                val payload = parsePcBoxesPayload(result.getString("payload"), owner)
                return StoredPcBoxes(
                    owner = owner,
                    payload = payload,
                    payloadVersion = result.getInt("payload_version"),
                    revision = result.getLong("revision"),
                )
            }
        }
    }

    private fun buildStore(
        owner: UUID,
        type: StoreType,
        row: StoredStore?,
        slotsByStore: Map<UUID, Map<Int, StoredPokemon>>,
        positionsByStore: Map<UUID, Set<String>>,
    ): StoredStore {
        if (row == null) {
            return StoredStore(
                uuid = StorageSizes.defaultStoreUuid(owner, type),
                owner = owner,
                type = type,
                position = StorageSizes.defaultPosition(type),
                capacity = StorageSizes.capacityOf(type),
                revision = 0L,
            )
        }
        val positions = positionsByStore[row.uuid].orEmpty()
        val position = when (positions.size) {
            0 -> StorageSizes.defaultPosition(type)
            1 -> positions.first()
            else -> throw StorageException("Store ${row.uuid} has inconsistent slot positions $positions")
        }
        return row.copy(position = position, slots = slotsByStore[row.uuid].orEmpty())
    }

    private fun saveSync(stores: StoredPlayerStores, playerName: String?): StoredPlayerStores {
        try {
            dataSource.connection.use { connection ->
                connection.autoCommit = false
                try {
                    val result = writeStores(connection, stores, playerName)
                    connection.commit()
                    return result
                } catch (e: Throwable) {
                    try {
                        connection.rollback()
                    } catch (rollbackError: SQLException) {
                        e.addSuppressed(rollbackError)
                    }
                    throw e
                } finally {
                    try {
                        connection.autoCommit = true
                    } catch (_: SQLException) {
                        // The connection is being returned to the pool and closed below.
                    }
                }
            }
        } catch (e: StorageException) {
            throw e
        } catch (e: SQLException) {
            if (isConstraintViolation(e)) {
                // Batch inserts report a constraint violation through
                // BatchUpdateException.nextException, so inspect the chain.
                throw StorageException("Store data violates a database constraint: ${e.message}", e)
            }
            throw StorageUnavailableException("Failed to save Pokémon stores for ${stores.owner}", e)
        } catch (e: IllegalArgumentException) {
            throw StorageException("Invalid Pokémon store for ${stores.owner}: ${e.message}", e)
        }
    }

    private fun writeStores(
        connection: Connection,
        stores: StoredPlayerStores,
        playerName: String?,
    ): StoredPlayerStores {
        ensurePlayer(connection, stores.owner, playerName)

        val storeList = listOf(stores.party, stores.pc)
        // Lock in a deterministic order so two saves cannot deadlock each other.
        val ordered = storeList.sortedBy { it.uuid.toString() }
        val storeExists = mutableMapOf<UUID, Boolean>()
        for (store in ordered) {
            storeExists[store.uuid] = lockStore(connection, stores.owner, store)
        }

        val oldPokemonUuids = mutableSetOf<UUID>()
        for (store in storeList) {
            connection.prepareStatement(SELECT_STORE_POKEMON_UUIDS_SQL).use { statement ->
                statement.setBytes(1, Uuids.toBytes(store.uuid))
                statement.executeQuery().use { result ->
                    while (result.next()) {
                        result.getBytes(1)?.let { oldPokemonUuids.add(Uuids.fromBytes(it)) }
                    }
                }
            }
        }

        val slotWrites = storeList.flatMap { store ->
            store.slots.toSortedMap().map { (slotIndex, pokemon) ->
                SlotWrite(store, slotIndex, pokemon)
            }
        }

        if (slotWrites.isNotEmpty()) {
            connection.prepareStatement(UPSERT_POKEMON_SQL).use { statement ->
                for (write in slotWrites) {
                    val pokemon = write.pokemon
                    statement.setBytes(1, Uuids.toBytes(pokemon.uuid))
                    statement.setString(2, pokemon.species.toString())
                    statement.setString(3, pokemon.form)
                    statement.setInt(4, pokemon.level)
                    statement.setString(5, GSON.toJson(pokemon.payload))
                    statement.setInt(6, pokemon.payloadVersion)
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }

        connection.prepareStatement(DELETE_STORE_SLOTS_SQL).use { statement ->
            for (store in storeList) {
                statement.setBytes(1, Uuids.toBytes(store.uuid))
                statement.addBatch()
            }
            statement.executeBatch()
        }

        if (slotWrites.isNotEmpty()) {
            connection.prepareStatement(INSERT_SLOT_SQL).use { statement ->
                for (write in slotWrites) {
                    statement.setBytes(1, Uuids.toBytes(write.store.uuid))
                    statement.setString(2, write.store.position)
                    statement.setInt(3, write.slotIndex)
                    statement.setBytes(4, Uuids.toBytes(write.pokemon.uuid))
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }

        val remainingPokemonUuids = slotWrites.map { it.pokemon.uuid }.toSet()
        val removedPokemonUuids = oldPokemonUuids - remainingPokemonUuids
        if (removedPokemonUuids.isNotEmpty()) {
            connection.prepareStatement(DELETE_ORPHAN_POKEMON_SQL).use { statement ->
                for (pokemonUuid in removedPokemonUuids) {
                    val bytes = Uuids.toBytes(pokemonUuid)
                    statement.setBytes(1, bytes)
                    statement.setBytes(2, bytes)
                    statement.addBatch()
                }
                statement.executeBatch()
            }
        }

        val saved = mutableMapOf<StoreType, StoredStore>()
        for (store in storeList) {
            val newRevision = store.revision + 1
            val exists = storeExists.getValue(store.uuid)
            if (exists) {
                connection.prepareStatement(UPDATE_STORE_REVISION_SQL).use { statement ->
                    statement.setLong(1, newRevision)
                    statement.setBytes(2, Uuids.toBytes(store.uuid))
                    val updated = statement.executeUpdate()
                    if (updated != 1) {
                        throw StorageException("Failed to update store ${store.uuid}: $updated rows changed")
                    }
                }
            } else {
                connection.prepareStatement(INSERT_STORE_SQL).use { statement ->
                    statement.setBytes(1, Uuids.toBytes(store.uuid))
                    statement.setBytes(2, Uuids.toBytes(store.owner))
                    statement.setString(3, store.type.name)
                    statement.setLong(4, newRevision)
                    statement.executeUpdate()
                }
            }
            saved[store.type] = store.copy(revision = newRevision)
        }

        val savedPokedex = writePokedex(connection, stores.owner, stores.pokedex)
        val savedPcBoxes = writePcBoxes(connection, stores.owner, stores.pcBoxes)
        return StoredPlayerStores(
            owner = stores.owner,
            party = saved.getValue(StoreType.PARTY),
            pc = saved.getValue(StoreType.PC),
            pokedex = savedPokedex,
            pcBoxes = savedPcBoxes,
        )
    }

    private fun writePokedex(connection: Connection, owner: UUID, pokedex: StoredPokedex): StoredPokedex {
        val exists = connection.prepareStatement(SELECT_POKEDEX_FOR_UPDATE_SQL).use { statement ->
            statement.setBytes(1, Uuids.toBytes(owner))
            statement.executeQuery().use { result ->
                if (!result.next()) {
                    if (pokedex.revision != 0L) {
                        throw StorageConflictException(owner, pokedex.revision, 0L)
                    }
                    false
                } else {
                    val actualRevision = result.getLong("revision")
                    if (actualRevision != pokedex.revision) {
                        throw StorageConflictException(owner, pokedex.revision, actualRevision)
                    }
                    true
                }
            }
        }
        val newRevision = pokedex.revision + 1
        val payload = GSON.toJson(pokedex.payload)
        if (exists) {
            connection.prepareStatement(UPDATE_POKEDEX_SQL).use { statement ->
                statement.setString(1, payload)
                statement.setInt(2, pokedex.payloadVersion)
                statement.setLong(3, newRevision)
                statement.setBytes(4, Uuids.toBytes(owner))
                val updated = statement.executeUpdate()
                if (updated != 1) {
                    throw StorageException("Failed to update player_pokedex for $owner: $updated rows changed")
                }
            }
        } else {
            connection.prepareStatement(INSERT_POKEDEX_SQL).use { statement ->
                statement.setBytes(1, Uuids.toBytes(owner))
                statement.setString(2, payload)
                statement.setInt(3, pokedex.payloadVersion)
                statement.setLong(4, newRevision)
                statement.executeUpdate()
            }
        }
        return pokedex.copy(revision = newRevision)
    }

    private fun writePcBoxes(connection: Connection, owner: UUID, boxes: StoredPcBoxes): StoredPcBoxes {
        val exists = connection.prepareStatement(SELECT_PCBOXES_FOR_UPDATE_SQL).use { statement ->
            statement.setBytes(1, Uuids.toBytes(owner))
            statement.executeQuery().use { result ->
                if (!result.next()) {
                    if (boxes.revision != 0L) {
                        throw StorageConflictException(owner, boxes.revision, 0L)
                    }
                    false
                } else {
                    val actualRevision = result.getLong("revision")
                    if (actualRevision != boxes.revision) {
                        throw StorageConflictException(owner, boxes.revision, actualRevision)
                    }
                    true
                }
            }
        }
        val newRevision = boxes.revision + 1
        val payload = GSON.toJson(boxes.payload)
        if (exists) {
            connection.prepareStatement(UPDATE_PCBOXES_SQL).use { statement ->
                statement.setString(1, payload)
                statement.setInt(2, boxes.payloadVersion)
                statement.setLong(3, newRevision)
                statement.setBytes(4, Uuids.toBytes(owner))
                val updated = statement.executeUpdate()
                if (updated != 1) {
                    throw StorageException("Failed to update player_data for $owner: $updated rows changed")
                }
            }
        } else {
            connection.prepareStatement(INSERT_PCBOXES_SQL).use { statement ->
                statement.setBytes(1, Uuids.toBytes(owner))
                statement.setString(2, payload)
                statement.setInt(3, boxes.payloadVersion)
                statement.setLong(4, newRevision)
                statement.executeUpdate()
            }
        }
        return boxes.copy(revision = newRevision)
    }

    private fun ensurePlayer(connection: Connection, owner: UUID, playerName: String?) {
        connection.prepareStatement(UPSERT_PLAYER_SQL).use { statement ->
            statement.setBytes(1, Uuids.toBytes(owner))
            statement.setString(2, playerName)
            statement.executeUpdate()
        }
    }

    /**
     * Locks the store row and verifies the revision. Returns true when the
     * store row already exists and has been locked, false when it is new and
     * has to be inserted.
     */
    private fun lockStore(connection: Connection, owner: UUID, store: StoredStore): Boolean {
        connection.prepareStatement(SELECT_STORE_FOR_UPDATE_SQL).use { statement ->
            statement.setBytes(1, Uuids.toBytes(store.uuid))
            statement.executeQuery().use { result ->
                if (!result.next()) {
                    if (store.revision != 0L) {
                        throw StorageConflictException(store.uuid, store.revision, 0L)
                    }
                    return false
                }
                val ownerUuid = Uuids.fromBytes(result.getBytes("owner_uuid"))
                if (ownerUuid != owner) {
                    throw StorageException("Store ${store.uuid} belongs to $ownerUuid, not $owner")
                }
                val storedType = result.getString("store_type")
                if (storedType != store.type.name) {
                    throw StorageException(
                        "Store ${store.uuid} has type $storedType in the database, not ${store.type.name}"
                    )
                }
                val actualRevision = result.getLong("revision")
                if (actualRevision != store.revision) {
                    throw StorageConflictException(store.uuid, store.revision, actualRevision)
                }
                return true
            }
        }
    }

    private fun parsePayload(text: String?, pokemonUuid: UUID) = run {
        if (text == null) {
            throw StorageException("Pokémon $pokemonUuid has a NULL payload")
        }
        try {
            val element = JsonParser.parseString(text)
            if (!element.isJsonObject) {
                throw StorageException("Pokémon $pokemonUuid payload is not a JSON object")
            }
            element.asJsonObject
        } catch (e: JsonParseException) {
            throw StorageException("Pokémon $pokemonUuid has a malformed JSON payload", e)
        }
    }

    private fun parsePokedexPayload(text: String?, owner: UUID) = run {
        if (text == null) {
            throw StorageException("Player $owner has a NULL Pokédex payload")
        }
        try {
            val element = JsonParser.parseString(text)
            if (!element.isJsonObject) {
                throw StorageException("Player $owner Pokédex payload is not a JSON object")
            }
            element.asJsonObject
        } catch (e: JsonParseException) {
            throw StorageException("Player $owner has a malformed Pokédex JSON payload", e)
        }
    }

    private fun parsePcBoxesPayload(text: String?, owner: UUID) = run {
        if (text == null) {
            throw StorageException("Player $owner has a NULL PC boxes payload")
        }
        try {
            val element = JsonParser.parseString(text)
            if (!element.isJsonObject) {
                throw StorageException("Player $owner PC boxes payload is not a JSON object")
            }
            element.asJsonObject
        } catch (e: JsonParseException) {
            throw StorageException("Player $owner has a malformed PC boxes JSON payload", e)
        }
    }

    private fun parseStoreType(value: String, owner: UUID): StoreType =
        StoreType.entries.firstOrNull { it.name == value }
            ?: throw StorageException("Player $owner has a store of unsupported type '$value'")

    /**
     * MySQL may report a constraint violation directly, through
     * [java.sql.BatchUpdateException.nextException], or as the cause of a
     * wrapper. SQLState class 23 is the SQL standard integrity class.
     */
    private fun isConstraintViolation(error: SQLException): Boolean {
        var current: SQLException? = error
        val seen = mutableSetOf<SQLException>()
        while (true) {
            val sqlError = current ?: break
            if (!seen.add(sqlError)) {
                break
            }
            if (sqlError is SQLIntegrityConstraintViolationException) {
                return true
            }
            if (sqlError.sqlState?.startsWith("23") == true) {
                return true
            }
            current = sqlError.nextException ?: (sqlError.cause as? SQLException)
        }
        return false
    }

    private data class SlotWrite(
        val store: StoredStore,
        val slotIndex: Int,
        val pokemon: StoredPokemon,
    )

    companion object {
        private val GSON: Gson = GsonBuilder().disableHtmlEscaping().create()

        private const val SELECT_STORES_SQL =
            "SELECT store_uuid, store_type, revision FROM stores " +
                "WHERE owner_uuid = ? AND store_type IN ('PARTY', 'PC')"

        private const val SELECT_SLOTS_SQL =
            "SELECT s.store_uuid, s.position, s.slot_index, s.pokemon_uuid, " +
                "p.species, p.form, p.level, p.payload, p.payload_version " +
                "FROM store_slots s LEFT JOIN pokemon p ON p.uuid = s.pokemon_uuid " +
                "WHERE s.store_uuid IN (:storeUuids) " +
                "ORDER BY s.store_uuid, s.slot_index"

        private const val SELECT_STORE_FOR_UPDATE_SQL =
            "SELECT owner_uuid, store_type, revision FROM stores WHERE store_uuid = ? FOR UPDATE"

        private const val SELECT_STORE_POKEMON_UUIDS_SQL =
            "SELECT pokemon_uuid FROM store_slots WHERE store_uuid = ? AND pokemon_uuid IS NOT NULL"

        private const val UPSERT_PLAYER_SQL =
            "INSERT INTO players (uuid, name) VALUES (?, ?) " +
                "ON DUPLICATE KEY UPDATE " +
                "name = COALESCE(VALUES(name), name), " +
                "updated_at = CURRENT_TIMESTAMP"

        private const val UPSERT_POKEMON_SQL =
            "INSERT INTO pokemon (uuid, species, form, level, payload, payload_version, revision, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, 1, CURRENT_TIMESTAMP) " +
                "ON DUPLICATE KEY UPDATE " +
                "species = VALUES(species), " +
                "form = VALUES(form), " +
                "level = VALUES(level), " +
                "payload = VALUES(payload), " +
                "payload_version = VALUES(payload_version), " +
                "revision = revision + 1, " +
                "updated_at = CURRENT_TIMESTAMP"

        private const val DELETE_STORE_SLOTS_SQL =
            "DELETE FROM store_slots WHERE store_uuid = ?"

        private const val INSERT_SLOT_SQL =
            "INSERT INTO store_slots (store_uuid, position, slot_index, pokemon_uuid) VALUES (?, ?, ?, ?)"

        private const val DELETE_ORPHAN_POKEMON_SQL =
            "DELETE FROM pokemon WHERE uuid = ? " +
                "AND NOT EXISTS (SELECT 1 FROM store_slots WHERE pokemon_uuid = ?)"

        private const val INSERT_STORE_SQL =
            "INSERT INTO stores (store_uuid, owner_uuid, store_type, revision, updated_at) " +
                "VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)"

        private const val UPDATE_STORE_REVISION_SQL =
            "UPDATE stores SET revision = ?, updated_at = CURRENT_TIMESTAMP WHERE store_uuid = ?"

        private const val SELECT_POKEDEX_SQL =
            "SELECT payload, payload_version, revision FROM player_pokedex WHERE uuid = ?"

        private const val SELECT_POKEDEX_FOR_UPDATE_SQL =
            "SELECT revision FROM player_pokedex WHERE uuid = ? FOR UPDATE"

        private const val INSERT_POKEDEX_SQL =
            "INSERT INTO player_pokedex (uuid, payload, payload_version, revision, updated_at) " +
                "VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)"

        private const val UPDATE_POKEDEX_SQL =
            "UPDATE player_pokedex SET payload = ?, payload_version = ?, revision = ?, " +
                "updated_at = CURRENT_TIMESTAMP WHERE uuid = ?"

        private const val SELECT_PCBOXES_SQL =
            "SELECT payload, payload_version, revision FROM player_data WHERE uuid = ?"

        private const val SELECT_PCBOXES_FOR_UPDATE_SQL =
            "SELECT revision FROM player_data WHERE uuid = ? FOR UPDATE"

        private const val INSERT_PCBOXES_SQL =
            "INSERT INTO player_data (uuid, payload, payload_version, revision, updated_at) " +
                "VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)"

        private const val UPDATE_PCBOXES_SQL =
            "UPDATE player_data SET payload = ?, payload_version = ?, revision = ?, " +
                "updated_at = CURRENT_TIMESTAMP WHERE uuid = ?"

        /**
         * Opens the pool and applies the schema migrations on the repository's
         * executor. Transient connection failures (refused, DNS, socket timeout,
         * server restarting) are retried up to `database.pool.startupAttempts`;
         * the future fails with [StorageUnavailableException] when MySQL cannot
         * be reached, validated, or migrated.
         */
        fun open(config: MysqlConfig): CompletableFuture<MysqlPokemonStoreRepository> {
            val executor = Executors.newFixedThreadPool(config.ioThreads, StorageThreadFactory())
            val future = CompletableFuture.supplyAsync({
                var attempt = 1
                var lastError: Exception? = null
                while (attempt <= config.startupAttempts) {
                    try {
                        return@supplyAsync openChecked(config, executor)
                    } catch (e: Exception) {
                        lastError = e
                        if (!MysqlConfig.isTransientStartupError(e) ||
                            attempt >= config.startupAttempts
                        ) {
                            break
                        }
                        try {
                            Thread.sleep(config.startupRetryDelayMs)
                        } catch (interrupted: InterruptedException) {
                            Thread.currentThread().interrupt()
                            throw StorageUnavailableException(
                                "Interrupted while retrying MySQL at ${config.host}:${config.port}/${config.database}",
                                interrupted,
                            )
                        }
                        attempt++
                    }
                }
                throw StorageUnavailableException(
                    "Could not connect to MySQL at ${config.host}:${config.port}/${config.database} " +
                        "after $attempt attempt(s)",
                    lastError,
                )
            }, executor)
            future.whenComplete { _, error ->
                if (error != null) {
                    executor.shutdownNow()
                }
            }
            return future
        }

        private fun openChecked(
            config: MysqlConfig,
            executor: ExecutorService,
        ): MysqlPokemonStoreRepository {
            val dataSource = try {
                createDataSource(config)
            } catch (e: RuntimeException) {
                throw StorageUnavailableException(
                    "Could not create MySQL pool for ${config.host}:${config.port}/${config.database}", e
                )
            }
            try {
                dataSource.connection.use { connection ->
                    val validationSeconds =
                        ((config.validationTimeoutMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    if (!connection.isValid(validationSeconds)) {
                        throw StorageUnavailableException(
                            "MySQL startup validation failed for ${config.host}:${config.port}/${config.database}",
                            java.sql.SQLTransientConnectionException("Connection is not valid"),
                        )
                    }
                    SchemaMigrations.apply(connection)
                }
            } catch (e: Exception) {
                dataSource.close()
                throw StorageUnavailableException(
                    "Could not initialize MySQL storage at ${config.host}:${config.port}/${config.database}", e
                )
            }
            return MysqlPokemonStoreRepository(dataSource, executor)
        }

        private fun createDataSource(config: MysqlConfig): HikariDataSource {
            val hikari = HikariConfig().apply {
                poolName = "CobblemonPaper-MySQL"
                driverClassName = "com.mysql.cj.jdbc.Driver"
                jdbcUrl = config.jdbcUrl()
                username = config.username
                password = config.password
                maximumPoolSize = config.maximumPoolSize
                minimumIdle = config.minimumIdle
                connectionTimeout = config.connectionTimeoutMs
                validationTimeout = config.validationTimeoutMs
                idleTimeout = config.idleTimeoutMs
                maxLifetime = config.maxLifetimeMs
                keepaliveTime = config.keepaliveTimeMs
                addDataSourceProperty("cachePrepStmts", "true")
                addDataSourceProperty("prepStmtCacheSize", "250")
                addDataSourceProperty("prepStmtCacheSqlLimit", "2048")
                addDataSourceProperty("useServerPrepStmts", "true")
            }
            return HikariDataSource(hikari)
        }
    }

    private class StorageThreadFactory : ThreadFactory {
        private val counter = AtomicInteger()
        override fun newThread(runnable: Runnable): Thread =
            Thread(runnable, "CobblemonPaper-Storage-${counter.incrementAndGet()}").apply {
                isDaemon = true
            }
    }
}
