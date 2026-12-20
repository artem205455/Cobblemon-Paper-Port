/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.battles.showdown.runtime

import com.cobblemon.paper.engine.battles.showdown.ShowdownDiagnostics
import com.cobblemon.paper.engine.battles.showdown.ShowdownService
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.graalvm.polyglot.Context
import org.graalvm.polyglot.HostAccess
import org.graalvm.polyglot.PolyglotAccess
import org.graalvm.polyglot.Value
import org.graalvm.polyglot.io.FileSystem
import java.io.File
import java.net.URI
import java.nio.file.AccessMode
import java.nio.file.DirectoryStream
import java.nio.file.LinkOption
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.attribute.FileAttribute
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Runs the original Cobblemon Showdown bundle in GraalJS. This class is loaded
 * by [com.cobblemon.paper.engine.battles.showdown.GraalVmRuntimeLoader] in an
 * isolated classloader that also sees the GraalVM JARs downloaded next to the
 * plugin config, so it deliberately has no Paper or Bukkit dependencies.
 *
 * The bundle exposes `startBattle`, `endBattle`, `sendBattleMessage`,
 * `getData`, `receiveData`, `resetData`, `resetAll`, `afterSpeciesInit` and
 * `getTypeChart` through its `index.js`, and calls back into
 * [sendFromShowdown] for every output block.
 *
 * The JS context is created with its own thread pool (Showdown streams run
 * asynchronously), so [messageListener] must be thread-safe.
 */
