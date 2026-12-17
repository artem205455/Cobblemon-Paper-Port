/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.battles.showdown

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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.logging.Level
import java.util.logging.Logger

/**
 * Runs the original Cobblemon Showdown bundle in GraalJS. The bundle exposes
 * `startBattle`, `endBattle`, `sendBattleMessage`, `getData`, `receiveData`,
 * `resetData`, `resetAll`, `afterSpeciesInit` and `getTypeChart` through its
 * `index.js`, and calls back into [sendFromShowdown] for every output block.
 *
 * The JS context is created with its own thread pool (Showdown streams run
 * asynchronously), so [messageListener] must be thread-safe.
 */
class GraalShowdownService(
    private val showdownDir: File,
    override var messageListener: ((UUID, String) -> Unit)? = null,
) : ShowdownService {

    private var context: Context? = null
    private var sendBattleMessageFunction: Value? = null

    /** Errors and messages reported by the JS side; useful for diagnostics. */
    val diagnostics: MutableList<String> = CopyOnWriteArrayList()

    override val isOpen: Boolean get() = context != null

    override fun openConnection() {
        if (context != null) {
            return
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
        created.eval("js", index.readText(Charsets.UTF_8))
        // The Showdown index expects JavaScript arrays of messages. GraalJS
        // exposes Java arrays as indexed objects; convert them to native JS
        // arrays before calling the bundle functions.
        created.eval(
            "js",
            """
            (function() {
                function toMessageArray(messages) {
                    const result = [];
                    const length = messages.length || 0;
                    for (let i = 0; i < length; i++) {
                        result.push(String(messages[i]));
                    }
                    return result;
                }
                globalThis.__cobblemonStartBattle = function(host, battleId, messages) {
                    return globalThis.startBattle(host, battleId, toMessageArray(messages));
                };
                globalThis.__cobblemonSendBattleMessage = function(battleId, messages) {
                    return globalThis.sendBattleMessage(battleId, toMessageArray(messages));
                };
            })();
            """.trimIndent(),
        )
        sendBattleMessageFunction = created.getBindings("js").getMember("__cobblemonSendBattleMessage")
            ?: created.getBindings("js").getMember("sendBattleMessage")
            ?: error("Showdown index.js did not define sendBattleMessage")
        context = created
    }

    override fun closeConnection() {
        val current = context ?: return
        context = null
        sendBattleMessageFunction = null
        try {
            current.close(true)
        } catch (e: RuntimeException) {
            LOGGER.log(Level.WARNING, "Failed to close the Showdown JS context cleanly", e)
        }
    }

    override fun startBattle(battleId: UUID, messages: Array<String>) {
        val bindings = bindings()
        val start = bindings.getMember("__cobblemonStartBattle")
            ?: bindings.getMember("startBattle")
            ?: error("Showdown index.js did not define startBattle")
        try {
            start.execute(this, battleId.toString(), messages)
        } catch (e: RuntimeException) {
            throw IllegalStateException("Showdown rejected the start of battle $battleId: ${e.message}", e)
        }
        // async functions in index.js (the battle stream reader) continue after
        // the host call returns; re-entering the context drains their microtasks.
        drainMicrotasks()
    }

    override fun endBattle(battleId: UUID) {
        val end = bindings().getMember("endBattle") ?: error("Showdown index.js did not define endBattle")
        end.execute(battleId.toString())
        drainMicrotasks()
    }

    override fun send(battleId: UUID, messages: Array<String>) {
        val send = sendBattleMessageFunction ?: error("Showdown is not connected")
        send.execute(battleId.toString(), messages)
        drainMicrotasks()
    }

    private fun drainMicrotasks() {
        try {
            context?.eval("js", "0")
        } catch (e: RuntimeException) {
            LOGGER.log(Level.WARNING, "Showdown microtask drain failed", e)
        }
    }

    override fun getRegistryData(type: String): JsonArray {
        val get = bindings().getMember("getData") ?: error("Showdown index.js did not define getData")
        val text = get.execute(type).asString()
        return JsonParser.parseString(text).asJsonArray
    }

    override fun sendRegistryData(data: Map<String, String>, type: String) {
        val payload = data.entries.joinToString(prefix = "{", postfix = "}") { (key, value) ->
            val singleLine = value.replace(Regex("[\r\n]+"), " ")
            "\"$key\": $singleLine"
        }
        val receive = bindings().getMember("receiveData") ?: error("Showdown index.js did not define receiveData")
        receive.execute(payload, type)
    }

    override fun resetRegistryData(type: String) {
        val reset = bindings().getMember("resetData") ?: error("Showdown index.js did not define resetData")
        reset.execute(type)
    }

    override fun resetAllRegistries() {
        val reset = bindings().getMember("resetAll") ?: error("Showdown index.js did not define resetAll")
        reset.execute()
    }

    override fun getTypeChart(): JsonObject {
        val get = bindings().getMember("getTypeChart") ?: error("Showdown index.js did not define getTypeChart")
        return JsonParser.parseString(get.execute().asString()).asJsonObject
    }

    override fun indicateSpeciesInitialized() {
        bindings().getMember("afterSpeciesInit")?.execute()
    }

    private fun bindings(): Value = context?.getBindings("js") ?: error("Showdown is not connected")

    @HostAccess.Export
    fun sendFromShowdown(battleId: String, message: String) {
        val id = try {
            UUID.fromString(battleId)
        } catch (_: IllegalArgumentException) {
            LOGGER.warning("Showdown sent a message for an invalid battle id: $battleId")
            return
        }
        messageListener?.invoke(id, message)
    }

    @HostAccess.Export
    fun log(message: String) {
        diagnostics.add(message)
        LOGGER.info(message)
    }

    private fun quote(value: String): String =
        "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    companion object {
        private val LOGGER: Logger = Logger.getLogger("CobblemonPaper-Showdown")
    }
}
