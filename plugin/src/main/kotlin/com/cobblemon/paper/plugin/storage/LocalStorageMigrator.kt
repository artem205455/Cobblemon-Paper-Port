package com.cobblemon.paper.plugin.storage

import com.cobblemon.paper.engine.storage.FilePokemonStoreRepository
import com.cobblemon.paper.engine.storage.StorageException
import com.cobblemon.paper.engine.storage.StorageUnavailableException
import com.cobblemon.paper.engine.storage.StoredPlayerStores
import com.cobblemon.paper.engine.storage.StoredStore
import com.cobblemon.paper.storage.mysql.MysqlPokemonStoreRepository
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.logging.Logger

/**
 * Safely copies players from the local JSON repository
 * (`plugins/Cobblemon/playerdata/<uuid>.json`) into MySQL when MySQL is selected.
 *
 * Source files are only read and are never modified or deleted, so they remain as
 * a complete backup. Players that already exist in MySQL are not overwritten.
 * After each copy the row is read back from MySQL and compared with the source
 * (stores, slots, Pokémon payloads, Pokédex and PC boxes); a mismatch fails the
 * migration without touching the source file.
 */
class LocalStorageMigrator(
    private val localDirectory: Path,
    private val mysql: MysqlPokemonStoreRepository,
    private val logger: Logger,
) {
    fun migrate(): CompletableFuture<Int> {
        if (!Files.isDirectory(localDirectory)) {
            return CompletableFuture.completedFuture(0)
        }
        val owners = try {
            Files.list(localDirectory).use { stream ->
                stream
                    .filter { Files.isRegularFile(it) }
                    .map { it.fileName.toString() }
                    .filter { it.endsWith(".json") }
                    .mapNotNull { name ->
                        try {
                            UUID.fromString(name.removeSuffix(".json"))
                        } catch (_: IllegalArgumentException) {
                            null
                        }
                    }
                    .sorted()
                    .toList()
            }
        } catch (e: Exception) {
            return CompletableFuture.failedFuture(
                StorageUnavailableException("Could not list local storage directory $localDirectory", e),
            )
        }
        if (owners.isEmpty()) {
            return CompletableFuture.completedFuture(0)
        }
        return FilePokemonStoreRepository.open(localDirectory).thenCompose { files ->
            var chain = CompletableFuture.completedFuture(0)
            for (owner in owners) {
                chain = chain.thenCompose { migrated ->
                    migrateOwner(files, owner).thenApply { copied ->
                        if (copied) migrated + 1 else migrated
                    }
                }
            }
            chain.whenComplete { _, _ -> files.close() }
            chain
        }
    }

    private fun migrateOwner(
        files: FilePokemonStoreRepository,
        owner: UUID,
    ): CompletableFuture<Boolean> =
        files.load(owner).thenCompose { local ->
            mysql.load(owner).thenCompose { existing ->
                if (hasData(existing)) {
                    logger.info(
                        "Local storage migration: MySQL already has data for $owner; " +
                            "database data kept and local file left untouched"
                    )
                    return@thenCompose CompletableFuture.completedFuture(false)
                }
                // A migration starts from empty MySQL rows, so the optimistic
                // revision counters are reset; all payload content is preserved.
                val incoming = StoredPlayerStores(
                    owner = owner,
                    party = local.party.copy(revision = 0L),
                    pc = local.pc.copy(revision = 0L),
                    pokedex = local.pokedex.copy(revision = 0L),
                    pcBoxes = local.pcBoxes.copy(revision = 0L),
                )
                mysql.save(incoming, null).thenCompose { saved ->
                    mysql.load(owner).thenApply { loaded ->
                        if (!sameContent(local, loaded)) {
                            throw StorageException(
                                "Local storage migration verification failed for $owner; source file kept"
                            )
                        }
                        logger.info(
                            "Local storage migration: copied $owner to MySQL " +
                                "(${saved.party.slots.size + saved.pc.slots.size} Pokémon); " +
                                "source file kept"
                        )
                        true
                    }
                }
            }
        }

    private fun hasData(stores: StoredPlayerStores): Boolean =
        stores.party.revision > 0L ||
            stores.pc.revision > 0L ||
            stores.pokedex.revision > 0L ||
            stores.pcBoxes.revision > 0L ||
            stores.party.slots.isNotEmpty() ||
            stores.pc.slots.isNotEmpty()

    private fun sameContent(
        expected: StoredPlayerStores,
        actual: StoredPlayerStores,
    ): Boolean =
        expected.owner == actual.owner &&
            sameStore(expected.party, actual.party) &&
            sameStore(expected.pc, actual.pc) &&
            expected.pokedex.payload == actual.pokedex.payload &&
            expected.pokedex.payloadVersion == actual.pokedex.payloadVersion &&
            expected.pcBoxes.payload == actual.pcBoxes.payload &&
            expected.pcBoxes.payloadVersion == actual.pcBoxes.payloadVersion

    /** Compares all persisted content, deliberately ignoring revision counters. */
    private fun sameStore(expected: StoredStore, actual: StoredStore): Boolean =
        expected.uuid == actual.uuid &&
            expected.owner == actual.owner &&
            expected.type == actual.type &&
            expected.position == actual.position &&
            expected.capacity == actual.capacity &&
            expected.slots == actual.slots
}
