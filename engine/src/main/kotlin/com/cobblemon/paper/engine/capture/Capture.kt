/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.capture

import com.cobblemon.paper.engine.items.CatchRateBehavior
import com.cobblemon.paper.engine.items.PokeBall
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.Pokemon
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Runtime values that influence a capture attempt. The original server reads
 * these from the world/player; the engine receives them explicitly so capture
 * calculations stay deterministic and testable.
 */
data class CaptureContext(
    /** Highest level in the thrower's party, used by Level Ball and difficulty. */
    val throwerLevel: Int = 100,
    /** True when the target is in a battle; wild targets are false. */
    val inBattle: Boolean = false,
    /** 1 on the first turn (Quick Ball), increasing every turn (Timer Ball). */
    val turn: Int = 1,
    /** True when the target was hooked while fishing (Lure Ball). */
    val fishing: Boolean = false,
    /** True when the target is submerged in water (Dive Ball). */
    val submerged: Boolean = false,
    /** True in dark grass; kept for formula parity. */
    val darkGrass: Boolean = false,
    val isNight: Boolean = false,
    /** Block light level at the target position (Dusk Ball). */
    val lightLevel: Int = 15,
    val moonPhase: Int = 0,
    /** True when the thrower has already caught this species (Repeat Ball). */
    val alreadyCaught: Boolean = false,
    val targetWeightKg: Float = 0F,
    /** Number of species caught by the thrower, used for critical capture. */
    val caughtCount: Int = 0,
    val targetGender: Gender? = null,
    val throwerGender: Gender? = null,
    val sameSpeciesAsThrower: Boolean = false,
    val targetHasUltraBeastLabel: Boolean = false,
    val targetHasMoonStoneEvolution: Boolean = false,
    val maxPokemonLevel: Int = 100,
)

/**
 * Outcome of a capture attempt: how many times the ball shook and whether the
 * Pokémon was caught. A critical capture succeeds after one shake.
 */
data class CaptureResult(
    val numberOfShakes: Int,
    val isSuccessfulCapture: Boolean,
    val isCriticalCapture: Boolean,
    val modifiedCatchRate: Float = 0F,
    val ball: PokeBall? = null,
) {
    companion object {
        fun successful(critical: Boolean = false): CaptureResult =
            if (critical) {
                CaptureResult(1, true, true)
            } else {
                CaptureResult(4, true, false)
            }
    }
}

interface CaptureCalculator {
    val id: String
    fun calculate(
        pokemon: Pokemon,
        ball: PokeBall,
        context: CaptureContext = CaptureContext(),
        random: Random = Random.Default,
    ): CaptureResult
}

/**
 * Shared implementation of the generation capture formulas. The modified catch
 * rate and shake probability follow the original generation values ported from
 * Cobblemon/Showdown; only the Ini / shake rolls use [Random].
 */
