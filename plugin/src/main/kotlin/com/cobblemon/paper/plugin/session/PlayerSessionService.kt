package com.cobblemon.paper.plugin.session

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.storage.PokemonStoreRepository
import com.cobblemon.paper.engine.storage.StoredPlayerStores
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.logging.Level

/**
 * Loads, caches and saves the party/PC of online players.
 *
 * Threading contract:
 * - every method is called on the server's main thread;
 * - only immutable [StoredPlayerStores] snapshots and freshly decoded domain
 *   objects cross to/from the storage repository's executor;
 * - results are applied back on the main thread through the plugin's scheduler.
 */
class PlayerSessionService(
    private val plugin: CobblemonPaperPlugin,
    private val repository: PokemonStoreRepository,
    private val codec: PokemonJsonCodec,
) {
    // Session state is only read or written on the main thread.
    private val sessions = HashMap<UUID, PlayerSession>()

    /** Called on the main thread after a player's stores finish loading. */
    @Volatile var onSessionLoaded: ((Player, PlayerSession) -> Unit)? = null

    // Quit saves complete on the storage executor. They are kept so a quick
    // reconnect waits for them, and so shutdown can wait for them too.
    private val pendingSaves = ConcurrentHashMap<UUID, CompletableFuture<StoredPlayerStores>>()

    fun session(uuid: UUID): PlayerSession? = sessions[uuid]

    fun onJoin(player: Player) {
        val uuid = player.uniqueId
        if (sessions.containsKey(uuid)) {
            return
        }
        val session = PlayerSession(uuid, player.name)
        sessions[uuid] = session

        // Keep the entry in pendingSaves until its own callback removes it: a
        // reconnect that quits again before the save finishes must still wait
        // for that save, and shutdown must still wait for it as well.
        val pending = pendingSaves[uuid]
        val ready: CompletableFuture<Unit> = pending?.handle { _, _ -> Unit }
            ?: CompletableFuture.completedFuture(Unit)
        ready.whenComplete { _, _ ->
            if (!plugin.isAcceptingTasks) {
                return@whenComplete
            }
            plugin.runMain {
                if (sessions[session.uuid] === session) {
                    startLoad(session)
                }
            }
        }
    }

    fun onQuit(player: Player) {
        val session = sessions.remove(player.uniqueId) ?: return
        val stores = session.stores ?: return
        val capture = codec.encodePlayerStores(stores)
        val save = saveAfter(session.inFlight, capture, player.name)
        pendingSaves[player.uniqueId] = save
        save.whenComplete { _, error ->
            // Remove only our own pending entry; a quick reconnect reads it
            // without consuming it and waits on the same future.
            pendingSaves.remove(player.uniqueId, save)
            if (error != null) {
                plugin.logger.log(
                    Level.SEVERE,
                    "Failed to save Pokémon data for ${player.name} on quit",
                    unwrap(error),
                )
            }
        }
    }

    /** Saves sessions that changed since their last successful save. */
    fun saveDirty() {
        for (session in sessions.values) {
            if (session.dirty && session.stores != null) {
                saveSession(session)
            }
        }
    }

    /**
     * Original `PlayerPartyStore.onSecondPassed` for every loaded online
     * session: passive healing, fainted awakening, fullness metabolism and
     * interaction cooldowns. Runs on the main thread once per second.
     */
    fun tickSecond() {
        if (!plugin.isAcceptingTasks) return
        for (session in sessions.values) {
            if (session.stores == null) continue
            val inBattle = BattleManager.battleByPlayer(session.uuid) != null
            try {
                session.onSecondPassed(inBattle)
            } catch (e: RuntimeException) {
                plugin.logger.log(Level.WARNING, "Party second tick failed for ${session.name}", e)
            }
        }
    }

    /** Starts a save right away when the session has unsaved changes. */
    fun saveNow(session: PlayerSession) {
        if (session.dirty && session.stores != null) {
            saveSession(session)
        }
    }

    private fun startLoad(session: PlayerSession) {
        if (!plugin.isAcceptingTasks) {
            return
        }
        repository.load(session.uuid)
            .thenApply { stored -> codec.decodePlayerStores(stored) }
            .whenComplete { decoded, error ->
                if (!plugin.isAcceptingTasks) {
                    return@whenComplete
                }
                plugin.runMain {
                    if (sessions[session.uuid] !== session) {
                        return@runMain
                    }
                    if (error != null) {
                        val cause = unwrap(error)
                        session.loadError = cause
                        plugin.logger.log(
                            Level.WARNING,
                            "Failed to load Pokémon data for ${session.name}",
                            cause,
                        )
                    } else if (decoded != null) {
                        session.stores = decoded
                        session.dirty = false
                        val player = plugin.server.getPlayer(session.uuid)
                        if (player != null) {
                            onSessionLoaded?.invoke(player, session)
                        }
                    }
                }
            }
    }

    private fun saveSession(session: PlayerSession) {
        val stores = session.stores ?: return
        if (session.inFlight != null) {
            // A save is already running; keep the session marked so the next
            // periodic pass or the quit save picks the new state up.
            session.dirty = true
            return
        }

        val capture = codec.encodePlayerStores(stores)
        val version = session.mutationVersion
        session.dirty = false
        val raw = repository.save(capture, session.name)
        session.inFlight = raw

        raw.whenComplete { saved, error ->
            plugin.runMain {
                if (session.inFlight === raw) {
                    session.inFlight = null
                }
                if (error != null) {
                    session.dirty = true
                    plugin.logger.log(
                        Level.WARNING,
                        "Failed to save Pokémon data for ${session.name}",
                        unwrap(error),
                    )
                } else {
                    saved?.let { result ->
                        if (sessions[session.uuid] === session) {
                            session.applyRevisions(result)
                        }
                    }
                    session.dirty = session.mutationVersion != version
                }
            }
        }
    }

    /**
     * Queues a save behind [previous] (if any). The captured content was taken
     * while the previous save was in flight, so its revision tokens are rebased
     * onto the revision the previous save produced.
     */
    private fun saveAfter(
        previous: CompletableFuture<StoredPlayerStores>?,
        capture: StoredPlayerStores,
        playerName: String?,
    ): CompletableFuture<StoredPlayerStores> {
        if (previous == null) {
            return repository.save(capture, playerName)
        }
        return previous.handle { saved, _ -> saved }.thenCompose { saved ->
            val next = if (saved != null) capture.rebaseRevisions(saved) else capture
            repository.save(next, playerName)
        }
    }

    /**
     * Captures every remaining session on the calling thread and waits for the
     * final saves, including the ones already queued by players who just quit.
     * Called from onDisable, so the blocking wait is bounded and logged.
     */
    fun shutdown(timeoutMs: Long = 10_000L) {
        val futures = mutableListOf<CompletableFuture<StoredPlayerStores>>()
        for (session in sessions.values) {
            val stores = session.stores ?: continue
            try {
                val capture = codec.encodePlayerStores(stores)
                futures.add(saveAfter(session.inFlight, capture, session.name))
            } catch (e: RuntimeException) {
                plugin.logger.log(
                    Level.SEVERE,
                    "Failed to capture Pokémon data during shutdown for ${session.name}",
                    e,
                )
            }
        }
        sessions.clear()
        futures.addAll(pendingSaves.values)

        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        for (future in futures) {
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0) {
                plugin.logger.warning("Timed out waiting for Pokémon saves during shutdown.")
                break
            }
            try {
                future.get(remainingNanos, TimeUnit.NANOSECONDS)
            } catch (e: TimeoutException) {
                plugin.logger.warning("Timed out waiting for Pokémon saves during shutdown.")
            } catch (e: ExecutionException) {
                plugin.logger.log(
                    Level.SEVERE,
                    "Failed to save Pokémon data during shutdown",
                    unwrap(e),
                )
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                plugin.logger.warning("Interrupted while waiting for Pokémon saves during shutdown.")
                break
            }
        }
        pendingSaves.clear()
    }

    private fun unwrap(error: Throwable): Throwable {
        var current = error
        while (true) {
            val cause = current.cause
            if ((current is ExecutionException || current is CompletionException) && cause != null) {
                current = cause
            } else {
                return current
            }
        }
    }
}
