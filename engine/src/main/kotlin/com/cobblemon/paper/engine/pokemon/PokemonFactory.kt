/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.pokemon

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.stats.CobblemonStatProvider
import com.cobblemon.paper.engine.stats.Natures
import java.util.UUID
import kotlin.random.Random

object PokemonFactory {
    fun create(
        species: Species,
        level: Int = 1,
        originalTrainer: String? = null,
        originalTrainerName: String? = null,
        random: Random = Random.Default,
        maxLevel: Int = 100,
        form: FormData = species.standardForm,
        ability: Identifier? = null,
        moves: MutableList<MoveSlot> = mutableListOf(),
        teraType: Identifier? = null,
        gmaxFactor: Boolean = false,
        dmaxLevel: Int = 10,
    ): Pokemon {
        val ivs = CobblemonStatProvider.createEmptyIVs(0, random)
        val evs = CobblemonStatProvider.createEmptyEVs()
        val nature = Natures.getRandomNature(random)
        val clampedLevel = level.coerceIn(1, maxLevel)
        val resolvedAbility = ability
            ?: form.abilityPool.getRandom(random, includeHidden = false)?.let { template ->
                Identifier.cobblemon(template.showdownId)
            }
            ?: Identifier.cobblemon("noability")
        val pokemon = Pokemon(
            uuid = UUID.randomUUID(),
            species = species,
            form = form,
            level = clampedLevel,
            gender = form.rollGender(random),
            nature = nature,
            experience = form.experienceGroup.getExperience(clampedLevel),
            ivs = ivs,
            evs = evs,
            friendship = form.baseFriendship,
            health = 0,
            originalTrainer = originalTrainer,
            originalTrainerName = originalTrainerName,
            moves = moves,
            maxLevel = maxLevel,
            ability = resolvedAbility,
            teraType = teraType ?: form.primaryType,
            gmaxFactor = gmaxFactor,
            dmaxLevel = dmaxLevel,
        )
        pokemon.heal()
        // Wurmple's cocoon species is chosen when it is created, matching the
        // original personality-value based evolution branch.
        if (species.id.path.equals("wurmple", ignoreCase = true)) {
            pokemon.stringProperties["cocoon_species"] =
                if (random.nextBoolean()) "silcoon" else "cascoon"
        }
        return pokemon
    }
}
