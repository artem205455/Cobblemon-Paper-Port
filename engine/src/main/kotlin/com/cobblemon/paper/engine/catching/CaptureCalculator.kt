/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Capture calculation ported from CobblemonCaptureCalculator and its
 * Gen 9 helpers (CriticalCaptureProvider, PokedexProgressCaptureMultiplierProvider
 * and PokedexStatusCaptureInfluencer).
 */
package com.cobblemon.paper.engine.catching

import com.cobblemon.paper.engine.moves.toShowdownId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

data class CaptureAttempt(
    val catchRate: Int,
    val maxHealth: Int,
    val currentHealth: Int,
    val level: Int,
    /** Showdown status code or a full status name; burn, poison and paralysis boost capture. */
    val status: String?,
    /** Final ball multiplier resolved by the caller for this target and world. */
    val ballBonus: Float = 1F,
    /** Master Ball and similar guaranteed balls. */
    val guaranteed: Boolean = false,
    val inBattle: Boolean = false,
    /** Highest level in the thrower's party, used for the difficulty penalty. */
    val highestPartyLevel: Int? = null,
    val maxPokemonLevel: Int = 100,
    /** Number of species caught by the thrower, used for critical capture chances. */
    val caughtCount: Int = 0,
    /** Whether the target's species and form are already registered as caught. */
    val alreadyOwned: Boolean = false,
)

data class CaptureResult(
    val shakes: Int,
    val success: Boolean,
    val critical: Boolean,
    val modifiedCatchRate: Float,
) {
    companion object {
        fun guaranteed() = CaptureResult(shakes = 4, success = true, critical = false, modifiedCatchRate = 255F)
    }
}

object CaptureCalculator {
    fun calculate(attempt: CaptureAttempt, random: Random = Random.Default): CaptureResult {
        require(attempt.maxHealth > 0) { "maxHealth must be positive" }
        require(attempt.currentHealth in 0..attempt.maxHealth) {
            "currentHealth ${attempt.currentHealth} outside 0..${attempt.maxHealth}"
        }
        if (attempt.guaranteed) {
            return CaptureResult.guaranteed()
        }

        val darkGrass = 1F
        val inBattleModifier = if (attempt.inBattle) 1F else 0.5F
        val bonusStatus = statusBonus(attempt.status)
        val bonusLevel = if (attempt.level < 13) {
            max((36 - (2 * attempt.level)) / 10, 1).toFloat()
        } else {
            1F
        }
        val ballBonus = attempt.ballBonus.coerceAtLeast(0F)

        var modifiedCatchRate = (
            (3F * attempt.maxHealth - 2F * attempt.currentHealth) *
                darkGrass * attempt.catchRate * inBattleModifier * ballBonus
            ) / (3F * attempt.maxHealth)
        modifiedCatchRate *= bonusStatus * bonusLevel

        val highestPartyLevel = attempt.highestPartyLevel
        if (highestPartyLevel != null && highestPartyLevel < attempt.level) {
            val difference = attempt.level - highestPartyLevel
            val difficulty = 1F - difference.toFloat() / (attempt.maxPokemonLevel / 2F).coerceAtLeast(1F)
            modifiedCatchRate *= max(0.1F, min(1F, difficulty))
        }
        if (modifiedCatchRate <= 0F) {
            return CaptureResult(shakes = 0, success = false, critical = false, modifiedCatchRate = 0F)
        }

        val critical = shouldHaveCriticalCapture(attempt.caughtCount, modifiedCatchRate, random)
        val shakeProbability = (65536F / (255F / modifiedCatchRate).pow(0.1875F)).roundToInt()
        var shakes = 0
        repeat(4) { index ->
            if (random.nextInt(65537) < shakeProbability) {
                shakes++
            }
            if (index == 0 && critical) {
                val success = shakes == 1
                return CaptureResult(
                    shakes = 1,
                    success = success,
                    critical = true,
                    modifiedCatchRate = modifiedCatchRate,
                )
            }
        }
        var result = CaptureResult(
            shakes = shakes,
            success = shakes == 4,
            critical = false,
            modifiedCatchRate = modifiedCatchRate,
        )
        // PokedexStatusCaptureInfluencer: a successful catch of an already
        // owned species/form becomes a critical capture with one shake.
        if (result.success && attempt.alreadyOwned) {
            result = result.copy(shakes = 1, critical = true)
        }
        return result
    }

    private fun statusBonus(status: String?): Float {
        val normalized = status?.let { toShowdownId(it) } ?: return 1F
        return when (normalized) {
            "slp", "sleep", "frz", "frozen", "freeze" -> 2.5F
            "par", "paralysis", "paralyzed", "brn", "burn", "burned", "psn", "poison", "poisoned",
            "tox", "badlypoisoned", "poisonbadly", "badlypoison" -> 1.5F
            else -> 1F
        }
    }

    private fun shouldHaveCriticalCapture(caughtCount: Int, modifiedCatchRate: Float, random: Random): Boolean {
        val caughtMultiplier = when {
            caughtCount <= 30 -> 0F
            caughtCount <= 150 -> 0.5F
            caughtCount <= 300 -> 1F
            caughtCount <= 450 -> 1.5F
            caughtCount <= 600 -> 2F
            else -> 2.5F
        }
        val b = modifiedCatchRate * caughtMultiplier
        val c = ((b * 1F) / 6F).roundToInt()
        return random.nextInt(256) < c
    }
}
