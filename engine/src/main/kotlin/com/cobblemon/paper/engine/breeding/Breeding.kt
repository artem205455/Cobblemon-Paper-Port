/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Server-side breeding rules built from the original species data:
 * egg groups, baby/pre-evolutions, learnset egg moves, abilities, natures
 * and the original held items (Everstone, Destiny Knot and Power items).
 */
package com.cobblemon.paper.engine.breeding

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.item.HeldItemProvider
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokemon.FormData
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Nature
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

/** A bred egg waiting to hatch into its level 1 Pokémon. */
data class PokemonEgg(
    val pokemon: Pokemon,
    val steps: Int,
    val parents: List<UUID>,
)

/** Result of checking whether two Pokémon can breed. */
sealed interface BreedingResult {
    /** [carrier] determines the offspring line; [partner] is the other parent. */
    data class Compatible(
        val carrier: Pokemon,
        val partner: Pokemon,
        val dittoPairing: Boolean,
    ) : BreedingResult

    data class Incompatible(val reason: String) : BreedingResult
}

object Breeding {
    /** Original egg cycles to Minecraft steps (256 steps per cycle). */
    const val STEPS_PER_EGG_CYCLE = 256
    const val SHINY_ODDS = 4096

    private const val UNDISCOVERED = "undiscovered"
    private const val DITTO = "ditto"
    private const val EVERSTONE = "everstone"
    private const val DESTINY_KNOT = "destinyknot"

    private val POWER_ITEMS = mapOf(
        "powerweight" to Stats.HP,
        "powerbracer" to Stats.ATTACK,
        "powerbelt" to Stats.DEFENCE,
        "powerlens" to Stats.SPECIAL_ATTACK,
        "powerband" to Stats.SPECIAL_DEFENCE,
        "poweranklet" to Stats.SPEED,
    )

    fun check(first: Pokemon, second: Pokemon): BreedingResult {
        if (first.uuid == second.uuid) {
            return BreedingResult.Incompatible("A Pokémon cannot breed with itself")
        }
        val firstDitto = isDitto(first)
        val secondDitto = isDitto(second)
        if (firstDitto && secondDitto) {
            return BreedingResult.Incompatible("Two Ditto cannot breed")
        }
        if (UNDISCOVERED in eggGroups(first) || UNDISCOVERED in eggGroups(second)) {
            return BreedingResult.Incompatible("Undiscovered Pokémon cannot breed")
        }
        if (firstDitto || secondDitto) {
            val carrier = if (firstDitto) second else first
            val partner = if (firstDitto) first else second
            return BreedingResult.Compatible(carrier, partner, dittoPairing = true)
        }
        if (eggGroups(first).none { it in eggGroups(second) }) {
            return BreedingResult.Incompatible("No shared egg group")
        }
        val female = when {
            first.gender == Gender.FEMALE && second.gender == Gender.MALE -> first
            second.gender == Gender.FEMALE && first.gender == Gender.MALE -> second
            else -> return BreedingResult.Incompatible("Breeding needs one male and one female")
        }
        val male = if (female === first) second else first
        return BreedingResult.Compatible(female, male, dittoPairing = false)
    }

    fun isCompatible(first: Pokemon, second: Pokemon): Boolean =
        check(first, second) is BreedingResult.Compatible

    /**
     * Creates a level 1 egg for a compatible pair. [speciesLookup] resolves
     * `preEvolution` identifiers so the baby species can be found. Returns
     * null when the pair cannot breed.
     */
    fun createEgg(
        first: Pokemon,
        second: Pokemon,
        random: Random = Random.Default,
        speciesLookup: (Identifier) -> Species?,
    ): PokemonEgg? {
        val result = check(first, second) as? BreedingResult.Compatible ?: return null
        val carrier = result.carrier
        val partner = result.partner
        val childSpecies = babySpecies(carrier, speciesLookup) ?: carrier.species
        val childForm = childSpecies.getForm(carrier.form.aspects)
        val ivs = inheritIvs(carrier, partner, random)
        val nature = inheritNature(carrier, partner, random)
        val ability = inheritAbility(carrier, partner, result.dittoPairing, childForm, random)
        val moves = inheritMoves(carrier, partner, childForm)
        val pokemon = Pokemon(
            uuid = UUID.randomUUID(),
            species = childSpecies,
            form = childForm,
            level = 1,
            shiny = random.nextInt(SHINY_ODDS) == 0,
            gender = childForm.rollGender(random),
            nature = nature,
            ivs = ivs,
            evs = EVs(),
            friendship = childForm.baseFriendship,
            health = 0,
            moves = moves,
            ability = ability,
            teraType = childForm.primaryType,
        )
        if (childSpecies.id.path.equals("wurmple", ignoreCase = true)) {
            pokemon.stringProperties["cocoon_species"] =
                if (random.nextBoolean()) "silcoon" else "cascoon"
        }
        pokemon.heal()
        val steps = (childSpecies.eggCycles.coerceAtLeast(0) * STEPS_PER_EGG_CYCLE)
        return PokemonEgg(pokemon, steps, listOf(first.uuid, second.uuid))
    }

    fun isDitto(pokemon: Pokemon): Boolean =
        pokemon.species.id.path.equals(DITTO, ignoreCase = true)

    private fun eggGroups(pokemon: Pokemon): Set<String> =
        pokemon.form.eggGroups.map { it.lowercase(Locale.ROOT) }.toSet()

