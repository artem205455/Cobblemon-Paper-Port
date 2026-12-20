package com.cobblemon.paper.engine.battles.showdown

import java.io.File
import java.io.IOException
import java.lang.reflect.InvocationTargetException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLClassLoader
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.logging.Logger
import java.util.zip.ZipFile

/** A loaded Showdown runtime together with its classloader and diagnostics. */
data class LoadedShowdownRuntime(
    val service: ShowdownService,
    val diagnostics: ShowdownDiagnostics,
    val classLoader: ClassLoader,
)

/**
 * Loads the GraalJS Showdown runtime without relying on Paper's plugin.yml
 * `libraries:` loader.
 *
 * When GraalVM is already visible from the plugin classloader (unit tests or a
 * server that provides it) those classes are used directly. Otherwise the
 * GraalVM JARs are downloaded once into [graalDir] (next to the plugin config)
 * and loaded through an isolated child classloader that is child-first only for
 * the Showdown runtime package.
 */
object GraalVmRuntimeLoader {
    const val VERSION = "25.0.0"
    const val DEFAULT_DIRECTORY = "graaljs"
    private const val MAVEN_CENTRAL = "https://repo1.maven.org/maven2"
    private const val MAVEN_CENTRAL_FALLBACK = "https://repo.maven.apache.org/maven2"
    private const val RUNTIME_CLASS =
        "com.cobblemon.paper.engine.battles.showdown.runtime.GraalShowdownRuntime"
    private const val RUNTIME_PACKAGE_PREFIX =
        "com.cobblemon.paper.engine.battles.showdown.runtime."
    private val LOGGER: Logger = Logger.getLogger("CobblemonPaper-GraalJS")

    private data class Artifact(
        val group: String,
        val artifact: String,
        val markerClass: String? = null,
    )

    private val ARTIFACTS = listOf(
        Artifact("org.graalvm.polyglot", "polyglot", "org/graalvm/polyglot/Context.class"),
        Artifact("org.graalvm.js", "js-language", "com/oracle/truffle/js/lang/JavaScriptLanguage.class"),
        Artifact("org.graalvm.truffle", "truffle-runtime"),
        Artifact("org.graalvm.truffle", "truffle-api"),
        Artifact("org.graalvm.truffle", "truffle-compiler"),
        Artifact("org.graalvm.regex", "regex"),
        Artifact("org.graalvm.shadowed", "icu4j"),
        Artifact("org.graalvm.sdk", "collections"),
        Artifact("org.graalvm.sdk", "nativeimage"),
        Artifact("org.graalvm.sdk", "word"),
        Artifact("org.graalvm.sdk", "jniutils"),
    )

    fun load(showdownDir: File, graalDir: File): LoadedShowdownRuntime {
        val parent = GraalVmRuntimeLoader::class.java.classLoader
        val urls = mutableListOf(codeSourceUrl(GraalVmRuntimeLoader::class.java))
        if (!graalAvailable(parent)) {
            val jars = ensureRuntimeJars(graalDir)
            urls.addAll(jars.map { it.toURI().toURL() })
        }
        val loader = ShowdownRuntimeClassLoader(
            runtimePrefix = RUNTIME_PACKAGE_PREFIX,
            urls = urls.toTypedArray(),
            parent = parent,
        )
        val runtimeClass = try {
            Class.forName(RUNTIME_CLASS, true, loader)
        } catch (e: ClassNotFoundException) {
            throw IllegalStateException(
                "GraalJS Showdown runtime class $RUNTIME_CLASS is missing from the plugin classes",
                e,
            )
        } catch (e: LinkageError) {
            throw IllegalStateException(
                "Could not link the GraalJS Showdown runtime: ${e.message}",
                e,
            )
        }
        val instance = try {
            runtimeClass.getConstructor(File::class.java).newInstance(showdownDir)
        } catch (e: InvocationTargetException) {
            val cause = e.cause ?: e
            throw IllegalStateException(
                "Could not initialize the GraalJS Showdown runtime: " +
                    (cause.message ?: cause.javaClass.simpleName),
                cause,
            )
        } catch (e: ReflectiveOperationException) {
            throw IllegalStateException(
                "Could not initialize the GraalJS Showdown runtime: ${e.message}",
                e,
            )
        }
        val service = instance as? ShowdownService
            ?: error("GraalJS Showdown runtime does not implement ShowdownService")
        val diagnostics = instance as? ShowdownDiagnostics
            ?: error("GraalJS Showdown runtime does not implement ShowdownDiagnostics")
        return LoadedShowdownRuntime(service, diagnostics, loader)
    }

    private fun graalAvailable(loader: ClassLoader): Boolean = try {
        Class.forName("org.graalvm.polyglot.Context", false, loader)
        Class.forName("org.graalvm.polyglot.HostAccess", false, loader)
        Class.forName("com.oracle.truffle.js.lang.JavaScriptLanguage", false, loader)
        true
    } catch (_: ClassNotFoundException) {
        false
    } catch (_: LinkageError) {
        false
    }

    private fun codeSourceUrl(clazz: Class<*>): URL {
        clazz.protectionDomain?.codeSource?.location?.let { location ->
            return try {
                val file = File(location.toURI())
                if (file.isDirectory) file.toURI().toURL() else location
            } catch (_: Exception) {
                location
            }
        }
        val resourceName = clazz.name.replace('.', '/') + ".class"
        val resource = clazz.classLoader?.getResource(resourceName)
            ?: clazz.getResource("/$resourceName")
            ?: throw IllegalStateException("Cannot locate the plugin classes for ${clazz.name}")
        val text = resource.toString()
        if (text.startsWith("jar:") && text.contains("!/")) {
            return URL(text.substring(4, text.indexOf("!/")))
        }
        if (resource.protocol == "file") {
            val classFile = try {
                File(resource.toURI())
            } catch (_: Exception) {
                null
            }
            if (classFile != null) {
                var root = classFile.parentFile
                var segments = clazz.name.count { it == '.' }
                while (segments > 0 && root != null) {
                    root = root.parentFile
                    segments--
                }
                if (root != null) return root.toURI().toURL()
            }
        }
        return resource
    }

