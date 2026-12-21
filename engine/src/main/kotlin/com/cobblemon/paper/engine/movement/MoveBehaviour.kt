/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Species/form `behaviour.moving` data from the original Cobblemon schema.
 */
package com.cobblemon.paper.engine.movement

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.visual.Molang
import kotlin.math.ceil
import kotlin.math.sqrt

enum class MoveMedium {
    LAND,
    WATER,
    LAVA,
    AIR,
}

data class WalkBehaviour(
    val canWalk: Boolean = true,
    val avoidsLand: Boolean = false,
    val walkSpeed: String = "0.35",
) {
    fun speed(variables: Map<String, Double> = emptyMap()): Double =
        resolveMoveSpeed(walkSpeed, 0.35, variables)
}

data class SwimBehaviour(
    val avoidsWater: Boolean = false,
    val canSwimInWater: Boolean = true,
    val swimSpeed: String = "0.3",
    val canBreatheUnderwater: Boolean = false,
    val canWalkOnWater: Boolean = false,
    val canSwimInLava: Boolean = false,
    val canBreatheUnderlava: Boolean = false,
    val canWalkOnLava: Boolean = false,
) {
    fun speed(variables: Map<String, Double> = emptyMap()): Double =
        resolveMoveSpeed(swimSpeed, 0.3, variables)

    fun canSwimInFluid(water: Boolean): Boolean =
        if (water) canSwimInWater else canSwimInLava

    fun canWalkOnFluid(water: Boolean): Boolean =
        if (water) canWalkOnWater else canWalkOnLava

    fun canBreatheUnderFluid(water: Boolean): Boolean =
        if (water) canBreatheUnderwater else canBreatheUnderlava
}

data class FlyBehaviour(
    val canFly: Boolean = false,
    val flySpeedHorizontal: String = "0.3",
) {
    fun speed(variables: Map<String, Double> = emptyMap()): Double =
        resolveMoveSpeed(flySpeedHorizontal, 0.3, variables)
}

/**
 * The species/form movement data used by the follower controller. Defaults
 * and the speed formula mirror the original `MoveBehaviour`, `WalkBehaviour`,
 * `SwimBehaviour`, `FlyBehaviour` and `PokemonMoveControl`:
 * `attributeBaseSpeed (0.7) * followSpeedModifier (0.4) * mediumSpeed * 2.5
 * * sqrt(pokemon.effectiveScale)`.
 */
data class MoveBehaviour(
    val walk: WalkBehaviour = WalkBehaviour(),
    val swim: SwimBehaviour = SwimBehaviour(),
    val fly: FlyBehaviour = FlyBehaviour(),
    val stepHeight: Float = 0.6F,
    val wanderChance: Int = 120,
    val wanderSpeed: Float = 1.0F,
    val canLook: Boolean = true,
) {
    val canMove: Boolean
        get() = walk.canWalk || swim.canSwimInWater || swim.canSwimInLava || fly.canFly

    fun mediumSpeed(medium: MoveMedium, variables: Map<String, Double> = emptyMap()): Double =
        when (medium) {
            MoveMedium.LAND -> walk.speed(variables)
            MoveMedium.WATER, MoveMedium.LAVA -> swim.speed(variables)
            MoveMedium.AIR -> fly.speed(variables)
        }

    fun speedFor(
        medium: MoveMedium,
        effectiveScale: Float,
        variables: Map<String, Double> = emptyMap(),
    ): Double {
        val attributeBaseSpeed = 0.7
        val mediumMultiplier = 2.5
        val speed = attributeBaseSpeed * FOLLOW_SPEED_MULTIPLIER *
            mediumSpeed(medium, variables) * mediumMultiplier *
            sqrt(effectiveScale.coerceAtLeast(0.05F).toDouble())
        if (!speed.isFinite()) return 0.05
        return speed.coerceIn(0.01, 0.8)
    }

    fun profile(
        pokemon: Pokemon,
        variables: Map<String, Double> = emptyMap(),
    ): MoveProfile {
        val scale = pokemon.scaleModifier.coerceAtLeast(0.05F)
        val formScale = pokemon.form.baseScale * scale
        val hitbox = pokemon.form.hitbox
        return MoveProfile(
            canWalk = walk.canWalk,
            avoidsLand = walk.avoidsLand,
            canSwimInWater = swim.canSwimInWater,
            canSwimInLava = swim.canSwimInLava,
            canBreatheUnderwater = swim.canBreatheUnderwater,
            canWalkOnWater = swim.canWalkOnWater,
            canWalkOnLava = swim.canWalkOnLava,
            canFly = fly.canFly,
            avoidsWater = swim.avoidsWater,
            stepHeight = stepHeight.toDouble(),
            hitboxWidth = (hitbox.width * formScale).toDouble(),
            hitboxHeight = (hitbox.height * formScale).toDouble(),
            walkSpeed = speedFor(MoveMedium.LAND, scale, variables),
            swimSpeed = speedFor(MoveMedium.WATER, scale, variables),
            flySpeed = speedFor(MoveMedium.AIR, scale, variables),
            passThroughSaccharineLeaves = pokemon.form.ai.bee,
        )
    }

    companion object {
        /** Original `FollowWalkTargetTask` / `MoveToOwnerTask` speed modifier. */
        const val FOLLOW_SPEED_MULTIPLIER = 0.4
    }
}

private fun resolveMoveSpeed(
    expression: String,
    default: Double,
    variables: Map<String, Double>,
): Double {
    val text = expression.trim()
    if (text.isEmpty()) return default
    text.toDoubleOrNull()?.let { return it.coerceIn(0.01, 5.0) }
    val value = try {
        Molang.eval(text, variables)
    } catch (_: RuntimeException) {
        return default
    }
    if (!value.isFinite() || value <= 0.0) return default
    return value.coerceIn(0.01, 5.0)
}

/**
 * Pre-resolved follower movement profile. Kept separate from the species data
 * so the engine pathfinder/controller can be tested without Minecraft.
 */
data class MoveProfile(
    val canWalk: Boolean = true,
    val avoidsLand: Boolean = false,
    val canSwimInWater: Boolean = true,
    val canSwimInLava: Boolean = false,
    val canBreatheUnderwater: Boolean = false,
    val canWalkOnWater: Boolean = false,
    val canWalkOnLava: Boolean = false,
    val canFly: Boolean = false,
    val avoidsWater: Boolean = false,
    val stepHeight: Double = 0.6,
    val hitboxWidth: Double = 1.0,
    val hitboxHeight: Double = 1.0,
    val walkSpeed: Double = 0.245,
    val swimSpeed: Double = 0.21,
    val flySpeed: Double = 0.21,
    /** Original `pokemon_bee` config: bees may path through saccharine leaves. */
    val passThroughSaccharineLeaves: Boolean = false,
) {
    val canMove: Boolean
        get() = canWalk || canSwimInWater || canSwimInLava || canFly

    /** Number of full blocks needed above the feet for the hitbox. */
    val bodyBlocks: Int
        get() = ceil(hitboxHeight.coerceAtLeast(0.05) - 0.01).toInt().coerceAtLeast(1)

    fun speedFor(medium: MoveMedium): Double = when (medium) {
        MoveMedium.LAND -> walkSpeed
        MoveMedium.WATER, MoveMedium.LAVA -> swimSpeed
        MoveMedium.AIR -> flySpeed
    }.coerceIn(0.01, 0.8)
}
