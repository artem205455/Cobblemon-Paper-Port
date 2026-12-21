package com.cobblemon.paper.plugin.resource

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.config.ResourcePackHostSettings
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.bukkit.scheduler.BukkitTask
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.logging.Level

/**
 * Built-in HTTP host for the generated resource pack ZIP.
 *
 * Preparation, model generation, ZIP packing and fingerprint publication run
 * on [ResourcePackBuildService]'s background executor. Binding and serving the
 * ZIP happen only after a complete archive has been published, so the server
 * thread never waits for the 100+ MB pack build and clients never download a
 * partial ZIP.
 */
class ResourcePackHost(private val plugin: CobblemonPaperPlugin) {
    enum class State {
        STOPPED,
        PREPARING,
        CHECKING_CACHE,
        GENERATING,
        PUBLISHING,
        RUNNING,
        FAILED,
    }

    @Volatile var state: State = State.STOPPED
        private set
    @Volatile var url: String = ""
        private set
    @Volatile var sha1: String = ""
        private set
    @Volatile var isRunning: Boolean = false
        private set
    @Volatile var lastError: String? = null
        private set
    @Volatile var filesWritten: Int = 0
        private set

    private val lock = Any()
    private var lifecycle = 0L
    private var buildService: ResourcePackBuildService? = null
    private var startedSettings: ResourcePackHostSettings? = null
    private var httpServer: HttpServer? = null
    private var httpExecutor: ExecutorService? = null
    private var packFile: Path? = null
    private var notifyTask: BukkitTask? = null

    /**
     * Schedules a background build and returns immediately. Repeated calls
     * while the same build is active or while the host is already running do
     * not start a second generator.
     */
    fun start(): Boolean {
        val settings = plugin.resourcePackSettings.host
        // Old configs may still contain the previous default enabled: false.
        // If no external pack URL is configured, start the built-in host
        // anyway so players receive the original Pokémon models/textures.
        if (!settings.enabled && plugin.resourcePackSettings.hasAnyUrl()) return false
        val dataFolder = plugin.dataFolder.toPath()
        val serverIp = plugin.server.ip
        val logger = plugin.logger
        synchronized(lock) {
            if (isRunning) return true
            val service = buildService ?: ResourcePackBuildService(
                dataFolder,
                logger,
                Executors.newSingleThreadExecutor { runnable ->
                    Thread(runnable, "CobblemonPaper-PackBuild").apply { isDaemon = true }
                },
            ).also { buildService = it }
            if (service.isActive()) return true
            lifecycle++
            val generation = lifecycle
            startedSettings = settings
            state = State.PREPARING
            lastError = null
            filesWritten = 0
            scheduleReadyNotification()
            val accepted = service.submit(listenerFor(generation, settings, serverIp))
            if (!accepted) {
                state = State.FAILED
                lastError = "resource pack build could not be scheduled"
                cancelNotifyTask()
                return false
            }
            logger.info(
                "Resource pack: scheduled background build for ${settings.bind}:${settings.port}"
            )
            return true
        }
    }

