/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.moves

import com.cobblemon.paper.engine.pokemon.Learnset
import com.cobblemon.paper.engine.pokemon.MoveSlot
import java.util.Locale
import kotlin.random.Random

/**
 * Builds a battle-ready move set from an original Cobblemon learnset. Only
 * numbered level-up entries up to the Pokémon's level are considered, the most
 * recently learned four distinct moves are kept in learn order, and PP comes
 * from the Showdown move registry.
 */
object MoveSetBuilder {
    fun build(
        learnset: Learnset,
        level: Int,
        registry: (String) -> MoveTemplate? = Moves::getByName,
    ): MutableList<MoveSlot> {
        val learned = mutableListOf<Pair<Int, MoveTemplate>>()
        val seen = mutableSetOf<String>()
        for ((moveLevel, moves) in learnset.levelUpMoves.toSortedMap()) {
            if (moveLevel > level) continue
            for (moveId in moves) {
                val template = registry(moveId.path) ?: continue
                if (!seen.add(template.name)) continue
                learned.add(moveLevel to template)
            }
        }
        return learned.takeLast(4).map { (_, template) ->
            MoveSlot(move = templateId(template), pp = template.pp, maxPp = template.pp)
        }.toMutableList()
    }

    /** A random level-up move the Pokémon knows, used by the server-side AI. */
    fun randomKnownMove(slots: List<MoveSlot>, random: Random): MoveSlot? =
        slots.filter { it.pp > 0 }.randomOrNull(random)

    private fun templateId(template: MoveTemplate) =
        com.cobblemon.paper.engine.core.Identifier.cobblemon(template.name.lowercase(Locale.ROOT))
}
