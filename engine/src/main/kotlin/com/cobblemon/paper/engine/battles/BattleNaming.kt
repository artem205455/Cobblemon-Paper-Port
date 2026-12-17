/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Packed team format ported from BattleRegistry.packTeam. The Cobblemon
 * Showdown fork accepts the extra UUID, health, PP and mega/dynamax fields
 * after the standard Showdown slots.
 */
package com.cobblemon.paper.engine.battles

import com.cobblemon.paper.engine.abilities.AbilityTemplate
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.item.HeldItemProvider
import com.cobblemon.paper.engine.moves.MoveSetBuilder
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokemon.FormData
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.Stats

object ShowdownNaming {
    /** The literal Showdown species/form id, e.g. pikachu, raichualola, charizardmegax. */
    fun showdownId(species: Species, form: FormData): String {
        val base = toShowdownId(species.id.path)
        if (form.name.equals("Normal", true)) return base
        return base + formOnlyShowdownId(form)
    }

    fun showdownId(pokemon: Pokemon): String = showdownId(pokemon.species, pokemon.form)

    fun formOnlyShowdownId(form: FormData): String {
        val name = form.name
        return when {
            name.contains("Alola", true) -> "alola"
            name.contains("Galar", true) -> "galar"
            name.contains("Hisui", true) -> "hisui"
            name.contains("Paldea", true) -> "paldea"
            name.contains("Mega-X", true) -> "megax"
            name.contains("Mega-Y", true) -> "megay"
            name.contains("Gmax", true) -> "gmax"
            else -> toShowdownId(name)
        }
    }

    fun genderCode(gender: Gender): String = when (gender) {
        Gender.MALE -> "M"
        Gender.FEMALE -> "F"
        Gender.GENDERLESS -> ""
    }

    /** Normalizes stored status text (`PARALYZED`, `Burn`, `par`, ...) to a Showdown code. */
    fun statusCode(status: String?): String? {
        val id = status?.let { toShowdownId(it) } ?: return null
        if (id.isEmpty()) return null
        return when (id) {
            "brn", "burn", "burned" -> "brn"
            "par", "paralysis", "paralyzed" -> "par"
            "psn", "poison", "poisoned" -> "psn"
            "tox", "toxic", "badlypoisoned", "badlypoison", "poisonbadly" -> "tox"
            "slp", "sleep", "asleep" -> "slp"
            "frz", "freeze", "frozen" -> "frz"
            "fnt", "faint", "fainted" -> "fnt"
            else -> null
        }
    }
}

object BattleMoveSetPreparer {
    /**
     * Makes sure a Pokémon entering a battle has at least one move. Existing
     * moves are never changed. A Pokémon with an empty move set builds one from
     * its level-up learnset, falling back to Tackle only when the learnset has
     * no level-up move available at its current level.
     */
    fun ensureMoves(pokemon: Pokemon) {
        if (pokemon.moves.isNotEmpty()) return
        val built = MoveSetBuilder.build(pokemon.form.moves, pokemon.level, Moves::getByName)
        pokemon.moves.addAll(built)
        if (pokemon.moves.isEmpty()) {
            val tackle = Moves.getByName("tackle")
            val pp = tackle?.pp ?: 35
            pokemon.moves.add(MoveSlot(Identifier.cobblemon("tackle"), pp, pp))
        }
    }
}

object BattleTeamPacker {
    fun pack(team: List<BattlePokemon>): String =
        team.joinToString("]") { packPokemon(it.pokemon) }

    fun packPokemon(pokemon: Pokemon): String {
        val builder = StringBuilder()
        // Field 1 is the species/name, field 2 the nickname slot. The original
        // Cobblemon format leaves the nickname slot empty.
        builder.append(ShowdownNaming.showdownId(pokemon)).append('|')
        builder.append("|")
        // Cobblemon fork extensions: UUID, health, status, status duration.
        builder.append(pokemon.uuid).append('|')
        builder.append(pokemon.currentHealth).append('|')
        val status = ShowdownNaming.statusCode(pokemon.status) ?: ""
        builder.append(status).append('|')
        builder.append(if (status == "slp" || status == "frz") "2" else "-1").append('|')
        builder.append(HeldItemProvider.showdownId(pokemon.heldItem) ?: "").append('|')
        builder.append(pokemon.abilityShowdownId).append('|')
        builder.append(pokemon.moves.joinToString(",") { toShowdownId(it.move.path) }).append('|')
        builder.append(pokemon.moves.joinToString(",") { "${it.pp}/${it.maxPp}" }).append('|')
        builder.append(pokemon.effectiveNature.identifier.path).append('|')
        builder.append(
            Stats.PERMANENT.joinToString(",") { pokemon.evs.getOrDefault(it).toString() }
        ).append('|')
        builder.append(ShowdownNaming.genderCode(pokemon.gender)).append('|')
        builder.append(
            Stats.PERMANENT.joinToString(",") {
                pokemon.ivs.getEffectiveBattleIV(it).toString()
            }
        ).append('|')
        builder.append(if (pokemon.shiny) "S" else "").append('|')
        builder.append(pokemon.level).append('|')
        builder.append(pokemon.friendship).append(',')
        builder.append(toShowdownId(pokemon.caughtBall?.path ?: "pokeball")).append(',')
        // Hidden Power type is empty unless the Pokémon is Hyper Trained; the
        // original computes it from the battle IVs in that case.
        builder.append(',')
        builder.append(if (pokemon.gmaxFactor) "G" else "").append(',')
        builder.append(if (pokemon.dmaxLevel < 10) pokemon.dmaxLevel.toString() else "").append(',')
        builder.append(pokemon.teraType?.path ?: pokemon.form.primaryType.path)
        return builder.toString()
    }
}
