package com.cobblemon.paper.plugin.resource

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutorService
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Runs resource-pack preparation, model/archive generation and publication on
 * a background executor. Nothing in this class calls the Bukkit/Paper server
 * API; callers publish the returned [BuildResult] on their own thread.
 *
 * Only one build can be active at a time. A duplicate submission while a build
 * runs is rejected instead of starting a second generator for the same pack.
 */
class ResourcePackBuildService(
    private val dataFolder: Path,
    private val logger: Logger,
    private val executor: ExecutorService,
    private val prepare: (Path) -> PreparedPack = { GeneratedResourcePack.prepare(it) },
    private val fingerprintOf: (PreparedPack) -> String = { GeneratedResourcePack.fingerprint(it) },
    private val generate: (PreparedPack, ((Int) -> Unit)?, (() -> Boolean)?) -> GeneratedPack =
        { prepared, progress, cancelled -> GeneratedResourcePack.generatePrepared(prepared, progress, cancelled) },
) {
    enum class Stage {
        PREPARING,
        CHECKING_CACHE,
        GENERATING,
        PUBLISHING,
    }

    interface Listener {
        fun onProgress(stage: Stage, filesWritten: Int) {}
        fun onReady(result: BuildResult) {}
        fun onFailed(error: Throwable) {}
        fun onCancelled() {}
    }

    data class BuildResult(
        val pack: GeneratedPack,
        val fingerprint: String,
        val reused: Boolean,
    )

    private class Job {
        @Volatile var cancelled = false
    }

    private val lock = Any()
    private var activeJob: Job? = null
    private var closed = false

    private fun outputPath(): Path = dataFolder
        .resolve("resourcepack/cobblemon-paper-generated.zip")
        .toAbsolutePath()
        .normalize()

    fun submit(listener: Listener): Boolean {
        val job = Job()
        synchronized(lock) {
            if (closed) return false
            if (activeJob != null) {
                logger.info("Resource pack generation is already running; ignoring duplicate request")
                return false
            }
            activeJob = job
        }
        return try {
            executor.execute { run(job, listener) }
            true
        } catch (e: RuntimeException) {
            synchronized(lock) {
                if (activeJob === job) activeJob = null
            }
            logger.log(Level.WARNING, "Failed to schedule resource pack generation", e)
            listener.onFailed(e)
            false
        }
    }

    fun isActive(): Boolean = synchronized(lock) { activeJob != null }

    /** Requests cancellation; the in-flight build cleans its staging file and does not publish. */
    fun cancel() {
        synchronized(lock) {
            activeJob?.cancelled = true
        }
    }

    /** Stops accepting work and interrupts the current build. */
    fun close() {
        synchronized(lock) {
            closed = true
            activeJob?.cancelled = true
        }
        executor.shutdownNow()
    }

    private fun run(job: Job, listener: Listener) {
        var stage = Stage.PREPARING
        try {
            if (job.cancelled) {
                listener.onCancelled()
                return
            }
            val output = outputPath()
            val fingerprintFile = output.resolveSibling("cobblemon-paper-generated.fingerprint")
            listener.onProgress(stage, 0)
            logger.info("Resource pack: preparing item and model inputs")
            val prepared = prepare(output)
            val fingerprint = fingerprintOf(prepared)
            if (job.cancelled) {
                listener.onCancelled()
                return
            }

            stage = Stage.CHECKING_CACHE
            listener.onProgress(stage, 0)
            logger.info("Resource pack: checking cached ZIP for $fingerprint")
            val cached = cachedPack(output, fingerprintFile, fingerprint)?.copy(items = prepared.itemIds)
            if (cached != null) {
                logger.info("Reusing generated resource pack ${output.fileName} ($fingerprint)")
                listener.onReady(BuildResult(cached, fingerprint, reused = true))
                return
            }

            stage = Stage.GENERATING
            listener.onProgress(stage, 0)
            logger.info(
                "Resource pack: generating ${output.fileName} in the background " +
                    "(the server thread is not blocked)"
            )
            var lastLog = 0L
            val generated = generate(
                prepared,
                { filesWritten ->
                    val now = System.nanoTime()
                    if (now - lastLog >= 5_000_000_000L) {
                        lastLog = now
                        logger.info("Resource pack: $filesWritten entries generated so far")
                    }
                    listener.onProgress(Stage.GENERATING, filesWritten)
                },
                { job.cancelled },
            )
            if (job.cancelled) {
                listener.onCancelled()
                return
            }

            stage = Stage.PUBLISHING
            listener.onProgress(stage, generated.fileCount)
            writeFingerprint(fingerprintFile, fingerprint, generated.fileCount)
            logger.info(
                "Resource pack: published ${generated.path.fileName} " +
                    "(${generated.fileCount} files, SHA1 ${generated.sha1})"
            )
            listener.onReady(BuildResult(generated, fingerprint, reused = false))
        } catch (e: CancellationException) {
            logger.info("Resource pack: generation cancelled")
            listener.onCancelled()
        } catch (e: Throwable) {
            logger.log(Level.SEVERE, "Resource pack: generation failed during $stage", e)
            listener.onFailed(e)
        } finally {
            synchronized(lock) {
                if (activeJob === job) activeJob = null
            }
        }
    }

    private fun writeFingerprint(path: Path, fingerprint: String, fileCount: Int) {
        path.parent?.let { Files.createDirectories(it) }
        val temp = path.resolveSibling(".${path.fileName}.${UUID.randomUUID()}.tmp")
        try {
            Files.writeString(temp, "$fingerprint\n$fileCount", Charsets.UTF_8)
            moveResourcePackAtomically(temp, path)
        } finally {
            try {
                Files.deleteIfExists(temp)
            } catch (_: Exception) {
                // Best effort cleanup of an unpublished fingerprint file.
            }
        }
    }

    private fun cachedPack(output: Path, fingerprintFile: Path, fingerprint: String): GeneratedPack? {
        if (!Files.isRegularFile(output) || !Files.isRegularFile(fingerprintFile)) return null
        val lines = try {
            Files.readAllLines(fingerprintFile, Charsets.UTF_8)
        } catch (_: Exception) {
            return null
        }
        if (lines.getOrNull(0) != fingerprint) return null
        val count = lines.getOrNull(1)?.toIntOrNull() ?: return null
        val sha1 = try {
            sha1Of(output)
        } catch (_: Exception) {
            return null
        }
        return GeneratedPack(output, sha1, count, emptyList())
    }

    private fun sha1Of(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-1")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
