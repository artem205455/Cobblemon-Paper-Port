/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Ported from common/pokemon/EVs.kt.
 */
package com.cobblemon.paper.engine.stats

import kotlin.math.min

class EVs : PokemonStats() {
    override val acceptableRange: IntRange = 0..MAX_STAT_VALUE
    override val defaultValue: Int = 0

    override fun canSet(stat: Stat, value: Int): Boolean {
        if (!super.canSet(stat, value)) {
            return false
        }
        val currentTotal = total()
        val currentStat = this.getOrDefault(stat)
        val simulatedTotal = currentTotal - currentStat + value
        return simulatedTotal <= MAX_TOTAL_VALUE
    }

    /**
     * Safely adds EVs, preserving Cobblemon's clamping behavior.
     *
     * @return the amount actually added.
     */
    fun add(stat: Stat, value: Int): Int {
        val currentTotal = total()
        if (currentTotal >= MAX_TOTAL_VALUE && value > 0) {
            return 0
        }
        val currentStat = this.getOrDefault(stat)
        val possibleForStat = MAX_STAT_VALUE - currentStat
        val possibleForTotal = MAX_TOTAL_VALUE - currentTotal
        val coercedValue = value.coerceIn(-currentStat, min(possibleForStat, possibleForTotal))
        val newValue = currentStat + coercedValue
        if (newValue != currentStat) {
            this[stat] = newValue
            return coercedValue
        }
        return 0
    }

    fun copy(): EVs {
        val copy = EVs()
        copy.doWithoutEmitting {
            stats.forEach { (stat, value) -> copy[stat] = value }
        }
        return copy
    }

    companion object {
        const val MAX_STAT_VALUE = 252
        const val MAX_TOTAL_VALUE = 510
    }
}
