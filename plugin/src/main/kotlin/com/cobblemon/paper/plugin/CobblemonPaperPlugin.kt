package com.cobblemon.paper.plugin

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.battles.showdown.GraalShowdownService
import com.cobblemon.paper.engine.battles.showdown.ShowdownArchive
import com.cobblemon.paper.engine.data.GameDataLoader
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.data.ShowdownGameData
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokedex.PokedexRegistry
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.storage.PokemonStoreRepository
import com.cobblemon.paper.engine.tags.TagRegistry
import com.cobblemon.paper.plugin.command.PokemonCommands
import com.cobblemon.paper.plugin.config.ConfigException
import com.cobblemon.paper.plugin.config.PluginConfig
import com.cobblemon.paper.plugin.config.ReloadResult
import com.cobblemon.paper.plugin.gameplay.GameplayService
import com.cobblemon.paper.plugin.gameplay.PaperBattleListener
import com.cobblemon.paper.plugin.gameplay.RuntimeData
import com.cobblemon.paper.plugin.gui.PokemonGuiListener
import com.cobblemon.paper.plugin.listener.PlayerConnectionListener
import com.cobblemon.paper.plugin.session.PlayerSessionService
import com.cobblemon.paper.storage.mysql.MysqlPokemonStoreRepository
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.scheduler.BukkitTask
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.logging.Level
import kotlin.random.Random

class CobblemonPaperPlugin : JavaPlugin() {
    private data class LoadedRuntime(
        val showdown: GraalShowdownService,
        val gameData: ShowdownGameData,
        val data: RuntimeData,
    )

    @Volatile private var repository: PokemonStoreRepository? = null
    @Volatile private var pendingRepository: PokemonStoreRepository? = null
    @Volatile private var showdownService: GraalShowdownService? = null
    @Volatile private var runtimeData: RuntimeData? = null
    @Volatile private var gameplayService: GameplayService? = null
    @Volatile private var sessionService: PlayerSessionService? = null
    @Volatile private var saveIntervalSeconds: Int = 300
    private var periodicSaveTask: BukkitTask? = null
    private var battleTickTask: BukkitTask? = null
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

        val dataPool = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "CobblemonPaper-Data").apply { isDaemon = true }
        }
        speciesExecutor = dataPool
        val pluginDataFolder = dataFolder

        val dataFuture = CompletableFuture.supplyAsync(
            { loadGameplayData(pluginDataFolder) },
            dataPool,
        )
        val storageFuture = MysqlPokemonStoreRepository.open(config.toMysqlConfig())

        storageFuture
            .thenCombine(dataFuture) { repo, loaded -> repo to loaded }
            .thenApply { (repo, loaded) ->
                if (!isAcceptingTasks) {
                    repo.close()
                    loaded.showdown.closeConnection()
                    return@thenApply
                }
                if (pendingRepository != null) {
                    repo.close()
                    loaded.showdown.closeConnection()
                    return@thenApply
                }
                val loadedCodec = PokemonJsonCodec(loaded.data.species)
                pendingRepository = repo
                val scheduled = runMain {
                    installEngine(repo, loaded, loadedCodec)
                }
                if (!scheduled && pendingRepository === repo) {
                    // onDisable has not closed this repository yet.
                    pendingRepository = null
                    repo.close()
                    loaded.showdown.closeConnection()
                }
                Unit
            }
            .whenComplete { _, error ->
                if (error == null) {
                    return@whenComplete
                }
                // If storage opened but game data failed, do not leak the pool.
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

    private fun loadGameplayData(pluginDataFolder: File): LoadedRuntime {
        val loader = javaClass.classLoader
        val metadata = ShowdownArchive.readMetadata(
            loader.getResourceAsStream("data/cobblemon/showdown.json")
                ?: error("data/cobblemon/showdown.json is missing from the plugin JAR")
        )
        val zip = loader.getResourceAsStream("data/cobblemon/showdown.zip")
            ?: error("data/cobblemon/showdown.zip is missing from the plugin JAR")
        val showdownDir = File(pluginDataFolder, "showdown")
        ShowdownArchive.install(zip, metadata, showdownDir)

        val showdown = GraalShowdownService(showdownDir)
        try {
            showdown.openConnection()
            showdown.indicateSpeciesInitialized()
            val gameData = GameDataLoader.load(showdown)
            val species = SpeciesRegistry.loadFromClasspath()
            val pokedex = PokedexRegistry.loadFromClasspath()
            val spawns = SpawnRegistry.loadFromClasspath()
            val tags = TagRegistry.loadFromClasspath()
            return LoadedRuntime(
                showdown = showdown,
                gameData = gameData,
                data = RuntimeData(species, pokedex, spawns, tags),
            )
        } catch (e: Throwable) {
            showdown.closeConnection()
            throw e
        }
    }

    override fun onDisable() {
        acceptingTasks = false
        isEngineReady = false

        periodicSaveTask?.cancel()
        periodicSaveTask = null
        battleTickTask?.cancel()
        battleTickTask = null

        try {
            BattleManager.stopAll()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop active battles during shutdown", e)
        }
        showdownService?.let { service ->
            try {
                service.closeConnection()
            } catch (e: RuntimeException) {
                logger.log(Level.WARNING, "Failed to close Showdown during shutdown", e)
            }
        }
        showdownService = null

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
        loaded: LoadedRuntime,
        loadedCodec: PokemonJsonCodec,
    ) {
        if (pendingRepository !== repo) {
            // onDisable already closed this repository.
            loaded.showdown.closeConnection()
            return
        }
        pendingRepository = null
        if (!isAcceptingTasks) {
            repo.close()
            loaded.showdown.closeConnection()
            return
        }

        val service = PlayerSessionService(this, repo, loadedCodec)
        showdownService = loaded.showdown
        runtimeData = loaded.data
        gameplayService = GameplayService(loaded.data)
        repository = repo
        sessionService = service
        isEngineReady = true
        BattleManager.install(
            showdownService = loaded.showdown,
            battleListener = PaperBattleListener(this),
            resolver = null,
            rng = Random.Default,
        )
        schedulePeriodicSave()
        battleTickTask = server.scheduler.runTaskTimer(
            this,
            Runnable { BattleManager.tick() },
            1L,
            1L,
        )

        logger.info(
            "Cobblemon engine ready: ${loaded.data.species.size} species, " +
                "${loaded.gameData.moves} moves, ${loaded.gameData.abilities} abilities, " +
                "${loaded.gameData.heldItems} held items, ${loaded.data.pokedex.dexCount} dexes, " +
                "${loaded.data.spawns.entries.size} spawn details, ${loaded.data.tags.size} tags, " +
                "Showdown ${loaded.gameData.typeChart.size} types, MySQL storage connected."
        )
        if (loaded.gameData.errors.isNotEmpty()) {
            logger.warning(
                "Showdown game data reported ${loaded.gameData.errors.size} move parse errors: " +
                    loaded.gameData.errors.joinToString("; ")
            )
        }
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
