/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.pokemon

import com.cobblemon.paper.engine.moves.MoveRegistry
import com.cobblemon.paper.engine.stats.CobblemonStatProvider
import com.cobblemon.paper.engine.stats.Natures
import java.util.UUID
import kotlin.random.Random

object PokemonFactory {
    private val moveRegistry: MoveRegistry by lazy { MoveRegistry.builtin() }

    fun create(
        species: Species,
        level: Int = 1,
        originalTrainer: String? = null,
        originalTrainerName: String? = null,
        random: Random = Random.Default,
        maxLevel: Int = 100,
    ): Pokemon {
        val form = species.standardForm
        val ivs = CobblemonStatProvider.createEmptyIVs(0, random)
        val evs = CobblemonStatProvider.createEmptyEVs()
        val nature = Natures.getRandomNature(random)
        val clampedLevel = level.coerceIn(1, maxLevel)
        val moves = buildMoveSet(species, clampedLevel)
        val pokemon = Pokemon(
            uuid = UUID.randomUUID(),
            species = species,
            form = form,
            level = clampedLevel,
            gender = form.rollGender(random),
            nature = nature,
            experience = species.experienceGroup.getExperience(clampedLevel),
            ivs = ivs,
            evs = evs,
            friendship = form.baseFriendship,
            health = 0,
            originalTrainer = originalTrainer,
            originalTrainerName = originalTrainerName,
            moves = moves,
            maxLevel = maxLevel,
            ability = form.abilityPool.defaultAbility()?.id,
            gmaxFactor = form.name.equals("Gmax", ignoreCase = true),
        )
        pokemon.heal()
        return pokemon
    }

    /**
     * Builds the initial four level-up moves for [level]. New moves replace
     * the oldest one, so a level 50 Pokémon keeps the latest four it learned
     * rather than only the level 1 moves.
     */
    private fun buildMoveSet(species: Species, level: Int): MutableList<MoveSlot> {
        val moves = mutableListOf<MoveSlot>()
        val learned = species.moves.getLevelUpMovesUpTo(level).distinct()
        for (moveId in learned) {
            val maxPp = moveRegistry.maxPp(moveId)
            if (moves.size >= Pokemon.MAX_MOVES) {
                moves.removeAt(0)
            }
            moves.add(MoveSlot(moveId, maxPp, maxPp))
        }
        return moves
    }
}
