package com.cobblemon.paper.plugin

import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.storage.FilePokemonStoreRepository
import com.cobblemon.paper.engine.storage.PokemonStoreRepository
import com.cobblemon.paper.engine.storage.StorageUnavailableException
import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.plugin.blocks.PastureService
import com.cobblemon.paper.plugin.blocks.SaccharineLeavesService
import com.cobblemon.paper.plugin.blocks.SaccharineLogService
import com.cobblemon.paper.plugin.blocks.WorldBlockService
import com.cobblemon.paper.plugin.command.DuelCommands
import com.cobblemon.paper.plugin.command.GameCommands
import com.cobblemon.paper.plugin.command.PokemonCommands
import com.cobblemon.paper.plugin.config.ConfigException
import com.cobblemon.paper.plugin.config.MigrationSettings
import com.cobblemon.paper.plugin.config.PluginConfig
import com.cobblemon.paper.plugin.config.ReloadResult
import com.cobblemon.paper.plugin.config.ResourcePackSettings
import com.cobblemon.paper.plugin.config.StorageType
import com.cobblemon.paper.plugin.duel.DuelGuiListener
import com.cobblemon.paper.plugin.duel.DuelMessageListener
import com.cobblemon.paper.plugin.duel.DuelService
import com.cobblemon.paper.plugin.game.GameService
import com.cobblemon.paper.plugin.game.StarterService
import com.cobblemon.paper.plugin.gameplay.FollowerService
import com.cobblemon.paper.plugin.gameplay.GameplayService
import com.cobblemon.paper.plugin.gameplay.RidingService
import com.cobblemon.paper.plugin.gameplay.RuntimeData
import com.cobblemon.paper.plugin.gameplay.WildBehaviourService
import com.cobblemon.paper.plugin.gui.PokemonGuiListener
import com.cobblemon.paper.plugin.listener.PlayerConnectionListener
import com.cobblemon.paper.plugin.listener.PokemonEggListener
import com.cobblemon.paper.plugin.listener.WildEntityListener
import com.cobblemon.paper.plugin.listener.WorldMechanicsListener
import com.cobblemon.paper.plugin.migration.LegacyMigrationService
import com.cobblemon.paper.plugin.npc.WorldNpcService
import com.cobblemon.paper.plugin.resource.ResourcePackHost
import com.cobblemon.paper.plugin.session.PlayerSessionService
import com.cobblemon.paper.plugin.storage.LocalStorageMigrator
import com.cobblemon.paper.storage.mysql.MysqlPokemonStoreRepository
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents
import org.bukkit.plugin.IllegalPluginAccessException
import org.bukkit.plugin.java.JavaPlugin
import org.bukkit.scheduler.BukkitTask
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.logging.Level

class CobblemonPaperPlugin : JavaPlugin() {
    @Volatile private var repository: PokemonStoreRepository? = null
    @Volatile private var pendingRepository: PokemonStoreRepository? = null
    @Volatile private var pendingCodec: PokemonJsonCodec? = null
    @Volatile private var pendingRegistry: SpeciesRegistry? = null
    @Volatile private var registry: SpeciesRegistry? = null
    @Volatile private var sessionService: PlayerSessionService? = null
    @Volatile private var gameService: GameService? = null
    @Volatile private var pendingGame: GameService? = null
    @Volatile private var loadedCodec: PokemonJsonCodec? = null
    @Volatile private var runtimeData: RuntimeData? = null
    @Volatile private var gameplayService: GameplayService? = null
    @Volatile private var worldNpcService: WorldNpcService? = null
    @Volatile private var ridingService: RidingService? = null
    @Volatile private var followerService: FollowerService? = null
    @Volatile private var wildBehaviourService: WildBehaviourService? = null
    @Volatile private var packHost: ResourcePackHost? = null
    @Volatile private var connectionListener: PlayerConnectionListener? = null
    @Volatile private var duelService: DuelService? = null
    @Volatile private var legacyMigration: LegacyMigrationService? = null
    @Volatile var migrationSettings: MigrationSettings = MigrationSettings()
        private set
    @Volatile private var saveIntervalSeconds: Int = 300
    @Volatile var spawnerEnabled: Boolean = true
        private set
    @Volatile var spawnerIntervalTicks: Int = 40
        private set
    @Volatile var spawnerRadius: Int = 32
        private set
    @Volatile var spawnerMinDistance: Int = 8
        private set
    @Volatile var spawnerMaxWildPerPlayer: Int = 6
        private set
    @Volatile var resourcePackSettings: ResourcePackSettings = ResourcePackSettings()
        private set
    @Volatile var visualTier: String = "auto"
        private set
    private var periodicSaveTask: BukkitTask? = null
    private var partyLifecycleTask: BukkitTask? = null
    private var displayAnimationTask: BukkitTask? = null
    private var speciesExecutor: ExecutorService? = null

