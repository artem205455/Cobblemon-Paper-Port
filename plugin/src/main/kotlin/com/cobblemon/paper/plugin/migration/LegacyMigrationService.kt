package com.cobblemon.paper.plugin.migration

import com.cobblemon.paper.engine.data.LegacyStoreImporter
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.storage.PlayerStores
import com.cobblemon.paper.engine.storage.PokemonStoreRepository
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Level

/**
 * Walks old Cobblemon world stores (PartyStore/PCStore JSON or SNBT files)
 * or exported MongoDB Extended JSON documents and imports them into the
 * MySQL-backed party/PC through the normal repository, skipping Pokémon that
 * are already stored.
 */
class LegacyMigrationService(
    private val plugin: CobblemonPaperPlugin,
    private val repository: PokemonStoreRepository,
    private val codec: PokemonJsonCodec,
) {
    data class Result(
        val files: Int,
        val found: Int,
        val imported: Int,
        val players: Int,
        val skipped: Int,
        val errors: List<String>,
    ) {
        fun summary(): String =
            "Migration finished: $files files, $found Pokémon found, $imported imported, " +
                "$players players, $skipped skipped" +
                if (errors.isEmpty()) "" else ", errors: ${errors.take(3).joinToString("; ")}"
    }

    private val importer = LegacyStoreImporter(plugin.species ?: error("Species registry is not ready"), codec)

    /** Resolves a player name or UUID to a UUID. */
    fun resolvePlayer(input: String): UUID? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        try {
            return UUID.fromString(trimmed)
        } catch (_: RuntimeException) {
            // Fall through to an offline player lookup by name.
        }
        return try {
            plugin.server.getOfflinePlayer(trimmed).uniqueId
        } catch (_: RuntimeException) {
            null
        }
    }

    fun migrateWorld(directory: Path, playerOverride: UUID? = null, callback: (Result) -> Unit) {
        val errors = mutableListOf<String>()
        if (!Files.isDirectory(directory)) {
            callback(Result(0, 0, 0, 0, 0, listOf("Directory does not exist: $directory")))
            return
        }
        val root = if (Files.isDirectory(directory.resolve("pokemon"))) directory.resolve("pokemon") else directory
        val grouped = linkedMapOf<UUID, MutableList<Pair<Path, Pokemon>>>()
        var files = 0
        var found = 0
        var skipped = 0
        try {
            Files.walk(root).use { stream ->
                val paths = stream.filter { Files.isRegularFile(it) }.sorted().toList()
                for (path in paths) {
                    val name = path.fileName.toString().lowercase()
                    if (!(name.endsWith(".json") || name.endsWith(".snbt") || name.endsWith(".dat") ||
                            name.endsWith(".nbt"))
                    ) {
                        continue
                    }
                    files++
                    val bytes = try {
                        Files.readAllBytes(path)
                    } catch (e: RuntimeException) {
                        errors.add("${path.fileName}: ${e.message}")
                        continue
                    }
                    val isBinaryName = name.endsWith(".dat") || name.endsWith(".nbt")
                    val gzip = bytes.size >= 2 &&
                        bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
                    val pokemon = if (isBinaryName || gzip || bytes.any { it.toInt() == 0 }) {
                        try {
                            importer.importBinaryFile(bytes)
                        } catch (e: RuntimeException) {
                            errors.add("${path.fileName}: ${e.message}")
                            emptyList()
                        }
                    } else {
                        val text = String(bytes, StandardCharsets.UTF_8)
                        try {
                            importer.importAnyFile(text)
                        } catch (e: RuntimeException) {
                            errors.add("${path.fileName}: ${e.message}")
                            emptyList()
                        }
                    }
                    if (pokemon.isEmpty()) {
                        skipped++
                        continue
                    }
                    val pathText = path.toString().replace('\\', '/').lowercase()
                    val isPc = pathText.contains("/pcstore/") || pathText.contains("-pcstore.") ||
                        pathText.contains("/pc/")
                    val fromName = playerUuidFromName(path.fileName.toString())
                    val fromPath = playerUuidFromPath(pathText)
                    val owner = playerOverride ?: fromName ?: fromPath
                    if (owner == null) {
                        skipped += pokemon.size
                        errors.add("${path.fileName}: no player UUID in the file name or path")
                        continue
                    }
                    if (isPc) {
                        // The store object itself already selects the right importer; the
                        // path type is only used for diagnostics.
                    }
                    grouped.getOrPut(owner) { mutableListOf() }.addAll(pokemon.map { path to it })
                    found += pokemon.size
                }
            }
        } catch (e: RuntimeException) {
            errors.add("Could not walk $root: ${e.message}")
        }
        applyGrouped(grouped, files, found, skipped, errors, callback)
    }

    fun migrateDatabase(source: Path, player: UUID, callback: (Result) -> Unit) {
        val errors = mutableListOf<String>()
        val files = if (Files.isDirectory(source)) {
            try {
                Files.walk(source).use { stream ->
                    stream.filter { Files.isRegularFile(it) }
                        .filter { path ->
                            val name = path.fileName.toString().lowercase()
                            name.endsWith(".json") || name.endsWith(".jsonl") || name.endsWith(".ndjson")
                        }
                        .sorted()
                        .toList()
                }
            } catch (e: RuntimeException) {
                callback(Result(0, 0, 0, 0, 0, listOf("Could not walk $source: ${e.message}")))
                return
            }
        } else if (Files.isRegularFile(source)) {
            listOf(source)
        } else {
            callback(Result(0, 0, 0, 0, 0, listOf("Database export path does not exist: $source")))
            return
        }
        val grouped = linkedMapOf<UUID, MutableList<Pair<Path, Pokemon>>>()
        var found = 0
        var skipped = 0
        for (path in files) {
            val text = try {
                Files.readString(path)
            } catch (e: RuntimeException) {
                errors.add("${path.fileName}: ${e.message}")
                continue
            }
            val pokemon = try {
                importer.importMongoDocuments(text)
            } catch (e: RuntimeException) {
                errors.add("${path.fileName}: ${e.message}")
                emptyList()
            }
            if (pokemon.isEmpty()) {
                skipped++
                continue
            }
            grouped.getOrPut(player) { mutableListOf() }.addAll(pokemon.map { path to it })
            found += pokemon.size
        }
        applyGrouped(grouped, files.size, found, skipped, errors, callback)
    }

    fun migrateFile(file: Path, player: UUID, mongo: Boolean, callback: (Result) -> Unit) {
        val errors = mutableListOf<String>()
        if (!Files.isRegularFile(file)) {
            callback(Result(0, 0, 0, 0, 0, listOf("File does not exist: $file")))
            return
        }
        val text = try {
            Files.readString(file)
        } catch (e: RuntimeException) {
            callback(Result(1, 0, 0, 0, 0, listOf("${file.fileName}: ${e.message}")))
            return
        }
        val pokemon = try {
            if (mongo) importer.importMongoDocuments(text) else importer.importAnyFile(text)
        } catch (e: RuntimeException) {
            callback(Result(1, 0, 0, 0, 0, listOf("${file.fileName}: ${e.message}")))
            return
        }
        if (pokemon.isEmpty()) {
            callback(Result(1, 0, 0, 0, 1, errors + "${file.fileName}: no supported Pokémon data"))
            return
        }
        val grouped = linkedMapOf<UUID, MutableList<Pair<Path, Pokemon>>>()
        grouped[player] = pokemon.map { file to it }.toMutableList()
        applyGrouped(grouped, 1, pokemon.size, 0, errors, callback)
    }

    private fun applyGrouped(
        grouped: Map<UUID, List<Pair<Path, Pokemon>>>,
        files: Int,
        found: Int,
        skipped: Int,
        errors: MutableList<String>,
        callback: (Result) -> Unit,
    ) {
        if (grouped.isEmpty()) {
            callback(Result(files, found, 0, 0, skipped, errors))
            return
        }
        var imported = 0
        var players = 0
        val futures = mutableListOf<CompletableFuture<Int>>()
        val errorsLock = java.util.concurrent.ConcurrentLinkedQueue<String>().apply { addAll(errors) }
        for ((owner, entries) in grouped) {
            val pokemon = entries.map { it.second }
            val online = plugin.server.getPlayer(owner)
            val session = online?.let { plugin.sessions?.session(owner) }
            if (session?.stores != null) {
                val (updated, count) = placePokemon(session.stores!!, pokemon)
                if (count > 0) {
                    session.stores = updated
                    session.markDirty()
                    plugin.sessions?.saveNow(session)
                    imported += count
                    players++
                }
            } else {
                val name = online?.name
                val future = repository.load(owner)
                    .thenApply { stored -> codec.decodePlayerStores(stored) }
                    .thenCompose { stores ->
                        val (updated, count) = placePokemon(stores, pokemon)
                        if (count <= 0) {
                            CompletableFuture.completedFuture(0)
                        } else {
                            repository.save(codec.encodePlayerStores(updated), name)
                                .thenApply { count }
                        }
                    }
                    .handle { count, error ->
                        if (error != null) {
                            errorsLock.add("Player $owner: ${unwrap(error).message}")
                            0
                        } else {
                            count ?: 0
                        }
                    }
                futures.add(future)
            }
        }
        if (futures.isEmpty()) {
            callback(Result(files, found, imported, players, skipped, errorsLock.toList()))
            return
        }
        CompletableFuture.allOf(*futures.toTypedArray()).whenComplete { _, _ ->
            var offlineImported = 0
            var offlinePlayers = 0
            for (future in futures) {
                val count = try {
                    future.getNow(0)
                } catch (_: RuntimeException) {
                    0
                }
                if (count > 0) {
                    offlineImported += count
                    offlinePlayers++
                }
            }
            val result = Result(
                files, found, imported + offlineImported, players + offlinePlayers, skipped, errorsLock.toList(),
            )
            if (plugin.isAcceptingTasks) {
                plugin.runMain {
                    callback(result)
                }
            }
        }
    }

    /** Adds Pokémon to the first free party/PC slots, skipping UUIDs already stored. */
    private fun placePokemon(stores: PlayerStores, pokemon: List<Pokemon>): Pair<PlayerStores, Int> {
        var updated = stores
        var count = 0
        for (mon in pokemon) {
            if (updated.party.findByUuid(mon.uuid) != null || updated.pc.findByUuid(mon.uuid) != null) {
                continue
            }
            val partySlot = updated.party.firstFreeSlot()
            if (partySlot != null) {
                updated = updated.withStore(updated.party.withSlot(partySlot, mon))
                updated.pokedex.recordCaught(mon)
                count++
                continue
            }
            val pcSlot = updated.pc.firstFreeSlot()
            if (pcSlot != null) {
                updated = updated.withStore(updated.pc.withSlot(pcSlot, mon))
                updated.pokedex.recordCaught(mon)
                count++
                continue
            }
            break
        }
        return updated to count
    }

    private fun playerUuidFromName(fileName: String): UUID? {
        val base = fileName.substringBeforeLast('.').lowercase()
            .removeSuffix("-playerpartystore")
            .removeSuffix("-pcstore")
        return try {
            UUID.fromString(base)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun playerUuidFromPath(pathText: String): UUID? {
        val match = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").find(pathText)
            ?: return null
        return try {
            UUID.fromString(match.value)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun unwrap(error: Throwable): Throwable {
        var current = error
        while (true) {
            val cause = current.cause
            if ((current is java.util.concurrent.CompletionException ||
                    current is java.util.concurrent.ExecutionException) && cause != null
            ) {
                current = cause
            } else {
                return current
            }
        }
    }
}
