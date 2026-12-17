package com.cobblemon.paper.engine.spawning

import com.cobblemon.paper.engine.core.Identifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import kotlin.random.Random

class SpawnerTest {
    companion object {
        private lateinit var registry: SpawnRegistry
        private const val LIGHT = 10
        private const val DAY = 6000
        private const val NIGHT = 18000

        @JvmStatic
        @BeforeAll
        fun load() {
            registry = SpawnRegistry.loadFromClasspath()
        }
    }

    private fun context(
        positionType: String = "grounded",
        biomeMatches: (String) -> Boolean = { it == "#cobblemon:is_forest" },
        baseBlockMatches: (String) -> Boolean = { it == "#cobblemon:natural" },
        skyLight: Int = LIGHT,
        timeOfDay: Int = DAY,
        isRaining: Boolean = false,
        isThundering: Boolean = false,
        isPokeSnack: Boolean = false,
        isFishing: Boolean = false,
        canSeeSky: Boolean = true,
        lureLevel: Int = 0,
    ) = SpawnContext(
        positionType = positionType,
        biomeMatches = biomeMatches,
        baseBlockMatches = baseBlockMatches,
        nearbyBlockMatches = { false },
        skyLight = skyLight,
        blockLight = 0,
        y = 64,
        timeOfDay = timeOfDay,
        isRaining = isRaining,
        isThundering = isThundering,
        isPokeSnack = isPokeSnack,
        isFishing = isFishing,
        canSeeSky = canSeeSky,
        lureLevel = lureLevel,
    )

    @Test
    fun `original spawn pools load and contain pikachu`() {
        assertTrue(registry.entries.size >= 850, "Expected all spawn pools, found ${registry.entries.size}")
        assertNotNull(registry.preset("natural"))
        val pikachu = registry.entries.firstOrNull { it.id == "pikachu-1" }
        assertNotNull(pikachu, "pikachu-1 must be loaded from the original spawn pool")
        assertEquals(Identifier.cobblemon("pikachu"), pikachu!!.species)
        assertEquals("uncommon", pikachu.bucket)
        assertEquals(16, pikachu.minLevel)
        assertEquals(32, pikachu.maxLevel)
        assertEquals(21.82, pikachu.weight, 0.0001)
        assertTrue(pikachu.presets.contains("natural"))
        assertEquals("grounded", pikachu.positionType)
        val alolan = registry.entries.firstOrNull { it.id == "pikachu-alola-2" }
        assertNotNull(alolan)
        assertEquals(setOf("region-bias-alola"), alolan!!.aspects)
    }

    @Test
    fun `pikachu forest conditions are evaluated`() {
        val entry = registry.entries.first { it.id == "pikachu-1" }
        assertTrue(SpawnSelector.conditionsMatch(entry, registry, context()))
        assertFalse(
            SpawnSelector.conditionsMatch(entry, registry, context(skyLight = 5)),
            "Sky light below minSkyLight must reject the spawn",
        )
        assertTrue(
            SpawnSelector.conditionsMatch(entry, registry, context(skyLight = 15)),
            "maxSkyLight is inclusive",
        )
        assertFalse(
            SpawnSelector.conditionsMatch(entry, registry, context(biomeMatches = { it == "#cobblemon:is_beach" })),
            "The beach anticondition must reject the forest spawn",
        )
        assertFalse(
            SpawnSelector.conditionsMatch(
                entry,
                registry,
                context(baseBlockMatches = { it == "minecraft:farmland" }),
            ),
            "The natural preset anticondition must reject farmland",
        )
        assertFalse(
            SpawnSelector.conditionsMatch(entry, registry, context(positionType = "submerged")),
            "grounded spawns only match grounded positions",
        )
    }

