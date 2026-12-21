/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Data model extracted from common/pokemon/Species.kt.
 */
package com.cobblemon.paper.engine.pokemon

import com.cobblemon.paper.engine.abilities.AbilityPool
import com.cobblemon.paper.engine.behaviour.SpeciesAi
import com.cobblemon.paper.engine.behaviour.WildBehaviour
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.Evolution
import com.cobblemon.paper.engine.evolution.PreEvolution
import com.cobblemon.paper.engine.experience.ExperienceGroup
import com.cobblemon.paper.engine.loot.DropTable
import com.cobblemon.paper.engine.movement.MoveBehaviour
import com.cobblemon.paper.engine.riding.RideProperties
import com.cobblemon.paper.engine.stats.Stat

class Species(
    val id: Identifier,
    val name: String,
    val nationalPokedexNumber: Int,
    val implemented: Boolean,
    val primaryType: Identifier,
    val secondaryType: Identifier?,
    val maleRatio: Float,
    val baseStats: Map<Stat, Int>,
    val evYield: Map<Stat, Int>,
    val baseExperienceYield: Int,
    val experienceGroup: ExperienceGroup,
    val catchRate: Int,
    val eggCycles: Int,
    val baseFriendship: Int,
    val baseScale: Float,
    val height: Float,
    val weight: Float,
    val hitbox: Hitbox,
    val abilities: List<String>,
    val moves: Learnset,
    val eggGroups: Set<String>,
    val labels: Set<String>,
    val pokedex: List<String>,
    val aspects: Set<String>,
    forms: List<FormData> = emptyList(),
    /** Species-level evolutions inherited by forms that do not override them. */
    val evolutions: List<Evolution> = emptyList(),
    val preEvolution: PreEvolution? = null,
    val drops: DropTable = DropTable.EMPTY,
    /** Original `riding` block inherited by forms that do not override it. */
    val riding: RideProperties = RideProperties.EMPTY,
    /** Original `behaviour.moving` block inherited by forms that do not override it. */
    val moving: MoveBehaviour = MoveBehaviour(),
    /** Original `behaviour.combat`/`herd`/`resting` blocks. */
    val behaviour: WildBehaviour = WildBehaviour.DEFAULT,
    /** Original species `ai` task list. */
    val ai: SpeciesAi = SpeciesAi.EMPTY,
    /**
     * Original top-level species `features` list. These are the species feature
     * keys whose values may be stored on a Pokémon (for example `sheared` and
     * `has_nectar`); their defaults and aspect names come from the original
     * species feature definitions.
     */
    val features: Set<String> = emptySet(),
) {
    /**
     * Mirrors the original Species.initialize: when a species declares forms,
     * the standard form is placed first so aspect lookups can fall back to it.
     * An explicit form named "Normal" counts as the standard form, matching
     * the original FormData showdown-ID equality.
     */
    val standardForm: FormData by lazy {
        FormData("Normal", this, FormData.Overrides(aspects = aspects))
    }

    var forms: List<FormData> = withStandardForm(forms)
        internal set(value) {
            field = withStandardForm(value)
        }

    private fun withStandardForm(value: List<FormData>): List<FormData> =
        if (value.isEmpty() || value.any { it.name.equals(standardForm.name, ignoreCase = true) }) {
            value
        } else {
            listOf(standardForm) + value
        }

    val types: List<Identifier>
        get() = secondaryType?.let { listOf(primaryType, it) } ?: listOf(primaryType)

    val abilityPool: AbilityPool get() = AbilityPool(abilities)

    fun getFormByName(name: String): FormData? =
        forms.firstOrNull { it.name.equals(name, ignoreCase = true) }

    fun getForm(aspects: Set<String>): FormData =
        forms.lastOrNull { aspects.containsAll(it.aspects) } ?: standardForm

    fun getFormOrThrow(name: String): FormData =
        getFormByName(name) ?: error("No form '$name' for species ${id}")

    companion object {
        val SHEDINJA: Identifier = Identifier.cobblemon("shedinja")
    }
}
