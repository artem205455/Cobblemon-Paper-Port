/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Evolution checks and application ported from
 * api/pokemon/evolution/Evolution.kt (forceEvolve / evolutionMethod).
 */
package com.cobblemon.paper.engine.evolution

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.item.HeldItemEffects
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.pokemon.FormData
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.Species

object EvolutionService {
    data class Shed(val result: EvolutionResult, val species: Species, val form: FormData)

    data class Candidate(
        val evolution: Evolution,
        val species: Species,
        val form: FormData,
        val shed: Shed?,
    )

    data class Applied(
        val candidate: Candidate,
        val learnedMoves: List<Identifier>,
        val consumedHeldItem: Identifier?,
    )

    /** All evolutions that currently pass their context and requirements. */
    fun candidates(
        pokemon: Pokemon,
        registry: SpeciesRegistry,
        context: EvolutionContext,
    ): List<Candidate> {
        val evolutions = pokemon.form.evolutions
        return evolutions.mapNotNull { evolution ->
            if (!evolution.test(pokemon, context)) return@mapNotNull null
            val targetSpecies = registry.get(evolution.result.species) ?: return@mapNotNull null
            val targetForm = targetSpecies.getForm(evolution.result.aspects)
            val shed = evolution.shedder?.let { shedder ->
                val shedSpecies = registry.get(shedder.species) ?: return@let null
                Shed(shedder, shedSpecies, shedSpecies.getForm(shedder.aspects))
            }
            Candidate(evolution, targetSpecies, targetForm, shed)
        }
    }

    /** Candidates that can happen automatically after a level-up. */
    fun levelUpCandidates(
        pokemon: Pokemon,
        registry: SpeciesRegistry,
        context: EvolutionContext,
    ): List<Candidate> = candidates(pokemon, registry, context).filter { it.evolution.isLevelUp }

    /** Candidate whose item interaction matches [usedItem]. */
    fun itemCandidates(
        pokemon: Pokemon,
        registry: SpeciesRegistry,
        context: EvolutionContext,
    ): List<Candidate> = candidates(pokemon, registry, context).filter { it.evolution.isItemInteract }

    /** Candidate whose trade context matches the received Pokémon. */
    fun tradeCandidates(
        pokemon: Pokemon,
        registry: SpeciesRegistry,
        context: EvolutionContext,
    ): List<Candidate> = candidates(pokemon, registry, context).filter { it.evolution.isTrade }

    /**
     * Applies [candidate] to [pokemon]. Returns null when an Everstone blocks
     * the evolution; the caller reports that to the player. Learned moves use
     * the Showdown registry for PP and go to the benched moves when all four
     * move slots are occupied, matching the original evolutionMethod.
     */
    fun apply(pokemon: Pokemon, candidate: Candidate): Applied? {
        if (HeldItemEffects.preventsEvolution(pokemon.heldItem)) {
            return null
        }
        val evolution = candidate.evolution
        val consumedHeldItem = if (evolution.consumeHeldItem) pokemon.heldItem else null
        pokemon.transformInto(candidate.species, candidate.form)
        if (evolution.consumeHeldItem) {
            pokemon.heldItem = null
        }

        val learned = mutableListOf<Identifier>()
        for (moveId in evolution.learnableMoves) {
            val template = Moves.getByName(moveId.path) ?: continue
            val slotId = Identifier.cobblemon(template.name)
            if (pokemon.moves.any { it.move == slotId }) continue
            pokemon.learnMove(MoveSlot(slotId, template.pp, template.pp))
            learned.add(slotId)
        }
        return Applied(candidate, learned, consumedHeldItem)
    }
}