    /**
     * Starts an explicit rebuild (used by `/cobblemon resourcepack`) in the
     * background. Rejects the request while another build is still active.
     * [onFinished] is called from the build executor thread.
     */
    fun regenerate(onFinished: (GeneratedPack?, Throwable?) -> Unit): Boolean {
        val settings = plugin.resourcePackSettings.host
        val dataFolder = plugin.dataFolder.toPath()
        val serverIp = plugin.server.ip
        val logger = plugin.logger
        val serveHost = settings.enabled || !plugin.resourcePackSettings.hasAnyUrl()
        synchronized(lock) {
            val service = buildService ?: ResourcePackBuildService(
                dataFolder,
                logger,
                Executors.newSingleThreadExecutor { runnable ->
                    Thread(runnable, "CobblemonPaper-PackBuild").apply { isDaemon = true }
                },
            ).also { buildService = it }
            if (service.isActive()) return false
            lifecycle++
            val generation = lifecycle
            val oldHttp = httpServer
            val oldPool = httpExecutor
            httpServer = null
            httpExecutor = null
            packFile = null
            isRunning = false
            url = ""
            sha1 = ""
            state = State.PREPARING
            lastError = null
            filesWritten = 0
            startedSettings = settings
            try {
                oldHttp?.stop(0)
            } catch (_: RuntimeException) {
                // The old host is already stopped.
            }
            try {
                oldPool?.shutdownNow()
            } catch (_: RuntimeException) {
                // The old host executor is already closed.
            }
            cancelNotifyTask()
            if (serveHost) scheduleReadyNotification()
            val accepted = service.submit(object : ResourcePackBuildService.Listener {
                override fun onProgress(stage: ResourcePackBuildService.Stage, filesWritten: Int) {
                    synchronized(lock) {
                        if (generation != lifecycle) return
                        state = when (stage) {
                            ResourcePackBuildService.Stage.PREPARING -> State.PREPARING
                            ResourcePackBuildService.Stage.CHECKING_CACHE -> State.CHECKING_CACHE
                            ResourcePackBuildService.Stage.GENERATING -> State.GENERATING
                            ResourcePackBuildService.Stage.PUBLISHING -> State.PUBLISHING
                        }
                        this@ResourcePackHost.filesWritten = filesWritten
                    }
                }

                override fun onReady(result: ResourcePackBuildService.BuildResult) {
                    synchronized(lock) {
                        if (generation != lifecycle) return
                        if (serveHost) {
                            try {
                                publishHttp(settings, serverIp, result)
                            } catch (e: Exception) {
                                state = State.FAILED
                                lastError = "could not bind ${settings.bind}:${settings.port}: " +
                                    (e.message ?: e.javaClass.simpleName)
                                plugin.logger.log(
                                    Level.SEVERE,
                                    "Resource pack: ZIP is ready, but the built-in host could not bind to " +
                                        "${settings.bind}:${settings.port}",
                                    e,
                                )
                            }
                        } else {
                            state = State.STOPPED
                            filesWritten = result.pack.fileCount
                            cancelNotifyTask()
                        }
                    }
                    onFinished(result.pack, null)
                }

                override fun onFailed(error: Throwable) {
                    synchronized(lock) {
                        if (generation != lifecycle) return
                        state = State.FAILED
                        lastError = error.message ?: error.javaClass.simpleName
                        cancelNotifyTask()
                    }
                    onFinished(null, error)
                }

                override fun onCancelled() {
                    synchronized(lock) {
                        if (generation != lifecycle) return
                        state = if (isRunning) State.RUNNING else State.STOPPED
                        cancelNotifyTask()
                    }
                    onFinished(null, CancellationException("Resource pack generation cancelled"))
                }
            })
            if (!accepted) {
                state = State.FAILED
                lastError = "resource pack build could not be scheduled"
                cancelNotifyTask()
                return false
            }
            return true
        }
    }

    /**
     * Applies a configuration reload without cancelling an in-flight build of
     * the same host settings. If the bind/port/public URL changed, the old
     * host is stopped and a fresh build is scheduled instead.
     */
    fun reload() {
        val newSettings = plugin.resourcePackSettings.host
        if (!newSettings.enabled && plugin.resourcePackSettings.hasAnyUrl()) {
            stop()
            return
        }
        val previous = startedSettings
        if (previous != null && previous != newSettings) {
            stop()
            start()
        } else {
            start()
        }
    }

    /**
     * URL for a specific joining player. When no fixed publicUrl is configured
     * it uses the hostname the player connected with (Paper's virtual host) and
     * the configured port, so hosting panels that map a domain to the server do
     * not need a manual publicUrl for the resource pack.
     */
    fun urlFor(connectedHost: String?): String {
        if (!isRunning) return ""
        val settings = plugin.resourcePackSettings.host
        if (settings.publicUrl.isNotBlank()) return settings.publicUrl
        val host = connectedHost?.trim()?.takeIf {
            it.isNotEmpty() && it != "127.0.0.1" && it != "0.0.0.0" && it != "::" && it != "::1"
        } ?: return url
        return "http://$host:${settings.port}/cobblemon-paper-generated.zip"
    }

    fun stop() {
        cancelNotifyTask()
        val http: HttpServer?
        val pool: ExecutorService?
        val service: ResourcePackBuildService?
        synchronized(lock) {
            lifecycle++
            http = httpServer
            httpServer = null
            pool = httpExecutor
            httpExecutor = null
            service = buildService
            buildService = null
            packFile = null
            isRunning = false
            url = ""
            sha1 = ""
            state = State.STOPPED
            startedSettings = null
            filesWritten = 0
            lastError = null
            service?.close()
        }
        try {
            http?.stop(0)
        } catch (_: RuntimeException) {
            // The host is already stopped.
        }
        try {
            pool?.shutdownNow()
        } catch (_: RuntimeException) {
            // The executor is already closed.
        }
    }

