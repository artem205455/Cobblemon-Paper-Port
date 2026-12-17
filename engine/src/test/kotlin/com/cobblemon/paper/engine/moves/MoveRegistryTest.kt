package com.cobblemon.paper.engine.moves

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MoveRegistryTest {
    @Test
    fun `curated moves carry battle data and struggle is available`() {
        val registry = MoveRegistry.builtin()
        assertTrue(registry.curatedCount >= 100)
        val thunderbolt = registry.require("thunderbolt")
        assertEquals(DamageCategory.SPECIAL, thunderbolt.category)
        assertEquals(90, thunderbolt.power)
        assertEquals(15, thunderbolt.maxPp)
        assertEquals("electric", thunderbolt.type.path)
        assertEquals(15, registry.maxPp(Identifier.cobblemon("thunderbolt")))
        assertEquals(20, registry.maxPp(Identifier.cobblemon("swordsdance")))
        assertEquals(15, registry.maxPp(Identifier.cobblemon("notacuratedmove")))
        assertEquals(1, registry.require("struggle").maxPp)
        assertTrue(registry.isCurated(Identifier.cobblemon("tackle")))
        assertNotNull(registry.get("watergun"))
    }

    @Test
    fun `every move referenced by a species is registered with a definition`() {
        val speciesRegistry = SpeciesRegistry.loadFromClasspath()
        val registry = MoveRegistry.loadFromSpecies(speciesRegistry)

        assertTrue(registry.size > registry.curatedCount)
        assertTrue(registry.size >= 400, "only ${registry.size} moves loaded")
        speciesRegistry.all().forEach { species ->
            species.moves.entries.forEach { entry ->
                val move = Identifier.tryParse(entry.substringAfter(':'))
                if (move != null) {
                    assertTrue(registry.contains(move), "${species.id} references missing move $move")
                    assertTrue(registry.require(move).maxPp > 0)
                }
            }
        }
    }
}
