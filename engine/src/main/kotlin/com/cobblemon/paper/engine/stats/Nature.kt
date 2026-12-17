/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.stats

import com.cobblemon.paper.engine.core.Identifier
import kotlin.math.floor

class Nature(
    val identifier: Identifier,
    val increasedStat: Stat?,
    val decreasedStat: Stat?,
) {
    fun modifyStat(stat: Stat, value: Int): Int = when (stat) {
        increasedStat -> floor(value * 1.1).toInt()
        decreasedStat -> floor(value * 0.9).toInt()
        else -> value
    }
}
