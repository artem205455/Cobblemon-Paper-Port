/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Form fallback rules preserved from common/pokemon/FormData.kt.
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
import kotlin.random.Random

class FormData(
    val name: String,
    val species: Species,
    private val overrides: Overrides = Overrides(),
) {
    data class Overrides(
        val baseStats: Map<Stat, Int>? = null,
        val maleRatio: Float? = null,
        val baseScale: Float? = null,
        val hitbox: Hitbox? = null,
        val catchRate: Int? = null,
        val experienceGroup: ExperienceGroup? = null,
        val baseExperienceYield: Int? = null,
        val baseFriendship: Int? = null,
        val evYield: Map<Stat, Int>? = null,
        val primaryType: Identifier? = null,
        val secondaryType: Identifier? = null,
        val abilities: List<String>? = null,
        val moves: Learnset? = null,
        val eggGroups: Set<String>? = null,
        val labels: Set<String>? = null,
        val pokedex: List<String>? = null,
        val height: Float? = null,
        val weight: Float? = null,
        val aspects: Set<String> = emptySet(),
        /** Explicit evolutions of this form; null falls back to the species evolutions. */
        val evolutions: List<Evolution>? = null,
        val preEvolution: PreEvolution? = null,
        val battleOnly: Boolean? = null,
        val drops: DropTable? = null,
        val riding: RideProperties? = null,
        val moving: MoveBehaviour? = null,
        val behaviour: WildBehaviour? = null,
        val ai: SpeciesAi? = null,
        val features: Set<String>? = null,
    )

    val baseStats: Map<Stat, Int> get() = overrides.baseStats ?: species.baseStats
    val maleRatio: Float get() = overrides.maleRatio ?: species.maleRatio
    val baseScale: Float get() = overrides.baseScale ?: species.baseScale
    val hitbox: Hitbox get() = overrides.hitbox ?: species.hitbox
    val catchRate: Int get() = overrides.catchRate ?: species.catchRate
    val experienceGroup: ExperienceGroup get() = overrides.experienceGroup ?: species.experienceGroup
    val baseExperienceYield: Int get() = overrides.baseExperienceYield ?: species.baseExperienceYield
    val baseFriendship: Int get() = overrides.baseFriendship ?: species.baseFriendship
    val evYield: Map<Stat, Int> get() = overrides.evYield ?: species.evYield
    val primaryType: Identifier get() = overrides.primaryType ?: species.primaryType

    // Preserve the original fallback rule: a form only takes the species'
    // secondary type when it overrides neither type field.
    val secondaryType: Identifier?
        get() = if (overrides.primaryType == null && overrides.secondaryType == null) {
            species.secondaryType
        } else {
            overrides.secondaryType
        }

    val types: List<Identifier>
        get() = secondaryType?.let { listOf(primaryType, it) } ?: listOf(primaryType)

    val abilities: List<String> get() = overrides.abilities ?: species.abilities
    val abilityPool: AbilityPool get() = AbilityPool(abilities)
    val moves: Learnset get() = overrides.moves ?: species.moves
    val evolutions: List<Evolution> get() = overrides.evolutions ?: species.evolutions
    val preEvolution: PreEvolution? get() = overrides.preEvolution ?: species.preEvolution
    val battleOnly: Boolean get() = overrides.battleOnly ?: false
    val eggGroups: Set<String> get() = overrides.eggGroups ?: species.eggGroups
    val labels: Set<String> get() = overrides.labels ?: species.labels
    val pokedex: List<String> get() = overrides.pokedex ?: species.pokedex
    val height: Float get() = overrides.height ?: species.height
    val weight: Float get() = overrides.weight ?: species.weight
    val riding: RideProperties get() = overrides.riding ?: species.riding
    val moving: MoveBehaviour get() = overrides.moving ?: species.moving
    val behaviour: WildBehaviour get() = overrides.behaviour ?: species.behaviour
    val ai: SpeciesAi get() = overrides.ai ?: species.ai
    val features: Set<String> get() = overrides.features ?: species.features
    val drops: DropTable get() = overrides.drops ?: species.drops
    val aspects: Set<String> get() = overrides.aspects

    fun rollGender(random: Random): Gender {
        val genderedForms = species.forms.any { it.maleRatio == 1F } &&
            species.forms.any { it.maleRatio == 0F }
        if (genderedForms) {
            return if (random.nextBoolean()) Gender.MALE else Gender.FEMALE
        }

        val ratio = maleRatio
        return when {
            ratio !in 0F..1F -> Gender.GENDERLESS
            ratio == 1F -> Gender.MALE
            ratio == 0F -> Gender.FEMALE
            random.nextFloat() <= ratio -> Gender.MALE
            else -> Gender.FEMALE
        }
    }
}
