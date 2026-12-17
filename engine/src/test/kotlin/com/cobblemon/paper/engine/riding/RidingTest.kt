package com.cobblemon.paper.engine.riding

import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class RidingTest {
    companion object {
        private lateinit var species: SpeciesRegistry
        private lateinit var settings: RideSettingsRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            species = SpeciesRegistry.loadFromClasspath()
            settings = RideSettingsRegistry.loadFromClasspath()
        }
    }

    @Test
    fun `original ride settings and species riding behaviours load`() {
        assertEquals(13, settings.size, "Expected all 13 original ride_settings files")
        val jet = settings.get("jet")
        assertNotNull(jet)
        assertTrue(jet!!.raw("speedExpr")!!.contains("get_ride_stats('SPEED', 'AIR', 24.0, 4.0)"))
        assertFalse(settings.get("horse")!!.boolean("infiniteStamina", true))

        val garchomp = species.require("garchomp")
        val air = garchomp.standardForm.riding.behaviour(RidingStyle.AIR)
        assertNotNull(air, "garchomp must have the original AIR jet behaviour")
        assertEquals("air/jet", air!!.key.path)
        assertEquals(70..80, air.stats[RidingStat.SPEED])
        assertEquals(50..70, air.stats[RidingStat.ACCELERATION])
        assertEquals(70F, air.calculate(RidingStat.SPEED, 0F))
        assertEquals(75F, air.calculate(RidingStat.SPEED, 5F))
        assertEquals(80F, air.calculate(RidingStat.SPEED, 20F))

        val beedrill = species.require("beedrill")
        val legacy = beedrill.standardForm.riding.behaviour(RidingStyle.AIR)
        assertNotNull(legacy, "Legacy species riding stats must be merged into the AIR glider behaviour")
        assertEquals("air/glider", legacy!!.key.path)
        assertEquals(10..20, legacy.stats[RidingStat.SPEED])
        assertEquals(75..100, legacy.stats[RidingStat.ACCELERATION])
    }

    @Test
    fun `ride stat expressions interpolate species stats and boosts`() {
        val garchomp = PokemonFactory.create(species.require("garchomp"), level = 50, random = Random(1))
        // Jet: q.get_ride_stats('SPEED', 'AIR', 24.0, 4.0) with SPEED 70 -> 18.
        assertEquals(18.0, RideService.compute(garchomp, settings, RidingStyle.AIR, "speedExpr")!!, 0.0001)
        garchomp.addRideBoost(RidingStat.SPEED, 5)
        assertEquals(19.0, RideService.compute(garchomp, settings, RidingStyle.AIR, "speedExpr")!!, 0.0001)

        val wailord = PokemonFactory.create(species.require("wailord"), level = 50, random = Random(1))
        assertFalse(RideService.boolean(wailord, settings, RidingStyle.LAND, "canJump", true))
        assertFalse(RideService.boolean(wailord, settings, RidingStyle.LAND, "canSprint", true))
        assertTrue(RideService.boolean(garchomp, settings, RidingStyle.LAND, "canJump", false))
        assertEquals(
            1.0,
            RideSettingsData("rocket", mapOf("x" to "q.get_ride_stats('SPEED', 'AIR', 2.0, 0.0) * 0.5"))
                .value("x", mapOf(RidingStyle.AIR to RidingBehaviourSettings(
                    key = com.cobblemon.paper.engine.core.Identifier.cobblemon("air/rocket"),
                    stats = mapOf(RidingStat.SPEED to 100..100),
                )))!!,
            0.0001,
        )
        assertEquals(0.0166666, Arithmetic.parse("(1.0 / (20.0 * 1.5)) * 0.5")!!, 0.0001)
    }
}
