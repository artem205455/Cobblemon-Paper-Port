package com.cobblemon.paper.plugin

import com.cobblemon.paper.engine.abilities.AbilityRegistry
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.evolution.EvolutionService
import com.cobblemon.paper.engine.items.ItemRegistry
import com.cobblemon.paper.engine.moves.MoveRegistry
import com.cobblemon.paper.engine.pokedex.PokedexRegistry
import com.cobblemon.paper.engine.pokedex.PokedexService
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.spawning.SpawnSelector
import com.cobblemon.paper.engine.storage.PokemonStoreRepository
import com.cobblemon.paper.plugin.command.PokemonCommands
import com.cobblemon.paper.plugin.config.ConfigException
import com.cobblemon.paper.plugin.config.PluginConfig
import com.cobblemon.paper.plugin.config.ReloadResult
import com.cobblemon.paper.plugin.gameplay.GameplayService
import com.cobblemon.paper.plugin.gameplay.RuntimeData
import com.cobblemon.paper.plugin.gui.PokemonGuiListener
import com.cobblemon.paper.plugin.listener.PlayerConnectionListener
import com.cobblemon.paper.plugin.session.PlayerSessionService
import com.cobblemon.paper.storage.mysql.MysqlPokemonStoreRepository
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.scheduler.BukkitTask
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.logging.Level

class CobblemonPaperPlugin : JavaPlugin() {
    @Volatile private var repository: PokemonStoreRepository? = null
    @Volatile private var pendingRepository: PokemonStoreRepository? = null
    @Volatile private var runtimeData: RuntimeData? = null
    @Volatile private var gameplayService: GameplayService? = null
    @Volatile private var sessionService: PlayerSessionService? = null
    @Volatile private var saveIntervalSeconds: Int = 300
    private var periodicSaveTask: BukkitTask? = null
    private var speciesExecutor: ExecutorService? = null

    // Owned by this plugin so background threads never read Bukkit's
    // non-volatile isEnabled field. Set false before onDisable starts saving.
    @Volatile private var acceptingTasks: Boolean = false

    @Volatile var isEngineReady: Boolean = false
        private set

    val isAcceptingTasks: Boolean get() = acceptingTasks
    val runtime: RuntimeData? get() = runtimeData
    val game: GameplayService? get() = gameplayService
    val species: SpeciesRegistry? get() = runtimeData?.species
    val sessions: PlayerSessionService? get() = sessionService