abstract class GenerationCaptureCalculator(
    override val id: String,
    private val maxStatusBonus: Float,
    private val otherStatusBonus: Float,
    private val shakeExponent: Double = 0.1875,
    private val supportsCritical: Boolean = true,
    private val criticalMultiplier: Float = 1F,
) : CaptureCalculator {

    protected open fun levelBonus(pokemon: Pokemon, context: CaptureContext): Float = 1F

    protected open fun difficultyMultiplier(pokemon: Pokemon, context: CaptureContext): Float = 1F

    protected open fun inBattleMultiplier(context: CaptureContext): Float = 1F

    protected open fun statusBonus(pokemon: Pokemon): Float =
        when (pokemon.status?.lowercase(Locale.ROOT)) {
            "sleep", "freeze", "frozen" -> maxStatusBonus
            "paralysis", "paralyzed", "burn", "poison", "bad_poison", "badly_poisoned" -> otherStatusBonus
            else -> 1F
        }

    protected open fun shakeProbability(modifiedCatchRate: Float): Int =
        if (modifiedCatchRate <= 0F) 0
        else (65536.0 / (255.0 / modifiedCatchRate.toDouble()).pow(shakeExponent)).roundToInt()

    override fun calculate(
        pokemon: Pokemon,
        ball: PokeBall,
        context: CaptureContext,
        random: Random,
    ): CaptureResult {
        val effect = ball.effect(context, pokemon)
        if (effect.guaranteed) {
            return CaptureResult.successful().copy(
                modifiedCatchRate = 255F,
                ball = ball,
            )
        }

        val maxHealth = pokemon.maxHealth.coerceAtLeast(1).toFloat()
        val currentHealth = pokemon.currentHealth.coerceAtLeast(0).toFloat()
        val catchRate = pokemon.form.catchRate.coerceAtLeast(1).toFloat()
        val darkGrass = if (context.darkGrass) 1.5F else 1F
        val ballValue = if (effect.valid) effect.value else 1F
        val behavior = if (effect.valid) effect.behavior else CatchRateBehavior.MULTIPLY
        val numerator = (3F * maxHealth - 2F * currentHealth) * darkGrass * catchRate *
            inBattleMultiplier(context)
        val modified = (behavior.apply(numerator, ballValue) / (3F * maxHealth)) *
            statusBonus(pokemon) *
            levelBonus(pokemon, context) *
            difficultyMultiplier(pokemon, context)

        if (modified <= 0F) {
            return CaptureResult(0, false, false, 0F, ball)
        }

        val critical = supportsCritical && shouldCriticalCapture(context, modified, random)
        val probability = shakeProbability(modified)
        var shakes = 0
        repeat(4) { index ->
            val roll = random.nextInt(65537)
            if (roll < probability) {
                shakes++
            }
            if (index == 0 && critical) {
                return CaptureResult(
                    numberOfShakes = 1,
                    isSuccessfulCapture = shakes == 1,
                    isCriticalCapture = true,
                    modifiedCatchRate = modified,
                    ball = ball,
                )
            }
        }
        return CaptureResult(
            numberOfShakes = shakes,
            isSuccessfulCapture = shakes == 4,
            isCriticalCapture = false,
            modifiedCatchRate = modified,
            ball = ball,
        )
    }

    protected open fun shouldCriticalCapture(
        context: CaptureContext,
        modifiedCatchRate: Float,
        random: Random,
    ): Boolean {
        if (context.caughtCount <= 30) return false
        val caughtMultiplier = when {
            context.caughtCount <= 150 -> 0.5F
            context.caughtCount <= 300 -> 1F
            context.caughtCount <= 450 -> 1.5F
            context.caughtCount <= 600 -> 2F
            else -> 2.5F
        }
        val b = modifiedCatchRate * caughtMultiplier
        val c = ((b * criticalMultiplier) / 6F).roundToInt()
        return random.nextInt(256) < c
    }
}

/** Generation IX capture formula (original `Gen9CaptureCalculator`). */
object Gen9CaptureCalculator : GenerationCaptureCalculator(
    id = "generation_9",
    maxStatusBonus = 2.5F,
    otherStatusBonus = 1.5F,
) {
    override fun levelBonus(pokemon: Pokemon, context: CaptureContext): Float =
        if (pokemon.level < 13) max((36 - 2 * pokemon.level) / 10, 1).toFloat() else 1F
}

/** Generation VIII capture formula (original `Gen8CaptureCalculator`). */
object Gen8CaptureCalculator : GenerationCaptureCalculator(
    id = "generation_8",
    maxStatusBonus = 2.5F,
    otherStatusBonus = 1.5F,
) {
    override fun levelBonus(pokemon: Pokemon, context: CaptureContext): Float =
        if (pokemon.level < 20) max((30 - pokemon.level) / 10, 1).toFloat() else 1F
}

