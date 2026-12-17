/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.pokemon

import com.cobblemon.paper.engine.core.Identifier

data class Hitbox(
    val width: Float = 1F,
    val height: Float = 1F,
    val fixed: Boolean = false,
)

data class Learnset(
    val entries: List<String> = emptyList(),
) {
    val levelUpMoves: Map<Int, List<Identifier>> by lazy {
        entries.mapNotNull { entry ->
            val separator = entry.indexOf(':')
            if (separator <= 0) return@mapNotNull null
            val level = entry.substring(0, separator).toIntOrNull() ?: return@mapNotNull null
            val move = Identifier.tryParse(entry.substring(separator + 1)) ?: return@mapNotNull null
            level to move
        }.groupBy({ it.first }, { it.second })
    }

    fun getLevelUpMovesUpTo(level: Int): List<Identifier> =
        levelUpMoves.filterKeys { it <= level }.values.flatten()
}

enum class Gender {
    MALE,
    FEMALE,
    GENDERLESS,
}

data class MoveSlot(
    val move: Identifier,
    var pp: Int,
    val maxPp: Int,
) {
    init {
        require(maxPp >= 0) { "maxPp must not be negative" }
        require(pp in 0..maxPp) { "pp must be between 0 and maxPp" }
    }

    fun restore() {
        pp = maxPp
    }
}