    // Owned by this plugin so background threads never read Bukkit's
    // non-volatile isEnabled field. Set false before onDisable starts saving.
    @Volatile private var acceptingTasks: Boolean = false

    @Volatile var isEngineReady: Boolean = false
        private set

    val isAcceptingTasks: Boolean get() = acceptingTasks
    val runtime: RuntimeData? get() = runtimeData
    val game: GameplayService? get() = gameplayService
    val species: SpeciesRegistry? get() = gameService?.species ?: runtimeData?.species
    val sessions: PlayerSessionService? get() = sessionService
    val games: GameService? get() = gameService
    val codec: PokemonJsonCodec? get() = loadedCodec
    val worldNpcs: WorldNpcService? get() = worldNpcService
    val riding: RidingService? get() = ridingService
    val followers: FollowerService? get() = followerService
    val wildBehaviour: WildBehaviourService? get() = wildBehaviourService
    val blocks: WorldBlockService get() = WorldBlockService
    val resourcePackHost: ResourcePackHost? get() = packHost
    val resourcePackHostUrl: String get() = packHost?.takeIf { it.isRunning }?.url.orEmpty()
    val resourcePackHostSha1: String get() = packHost?.takeIf { it.isRunning }?.sha1.orEmpty()

    /** Called on the server thread when a freshly published pack becomes ready. */
    fun sendResourcePackToOnlinePlayers() {
        val listener = connectionListener ?: return
        for (player in server.onlinePlayers) {
            listener.sendResourcePack(player)
        }
    }
    val duels: DuelService? get() = duelService
    val migration: LegacyMigrationService? get() = legacyMigration