class GraalShowdownRuntime(
    private val showdownDir: File,
) : ShowdownService, ShowdownDiagnostics {

    private var context: Context? = null
    private var sendBattleMessageFunction: Value? = null

    override var messageListener: ((UUID, String) -> Unit)? = null

    @Volatile override var receivedFromShowdown: Int = 0
        private set
    @Volatile override var lastShowdownPayload: String? = null
        private set
    @Volatile override var lastShowdownError: String? = null
        private set
    @Volatile override var lastJsLog: String? = null
        private set
    @Volatile override var firstJsLog: String? = null
        private set

    override val isOpen: Boolean get() = context != null

    override fun debugState(): String {
        return withRuntimeClassLoader {
            val bridge = try {
                context?.eval("js", "typeof __cobbleDebugState === 'function' ? __cobbleDebugState() : 'no-debug-fn'")
                    ?.asString() ?: "no-context"
            } catch (e: RuntimeException) {
                "debugErr: ${e.message}"
            }
            "received=$receivedFromShowdown payload=${lastShowdownPayload?.take(160)} " +
                "error=$lastShowdownError firstLog=${firstJsLog?.take(900)} jsLog=${lastJsLog?.take(300)} " +
                "bridge=$bridge"
        }
    }

    override fun openConnection() {
        withRuntimeClassLoader {
            if (context != null) {
                return@withRuntimeClassLoader
            }
        val index = File(showdownDir, "index.js")
        require(index.isFile) { "Showdown index.js not found at ${index.absolutePath}" }

        val access = HostAccess.newBuilder(HostAccess.EXPLICIT)
            .allowIterableAccess(true)
            .allowArrayAccess(true)
            .allowListAccess(true)
            .allowMapAccess(true)
            .allowAccessAnnotatedBy(HostAccess.Export::class.java)
            .build()
        val workingDir = showdownDir.canonicalFile.toPath()
        val created = Context.newBuilder("js")
            .allowIO(true)
            .fileSystem(object : FileSystem {
                private val default = FileSystem.newDefaultFileSystem()
                override fun parsePath(uri: URI): Path = default.parsePath(uri)
                override fun parsePath(path: String): Path = default.parsePath(path)
                override fun createDirectory(dir: Path, vararg attrs: FileAttribute<*>) =
                    default.createDirectory(dir, *attrs)

                override fun delete(path: Path) = default.delete(path)
                override fun newByteChannel(
                    path: Path,
                    options: MutableSet<out OpenOption>,
                    vararg attrs: FileAttribute<*>,
                ) = default.newByteChannel(path, options, *attrs)

                override fun newDirectoryStream(
                    dir: Path,
                    filter: DirectoryStream.Filter<in Path>,
                ) = default.newDirectoryStream(dir, filter)

                override fun toAbsolutePath(path: Path) = default.toAbsolutePath(path)
                override fun toRealPath(path: Path, vararg options: LinkOption) =
                    default.toRealPath(path, *options)

                override fun readAttributes(path: Path, attributes: String, vararg options: LinkOption) =
                    default.readAttributes(path, attributes, *options)

                override fun checkAccess(
                    path: Path,
                    modes: MutableSet<out AccessMode>,
                    vararg options: LinkOption,
                ) {
                    val real = default.toRealPath(path, LinkOption.NOFOLLOW_LINKS)
                    if (!real.startsWith(workingDir)) {
                        throw java.io.IOException("Showdown JS tried to access $real outside $workingDir")
                    }
                }
            })
            .allowExperimentalOptions(true)
            .allowPolyglotAccess(PolyglotAccess.ALL)
            .allowHostAccess(access)
            .allowCreateThread(true)
            .option("engine.WarnInterpreterOnly", "false")
            .option("js.commonjs-require", "true")
            .option("js.commonjs-require-cwd", showdownDir.absolutePath)
            .option(
                "js.commonjs-core-modules-replacements",
                "buffer:buffer/,crypto:crypto-browserify,path:path-browserify",
            )
            .allowHostClassLoading(true)
            .allowNativeAccess(true)
            .allowCreateProcess(true)
            .build()

        try {
            created.eval(
                "js",
                """
                globalThis.process = {
                    cwd: function() {
                        return ${quote(showdownDir.absolutePath)};
                    }
                };
                """.trimIndent(),
            )
            created.eval("js", CONSOLE_CAPTURE)
            created.eval("js", index.readText(Charsets.UTF_8) + SYNC_BRIDGE)
            sendBattleMessageFunction = created.getBindings("js").getMember("__cobbleSendBattleMessage")
                ?: error("Showdown bridge did not define __cobbleSendBattleMessage")
            context = created
        } catch (e: RuntimeException) {
            try {
                created.close(true)
            } catch (_: RuntimeException) {
                // Keep the original boot error.
            }
            throw e
        }
        }
    }

    override fun closeConnection() {
        withRuntimeClassLoader {
            val current = context ?: return@withRuntimeClassLoader
            context = null
            sendBattleMessageFunction = null
            try {
                current.close(true)
            } catch (e: RuntimeException) {
                LOGGER.log(Level.WARNING, "Failed to close the Showdown JS context cleanly", e)
            }
        }
    }

    override fun startBattle(battleId: UUID, messages: Array<String>) {
        withRuntimeClassLoader {
            val bindings = bindings()
            val start = bindings.getMember("__cobbleStartBattle")
                ?: error("Showdown bridge did not define __cobbleStartBattle")
            try {
                start.execute(this, battleId.toString(), messages)
            } catch (e: RuntimeException) {
                throw IllegalStateException(
                    "Showdown rejected the start of battle $battleId: ${e.message}",
                    e,
                )
            }
        }
    }

    override fun endBattle(battleId: UUID) {
        withRuntimeClassLoader {
            val end = bindings().getMember("__cobbleEndBattle")
                ?: error("Showdown bridge did not define __cobbleEndBattle")
            end.execute(battleId.toString())
        }
    }

    override fun send(battleId: UUID, messages: Array<String>) {
        withRuntimeClassLoader {
            val send = sendBattleMessageFunction ?: error("Showdown is not connected")
            send.execute(this, battleId.toString(), messages)
        }
    }

    override fun getRegistryData(type: String): JsonArray {
        return withRuntimeClassLoader {
            val get = bindings().getMember("getData") ?: error("Showdown index.js did not define getData")
            val text = get.execute(type).asString()
            JsonParser.parseString(text).asJsonArray
        }
    }

    override fun sendRegistryData(data: Map<String, String>, type: String) {
        withRuntimeClassLoader {
            val payload = data.entries.joinToString(prefix = "{", postfix = "}") { (key, value) ->
                val singleLine = value.replace(Regex("[\r\n]+"), " ")
                "\"$key\": $singleLine"
            }
            val receive = bindings().getMember("receiveData")
                ?: error("Showdown index.js did not define receiveData")
            receive.execute(payload, type)
        }
    }

    override fun resetRegistryData(type: String) {
        withRuntimeClassLoader {
            val reset = bindings().getMember("resetData") ?: error("Showdown index.js did not define resetData")
            reset.execute(type)
        }
    }

    override fun resetAllRegistries() {
        withRuntimeClassLoader {
            val reset = bindings().getMember("resetAll") ?: error("Showdown index.js did not define resetAll")
            reset.execute()
        }
    }

    override fun getTypeChart(): JsonObject {
        return withRuntimeClassLoader {
            val get = bindings().getMember("getTypeChart")
                ?: error("Showdown index.js did not define getTypeChart")
            JsonParser.parseString(get.execute().asString()).asJsonObject
        }
    }

    override fun indicateSpeciesInitialized() {
        withRuntimeClassLoader {
            bindings().getMember("afterSpeciesInit")?.execute()
        }
    }

    private fun bindings(): Value = context?.getBindings("js") ?: error("Showdown is not connected")

    private fun <T> withRuntimeClassLoader(block: () -> T): T {
        val thread = Thread.currentThread()
        val previous = thread.contextClassLoader
        thread.contextClassLoader = javaClass.classLoader
        try {
            return block()
        } finally {
            thread.contextClassLoader = previous
        }
    }

    @HostAccess.Export
    fun sendFromShowdown(battleId: String, message: String) {
        receivedFromShowdown++
        lastShowdownPayload = message
        val id = try {
            UUID.fromString(battleId)
        } catch (_: IllegalArgumentException) {
            lastShowdownError = "invalid battle id: $battleId"
            LOGGER.warning("Showdown sent a message for an invalid battle id: $battleId")
            return
        }
        val listener = messageListener
        if (listener == null) {
            lastShowdownError = "messageListener is null"
            return
        }
        try {
            listener.invoke(id, message)
        } catch (t: Throwable) {
            lastShowdownError = "${t::class.simpleName}: ${t.message}"
            throw t
        }
    }

    @HostAccess.Export
    fun pingHost(): String = "pong"

    @HostAccess.Export
    fun log(message: String) {
        if (firstJsLog == null) firstJsLog = message
        lastJsLog = message
        LOGGER.info(message)
    }

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    companion object {
        private val LOGGER: Logger = Logger.getLogger("CobblemonPaper-Showdown")

        private val CONSOLE_CAPTURE = """
(function() {
    const logs = [];
    globalThis.__cobbleBootLogs = logs;
    function record(args) {
        try {
            logs.push(Array.prototype.map.call(args, function(a) {
                return a && a.stack ? a.stack : String(a);
            }).join(' '));
        } catch (_) {}
    }
    const baseConsole = (typeof console !== 'undefined' && console) ? console : {};
    const origLog = baseConsole.log ? baseConsole.log.bind(baseConsole) : null;
    const origError = baseConsole.error ? baseConsole.error.bind(baseConsole) : null;
    baseConsole.log = function() {
        record(arguments);
        if (origLog) { try { origLog.apply(baseConsole, arguments); } catch (_) {} }
    };
    baseConsole.error = function() {
        record(arguments);
        if (origError) { try { origError.apply(baseConsole, arguments); } catch (_) {} }
    };
    globalThis.console = baseConsole;
})();
""".trimIndent()

        /**
         * Synchronous replacement for the async BattleStream reader in the
         * stock `index.js`. GraalJS does not run a Node-style event loop, so
         * the original `for await (const output of battleStream)` loop never
         * advances when embedded in a host application. BattleStream fills its
         * `buf` array synchronously inside `write`, so draining it right after
         * every write delivers every Showdown output deterministically.
         */
        private val SYNC_BRIDGE = """

;
(function() {
    const __cobbleStreams = new Map();
    function __cobbleDrain(host, battleId, stream) {
        if (!stream) return;
        if (stream.errorBuf && stream.errorBuf.length > 0) {
            const err = stream.errorBuf.shift();
            try {
                host.log('Showdown stream error: ' + (err && err.stack ? err.stack : String(err)));
            } catch (_) {}
        }
        if (!stream.buf) return;
        while (stream.buf.length > 0) {
            const output = stream.buf.shift();
            try {
                host.sendFromShowdown(battleId, String(output));
            } catch (e) {
                try { host.log('Cobblemon bridge callback error: ' + (e && e.stack ? e.stack : e)); } catch (_) {}
            }
        }
    }
    function __cobbleWrite(host, battleId, stream, messages) {
        try {
            for (const element of messages) {
                stream.write(element);
                __cobbleDrain(host, battleId, stream);
            }
        } catch (err) {
            try { host.log(err && err.stack ? err.stack : String(err)); } catch (_) {}
        }
    }
    globalThis.__cobbleStartBattle = function(host, battleId, requestMessages) {
        globalThis.__cobbleHost = host;
        const battleStream = new BS.BattleStream();
        __cobbleStreams.set(battleId, battleStream);
        __cobbleWrite(host, battleId, battleStream, requestMessages);
    };
    globalThis.__cobbleSendBattleMessage = function(host, battleId, messages) {
        const battleStream = __cobbleStreams.get(battleId);
        if (battleStream == null) return;
        __cobbleWrite(host, battleId, battleStream, messages);
    };
    globalThis.__cobbleEndBattle = function(battleId) {
        const battleStream = __cobbleStreams.get(battleId);
        if (battleStream != null) {
            try { battleStream._writeEnd(); } catch (_) {}
            __cobbleStreams.delete(battleId);
        }
    };
    globalThis.__cobbleDebugState = function() {
        try {
            const s = __cobbleStreams.values().next().value;
            let msg = 'streams=' + __cobbleStreams.size;
            msg += ' host=' + (typeof __cobbleHost);
            try {
                msg += ' ping=' + (__cobbleHost ? __cobbleHost.pingHost() : 'none');
            } catch (e) {
                msg += ' pingErr=' + (e && e.message ? e.message : String(e));
            }
            msg += ' buf=' + (s && s.buf ? s.buf.length : 'null');
            msg += ' err=' + (s && s.errorBuf ? s.errorBuf.length : 'null');
            if (s && s.errorBuf && s.errorBuf.length > 0) {
                const e0 = s.errorBuf[0];
                msg += ' firstErr=' + (e0 && e0.message ? e0.message : String(e0));
            }
            if (s && s.battle) {
                msg += ' turn=' + s.battle.turn;
            }
            if (globalThis.__cobbleBootLogs && globalThis.__cobbleBootLogs.length > 0) {
                msg += ' console=' + globalThis.__cobbleBootLogs.join(' | ').slice(0, 700);
            }
            return msg;
        } catch (e) {
            return 'DEBUG_ERR:' + (e && e.stack ? e.stack : String(e));
        }
    };
})();
""".trimIndent()
    }
}
