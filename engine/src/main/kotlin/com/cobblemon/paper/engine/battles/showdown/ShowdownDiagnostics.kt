/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.battles.showdown

/** Human-readable runtime diagnostics used by tests and server troubleshooting. */
interface ShowdownDiagnostics {
    val receivedFromShowdown: Int
    val lastShowdownPayload: String?
    val lastShowdownError: String?
    val firstJsLog: String?
    val lastJsLog: String?
    fun debugState(): String
}