    override fun onEnable() {
        acceptingTasks = true
        saveDefaultConfig()
        duelService = DuelService(this)
        server.messenger.registerOutgoingPluginChannel(this, DuelProtocol.CHANNEL)
        server.messenger.registerIncomingPluginChannel(
            this,
            DuelProtocol.CHANNEL,
            DuelMessageListener(this),
        )
        registerCommands()
        val npcService = WorldNpcService(this)
        worldNpcService = npcService
        val rideService = RidingService(this)
        ridingService = rideService
        followerService = FollowerService(this)
        wildBehaviourService = WildBehaviourService(this)
        packHost = ResourcePackHost(this)
        val connections = PlayerConnectionListener(this)
        connectionListener = connections
        server.pluginManager.registerEvents(connections, this)
        server.pluginManager.registerEvents(PokemonGuiListener(this), this)
        server.pluginManager.registerEvents(DuelGuiListener(this), this)
        server.pluginManager.registerEvents(WildEntityListener(this), this)
        server.pluginManager.registerEvents(PokemonEggListener(this), this)
        server.pluginManager.registerEvents(WorldMechanicsListener(this), this)
        server.pluginManager.registerEvents(rideService, this)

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
        applyRuntimeConfig(config)

        val dataPool = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "CobblemonPaper-Data").apply { isDaemon = true }
        }
        speciesExecutor = dataPool

        val speciesFuture = CompletableFuture.supplyAsync(
            { SpeciesRegistry.loadFromClasspath() },
            dataPool,
        )
        val storageFuture = openStorage(config)

        storageFuture
            .thenCombine(speciesFuture) { repo, loadedRegistry ->
                if (!isAcceptingTasks) {
                    repo.close()
                    return@thenCombine null
                }
                val codec = PokemonJsonCodec(loadedRegistry)
                val game = try {
                    GameService.boot(this, loadedRegistry, codec)
                } catch (e: RuntimeException) {
                    repo.close()
                    throw e
                } catch (e: Error) {
                    repo.close()
                    throw e
                }
                EngineBoot(repo, loadedRegistry, codec, game)
            }
            .thenApply { boot ->
                if (boot == null) {
                    return@thenApply
                }
                if (!isAcceptingTasks) {
                    boot.game.shutdown()
                    boot.repo.close()
                    return@thenApply
                }
                if (pendingRepository != null) {
                    boot.game.shutdown()
                    boot.repo.close()
                    return@thenApply
                }
                pendingRepository = boot.repo
                pendingGame = boot.game
                pendingCodec = boot.codec
                pendingRegistry = boot.registry
                val scheduled = runMain {
                    installEngine(boot)
                }
                if (!scheduled && pendingRepository === boot.repo) {
                    // onDisable has not closed this repository yet.
                    pendingRepository = null
                    pendingGame = null
                    pendingCodec = null
                    pendingRegistry = null
                    boot.game.shutdown()
                    boot.repo.close()
                }
            }
            .whenComplete { _, error ->
                if (error == null) {
                    return@whenComplete
                }
                // If storage opened but bootstrapping failed, do not leak it.
                if (storageFuture.isDone && !storageFuture.isCompletedExceptionally) {
                    storageFuture.getNow(null)?.close()
                }

                val cause = unwrap(error)
                pendingGame?.shutdown()
                pendingGame = null
                if (isAcceptingTasks) {
                    logger.log(
                        Level.SEVERE,
                        "Cobblemon is disabled: ${cause.message ?: cause.javaClass.simpleName}",
                        cause,
                    )
                    if (cause is StorageUnavailableException) {
                        logger.severe(
                            "Check storage.type and database.* in plugins/Cobblemon/config.yml " +
                                "(or set storage.type: file to use local storage), then restart the server.",
                        )
                    } else {
                        logger.severe(
                            "Pokémon features are disabled. The GraalJS runtime is loaded from " +
                                "plugins/Cobblemon/graaljs; check plugins/Cobblemon/config.yml, the " +
                                "folder permissions, internet access for the first download, and the server log, " +
                                "then restart.",
                        )
                    }
                }
            }
    }

    override fun onDisable() {
        acceptingTasks = false
        isEngineReady = false

        try {
            com.cobblemon.paper.plugin.game.SnowstormEffects.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop Snowstorm particle effects", e)
        }
        try {
            duelService?.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop duel services", e)
        }
        duelService = null

        periodicSaveTask?.cancel()
        periodicSaveTask = null
        partyLifecycleTask?.cancel()
        partyLifecycleTask = null
        displayAnimationTask?.cancel()
        displayAnimationTask = null

        try {
            followerService?.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop Pokémon followers", e)
        }
        followerService = null
        try {
            PastureService.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop pasture Pokémon behaviour", e)
        }
        try {
            SaccharineLogService.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop saccharine log behaviour", e)
        }
        try {
            SaccharineLeavesService.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop saccharine leaves behaviour", e)
        }

        try {
            wildBehaviourService?.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop wild Pokémon behaviour", e)
        }
        wildBehaviourService = null

        try {
            ridingService?.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop active rides", e)
        }
        ridingService = null
        try {
            packHost?.stop()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop the resource pack host", e)
        }
        packHost = null
        connectionListener = null
        legacyMigration = null
        try {
            worldNpcService?.save()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to save world NPCs", e)
        }
        worldNpcService = null

        try {
            gameService?.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop Cobblemon game services", e)
        }
        try {
            pendingGame?.shutdown()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to stop pending Cobblemon game services", e)
        }
        gameService = null
        pendingGame = null
        loadedCodec = null
        pendingCodec = null
        pendingRegistry = null
        registry = null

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
            val newConfig = PluginConfig.load(this)
            saveIntervalSeconds = newConfig.saveIntervalSeconds
            applyRuntimeConfig(newConfig)
            if (isEngineReady) {
                packHost?.reload()
                schedulePeriodicSave()
            }
            logger.info(
                "Configuration reloaded. Database and spawner interval changes are applied after a server restart."
            )
            ReloadResult.Success(newConfig.saveIntervalSeconds, newConfig.spawner.intervalTicks)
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

    private fun openStorage(config: PluginConfig): CompletableFuture<PokemonStoreRepository> {
        val directory = config.storage.directory
        return when (config.storage.type) {
            StorageType.FILE ->
                FilePokemonStoreRepository.open(directory).thenApply { repo ->
                    repo as PokemonStoreRepository
                }
            StorageType.MYSQL ->
                MysqlPokemonStoreRepository.open(config.toMysqlConfig()).thenCompose { repo ->
                    migrateLocalStorage(directory, repo)
                        .thenApply { repo as PokemonStoreRepository }
                }
            StorageType.AUTO ->
                MysqlPokemonStoreRepository.open(config.toMysqlConfig())
                    .handle { repo, error ->
                        if (error == null && repo != null) {
                            repo
                        } else {
                            val cause = unwrap(error ?: RuntimeException("MySQL is unavailable"))
                            val message = cause.message ?: cause.javaClass.simpleName
                            val rootMessage = rootCauseMessage(cause)
                            val detail = if (rootMessage != message) "$message ($rootMessage)" else message
                            logger.warning(
                                "MySQL is unavailable: $detail; using local file storage at $directory. " +
                                    "Set storage.type: file to skip the MySQL check on startup."
                            )
                            null
                        }
                    }
                    .thenCompose { repo ->
                        if (repo != null) {
                            migrateLocalStorage(directory, repo)
                                .thenApply { repo as PokemonStoreRepository }
                        } else {
                            FilePokemonStoreRepository.open(directory).thenApply { fileRepo ->
                                fileRepo as PokemonStoreRepository
                            }
                        }
                    }
        }
    }

    private fun migrateLocalStorage(
        directory: Path,
        mysql: MysqlPokemonStoreRepository,
    ): CompletableFuture<Void> =
        LocalStorageMigrator(directory, mysql, logger).migrate().thenAccept { migrated ->
            if (migrated > 0) {
                logger.info(
                    "Local storage migration: copied $migrated player(s) to MySQL; original JSON files kept"
                )
            }
        }

    private fun rootCauseMessage(error: Throwable): String {
        var current = error
        var guard = 0
        while (current.cause != null && current.cause !== current && guard < 32) {
            current = current.cause!!
            guard++
        }
        return current.message ?: current.javaClass.simpleName
    }

    private fun storageDescription(repo: PokemonStoreRepository): String = when (repo) {
        is MysqlPokemonStoreRepository -> "MySQL storage connected"
        is FilePokemonStoreRepository -> "local file storage connected"
        else -> "storage connected"
    }

    private fun applyRuntimeConfig(config: PluginConfig) {
        applySpawnerSettings(config)
        resourcePackSettings = config.resourcePack
        visualTier = config.visualTier
        migrationSettings = config.migration
    }

    private fun applySpawnerSettings(config: PluginConfig) {
        spawnerEnabled = config.spawner.enabled
        spawnerIntervalTicks = config.spawner.intervalTicks
        spawnerRadius = config.spawner.radius
        spawnerMinDistance = config.spawner.minDistance
        spawnerMaxWildPerPlayer = config.spawner.maxWildPerPlayer
    }

    private fun installEngine(boot: EngineBoot) {
        if (pendingRepository !== boot.repo) {
            // onDisable already handled this boot.
            return
        }
        pendingRepository = null
        pendingGame = null
        pendingCodec = null
        pendingRegistry = null
        if (!isAcceptingTasks) {
            boot.game.shutdown()
            boot.repo.close()
            return
        }

        val service = PlayerSessionService(this, boot.repo, boot.codec)
        service.onSessionLoaded = { player, session ->
            StarterService.maybeGiveStarter(this, player, session)
            followerService?.onSessionLoaded(player, session)
        }
        val runtime = RuntimeData(
            species = boot.game.species,
            pokedex = boot.game.pokedex,
            spawns = boot.game.spawnRegistry,
            tags = boot.game.tags,
        )
        registry = boot.registry
        repository = boot.repo
        loadedCodec = boot.codec
        runtimeData = runtime
        gameplayService = GameplayService(runtime)
        sessionService = service
        gameService = boot.game
        isEngineReady = true
        schedulePeriodicSave()
        partyLifecycleTask?.cancel()
        partyLifecycleTask = server.scheduler.runTaskTimer(
            this,
            Runnable { sessionService?.tickSecond() },
            20L,
            20L,
        )
        try {
            followerService?.start()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to start Pokémon followers", e)
        }
        try {
            PastureService.start(this)
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to start pasture Pokémon behaviour", e)
        }
        try {
            SaccharineLogService.start(this)
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to start saccharine log behaviour", e)
        }
        try {
            SaccharineLeavesService.start(this)
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to start saccharine leaves behaviour", e)
        }
        displayAnimationTask?.cancel()
        displayAnimationTask = server.scheduler.runTaskTimer(
            this,
            Runnable { com.cobblemon.paper.plugin.game.PokemonDisplay.animate(this) },
            1L,
            1L,
        )
        worldNpcService?.load()
        ridingService?.start()
        try {
            wildBehaviourService?.start()
        } catch (e: RuntimeException) {
            logger.log(Level.WARNING, "Failed to start wild Pokémon behaviour", e)
        }
        boot.game.startTasks()
        packHost?.start()
        val migration = LegacyMigrationService(this, boot.repo, boot.codec)
        legacyMigration = migration
        scheduleAutoMigration(migration)

        logger.info(
            "Cobblemon engine ready: ${boot.registry.size} species loaded, " +
                "${storageDescription(boot.repo)}, Showdown ready=${boot.game.isBattleReady}."
        )
        if (packHost?.isRunning != true) {
            logger.info(
                "Resource pack generation continues in the background; " +
                    "wait for 'Built-in resource pack host started' before clients download it."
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
            try {
                event.registrar().register(
                    GameCommands.battleCommand(this).build(),
                    "Choose battle actions and open the battle GUI",
                )
            } catch (e: RuntimeException) {
                logger.log(Level.WARNING, "Could not register /battle; the command is unavailable.", e)
            }
            try {
                event.registrar().register(
                    DuelCommands.duelCommand(this).build(),
                    "Challenge another player to a duel",
                )
            } catch (e: RuntimeException) {
                logger.log(Level.WARNING, "Could not register /duel; the command is unavailable.", e)
            }
            try {
                event.registrar().register(
                    GameCommands.pokedexCommand(this).build(),
                    "Open and inspect your Pokédex",
                )
            } catch (e: RuntimeException) {
                logger.log(Level.WARNING, "Could not register /pokedex; the command is unavailable.", e)
            }
            try {
                event.registrar().register(
                    GameCommands.managementCommand(this).build(),
                    "Manage abilities, moves, held items, evolutions, trades, balls and PC boxes",
                )
            } catch (e: RuntimeException) {
                logger.log(Level.WARNING, "Could not register /cobblemon; the command is unavailable.", e)
            }
        }
    }

    private fun scheduleAutoMigration(migration: LegacyMigrationService) {
        val settings = migrationSettings
        val world = settings.autoWorldDirectory.takeIf { it.isNotBlank() }
        if (world != null) {
            val path = try {
                Paths.get(world)
            } catch (e: RuntimeException) {
                logger.warning("Auto-migration (world): invalid path '$world': ${e.message}")
                null
            }
            if (path != null) {
                migration.migrateWorld(path) { result ->
                    logger.info("Auto-migration (world): ${result.summary()}")
                }
            }
        }
        val database = settings.autoDatabaseDirectory.takeIf { it.isNotBlank() }
        val playerInput = settings.autoDatabasePlayer.takeIf { it.isNotBlank() }
        if (database != null && playerInput != null) {
            val player = migration.resolvePlayer(playerInput)
            if (player == null) {
                logger.warning("Auto-migration (database): unknown player '$playerInput'")
            } else {
                val path = try {
                    Paths.get(database)
                } catch (e: RuntimeException) {
                    logger.warning("Auto-migration (database): invalid path '$database': ${e.message}")
                    null
                }
                if (path != null) {
                    migration.migrateDatabase(path, player) { result ->
                        logger.info("Auto-migration (database): ${result.summary()}")
                    }
                }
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

private data class EngineBoot(
    val repo: PokemonStoreRepository,
    val registry: SpeciesRegistry,
    val codec: PokemonJsonCodec,
    val game: GameService,
)