    private fun listenerFor(
        generation: Long,
        settings: ResourcePackHostSettings,
        serverIp: String,
    ): ResourcePackBuildService.Listener {
        return object : ResourcePackBuildService.Listener {
            override fun onProgress(stage: ResourcePackBuildService.Stage, filesWritten: Int) {
                synchronized(lock) {
                    if (generation != lifecycle) return
                    state = when (stage) {
                        ResourcePackBuildService.Stage.PREPARING -> State.PREPARING
                        ResourcePackBuildService.Stage.CHECKING_CACHE -> State.CHECKING_CACHE
                        ResourcePackBuildService.Stage.GENERATING -> State.GENERATING
                        ResourcePackBuildService.Stage.PUBLISHING -> State.PUBLISHING
                    }
                    this@ResourcePackHost.filesWritten = filesWritten
                }
            }

            override fun onReady(result: ResourcePackBuildService.BuildResult) {
                synchronized(lock) {
                    if (generation != lifecycle) return
                    try {
                        publishHttp(settings, serverIp, result)
                    } catch (e: Exception) {
                        state = State.FAILED
                        lastError = "could not bind ${settings.bind}:${settings.port}: " +
                            (e.message ?: e.javaClass.simpleName)
                        plugin.logger.log(
                            Level.SEVERE,
                            "Resource pack: ZIP is ready, but the built-in host could not bind to " +
                                "${settings.bind}:${settings.port}",
                            e,
                        )
                    }
                }
            }

            override fun onFailed(error: Throwable) {
                synchronized(lock) {
                    if (generation != lifecycle) return
                    state = State.FAILED
                    lastError = error.message ?: error.javaClass.simpleName
                }
            }

            override fun onCancelled() {
                synchronized(lock) {
                    if (generation != lifecycle) return
                    state = if (isRunning) State.RUNNING else State.STOPPED
                }
            }
        }
    }

    private fun publishHttp(
        settings: ResourcePackHostSettings,
        serverIp: String,
        result: ResourcePackBuildService.BuildResult,
    ) {
        val pack = result.pack
        val http = HttpServer.create(InetSocketAddress(settings.bind, settings.port), 0)
        http.createContext("/") { exchange -> handle(exchange, pack.path) }
        val pool = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "CobblemonPaper-PackHost").apply { isDaemon = true }
        }
        http.executor = pool
        http.start()
        httpServer = http
        httpExecutor = pool
        packFile = pack.path
        sha1 = pack.sha1
        val hostForUrl = if (settings.bind == "0.0.0.0" || settings.bind == "::") {
            serverIp.takeIf {
                it.isNotBlank() && it != "0.0.0.0" && it != "::"
            } ?: "127.0.0.1"
        } else {
            settings.bind
        }
        url = settings.publicUrl.ifBlank {
            "http://$hostForUrl:${settings.port}/cobblemon-paper-generated.zip"
        }
        isRunning = true
        state = State.RUNNING
        lastError = null
        plugin.logger.warning(
            "Built-in resource pack host started at $url (${settings.bind}:${settings.port}, " +
                "${pack.fileCount} files, SHA1 ${pack.sha1}). " +
                "If players cannot download it, open TCP port ${settings.port} or set resourcePack.host.publicUrl."
        )
    }

    private fun scheduleReadyNotification() {
        cancelNotifyTask()
        try {
            notifyTask = plugin.server.scheduler.runTaskTimer(
                plugin,
                Runnable {
                    if (!isRunning) return@Runnable
                    val task = notifyTask
                    notifyTask = null
                    task?.cancel()
                    plugin.sendResourcePackToOnlinePlayers()
                },
                20L,
                10L,
            )
        } catch (_: RuntimeException) {
            // The plugin is disabling; the next join still receives the pack.
        }
    }

    private fun cancelNotifyTask() {
        val task = notifyTask
        notifyTask = null
        try {
            task?.cancel()
        } catch (_: RuntimeException) {
            // The task is already cancelled.
        }
    }

    private fun handle(exchange: HttpExchange, path: Path) {
        try {
            val method = exchange.requestMethod.uppercase()
            if (method != "GET" && method != "HEAD") {
                exchange.sendResponseHeaders(405, -1)
                return
            }
            if (exchange.requestURI.path != "/cobblemon-paper-generated.zip") {
                exchange.sendResponseHeaders(404, -1)
                return
            }
            if (!Files.isRegularFile(path)) {
                exchange.sendResponseHeaders(404, -1)
                return
            }
            val size = Files.size(path)
            val headers = exchange.responseHeaders
            headers.set("Content-Type", "application/zip")
            headers.set("Content-Disposition", "attachment; filename=\"cobblemon-paper-generated.zip\"")
            headers.set("Cache-Control", "no-cache")
            headers.set("X-Pack-SHA1", sha1)
            if (method == "HEAD") {
                headers.set("Content-Length", size.toString())
                exchange.sendResponseHeaders(200, -1)
                return
            }
            exchange.sendResponseHeaders(200, size)
            exchange.responseBody.use { body -> Files.newInputStream(path).use { input -> input.copyTo(body) } }
        } catch (e: Exception) {
            plugin.logger.log(Level.WARNING, "Resource pack host request failed", e)
            try {
                exchange.sendResponseHeaders(500, -1)
            } catch (_: Exception) {
                // The client already closed the connection.
            }
        } finally {
            exchange.close()
        }
    }
}