    override fun onEnable() {
        acceptingTasks = true
        saveDefaultConfig()
        registerCommands()
        server.pluginManager.registerEvents(PlayerConnectionListener(this), this)
        server.pluginManager.registerEvents(PokemonGuiListener(this), this)

        val config = try {
            PluginConfig.load(this)
        } catch (e: ConfigException) {
            acceptingTasks = false
            logger.severe("Cobblemon is disabled: ${e.message}")
            logger.severe(
                "Fix plugins/Cobblemon/config.yml (or the COBBLEMON_DB_* environment variables) " +
                    "and restart the server."
            )
            return
        } catch (e: RuntimeException) {
            acceptingTasks = false
            logger.severe("Cobblemon is disabled: invalid configuration (${e.message})")
            logger.severe("Fix plugins/Cobblemon/config.yml and restart the server.")
            return
        }
        saveIntervalSeconds = config.saveIntervalSeconds

        val speciesPool = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "CobblemonPaper-Data").apply { isDaemon = true }
        }
        speciesExecutor = speciesPool

        val dataFuture = CompletableFuture.supplyAsync(
            {
                val loadedSpecies = SpeciesRegistry.loadFromClasspath()
                val loadedMoves = MoveRegistry.loadFromSpecies(loadedSpecies)
                val loadedAbilities = AbilityRegistry.fromSpecies(loadedSpecies)
                val loadedItems = ItemRegistry.fromSpecies(loadedSpecies)
                val loadedPokedex = PokedexRegistry.loadFromClasspath()
                val loadedSpawns = SpawnRegistry.loadFromClasspath()
                RuntimeData(
                    species = loadedSpecies,
                    moves = loadedMoves,
                    abilities = loadedAbilities,
                    items = loadedItems,
                    evolutions = EvolutionService(loadedSpecies),
                    pokedex = loadedPokedex,
                    pokedexService = PokedexService(loadedPokedex),
                    spawns = loadedSpawns,
                    spawnSelector = SpawnSelector(loadedSpawns),
                )
            },
            speciesPool,
        )
        val storageFuture = MysqlPokemonStoreRepository.open(config.toMysqlConfig())

        storageFuture
            .thenCombine(dataFuture) { repo, loadedData -> repo to loadedData }
            .thenApply { (repo, loadedData) ->
                if (!isAcceptingTasks) {
                    repo.close()
                    return@thenApply
                }
                if (pendingRepository != null) {
                    repo.close()
                    return@thenApply
                }
                val loadedCodec = PokemonJsonCodec(loadedData.species)
                pendingRepository = repo
                val scheduled = runMain {
                    installEngine(repo, loadedData, loadedCodec)
                }
                if (!scheduled && pendingRepository === repo) {
                    // onDisable has not closed this repository yet.
                    pendingRepository = null
                    repo.close()
                }
                Unit
            }
            .whenComplete { _, error ->
                if (error == null) {
                    return@whenComplete
                }
                // If storage opened but species loading failed, do not leak the pool.
                if (storageFuture.isDone && !storageFuture.isCompletedExceptionally) {
                    storageFuture.getNow(null)?.close()
                }

                val cause = unwrap(error)
                if (isAcceptingTasks) {
                    logger.log(
                        Level.SEVERE,
                        "Cobblemon is disabled: ${cause.message ?: cause.javaClass.simpleName}",
                        cause,
                    )
                    logger.severe(
                        "Pokémon features are disabled. Check the server log and " +
                            "plugins/Cobblemon/config.yml (database.*, or the COBBLEMON_DB_* " +
                            "environment variables), then restart the server."
                    )
                }
            }
    }

    override fun onDisable() {
        acceptingTasks = false
        isEngineReady = false

        periodicSaveTask?.cancel()
        periodicSaveTask = null

        // Waits (bounded) for the final saves before the pool is closed.
        try {
            sessionService?.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.SEVERE, "Failed to finish Pokémon saves during shutdown", e)
        }
        sessionService = null
        runtimeData = null
        gameplayService = null

        repository?.let { repo ->
            repository = null
            repo.close()
        }
        pendingRepository?.let { repo ->
            pendingRepository = null
            repo.close()
        }
        speciesExecutor?.shutdownNow()
        speciesExecutor = null
    }

    fun reloadRuntimeConfig(): ReloadResult {
        return try {
            reloadConfig()
            val newConfig = PluginConfig.load(this)
            saveIntervalSeconds = newConfig.saveIntervalSeconds
            if (isEngineReady) {
                schedulePeriodicSave()
            }
            logger.info("Configuration reloaded. Database settings are applied after a server restart.")
            ReloadResult.Success(newConfig.saveIntervalSeconds)
        } catch (e: ConfigException) {
            logger.warning("Configuration reload failed: ${e.message}")
            ReloadResult.Failure(e.message ?: "invalid configuration")
        } catch (e: RuntimeException) {
            logger.warning(
                "Configuration reload failed: ${e.message ?: e.javaClass.simpleName}"
            )
            ReloadResult.Failure(e.message ?: "invalid configuration")
        }
    }

    /**
     * Schedules [task] on the server's main thread. Returns false when the
     * plugin is already disabled, so callers can release resources instead of
     * leaking them in a task that will never run.
     */
    fun runMain(task: () -> Unit): Boolean {
        if (!acceptingTasks) {
            return false
        }
        return try {
            server.scheduler.runTask(this, Runnable(task))
            true
        } catch (_: IllegalPluginAccessException) {
            false
        }
    }

    private fun installEngine(
        repo: PokemonStoreRepository,
        loadedData: RuntimeData,
        loadedCodec: PokemonJsonCodec,
    ) {
        if (pendingRepository !== repo) {
            // onDisable already closed this repository.
            return
        }
        pendingRepository = null
        if (!isAcceptingTasks) {
            repo.close()
            return
        }

        val service = PlayerSessionService(this, repo, loadedCodec)
        runtimeData = loadedData
        gameplayService = GameplayService(loadedData)
        repository = repo
        sessionService = service
        isEngineReady = true
        schedulePeriodicSave()

        logger.info(
            "Cobblemon engine ready: ${loadedData.species.size} species, " +
                "${loadedData.moves.size} moves, ${loadedData.abilities.size} abilities, " +
                "${loadedData.items.size} items, ${loadedData.pokedex.size} dexes, " +
                "${loadedData.spawns.size} spawn details loaded, MySQL storage connected."
        )
        for (player in server.onlinePlayers) {
            service.onJoin(player)
        }
    }

    private fun registerCommands() {
        lifecycleManager.registerEventHandler(LifecycleEvents.COMMANDS) { event ->
            // A command or alias may already be taken by another plugin; that
            // must not stop the storage engine from working.
            try {
                event.registrar().register(
                    PokemonCommands.pokemonCommand(this).build(),
                    "View and manage Pokémon",
                    listOf("party"),
                )
            } catch (e: RuntimeException) {
                logger.log(
                    Level.WARNING,
                    "Could not register /pokemon (alias /party); the command is unavailable.",
                    e,
                )
            }
            try {
                event.registrar().register(
                    PokemonCommands.pcCommand(this).build(),
                    "View your PC storage",
                )
            } catch (e: RuntimeException) {
                logger.log(Level.WARNING, "Could not register /pc; the command is unavailable.", e)
            }
        }
    }

    private fun schedulePeriodicSave() {
        periodicSaveTask?.cancel()
        periodicSaveTask = null
        val interval = saveIntervalSeconds
        if (interval <= 0) {
            logger.info("Periodic Pokémon saving is disabled (storage.saveIntervalSeconds = 0).")
            return
        }
        val ticks = interval.toLong() * 20L
        periodicSaveTask = server.scheduler.runTaskTimer(
            this,
            Runnable { sessionService?.saveDirty() },
            ticks,
            ticks,
        )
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