/** Cobblemon's default Gen VIII/IX hybrid calculator. */
object CobblemonCaptureCalculator : GenerationCaptureCalculator(
    id = "cobblemon",
    maxStatusBonus = 2.5F,
    otherStatusBonus = 1.5F,
) {
    override fun levelBonus(pokemon: Pokemon, context: CaptureContext): Float =
        if (pokemon.level < 13) max((36 - 2 * pokemon.level) / 10, 1).toFloat() else 1F

    override fun inBattleMultiplier(context: CaptureContext): Float =
        if (context.inBattle) 1F else 0.5F

    override fun difficultyMultiplier(pokemon: Pokemon, context: CaptureContext): Float {
        if (context.throwerLevel >= pokemon.level) return 1F
        val halfMax = context.maxPokemonLevel.coerceAtLeast(2) / 2F
        val reduction = (pokemon.level - context.throwerLevel) / halfMax
        return max(0.1F, min(1F, 1F - reduction))
    }
}

/** Generation V capture formula: standard shake check with critical capture. */
object Gen5CaptureCalculator : GenerationCaptureCalculator(
    id = "generation_5",
    maxStatusBonus = 2.5F,
    otherStatusBonus = 1.5F,
    shakeExponent = 0.1875,
)

/** Generation VI capture formula. */
object Gen6CaptureCalculator : GenerationCaptureCalculator(
    id = "generation_6",
    maxStatusBonus = 2.5F,
    otherStatusBonus = 1.5F,
    shakeExponent = 0.1875,
)

/** Generation VII capture formula. */
object Gen7CaptureCalculator : GenerationCaptureCalculator(
    id = "generation_7",
    maxStatusBonus = 2.5F,
    otherStatusBonus = 1.5F,
    shakeExponent = 0.1875,
)

/**
 * Generation III/IV formula. The check uses the historical shake formula
 * `b = 1048560 / (16711680 / a)^0.25`; it is represented by the same
 * probability expression used by the original calculators.
 */
object Gen3And4CaptureCalculator : GenerationCaptureCalculator(
    id = "generation_3_4",
    maxStatusBonus = 2F,
    otherStatusBonus = 1.5F,
    shakeExponent = 0.25,
    supportsCritical = false,
)

/** Generation I/II calculators: no critical capture and no level bonus. */
object Gen1CaptureCalculator : GenerationCaptureCalculator(
    id = "generation_1",
    maxStatusBonus = 2F,
    otherStatusBonus = 1.5F,
    shakeExponent = 0.25,
    supportsCritical = false,
)

object Gen2CaptureCalculator : GenerationCaptureCalculator(
    id = "generation_2",
    maxStatusBonus = 2F,
    otherStatusBonus = 1.5F,
    shakeExponent = 0.25,
    supportsCritical = false,
)

object DebugCaptureCalculator : GenerationCaptureCalculator(
    id = "debug",
    maxStatusBonus = 1F,
    otherStatusBonus = 1F,
    supportsCritical = false,
) {
    override fun calculate(
        pokemon: Pokemon,
        ball: PokeBall,
        context: CaptureContext,
        random: Random,
    ): CaptureResult = CaptureResult(4, true, false, 255F, ball)
}

/** Registry of the capture calculators by their original IDs. */
object CaptureCalculators {
    private val calculators: Map<String, CaptureCalculator> = listOf(
        Gen1CaptureCalculator,
        Gen2CaptureCalculator,
        Gen3And4CaptureCalculator,
        Gen5CaptureCalculator,
        Gen6CaptureCalculator,
        Gen7CaptureCalculator,
        Gen8CaptureCalculator,
        Gen9CaptureCalculator,
        CobblemonCaptureCalculator,
        DebugCaptureCalculator,
    ).associateBy { it.id.lowercase(Locale.ROOT) }

    fun fromId(id: String): CaptureCalculator? = calculators[id.trim().lowercase(Locale.ROOT)]

    fun require(id: String): CaptureCalculator =
        fromId(id) ?: error("Unknown capture calculator '$id'")

    fun all(): Collection<CaptureCalculator> = calculators.values

    fun default(): CaptureCalculator = CobblemonCaptureCalculator
}
