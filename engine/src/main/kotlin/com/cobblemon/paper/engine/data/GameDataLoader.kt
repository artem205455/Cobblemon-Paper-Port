/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Loads moves, abilities, held items and the type chart from the booted
 * Showdown simulator. This replaces the original data registries: Showdown is
 * the source of truth, so the port does not carry a second copy of move data.
 */
package com.cobblemon.paper.engine.data

import com.cobblemon.paper.engine.abilities.Abilities
import com.cobblemon.paper.engine.abilities.AbilityTemplate
import com.cobblemon.paper.engine.battles.showdown.ShowdownService
import com.cobblemon.paper.engine.item.HeldItemTemplate
import com.cobblemon.paper.engine.item.HeldItems
import com.cobblemon.paper.engine.moves.MoveTemplate
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.types.TypeChart

data class ShowdownGameData(
    val typeChart: TypeChart,
    val moves: Int,
    val abilities: Int,
    val heldItems: Int,
    val errors: List<String>,
)

object GameDataLoader {
    fun load(service: ShowdownService): ShowdownGameData {
        val errors = mutableListOf<String>()
        // Loading a registry first makes Showdown initialize its mod data,
        // which also exposes Dex.data.TypeChart to getTypeChart().
        val moves = service.getRegistryData("move").mapNotNull { element ->
            if (element.isJsonObject) {
                MoveTemplate.fromShowdownJson(element.asJsonObject) { errors.add(it) }
            } else {
                null
            }
        }
        val abilities = service.getRegistryData("ability").mapNotNull { element ->
            if (element.isJsonObject) AbilityTemplate.fromShowdownJson(element.asJsonObject) else null
        }
        val heldItems = service.getRegistryData("heldItem").mapNotNull { element ->
            if (element.isJsonObject) HeldItemTemplate.fromShowdownJson(element.asJsonObject) else null
        }
        val typeChart = try {
            TypeChart.fromShowdown(service.getTypeChart())
        } catch (e: RuntimeException) {
            throw IllegalStateException("Could not load the Showdown type chart: ${e.message}", e)
        }

        Moves.replaceAll(moves)
        Abilities.replaceAll(abilities)
        HeldItems.replaceAll(heldItems)
        return ShowdownGameData(
            typeChart = typeChart,
            moves = Moves.count(),
            abilities = Abilities.count(),
            heldItems = HeldItems.count(),
            errors = errors.take(20),
        )
    }
}
