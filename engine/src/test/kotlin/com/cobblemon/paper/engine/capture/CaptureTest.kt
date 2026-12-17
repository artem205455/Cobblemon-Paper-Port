package com.cobblemon.paper.engine.capture

import com.cobblemon.paper.engine.TestFixtures
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.items.PokeBallRegistry
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.stats.Stats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class CaptureTest {
    private val balls = PokeBallRegistry.builtin()

    @Test
    fun `master ball always captures without a random check`() {
        val pokemon = TestFixtures.pokemon(TestFixtures.species("target"), level = 100)
        val result = CobblemonCaptureCalculator.calculate(
            pokemon,
            balls.require("master_ball"),
            CaptureContext(inBattle = true),
        )

        assertTrue(result.isSuccessfulCapture)
        assertEquals(4, result.numberOfShakes)
        assertEquals(255F, result.modifiedCatchRate)
        assertEquals(Identifier.cobblemon("master_ball"), result.ball?.id)
    }

    @Test
    fun `generation 9 catch rate matches the original formula`() {
        val pokemon = TestFixtures.pokemon(TestFixtures.species("target", catchRate = 45), level = 10)
        val ball = balls.require("poke_ball")

        val full = Gen9CaptureCalculator.calculate(pokemon, ball, CaptureContext(), Random(1))
        // (3*33 - 2*33) * 45 / (3*33) * 1 * max((36 - 20) / 10, 1) = 15
        assertEquals(15F, full.modifiedCatchRate, 0.001F)

        val damaged = TestFixtures.pokemon(TestFixtures.species("target", catchRate = 45), level = 10, health = 16)
        val damagedResult = Gen9CaptureCalculator.calculate(damaged, ball, CaptureContext(), Random(1))
        assertTrue(damagedResult.modifiedCatchRate > full.modifiedCatchRate)

        val asleep = TestFixtures.pokemon(
            TestFixtures.species("target", catchRate = 45),
            level = 10,
            status = "sleep",
        )
        val sleepResult = Gen9CaptureCalculator.calculate(asleep, ball, CaptureContext(), Random(1))
        assertEquals(full.modifiedCatchRate * 2.5F, sleepResult.modifiedCatchRate, 0.01F)
    }

    @Test
    fun `cobblemon calculator applies battle and difficulty modifiers`() {
        val pokemon = TestFixtures.pokemon(TestFixtures.species("target"), level = 10)
        val ball = balls.require("poke_ball")

        val wild = CobblemonCaptureCalculator.calculate(pokemon, ball, CaptureContext(inBattle = false), Random(1))
        val battle = CobblemonCaptureCalculator.calculate(pokemon, ball, CaptureContext(inBattle = true), Random(1))
        assertEquals(7.5F, wild.modifiedCatchRate, 0.001F)
        assertEquals(15F, battle.modifiedCatchRate, 0.001F)

        val underlevelled = CobblemonCaptureCalculator.calculate(
            pokemon,
            ball,
            CaptureContext(inBattle = true, throwerLevel = 1),
            Random(1),
        )
        assertTrue(underlevelled.modifiedCatchRate < battle.modifiedCatchRate)
        assertEquals(12.3F, underlevelled.modifiedCatchRate, 0.01F)
    }

    @Test
    fun `ball modifiers depend on world context`() {
        val water = TestFixtures.pokemon(
            TestFixtures.species("watermon", types = listOf("water")),
            level = 20,
        )
        val normal = TestFixtures.pokemon(TestFixtures.species("normalmon"), level = 20)

        val netWater = balls.require("net_ball").effect(CaptureContext(), water)
        assertTrue(netWater.valid)
        assertEquals(3.5F, netWater.value)
        assertFalse(balls.require("net_ball").effect(CaptureContext(), normal).valid)

        val quick = balls.require("quick_ball")
        assertTrue(quick.effect(CaptureContext(turn = 1), normal).valid)
        assertTrue(quick.effect(CaptureContext(turn = 1), normal).value == 5F)
        assertFalse(quick.effect(CaptureContext(turn = 2), normal).valid)

        assertTrue(balls.require("repeat_ball").effect(CaptureContext(alreadyCaught = true), normal).valid)
        assertEquals(3F, balls.require("repeat_ball").effect(CaptureContext(alreadyCaught = true), normal).value)
        assertTrue(balls.require("dusk_ball").effect(CaptureContext(lightLevel = 5), normal).valid)
        assertFalse(balls.require("dusk_ball").effect(CaptureContext(lightLevel = 15), normal).valid)
        assertEquals(5F, balls.require("beast_ball").effect(CaptureContext(targetHasUltraBeastLabel = true), normal).value)
        assertEquals(0.1F, balls.require("beast_ball").effect(CaptureContext(), normal).value)
    }

    @Test
    fun `love ball and generation calculators are registered`() {
        val target = TestFixtures.pokemon(TestFixtures.species("target"), gender = Gender.FEMALE)
        val love = balls.require("love_ball").effect(
            CaptureContext(
                sameSpeciesAsThrower = true,
                targetGender = Gender.FEMALE,
                throwerGender = Gender.MALE,
            ),
            target,
        )
        assertTrue(love.valid)
        assertEquals(8F, love.value)
        assertFalse(
            balls.require("love_ball").effect(
                CaptureContext(sameSpeciesAsThrower = false, targetGender = Gender.FEMALE, throwerGender = Gender.MALE),
                target,
            ).valid,
        )

        assertEquals(10, CaptureCalculators.all().size)
        assertNotNull(CaptureCalculators.fromId("generation_9"))
        assertNotNull(CaptureCalculators.fromId("cobblemon"))
        assertEquals(CaptureCalculators.fromId("cobblemon"), CaptureCalculators.default())
        val debug = CaptureCalculators.require("debug").calculate(target, balls.defaultBall(), CaptureContext())
        assertTrue(debug.isSuccessfulCapture)
        assertTrue(CaptureResult.successful(critical = true).isCriticalCapture)
        assertEquals(1, CaptureResult.successful(critical = true).numberOfShakes)
    }
}
