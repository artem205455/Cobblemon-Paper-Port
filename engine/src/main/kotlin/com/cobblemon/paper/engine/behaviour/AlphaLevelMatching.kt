/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.Requirement
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.Species
import java.util.Locale

/**
 * Pure port of the original `AlphaLevelMatchingSensor` level calculation.
 *
 * An Alpha never drops below the minimum level requirement of the evolution
 * that leads to its current species/form, and otherwise matches the strongest
 * party Pokémon using the original level brackets.
 */
object AlphaLevelMatching {
    const val RADIUS_SQR: Double = 32.0 * 32.0

    fun targetLevel(
        pokemon: Pokemon,
        strongestPartyLevel: Int,
        speciesLookup: (Identifier) -> Species?,
    ): Int {
        val minimum = minimumEvolutionLevel(pokemon, speciesLookup)
        val matched = when {
            strongestPartyLevel < 21 -> strongestPartyLevel + 4
            strongestPartyLevel in 21..30 -> strongestPartyLevel + 8
            strongestPartyLevel in 31..45 -> strongestPartyLevel + 12
            strongestPartyLevel in 46..65 -> strongestPartyLevel + 16
            else -> strongestPartyLevel + 20
        }
        return matched.coerceAtMost(100).coerceAtLeast(minimum)
    }

    /** Returns the new level when level matching changes the Pokémon, else null. */
    fun applyLevelMatching(
        pokemon: Pokemon,
        strongestPartyLevel: Int,
        speciesLookup: (Identifier) -> Species?,
    ): Int? {
        val target = targetLevel(pokemon, strongestPartyLevel, speciesLookup)
        if (pokemon.level == target) return null
        pokemon.setLevel(target, preserveHealthRatio = true)
        return target
    }

    /**
     * Finds the smallest level requirement among evolutions of the
     * pre-evolution that produce the Pokémon's current species and form.
     * Returns 1 when no such level requirement exists.
     */
    fun minimumEvolutionLevel(
        pokemon: Pokemon,
        speciesLookup: (Identifier) -> Species?,
    ): Int {
        val preEvolution = pokemon.form.preEvolution ?: return 1
        val preSpecies = speciesLookup(preEvolution.species) ?: return 1
        val preForm = preSpecies.getForm(preEvolution.aspects)
        val currentSpecies = pokemon.species.id
        val isStandardForm = pokemon.form.name.equals(
            pokemon.species.standardForm.name,
            ignoreCase = true,
        )
        val currentFormId = showdownId(pokemon.form.name)
        var floor = Int.MAX_VALUE
        for (evolution in preForm.evolutions) {
            if (!matchesSpecies(evolution.result.species, currentSpecies)) continue
            val resultAspects = evolution.result.aspects
            if (resultAspects.isEmpty() && !isStandardForm) continue
            if (resultAspects.isNotEmpty() && resultAspects.none { aspect ->
                    aspect.equals(currentFormId, ignoreCase = true) ||
                        aspect.equals(pokemon.form.name, ignoreCase = true) ||
                        pokemon.form.aspects.any { it.equals(aspect, ignoreCase = true) }
                }
            ) {
                continue
            }
            var minimumLevel = 1
            for (requirement in evolution.requirements) {
                if (requirement is Requirement.Level && requirement.minLevel > minimumLevel) {
                    minimumLevel = requirement.minLevel
                }
            }
            if (minimumLevel < floor) floor = minimumLevel
        }
        return if (floor == Int.MAX_VALUE) 1 else floor
    }

    private fun matchesSpecies(result: Identifier, current: Identifier): Boolean =
        result == current ||
            result.path.equals(current.path, ignoreCase = true) ||
            result.toString().equals(current.toString(), ignoreCase = true)

    private fun showdownId(name: String): String =
        name.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]"), "")
}
