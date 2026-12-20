package com.cobblemon.paper.engine.starter

import com.cobblemon.paper.engine.data.SpeciesRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class StarterSelectorTest {
    companion object {
        private lateinit var species: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun loadSpecies() {
            species = SpeciesRegistry.loadFromClasspath()
        }
    }

    @Test
    fun `common candidate list excludes legendary mythical restricted and undiscovered species`() {
        val candidates = StarterSelector.candidates(species)
        val ids = candidates.map { it.id.path }.toSet()

        assertTrue(candidates.size > 200, "too few common candidates: ${candidates.size}")
        assertTrue("pikachu" in ids)
        assertTrue("pidgey" in ids)
        assertTrue("slowpoke" in ids)
        for (excluded in listOf("mewtwo", "mew", "arceus", "miraidon", "koraidon", "eternatus")) {
            assertFalse(excluded in ids, "$excluded must not be a starter candidate")
        }
    }

    @Test
    fun `all candidates are implemented common species with normal catch rates`() {
        val candidates = StarterSelector.candidates(species)

        for (candidate in candidates) {
            assertTrue(candidate.implemented, candidate.id.path)
            assertTrue(candidate.nationalPokedexNumber > 0, candidate.id.path)
            assertTrue(candidate.catchRate >= 120, candidate.id.path)
            assertFalse(candidate.eggGroups.any { it.equals("undiscovered", ignoreCase = true) }, candidate.id.path)
            assertFalse(
                candidate.labels.any {
                    it.equals("legendary", true) || it.equals("mythical", true) ||
                        it.equals("restricted", true) || it.equals("paradox", true)
                },
                candidate.id.path,
            )
            assertTrue(candidate.baseStats.values.sum() in 1..600, candidate.id.path)
        }
    }

    @Test
    fun `starter choice is deterministic with the same seed and always a common candidate`() {
        val candidates = StarterSelector.candidates(species)
        val first = StarterSelector.choose(species, Random(1234))
        val second = StarterSelector.choose(species, Random(1234))

        assertNotNull(first)
        assertEquals(first, second)
        assertTrue(first in candidates)
        assertEquals(StarterSelector.STARTER_LEVEL, 5)
        assertEquals("poke_ball", StarterSelector.STARTER_BALL)
    }
}
