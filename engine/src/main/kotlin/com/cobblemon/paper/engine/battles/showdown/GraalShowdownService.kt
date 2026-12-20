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
import java.io.File
import java.util.UUID

/**
 * Paper-facing Showdown service. The real GraalJS runtime is loaded through
 * [GraalVmRuntimeLoader]: GraalVM from the classpath when the server or tests
 * provide it, otherwise the JARs downloaded into the plugin's `graaljs` folder
 * next to `config.yml` and loaded by an isolated classloader. Every call is
 * forwarded to that runtime.
 */
class GraalShowdownService(
    showdownDir: File,
    initialListener: ((UUID, String) -> Unit)? = null,
    graalDir: File? = null,
) : ShowdownService, ShowdownDiagnostics {
    private val loaded: LoadedShowdownRuntime = GraalVmRuntimeLoader.load(
        showdownDir = showdownDir,
        graalDir = graalDir
            ?: File(showdownDir.absoluteFile.parentFile, GraalVmRuntimeLoader.DEFAULT_DIRECTORY),
    )
    private val delegate: ShowdownService = loaded.service
    private val diagnostics: ShowdownDiagnostics = loaded.diagnostics
    private var listener: ((UUID, String) -> Unit)? = initialListener

    init {
        if (listener != null) delegate.messageListener = listener
    }

    override var messageListener: ((UUID, String) -> Unit)?
        get() = listener
        set(value) {
            listener = value
            delegate.messageListener = value
        }

    override val isOpen: Boolean get() = delegate.isOpen

    override fun openConnection() = delegate.openConnection()

    override fun closeConnection() = delegate.closeConnection()

    override fun startBattle(battleId: UUID, messages: Array<String>) =
        delegate.startBattle(battleId, messages)

    override fun endBattle(battleId: UUID) = delegate.endBattle(battleId)

    override fun send(battleId: UUID, messages: Array<String>) =
        delegate.send(battleId, messages)

    override fun getRegistryData(type: String): JsonArray = delegate.getRegistryData(type)

    override fun sendRegistryData(data: Map<String, String>, type: String) =
        delegate.sendRegistryData(data, type)

    override fun resetRegistryData(type: String) = delegate.resetRegistryData(type)

    override fun resetAllRegistries() = delegate.resetAllRegistries()

    override fun getTypeChart(): JsonObject = delegate.getTypeChart()

    override fun indicateSpeciesInitialized() = delegate.indicateSpeciesInitialized()

    override val receivedFromShowdown: Int get() = diagnostics.receivedFromShowdown

    override val lastShowdownPayload: String? get() = diagnostics.lastShowdownPayload

    override val lastShowdownError: String? get() = diagnostics.lastShowdownError

    override val firstJsLog: String? get() = diagnostics.firstJsLog

    override val lastJsLog: String? get() = diagnostics.lastJsLog

    override fun debugState(): String = diagnostics.debugState()
}
