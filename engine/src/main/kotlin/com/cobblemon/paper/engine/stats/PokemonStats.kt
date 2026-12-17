/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Ported from common/pokemon/PokemonStats.kt without Minecraft codecs.
 */
package com.cobblemon.paper.engine.stats

abstract class PokemonStats : Iterable<Map.Entry<Stat, Int>> {
    abstract val acceptableRange: IntRange
    abstract val defaultValue: Int
    protected val stats = linkedMapOf<Stat, Int>()
    private var emit = true

    var changeFunction: (PokemonStats) -> Unit = {}

    override fun iterator(): Iterator<Map.Entry<Stat, Int>> = stats.entries.iterator()

    fun doWithoutEmitting(action: () -> Unit) {
        emit = false
        try {
            action()
        } finally {
            emit = true
        }
    }

    fun doThenEmit(action: () -> Unit) {
        doWithoutEmitting(action)
        update()
    }

    fun update() {
        if (emit) changeFunction(this)
    }

    operator fun get(key: Stat): Int? = stats[key]

    open operator fun set(key: Stat, value: Int) {
        if (canSet(key, value)) {
            stats[key] = value
            update()
        }
    }

    protected open fun canSet(stat: Stat, value: Int): Boolean = value in acceptableRange

    fun getOrDefault(stat: Stat): Int = this[stat] ?: defaultValue

    fun total(): Int = stats.values.sum()

    fun asMap(): Map<Stat, Int> = stats.toMap()
}
