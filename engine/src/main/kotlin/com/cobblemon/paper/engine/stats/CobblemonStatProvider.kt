/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Formula preservation: Seth's implementation matches
 * common/pokemon/stat/CobblemonStatProvider.kt.
 */
package com.cobblemon.paper.engine.stats

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.Species
import kotlin.math.truncate
import kotlin.random.Random

object CobblemonStatProvider : StatProvider {
    override fun createEmptyEVs(): EVs = EVs().apply {
        Stats.PERMANENT.forEach { stat -> this[stat] = defaultValue }
    }

    override fun createEmptyIVs(minPerfectIVs: Int, random: Random): IVs {
        val ivs = IVs()
        Stats.PERMANENT.forEach { stat -> ivs[stat] = random.nextInt(IVs.MAX_VALUE + 1) }

        if (minPerfectIVs > 0) {
            val perfectStats = Stats.PERMANENT.shuffled(random).take(minPerfectIVs)
            perfectStats.forEach { stat -> ivs[stat] = IVs.MAX_VALUE }
        }
        return ivs
    }

    override fun getStatForPokemon(pokemon: Pokemon, stat: Stat): Int {
        val iv = pokemon.ivs.getEffectiveBattleIV(stat)
        val base = pokemon.form.baseStats[stat]
            ?: error("Missing base stat ${stat.identifier} for ${pokemon.species.id}")
        val ev = pokemon.evs.getOrDefault(stat)
        val level = pokemon.level

        return if (stat == Stats.HP) {
            if (pokemon.species.id == Species.SHEDINJA) {
                1
            } else {
                // The original formula uses truncation in both places.
                truncate(
                    truncate(2.0 * base + iv + truncate(ev / 4.0) + 100) * level / 100.0 + 10
                ).toInt()
            }
        } else {
            pokemon.effectiveNature.modifyStat(
                stat,
                ((2 * base + iv + ev / 4) * level) / 100 + 5
            )
        }
    }
}
