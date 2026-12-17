package com.cobblemon.paper.engine.items

import com.cobblemon.paper.engine.TestFixtures
import com.cobblemon.paper.engine.abilities.AbilityPool
import com.cobblemon.paper.engine.abilities.AbilityRegistry
import com.cobblemon.paper.engine.capture.CaptureContext
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AbilityItemRegistryTest {
    private val speciesRegistry = SpeciesRegistry.loadFromClasspath()

    @Test
    fun `ability registry contains every ability referenced by species and forms`() {
        val abilities = AbilityRegistry.fromSpecies(speciesRegistry)
        assertTrue(abilities.size > 100, "only ${abilities.size} abilities loaded")

        val pikachuPool = AbilityPool.parse(speciesRegistry.require("pikachu").abilities)
        assertEquals("static", pikachuPool.defaultAbility()?.id?.path)
        assertTrue(pikachuPool.hidden.any { it.id == Identifier.cobblemon("lightningrod") })
        assertTrue(pikachuPool.hidden.all { it.hidden })
        assertTrue(pikachuPool.normal.none { it.hidden })
        val eeveePool = AbilityPool.parse(speciesRegistry.require("eevee").abilities)
        assertTrue(eeveePool.hidden.any { it.id == Identifier.cobblemon("anticipation") })
        assertTrue(abilities.pool(speciesRegistry.require("eevee").abilities).all.any {
            it.id == Identifier.cobblemon("adaptability")
        })

        speciesRegistry.all().forEach { species ->
            species.abilities.forEach { raw ->
                AbilityPool.parse(listOf(raw)).all.forEach { template ->
                    assertTrue(abilities.contains(template.id), "${species.id} ability $raw is missing")
                    assertTrue(abilities.require(template.id).name.isNotBlank())
                }
            }
            species.forms.forEach { form ->
                form.abilities.forEach { raw ->
                    AbilityPool.parse(listOf(raw)).all.forEach { template ->
                        assertTrue(abilities.contains(template.id), "${species.id} form ${form.name} ability $raw is missing")
                    }
                }
            }
        }
    }

    @Test
    fun `item registry contains balls, berries, evolution items and species drops`() {
        val items = ItemRegistry.fromSpecies(speciesRegistry)
        assertTrue(items.contains("poke_ball"))
        assertEquals(ItemCategory.BALL, items.require("net_ball").category)
        assertEquals(ItemCategory.BALL, items.require("master_ball").category)
        assertEquals(ItemCategory.BERRY, items.require("oran_berry").category)
        assertEquals(ItemCategory.EVOLUTION, items.require("thunder_stone").category)
        assertEquals(ItemCategory.HELD, items.require("leftovers").category)
        assertTrue(items.contains("light_ball"))
        assertTrue(items.balls().size > 30)

        speciesRegistry.all().forEach { species ->
            species.drops.entries.forEach { entry ->
                assertTrue(items.contains(entry.item), "${species.id} drop ${entry.item} is missing")
            }
        }

        val balls = PokeBallRegistry.builtin()
        assertTrue(balls.size > 30)
        val pikachu = TestFixtures.pokemon(speciesRegistry.require("pikachu"), level = 5)
        val masterBall = balls.require("master_ball")
        assertTrue(masterBall.effect(CaptureContext(), pikachu).guaranteed)
        assertNotNull(balls.get("great_ball"))
        assertEquals(1.5F, balls.require("great_ball").effect(CaptureContext(), pikachu).value)
    }
}
