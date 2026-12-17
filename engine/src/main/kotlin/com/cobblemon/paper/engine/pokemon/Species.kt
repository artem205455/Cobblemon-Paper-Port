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
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.Evolution
import com.cobblemon.paper.engine.experience.ExperienceGroup
import com.cobblemon.paper.engine.items.DropTable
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
    val evolutions: List<Evolution> = emptyList(),
    val preEvolution: String? = null,
    val drops: DropTable = DropTable.EMPTY,
    val battleOnly: Boolean = false,
    val dynamaxBlocked: Boolean = false,
    val features: Set<String> = emptySet(),
    val shoulderMountable: Boolean = false,
    val requiredMove: Identifier? = null,
    val requiredItem: Identifier? = null,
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

    val abilityPool: AbilityPool by lazy { AbilityPool.parse(abilities) }

    fun getEvolution(id: String): Evolution? =
        evolutions.firstOrNull { it.id.equals(id, ignoreCase = true) }

    /** Registers an additional form after construction, preserving standard form first. */
    fun addForm(form: FormData) {
        require(form.species.id == id) { "Form ${form.name} belongs to ${form.species.id}, not $id" }
        forms = forms + form
    }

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
