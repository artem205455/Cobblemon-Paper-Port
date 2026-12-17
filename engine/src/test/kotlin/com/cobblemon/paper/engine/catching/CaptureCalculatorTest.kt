package com.cobblemon.paper.engine.catching

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class CaptureCalculatorTest {
    private fun baseAttempt(
        catchRate: Int = 45,
        currentHealth: Int = 100,
        level: Int = 20,
        status: String? = null,
        ballBonus: Float = 1F,
        guaranteed: Boolean = false,
        // Battles are the common capture context; the out-of-battle modifier
        // (0.5x) is tested explicitly with inBattle = false.
        inBattle: Boolean = true,
        highestPartyLevel: Int? = 20,
        caughtCount: Int = 10,
        alreadyOwned: Boolean = false,
    ) = CaptureAttempt(
        catchRate = catchRate,
        maxHealth = 100,
        currentHealth = currentHealth,
        level = level,
        status = status,
        ballBonus = ballBonus,
        guaranteed = guaranteed,
        inBattle = inBattle,
        highestPartyLevel = highestPartyLevel,
        maxPokemonLevel = 100,
        caughtCount = caughtCount,
        alreadyOwned = alreadyOwned,
    )

    @Test
    fun `guaranteed ball always succeeds`() {
        val result = CaptureCalculator.calculate(baseAttempt(guaranteed = true, catchRate = 3), Random(1))
        assertTrue(result.success)
        assertEquals(4, result.shakes)
        assertEquals(255F, result.modifiedCatchRate)
    }

    @Test
    fun `cobblemon formula computes catch rate modifiers`() {
        val full = CaptureCalculator.calculate(baseAttempt(), Random(1))
        assertEquals(15F, full.modifiedCatchRate, 0.001F)

        val asleep = CaptureCalculator.calculate(baseAttempt(status = "slp"), Random(1))
        assertEquals(37.5F, asleep.modifiedCatchRate, 0.001F)

        val paralyzed = CaptureCalculator.calculate(baseAttempt(status = "PARALYZED"), Random(1))
        assertEquals(22.5F, paralyzed.modifiedCatchRate, 0.001F)

        val battle = CaptureCalculator.calculate(baseAttempt(inBattle = true), Random(1))
        assertEquals(15F, battle.modifiedCatchRate, 0.001F)

        val outOfBattle = CaptureCalculator.calculate(baseAttempt(inBattle = false), Random(1))
        assertEquals(7.5F, outOfBattle.modifiedCatchRate, 0.001F)

        val ultraBall = CaptureCalculator.calculate(baseAttempt(ballBonus = 2F), Random(1))
        assertEquals(30F, ultraBall.modifiedCatchRate, 0.001F)

        val underleveled = CaptureCalculator.calculate(
            baseAttempt(level = 20, highestPartyLevel = 10),
            Random(1),
        )
        assertEquals(12F, underleveled.modifiedCatchRate, 0.001F)

        val lowLevel = CaptureCalculator.calculate(baseAttempt(level = 5), Random(1))
        assertEquals(15F * 2F, lowLevel.modifiedCatchRate, 0.001F)
    }

    @Test
    fun `high catch rate success with already owned becomes critical`() {
        val attempt = baseAttempt(
            catchRate = 255,
            currentHealth = 1,
            level = 50,
            highestPartyLevel = 50,
            caughtCount = 10,
            alreadyOwned = false,
        )
        val fresh = CaptureCalculator.calculate(attempt, Random(1))
        assertTrue(fresh.success)
        assertFalse(fresh.critical)
        assertEquals(4, fresh.shakes)

        val owned = CaptureCalculator.calculate(attempt.copy(alreadyOwned = true), Random(1))
        assertTrue(owned.success)
        assertTrue(owned.critical)
        assertEquals(1, owned.shakes)
    }

    @Test
    fun `a failed catch reports fewer than four shakes`() {
        val result = CaptureCalculator.calculate(
            baseAttempt(catchRate = 1, currentHealth = 100, caughtCount = 10),
            MaxRandom,
        )
        assertFalse(result.success)
        assertEquals(0, result.shakes)
        assertEquals(1F / 3F, result.modifiedCatchRate, 0.001F)
    }

    /**
     * A Random whose bounded draws always return the largest allowed value, so
     * every shake check fails. It overrides nextInt directly because a
     * nextBits-only implementation returning all ones makes Kotlin's rejection
     * sampling for non-power-of-two bounds spin forever.
     */
    private object MaxRandom : Random() {
        override fun nextBits(bitCount: Int): Int = 0

        override fun nextInt(until: Int): Int = until - 1
    }
}
