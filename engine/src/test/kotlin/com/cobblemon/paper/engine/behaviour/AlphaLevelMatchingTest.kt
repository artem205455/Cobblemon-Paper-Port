package com.cobblemon.paper.engine.behaviour

import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class AlphaLevelMatchingTest {
    companion object {
        private lateinit var registry: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            registry = SpeciesRegistry.loadFromClasspath()
        }
    }

    private fun lookup(id: com.cobblemon.paper.engine.core.Identifier) = registry.get(id)

    @Test
    fun `alpha target levels use the original party brackets`() {
        val pikachu = PokemonFactory.create(registry.require("pikachu"), level = 20, random = Random(1))
        assertEquals(9, AlphaLevelMatching.targetLevel(pikachu, 5, ::lookup))
        assertEquals(14, AlphaLevelMatching.targetLevel(pikachu, 10, ::lookup))
        assertEquals(33, AlphaLevelMatching.targetLevel(pikachu, 25, ::lookup))
        assertEquals(57, AlphaLevelMatching.targetLevel(pikachu, 45, ::lookup))
        assertEquals(81, AlphaLevelMatching.targetLevel(pikachu, 65, ::lookup))
        assertEquals(100, AlphaLevelMatching.targetLevel(pikachu, 90, ::lookup))
    }

    @Test
    fun `alpha never drops below its minimum evolution level`() {
        val butterfree = PokemonFactory.create(registry.require("butterfree"), level = 20, random = Random(2))
        assertEquals(10, AlphaLevelMatching.minimumEvolutionLevel(butterfree, ::lookup))
        assertEquals(10, AlphaLevelMatching.targetLevel(butterfree, 5, ::lookup))
        assertEquals(33, AlphaLevelMatching.targetLevel(butterfree, 25, ::lookup))
        val pikachu = PokemonFactory.create(registry.require("pikachu"), level = 20, random = Random(3))
        assertEquals(1, AlphaLevelMatching.minimumEvolutionLevel(pikachu, ::lookup))
    }

    @Test
    fun `applying alpha level matching preserves the health ratio`() {
        val pikachu = PokemonFactory.create(registry.require("pikachu"), level = 20, random = Random(4))
        val maxBefore = pikachu.maxHealth
        pikachu.currentHealth = maxBefore / 2
        val ratioBefore = pikachu.currentHealth.toDouble() / maxBefore
        val target = AlphaLevelMatching.applyLevelMatching(pikachu, 25, ::lookup)
        assertEquals(33, target)
        assertEquals(33, pikachu.level)
        val ratioAfter = pikachu.currentHealth.toDouble() / pikachu.maxHealth
        assertTrue(kotlin.math.abs(ratioAfter - ratioBefore) < 0.05)
        assertNull(AlphaLevelMatching.applyLevelMatching(pikachu, 25, ::lookup))
    }
}
