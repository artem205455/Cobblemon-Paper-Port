package com.cobblemon.paper.plugin.resource

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.logging.Level
import java.util.logging.Logger

class ResourcePackBuildServiceTest {
    @TempDir
    lateinit var tempDir: Path

    private val logger: Logger = Logger.getLogger("ResourcePackBuildServiceTest").apply {
        level = Level.OFF
        useParentHandlers = false
    }

    private fun outputPath(): Path = tempDir
        .resolve("resourcepack/cobblemon-paper-generated.zip")
        .toAbsolutePath()
        .normalize()

    private fun fingerprintPath(): Path = outputPath()
        .resolveSibling("cobblemon-paper-generated.fingerprint")

    private fun prepared(output: Path, vararg items: String): PreparedPack =
        PreparedPack(output, items.toList(), emptyList(), useOriginal = false)

    private fun sha1(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun buildExecutor() = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "test-pack-builder").apply { isDaemon = true }
    }

    private class RecordingListener : ResourcePackBuildService.Listener {
        val stages = CopyOnWriteArrayList<ResourcePackBuildService.Stage>()
        val ready = CountDownLatch(1)
        val failed = CountDownLatch(1)
        val cancelled = CountDownLatch(1)

        @Volatile var result: ResourcePackBuildService.BuildResult? = null
        @Volatile var error: Throwable? = null
        @Volatile var cancelledCalled = false

        override fun onProgress(stage: ResourcePackBuildService.Stage, filesWritten: Int) {
            stages.add(stage)
        }

        override fun onReady(result: ResourcePackBuildService.BuildResult) {
            this.result = result
            ready.countDown()
        }

        override fun onFailed(error: Throwable) {
            this.error = error
            failed.countDown()
        }

        override fun onCancelled() {
            cancelledCalled = true
            cancelled.countDown()
        }
    }

    @Test
    fun `submit runs generation on a background thread and returns before it finishes`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val buildThread = AtomicReference<String>()
        val service = ResourcePackBuildService(
            tempDir,
            logger,
            buildExecutor(),
            prepare = { prepared(it, "item_a") },
            fingerprintOf = { "fp-async" },
            generate = { prepared, _, _ ->
                buildThread.set(Thread.currentThread().name)
                started.countDown()
                assertTrue(release.await(10, TimeUnit.SECONDS), "test did not release generator")
                Files.createDirectories(prepared.output.parent)
                Files.write(prepared.output, byteArrayOf(9, 8, 7))
                GeneratedPack(prepared.output, "b".repeat(40), 3, prepared.itemIds)
            },
        )
        val listener = RecordingListener()
        try {
            assertTrue(service.submit(listener))
            assertTrue(started.await(10, TimeUnit.SECONDS), "generation did not start")
            assertFalse(
                listener.ready.await(200, TimeUnit.MILLISECONDS),
                "submit must return before generation finishes",
            )
            assertEquals("test-pack-builder", buildThread.get())
            assertFalse(buildThread.get() == Thread.currentThread().name)
            assertFalse(
                Files.exists(fingerprintPath()),
                "fingerprint must not be written before generation completes",
            )

            release.countDown()
            assertTrue(listener.ready.await(10, TimeUnit.SECONDS), "generation did not finish")
            val result = listener.result!!
            assertFalse(result.reused)
            assertEquals("fp-async", result.fingerprint)
            assertEquals(3, result.pack.fileCount)
            assertEquals("fp-async\n3", Files.readString(fingerprintPath()))
            assertArrayEquals(byteArrayOf(9, 8, 7), Files.readAllBytes(outputPath()))
            assertEquals(
                listOf(
                    ResourcePackBuildService.Stage.PREPARING,
                    ResourcePackBuildService.Stage.CHECKING_CACHE,
                    ResourcePackBuildService.Stage.GENERATING,
                    ResourcePackBuildService.Stage.PUBLISHING,
                ),
                listener.stages.toList(),
            )
        } finally {
            release.countDown()
            service.close()
        }
    }

    @Test
    fun `duplicate submit while a build is active is rejected`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val generateCalls = AtomicInteger()
        val service = ResourcePackBuildService(
            tempDir,
            logger,
            buildExecutor(),
            prepare = { prepared(it, "item_a") },
            fingerprintOf = { "fp-duplicate" },
            generate = { prepared, _, _ ->
                generateCalls.incrementAndGet()
                started.countDown()
                assertTrue(release.await(10, TimeUnit.SECONDS), "test did not release generator")
                Files.createDirectories(prepared.output.parent)
                Files.write(prepared.output, byteArrayOf(1, 2))
                GeneratedPack(prepared.output, "d".repeat(40), 2, prepared.itemIds)
            },
        )
        val first = RecordingListener()
        val second = RecordingListener()
        try {
            assertTrue(service.submit(first))
            assertTrue(started.await(10, TimeUnit.SECONDS), "generation did not start")
            assertFalse(service.submit(second), "a second build must be rejected while one is active")
            assertEquals(0, second.stages.size)
            assertFalse(second.cancelledCalled)

            release.countDown()
            assertTrue(first.ready.await(10, TimeUnit.SECONDS), "first build did not finish")
            assertEquals(1, generateCalls.get())
            assertEquals(0, second.stages.size)
        } finally {
            release.countDown()
            service.close()
        }
    }

    @Test
    fun `cached fingerprint and archive reuse the generated pack`() {
        val output = outputPath()
        Files.createDirectories(output.parent)
        val archive = byteArrayOf(4, 5, 6)
        Files.write(output, archive)
        Files.writeString(fingerprintPath(), "cached-fp\n7")
        val generateCalls = AtomicInteger()
        val service = ResourcePackBuildService(
            tempDir,
            logger,
            buildExecutor(),
            prepare = { prepared(it, "item_a") },
            fingerprintOf = { "cached-fp" },
            generate = { _, _, _ ->
                generateCalls.incrementAndGet()
                error("generator must not run for a valid cache")
            },
        )
        val listener = RecordingListener()
        try {
            assertTrue(service.submit(listener))
            assertTrue(listener.ready.await(10, TimeUnit.SECONDS), "cache hit did not complete")
            val result = listener.result!!
            assertTrue(result.reused)
            assertEquals("cached-fp", result.fingerprint)
            assertEquals(7, result.pack.fileCount)
            assertEquals(sha1(archive), result.pack.sha1)
            assertEquals(listOf("item_a"), result.pack.items)
            assertEquals(output, result.pack.path)
            assertEquals(0, generateCalls.get())
            assertEquals("cached-fp\n7", Files.readString(fingerprintPath()))
            assertEquals(
                listOf(
                    ResourcePackBuildService.Stage.PREPARING,
                    ResourcePackBuildService.Stage.CHECKING_CACHE,
                ),
                listener.stages.toList(),
            )
        } finally {
            service.close()
        }
    }

    @Test
    fun `fingerprint is published only after generation succeeds`() {
        val output = outputPath()
        Files.createDirectories(output.parent)
        Files.write(output, byteArrayOf(1))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val service = ResourcePackBuildService(
            tempDir,
            logger,
            buildExecutor(),
            prepare = { prepared(it, "item_b") },
            fingerprintOf = { "fp-publish" },
            generate = { prepared, _, _ ->
                started.countDown()
                assertTrue(release.await(10, TimeUnit.SECONDS), "test did not release generator")
                Files.createDirectories(prepared.output.parent)
                Files.write(prepared.output, byteArrayOf(8, 9))
                GeneratedPack(prepared.output, "e".repeat(40), 4, prepared.itemIds)
            },
        )
        val listener = RecordingListener()
        try {
            assertTrue(service.submit(listener))
            assertTrue(started.await(10, TimeUnit.SECONDS), "generation did not start")
            assertFalse(
                Files.exists(fingerprintPath()),
                "no fingerprint may be published mid-generation",
            )

            release.countDown()
            assertTrue(listener.ready.await(10, TimeUnit.SECONDS), "generation did not finish")
            assertEquals("fp-publish\n4", Files.readString(fingerprintPath()))
            assertEquals("fp-publish", listener.result!!.fingerprint)
        } finally {
            release.countDown()
            service.close()
        }
    }

    @Test
    fun `generator failure reports the error and keeps the old archive and fingerprint`() {
        val output = outputPath()
        Files.createDirectories(output.parent)
        val oldArchive = byteArrayOf(7, 7, 7)
        Files.write(output, oldArchive)
        Files.writeString(fingerprintPath(), "old-fp\n5")
        val service = ResourcePackBuildService(
            tempDir,
            logger,
            buildExecutor(),
            prepare = { prepared(it, "item_c") },
            fingerprintOf = { "new-fp" },
            generate = { _, _, _ -> throw IllegalStateException("generator exploded") },
        )
        val listener = RecordingListener()
        try {
            assertTrue(service.submit(listener))
            assertTrue(listener.failed.await(10, TimeUnit.SECONDS), "failure was not reported")
            val error = listener.error
            assertTrue(error is IllegalStateException, "unexpected error: $error")
            assertEquals("generator exploded", error?.message)
            assertArrayEquals(oldArchive, Files.readAllBytes(output))
            assertEquals("old-fp\n5", Files.readString(fingerprintPath()))
            assertFalse(listener.ready.await(100, TimeUnit.MILLISECONDS))
            assertFalse(listener.cancelledCalled)
        } finally {
            service.close()
        }
    }

    @Test
    fun `cancellation reports cancelled and preserves the old archive`() {
        val output = outputPath()
        Files.createDirectories(output.parent)
        val oldArchive = byteArrayOf(5, 5, 5)
        Files.write(output, oldArchive)
        Files.writeString(fingerprintPath(), "old-fp\n6")
        val started = CountDownLatch(1)
        val service = ResourcePackBuildService(
            tempDir,
            logger,
            buildExecutor(),
            prepare = { prepared(it, "item_d") },
            fingerprintOf = { "new-fp" },
            generate = { _, _, cancelled ->
                started.countDown()
                while (cancelled?.invoke() != true) {
                    Thread.sleep(1)
                }
                throw CancellationException("cancelled by test")
            },
        )
        val listener = RecordingListener()
        try {
            assertTrue(service.submit(listener))
            assertTrue(started.await(10, TimeUnit.SECONDS), "generation did not start")
            service.cancel()
            assertTrue(listener.cancelled.await(10, TimeUnit.SECONDS), "cancellation was not reported")
            assertTrue(listener.cancelledCalled)
            assertArrayEquals(oldArchive, Files.readAllBytes(output))
            assertEquals("old-fp\n6", Files.readString(fingerprintPath()))
            assertFalse(listener.ready.await(100, TimeUnit.MILLISECONDS))
            assertTrue(listener.error == null)
        } finally {
            service.close()
        }
    }
}
