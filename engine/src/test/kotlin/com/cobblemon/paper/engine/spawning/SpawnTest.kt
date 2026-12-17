package com.cobblemon.paper.engine.spawning

import com.cobblemon.paper.engine.core.Identifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class SpawnTest {
    private val registry = SpawnRegistry.loadFromClasspath()
    private val selector = SpawnSelector(registry)

    @Test
    fun `original spawn pool loads pokemon, herd and condition data`() {
        assertTrue(registry.size >= 1500, "only ${registry.size} spawn details loaded")
        assertNotNull(registry.get("magikarp-1"))

        val pikachuDetails = registry.forSpecies(Identifier.cobblemon("pikachu"))
        assertTrue(pikachuDetails.isNotEmpty())
        val basic = registry.get("pikachu-1")
        assertNotNull(basic)
        assertEquals(Identifier.cobblemon("pikachu"), basic!!.species)
        assertEquals("pokemon", basic.type)
        assertEquals("uncommon", basic.bucket)
        assertEquals(16..32, basic.levelRange)
        assertEquals(21.82, basic.weight, 0.001)
        assertNotNull(basic.condition)
        assertTrue(basic.condition!!.minSkyLight == 8)
        assertTrue(basic.weightMultipliers.any { it.multiplier == 5.0 })

        val herd = registry.get("pikachu-herd-1")
        assertNotNull(herd)
        assertTrue(herd!!.isHerd)
        assertTrue(herd.herdable.isNotEmpty())
        assertTrue(herd.herdable.any { it.isLeader })
        assertTrue(registry.all().count { it.isHerd } > 0)
    }

    @Test
    fun `conditions filter light, biomes, weather and anticonditions`() {
        val condition = SpawnCondition(
            minSkyLight = 8,
            maxSkyLight = 15,
            biomes = listOf("#cobblemon:is_forest"),
            isThundering = true,
        )
        val matching = SpawnContext(
            skyLight = 10,
            biomeTags = setOf("cobblemon:is_forest"),
            isThundering = true,
        )
        assertTrue(condition.matches(matching))
        assertFalse(condition.matches(matching.copy(skyLight = 5)))
        assertFalse(condition.matches(matching.copy(skyLight = 15, isThundering = false)))
        assertFalse(condition.matches(matching.copy(biomeTags = emptySet())))

        val detail = SpawnDetail(
            id = "synthetic",
            type = "pokemon",
            pokemonProperties = "pikachu",
            species = Identifier.cobblemon("pikachu"),
            aspects = emptySet(),
            presets = emptySet(),
            positionType = null,
            bucket = "common",
            levelRange = 1..10,
            weight = 1.0,
            condition = SpawnCondition(biomes = listOf("#cobblemon:is_forest")),
            anticondition = SpawnCondition(biomes = listOf("#cobblemon:is_beach")),
            weightMultipliers = emptyList(),
            herdable = emptyList(),
            maxHerdSize = 1,
        )
        assertTrue(detail.matches(SpawnContext(biomeTags = setOf("cobblemon:is_forest"))))
        assertFalse(
            detail.matches(
                SpawnContext(biomeTags = setOf("cobblemon:is_forest", "cobblemon:is_beach")),
            ),
        )
    }

    @Test
    fun `weight multipliers and bucket weights change effective weight`() {
        val detail = SpawnDetail(
            id = "weighted",
            type = "pokemon",
            pokemonProperties = "pikachu",
            species = Identifier.cobblemon("pikachu"),
            aspects = emptySet(),
            presets = emptySet(),
            positionType = null,
            bucket = "common",
            levelRange = 1..10,
            weight = 10.0,
            condition = null,
            anticondition = null,
            weightMultipliers = listOf(
                WeightMultiplier(5.0, SpawnCondition(isThundering = true)),
                WeightMultiplier(2.0, null),
            ),
            herdable = emptyList(),
            maxHerdSize = 1,
        )
        val storm = SpawnContext(isThundering = true, bucketWeights = mapOf("common" to 2.0))
        val clear = SpawnContext(isThundering = false, bucketWeights = mapOf("common" to 2.0))

        assertEquals(10.0 * 5.0 * 2.0 * 2.0, detail.effectiveWeight(storm), 0.001)
        assertEquals(10.0 * 2.0 * 2.0, detail.effectiveWeight(clear), 0.001)
        assertEquals(0.0, detail.effectiveWeight(clear.copy(bucketWeights = mapOf("common" to 0.0))), 0.001)
    }

    @Test
    fun `selector respects position type, conditions and herd leaders`() {
        val fishing = SpawnContext(
            positionType = "fishing",
            preset = "water",
            skyLight = 15,
            canSeeSky = true,
            lureLevel = 1,
            isPokeSnack = true,
            biomeTags = setOf("cobblemon:is_overworld"),
            bucketWeights = mapOf("common" to 1.0, "uncommon" to 1.0),
        )
        val caught = selector.select(fishing, Random(42))
        assertNotNull(caught)
        assertTrue(caught!!.detail.matches(fishing))
        assertTrue(caught.level in 1..1000)

        val natural = SpawnContext(
            positionType = "grounded",
            preset = "natural",
            skyLight = 10,
            biomeTags = setOf("cobblemon:is_forest"),
            bucketWeights = mapOf("uncommon" to 1.0),
        )
        val ground = selector.select(natural, Random(7))
        assertNotNull(ground)
        assertTrue(ground!!.detail.matches(natural))

        val herd = registry.get("pikachu-herd-1")
        assertNotNull(herd)
        val member = herd!!.rollHerd(natural, Random(1))
        assertNotNull(member)
        assertTrue(member!!.isLeader)
        assertEquals(1..49, herd.levelRange)
        assertTrue(herd.herdable.any { it.species == Identifier.cobblemon("raichu") })
        val alolaHerd = registry.get("pikachu-alola-herd-1")
        assertNotNull(alolaHerd)
        assertTrue(
            alolaHerd!!.herdable.any {
                it.species == Identifier.cobblemon("raichu") && it.aspects.contains("alolan")
            },
        )
    }
}
