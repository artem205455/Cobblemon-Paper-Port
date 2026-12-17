/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.stats

import com.cobblemon.paper.engine.core.Identifier

interface Stat {
    val identifier: Identifier
    val showdownId: String
    val type: Type

    enum class Type {
        PERMANENT,
        BATTLE_ONLY,
    }

    companion object {
        fun fromIdentifier(identifier: Identifier): Stat? = Stats.fromIdentifier(identifier)
        fun fromKey(key: String): Stat? = Stats.fromKey(key)
    }
}
