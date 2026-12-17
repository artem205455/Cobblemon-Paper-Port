/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Formula preserved from StandardExperienceCalculator.
 */
package com.cobblemon.paper.engine.experience

import kotlin.math.pow
import kotlin.math.roundToInt

data class ExperienceGainContext(
    val baseExperienceYield: Int,
    val opponentLevel: Int,
    val victorLevel: Int,
    val participationMultiplier: Double,
    val originalTrainer: Boolean,
    val luckyEggMultiplier: Double = 1.5,
    val luckyEggActive: Boolean = false,
    val evolutionReady: Boolean = false,
    val friendship: Int = 0,
    val experienceMultiplier: Double = 2.0,
)

fun interface ExperienceCalculator {
    fun calculate(context: ExperienceGainContext): Int
}

object StandardExperienceCalculator : ExperienceCalculator {
    override fun calculate(context: ExperienceGainContext): Int {
        val term1 = (context.baseExperienceYield * context.opponentLevel) / 5.0
        // The 2.0 is sent by Exp. All in modern games.
        val term2 = 1 * context.participationMultiplier
        val term3 = (
            (2.0 * context.opponentLevel + 10) /
                (context.opponentLevel + context.victorLevel + 10)
            ).pow(2.5)

        val nonOtBonus = if (context.originalTrainer) 1.0 else 1.5
        val luckyEggMultiplier = if (context.luckyEggActive) context.luckyEggMultiplier else 1.0
        val evolutionMultiplier = if (context.evolutionReady) 1.2 else 1.0
        val affectionMultiplier = if (context.friendship >= 220) 1.2 else 1.0

        val term4 = term1 * term2 * term3 + 1
        return (
            term4 *
                nonOtBonus *
                luckyEggMultiplier *
                evolutionMultiplier *
                affectionMultiplier *
                context.experienceMultiplier
            ).roundToInt()
    }
}
