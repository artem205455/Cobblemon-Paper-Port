/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Ported from common/pokemon/IVs.kt.
 */
package com.cobblemon.paper.engine.stats

class IVs : PokemonStats() {
    override val acceptableRange: IntRange = 0..MAX_VALUE
    override val defaultValue: Int = 0
    val hyperTrainedIVs: MutableMap<Stat, Int> = linkedMapOf()

    fun isHyperTrained(stat: Stat): Boolean = hyperTrainedIVs.containsKey(stat)

    fun setHyperTrainedIV(stat: Stat, value: Int) {
        require(value in acceptableRange) { "Value $value is out of acceptable range $acceptableRange" }

        if (value == this[stat]) {
            if (hyperTrainedIVs.remove(stat) == null) {
                return
            }
        } else {
            hyperTrainedIVs[stat] = value
        }
        update()
    }

    fun getEffectiveBattleIV(stat: Stat): Int = hyperTrainedIVs[stat] ?: this[stat] ?: defaultValue

    fun getEffectiveBattleTotal(): Int = Stats.PERMANENT.sumOf { getEffectiveBattleIV(it) }

    fun copy(): IVs {
        val copy = IVs()
        copy.doWithoutEmitting {
            stats.forEach { (stat, value) -> copy[stat] = value }
            hyperTrainedIVs.forEach { (stat, value) -> copy.hyperTrainedIVs[stat] = value }
        }
        return copy
    }

    companion object {
        const val MAX_VALUE = 31
        const val MAX_TOTAL = 186
    }
}
