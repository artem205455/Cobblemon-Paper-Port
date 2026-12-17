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
import java.util.UUID

/**
 * Boundary between the server-side battle engine and the bundled Showdown
 * simulator. The production implementation runs the original Cobblemon
 * Showdown bundle (MIT licensed, see THIRD_PARTY_NOTICES.md) in GraalJS; the
 * interface contains no Graal types so the engine and plugin only depend on
 * the API jar at compile time and the runtime comes from Paper libraries.
 */
interface ShowdownService {
    /** Extracts the JS runtime, opens the JS context and boots `index.js`. */
    fun openConnection()

    /** Closes the JS context. Active battles are ended by the caller first. */
    fun closeConnection()

    /** Starts one Showdown battle stream with the given protocol messages. */
    fun startBattle(battleId: UUID, messages: Array<String>)

    /** Ends the Showdown battle stream for [battleId]. */
    fun endBattle(battleId: UUID)

    /** Sends protocol choices (`>p1 move 1`) to an active battle. */
    fun send(battleId: UUID, messages: Array<String>)

    /** Returns the Showdown registry data as JSON (`getData(type)`). */
    fun getRegistryData(type: String): JsonArray

    /** Registers JS script objects in Showdown (`receiveData(type)`). */
    fun sendRegistryData(data: Map<String, String>, type: String)

    /** Clears the Cobblemon registration list for [type]. */
    fun resetRegistryData(type: String)

    /** Clears every Cobblemon registration list. */
    fun resetAllRegistries()

    /** Returns Showdown's type chart as JSON. */
    fun getTypeChart(): JsonObject

    /** Tells Showdown that the species registry has been initialized. */
    fun indicateSpeciesInitialized()

    /**
     * Pumps pending JS promise/microtask work (Showdown BattleStreams are
     * async generators). Implementations without async JS can leave this empty.
     */
    fun pump() {}

    /**
     * Receives every output block produced by Showdown. The callback is called
     * from Showdown's JS threads, so the battle engine only enqueues the
     * message and processes it on the server thread.
     */
    var messageListener: ((UUID, String) -> Unit)?

    /** Whether the JS runtime is booted. */
    val isOpen: Boolean
}