    private fun babySpecies(pokemon: Pokemon, speciesLookup: (Identifier) -> Species?): Species? {
        var currentSpecies = pokemon.species
        var currentForm = pokemon.form
        val seen = mutableSetOf(currentSpecies.id)
        while (true) {
            val preEvolution = currentForm.preEvolution ?: break
            if (!seen.add(preEvolution.species)) break
            val previous = speciesLookup(preEvolution.species) ?: break
            currentSpecies = previous
            currentForm = previous.getForm(preEvolution.aspects)
        }
        return currentSpecies
    }

    private fun heldShowdownId(pokemon: Pokemon): String? =
        pokemon.heldItem?.let { HeldItemProvider.showdownId(it) }

    private fun inheritNature(carrier: Pokemon, partner: Pokemon, random: Random): Nature {
        val carrierStone = heldShowdownId(carrier) == EVERSTONE
        val partnerStone = heldShowdownId(partner) == EVERSTONE
        return when {
            carrierStone && partnerStone ->
                if (random.nextBoolean()) carrier.effectiveNature else partner.effectiveNature
            carrierStone -> carrier.effectiveNature
            partnerStone -> partner.effectiveNature
            else -> Natures.getRandomNature(random)
        }
    }

    private fun inheritIvs(carrier: Pokemon, partner: Pokemon, random: Random): IVs {
        val parents = listOf(carrier, partner)
        val guaranteed = linkedMapOf<Stat, Int>()
        for (parent in parents) {
            val stat = heldShowdownId(parent)?.let { POWER_ITEMS[it] } ?: continue
            guaranteed[stat] = parent.ivs[stat] ?: 0
        }
        val destinyKnot = parents.any { heldShowdownId(it) == DESTINY_KNOT }
        val inheritedCount = ((if (destinyKnot) 5 else 3) - guaranteed.size).coerceAtLeast(0)
        val chosen = Stats.PERMANENT
            .filterNot { it in guaranteed }
            .shuffled(random)
            .take(inheritedCount)
        val ivs = IVs()
        ivs.doWithoutEmitting {
            guaranteed.forEach { (stat, value) -> ivs[stat] = value }
            for (stat in chosen) {
                val parent = parents[random.nextInt(parents.size)]
                ivs[stat] = parent.ivs[stat] ?: 0
            }
            for (stat in Stats.PERMANENT) {
                if (ivs[stat] == null) {
                    ivs[stat] = random.nextInt(IVs.MAX_VALUE + 1)
                }
            }
        }
        return ivs
    }

    private fun inheritAbility(
        carrier: Pokemon,
        partner: Pokemon,
        dittoPairing: Boolean,
        childForm: FormData,
        random: Random,
    ): Identifier {
        val pool = childForm.abilityPool
        val carrierHidden = carrier.abilityIsHidden
        val partnerHidden = partner.abilityIsHidden
        val hiddenChance = when {
            carrierHidden && !dittoPairing && partnerHidden -> 80
            carrierHidden -> 60
            else -> 0
        }
        if (hiddenChance > 0 && random.nextInt(100) < hiddenChance) {
            val inheritedHidden = toShowdownId(carrier.ability?.path ?: "")
            val hidden = pool.hidden.firstOrNull { it.showdownId == inheritedHidden }
                ?: pool.hidden.getOrNull(random.nextInt(pool.hidden.size.coerceAtLeast(1)))
            if (hidden != null) return Identifier.cobblemon(hidden.showdownId)
        }
        val inheritedStandard = toShowdownId(carrier.ability?.path ?: "")
        val standard = pool.standard.firstOrNull { it.showdownId == inheritedStandard }
            ?: pool.standard.getOrNull(random.nextInt(pool.standard.size.coerceAtLeast(1)))
        if (standard != null) return Identifier.cobblemon(standard.showdownId)
        val fallback = pool.getRandom(random, includeHidden = true)
        return Identifier.cobblemon(fallback?.showdownId ?: "noability")
    }

    private fun inheritMoves(carrier: Pokemon, partner: Pokemon, childForm: FormData): MutableList<MoveSlot> {
        val eggMoves = childForm.moves.eggMoves.toSet()
        val levelUpMoves = childForm.moves.levelUpMoves.values.flatten().toSet()
        val tmMoves = childForm.moves.tmMoves.toSet()
        val inherited = linkedSetOf<Identifier>()
        val parentMoves = (carrier.moves + partner.moves).map { it.move }.distinct()
        for (move in parentMoves) {
            if (inherited.size >= Pokemon.MAX_MOVE_SLOTS) break
            val sharedKnown = bothKnow(carrier, partner, move)
            if (move in eggMoves || (sharedKnown && (move in levelUpMoves || move in tmMoves))) {
                inherited.add(move)
            }
        }
        for (move in childForm.moves.getLevelUpMovesUpTo(1)) {
            if (inherited.size >= Pokemon.MAX_MOVE_SLOTS) break
            inherited.add(move)
        }
        return inherited.mapTo(mutableListOf()) { move -> moveSlot(move, carrier, partner) }
    }

    private fun bothKnow(first: Pokemon, second: Pokemon, move: Identifier): Boolean =
        first.moves.any { it.move == move } && second.moves.any { it.move == move }

    private fun moveSlot(move: Identifier, carrier: Pokemon, partner: Pokemon): MoveSlot {
        val maxPp = Moves.getByName(move.path)?.pp
            ?: (carrier.moves + partner.moves).firstOrNull { it.move == move }?.maxPp
            ?: 0
        return MoveSlot(move, maxPp, maxPp)
    }
}
