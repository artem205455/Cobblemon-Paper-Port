package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.movement.MoveMedium
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

class WildDataTest {
    companion object {
        private lateinit var registry: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            registry = SpeciesRegistry.loadFromClasspath()
        }
    }

    private class AirWorld(private val airAbove: Boolean) : WildWorld {
        override fun isSolid(x: Int, y: Int, z: Int): Boolean = false
        override fun isWater(x: Int, y: Int, z: Int): Boolean = false
        override fun isLava(x: Int, y: Int, z: Int): Boolean = false
        override fun isAir(x: Int, y: Int, z: Int): Boolean = airAbove
        override fun canSeeSky(x: Int, y: Int, z: Int): Boolean = true
    }

    private fun target(pokemon: com.cobblemon.paper.engine.pokemon.Pokemon) = WildTarget(
        id = UUID.randomUUID(),
        x = 2.0,
        y = 64.0,
        z = 0.5,
        pokemon = pokemon,
        medium = MoveMedium.LAND,
    )

    @Test
    fun `original Pikachu default combat resting and herd data is parsed`() {
        val pikachu = registry.require("pikachu")
        assertFalse(pikachu.behaviour.combat.willDefendSelf)
        assertTrue(pikachu.behaviour.combat.willFlee)
        assertTrue(pikachu.behaviour.combat.fightsMelee)
        assertTrue(pikachu.behaviour.combat.willDefendOwner)
        assertEquals(WildTemperament.PASSIVE, pikachu.behaviour.temperament(isAlpha = false))
        assertEquals(WildTemperament.AGGRESSIVE, pikachu.behaviour.temperament(isAlpha = true))

        assertTrue(pikachu.behaviour.resting.canSleep)
        assertTrue(pikachu.behaviour.resting.willSleepOnBed)
        assertEquals(0..4, pikachu.behaviour.resting.light)
        assertEquals(0.0333F, pikachu.behaviour.resting.drowsyChance, 0.00001F)
        assertEquals(0.0042F, pikachu.behaviour.resting.rouseChance, 0.00001F)
        assertTrue(pikachu.behaviour.resting.timeMatches(18000))
        assertFalse(pikachu.behaviour.resting.timeMatches(6000))

        assertEquals(5, pikachu.behaviour.herd.maxSize)
        assertTrue(pikachu.behaviour.herd.toleratedLeaders.isNotEmpty())
        val follower = PokemonFactory.create(pikachu, level = 20, random = Random(1))
        val leader = PokemonFactory.create(pikachu, level = 30, random = Random(2))
        val match = pikachu.behaviour.herd.bestMatchLeader(follower, leader)
        assertNotNull(match)
        assertEquals("pikachu", match!!.definition.pokemon.substringAfterLast(' '))
        assertEquals(1, match.tier)
    }

    @Test
    fun `original Crobat aggressive combat and any time sleep data is parsed`() {
        val crobat = registry.require("crobat")
        assertTrue(crobat.behaviour.combat.willDefendSelf)
        assertFalse(crobat.behaviour.combat.willFlee)
        assertEquals(WildTemperament.AGGRESSIVE, crobat.behaviour.temperament(isAlpha = false))
        assertTrue(crobat.behaviour.combat.retaliates(isAlpha = false))
        assertFalse(crobat.behaviour.combat.panics())

        assertTrue(crobat.behaviour.resting.canSleep)
        assertTrue(crobat.behaviour.resting.times.any { it.equals("any", ignoreCase = true) })
        assertTrue(crobat.behaviour.resting.timeMatches(6000))
        assertTrue(crobat.behaviour.resting.timeMatches(18000))
        assertEquals(0..4, crobat.behaviour.resting.light)
        assertEquals(9, crobat.behaviour.herd.maxSize)
    }

    @Test
    fun `original Zangoose and Seviper hate entity rules parse`() {
        val zangoose = registry.require("zangoose")
        val seviper = registry.require("seviper")
        assertTrue(zangoose.behaviour.combat.willDefendSelf)
        assertFalse(zangoose.behaviour.combat.willFlee)
        assertTrue(zangoose.behaviour.combat.fightsMelee)
        assertEquals(3, zangoose.behaviour.herd.maxSize)

        assertEquals(1, zangoose.ai.hateTargets.size)
        val zangooseRule = zangoose.ai.hateTargets.first()
        assertEquals(Identifier.cobblemon("seviper"), zangooseRule.species)
        assertEquals(1.0, zangooseRule.chance, 0.0001)
        assertTrue(zangooseRule.hates)
        val seviperTarget = target(PokemonFactory.create(seviper, level = 20, random = Random(3)))
        assertTrue(zangooseRule.matches(seviperTarget, AirWorld(true)))
        val zangooseTarget = target(PokemonFactory.create(zangoose, level = 20, random = Random(4)))
        assertFalse(zangooseRule.matches(zangooseTarget, AirWorld(true)))

        assertEquals(1, seviper.ai.hateTargets.size)
        assertEquals(Identifier.cobblemon("zangoose"), seviper.ai.hateTargets.first().species)
        assertTrue(seviper.ai.hateTargets.first().matches(zangooseTarget, AirWorld(true)))
        assertTrue(seviper.behaviour.combat.willDefendSelf)
        assertFalse(seviper.behaviour.combat.willFlee)
    }

    @Test
    fun `original species specific ai tasks and hover variables are parsed`() {
        val pidgeotto = registry.require("pidgeotto")
        assertEquals(1, pidgeotto.ai.targets.size)
        val pidgeottoRule = pidgeotto.ai.targets.first()
        assertEquals(Identifier.cobblemon("magikarp"), pidgeottoRule.species)
        assertTrue(pidgeottoRule.requireAirAbove)
        val magikarp = PokemonFactory.create(registry.require("magikarp"), level = 10, random = Random(5))
        assertTrue(pidgeottoRule.matches(target(magikarp), AirWorld(true)))
        assertFalse(pidgeottoRule.matches(target(magikarp), AirWorld(false)))

        val combee = registry.require("combee")
        assertTrue(combee.ai.bee)
        assertEquals(1, combee.ai.hoverMinHeight)
        assertEquals(3, combee.ai.hoverMaxHeight)
        val ninjask = registry.require("ninjask")
        assertEquals(2, ninjask.ai.hoverMinHeight)
        assertEquals(10, ninjask.ai.hoverMaxHeight)
        assertTrue(registry.require("mareep").ai.eatsGrass)
        assertTrue(registry.require("nosepass").ai.pointToSpawn)
        assertFalse(registry.require("pikachu").ai.eatsGrass)
    }
}