    private fun ensureRuntimeJars(graalDir: File): List<File> {
        if (graalDir.exists() && !graalDir.isDirectory) {
            throw IllegalStateException(
                "GraalJS runtime path ${graalDir.absolutePath} is not a directory. " +
                    "Remove that file or free the path so the runtime JARs can be stored there.",
            )
        }
        if (!graalDir.exists() && !graalDir.mkdirs()) {
            throw IllegalStateException(
                "Could not create the GraalJS runtime directory ${graalDir.absolutePath}",
            )
        }
        val jars = mutableListOf<File>()
        ARTIFACTS.forEachIndexed { index, artifact ->
            val file = File(graalDir, "${artifact.artifact}-$VERSION.jar")
            if (isValidJar(file, artifact)) {
                jars.add(file)
                return@forEachIndexed
            }
            LOGGER.info(
                "Downloading GraalJS runtime ${artifact.artifact}-$VERSION.jar " +
                    "(${index + 1}/${ARTIFACTS.size}) into ${graalDir.absolutePath}",
            )
            download(artifact, file)
            jars.add(file)
        }
        return jars
    }

    private fun isValidJar(file: File, artifact: Artifact): Boolean {
        if (!file.isFile || file.length() < 1024L) return false
        return try {
            ZipFile(file).use { zip ->
                val marker = artifact.markerClass
                marker == null || zip.getEntry(marker) != null
            }
        } catch (_: IOException) {
            false
        }
    }

    private fun download(artifact: Artifact, target: File) {
        val path = "${artifact.group.replace('.', '/')}/${artifact.artifact}/$VERSION/${artifact.artifact}-$VERSION.jar"
        val sources = listOf("$MAVEN_CENTRAL/$path", "$MAVEN_CENTRAL_FALLBACK/$path")
        val temporary = File(target.parentFile, "${target.name}.tmp")
        if (temporary.exists()) temporary.delete()
        var lastFailure: IOException? = null
        for (source in sources) {
            val expectedSha1 = fetchSha1("$source.sha1")
            for (attempt in 0 until 3) {
                if (attempt > 0) Thread.sleep(500L * attempt)
                try {
                    if (temporary.exists()) temporary.delete()
                    val connection = openConnection(source)
                    try {
                        val code = connection.responseCode
                        if (code !in 200..299) {
                            throw IOException("HTTP $code from $source")
                        }
                        connection.inputStream.use { input ->
                            temporary.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                    } finally {
                        connection.disconnect()
                    }
                    verifyDownloadedJar(temporary, artifact, expectedSha1, source)
                    try {
                        Files.move(
                            temporary.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE,
                        )
                    } catch (_: AtomicMoveNotSupportedException) {
                        Files.move(
                            temporary.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    }
                    return
                } catch (e: IOException) {
                    lastFailure = e
                    temporary.delete()
                    val rateLimited = e.message?.contains("HTTP 429") == true
                    if (!rateLimited && attempt > 0) break
                } catch (e: RuntimeException) {
                    temporary.delete()
                    throw e
                }
            }
        }
        val source = sources.first()
        temporary.delete()
        throw IllegalStateException(
            "Could not download GraalJS ${artifact.artifact}-$VERSION from $source. " +
                "Check the server's internet access or put the JAR into " +
                "${target.parentFile.absolutePath} manually.",
            lastFailure,
        )
    }

    private fun verifyDownloadedJar(
        file: File,
        artifact: Artifact,
        expectedSha1: String?,
        source: String,
    ) {
        if (!isValidJar(file, artifact)) {
            throw IllegalStateException("Downloaded GraalJS runtime $source is not a valid JAR")
        }
        if (expectedSha1 != null) {
            val actual = sha1(file)
            if (!actual.equals(expectedSha1, ignoreCase = true)) {
                throw IllegalStateException(
                    "Downloaded GraalJS runtime $source failed SHA-1 verification " +
                        "(expected $expectedSha1, got $actual)",
                )
            }
        }
    }

    private fun fetchSha1(url: String): String? = try {
        val connection = openConnection(url)
        try {
            if (connection.responseCode !in 200..299) {
                null
            } else {
                connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    reader.readText().trim()
                        .split(Regex("\\s+"))
                        .firstOrNull()
                        ?.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) }
                        ?.lowercase(Locale.ROOT)
                }
            }
        } finally {
            connection.disconnect()
        }
    } catch (_: IOException) {
        null
    }

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 120_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "CobblemonPaper-GraalLoader/$VERSION")
        }

    private fun sha1(file: File): String {
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private class ShowdownRuntimeClassLoader(
        private val runtimePrefix: String,
        urls: Array<URL>,
        parent: ClassLoader,
    ) : URLClassLoader(urls, parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (!name.startsWith(runtimePrefix)) {
                return super.loadClass(name, resolve)
            }
            synchronized(getClassLoadingLock(name)) {
                findLoadedClass(name)?.let { loaded ->
                    if (resolve) resolveClass(loaded)
                    return loaded
                }
                try {
                    val loaded = findClass(name)
                    if (resolve) resolveClass(loaded)
                    return loaded
                } catch (_: ClassNotFoundException) {
                    return super.loadClass(name, resolve)
                }
            }
        }
    }
}