    @Test
    fun `weight multipliers and buckets select eligible spawns`() {
        val entry = registry.entries.first { it.id == "pikachu-1" }
        val normal = entry.effectiveWeight(context())
        assertEquals(21.82, normal, 0.001)
        val storm = entry.effectiveWeight(context(isThundering = true, isPokeSnack = true))
        assertEquals(21.82 * 5.0 * 2.0, storm, 0.001)

        val synthetic = SpawnPoolEntry(
            id = "test-spawn",
            species = Identifier.cobblemon("pikachu"),
            aspects = emptySet(),
            presets = emptyList(),
            positionType = "grounded",
            bucket = "common",
            minLevel = 5,
            maxLevel = 7,
            weight = 1.0,
            condition = SpawnCondition.ANY,
            anticondition = null,
            weightMultipliers = listOf(
                SpawnWeightMultiplier(4.0, SpawnCondition(isThundering = true)),
            ),
        )
        val syntheticRegistry = SpawnRegistry.of(
            entries = listOf(synthetic),
            buckets = mapOf("common" to 94.0, "rare" to 0.5),
        )
        val pick = SpawnSelector.choose(syntheticRegistry, context(), Random(1))
        assertNotNull(pick)
        assertEquals("test-spawn", pick!!.entry.id)
        assertTrue(pick.level in 5..7)
        assertEquals(
            4.0,
            SpawnSelector.eligible(syntheticRegistry, context(isThundering = true)).single().effectiveWeight,
            0.001,
        )
        assertNull(
            SpawnSelector.choose(syntheticRegistry, context(positionType = "submerged"), Random(1)),
        )
        val rareOnly = SpawnRegistry.of(
            entries = listOf(synthetic),
            buckets = mapOf("rare" to 1.0),
        )
        assertNull(
            SpawnSelector.choose(rareOnly, context(), Random(1)),
            "A spawn whose bucket has no configured weight must not be selected",
        )
    }

    @Test
    fun `fishing spawns keep lure level sky and multiplier conditions`() {
        assertTrue(registry.parseErrors.isEmpty(), "Unexpected spawn parse errors: ${registry.parseErrors.take(5)}")
        assertEquals(0, registry.unhandledConditionKeys.size, "Unhandled condition keys: ${registry.unhandledConditionKeys}")
        val krabby3 = registry.entries.firstOrNull { it.id == "krabby-3" }
        assertNotNull(krabby3, "krabby-3 fishing spawn must load")
        assertEquals("fishing", krabby3!!.positionType)
        assertEquals(1, krabby3.weightMultipliers.size)
        assertEquals(0.6, krabby3.weightMultipliers.single().multiplier, 0.0001)
        assertTrue(registry.entries.any { it.positionType == "seafloor" })

        val sunny = context(
            positionType = "fishing",
            biomeMatches = { it == "#cobblemon:is_coast" },
            isFishing = true,
            canSeeSky = true,
            lureLevel = 1,
        )
        assertTrue(SpawnSelector.conditionsMatch(krabby3, registry, sunny))
        assertEquals(90.0 * 0.6, krabby3.effectiveWeight(sunny), 0.001)
        assertEquals(90.0, krabby3.effectiveWeight(sunny.copy(lureLevel = 2)), 0.001)
        assertFalse(SpawnSelector.conditionsMatch(krabby3, registry, sunny.copy(canSeeSky = false)))

        val krabby4 = registry.entries.first { it.id == "krabby-4" }
        val dark = sunny.copy(canSeeSky = false, skyLight = 10)
        assertTrue(SpawnSelector.conditionsMatch(krabby4, registry, dark))
        assertFalse(SpawnSelector.conditionsMatch(krabby4, registry, sunny))
        assertFalse(SpawnSelector.conditionsMatch(krabby3, registry, dark))
    }

    @Test
    fun `unhandled condition keys are recorded instead of silently dropped`() {
        val parsed = SpawnCondition.parse(
            com.google.gson.JsonParser.parseString(
                """{"biomes":["#cobblemon:is_forest"],"minWidth":2,"customRule":true}"""
            ).asJsonObject
        )
        assertNotNull(parsed)
        assertTrue(parsed!!.unhandledKeys.containsAll(setOf("minWidth", "customRule")))
        assertFalse(parsed.unhandledKeys.contains("biomes"))
        assertFalse(parsed.isUnconstrained)
        assertTrue(SpawnCondition.ANY.isUnconstrained)
    }
}
