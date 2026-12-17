package com.cobblemon.paper.engine.tags

import com.cobblemon.paper.engine.core.Identifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TagRegistryTest {
    private val registry: TagRegistry by lazy { TagRegistry.loadFromClasspath() }

    @Test
    fun `original tags load and resolve direct values`() {
        assertTrue(registry.size >= 450, "Expected all original tags, found ${registry.size}")
        assertEquals(
            "biome" to "evolution/regional/pikachu_kantobiome",
            TagRegistry.tagTypeAndName("worldgen/biome/evolution/regional/pikachu_kantobiome.json"),
        )
        assertEquals(
            "block" to "natural",
            TagRegistry.tagTypeAndName("block/natural.json"),
        )
        assertTrue(
            registry.matches(
                "block",
                "#cobblemon:natural",
                Identifier("minecraft", "moss_block"),
            ),
            "moss_block is listed directly in #cobblemon:natural",
        )
        assertFalse(
            registry.matches(
                "block",
                "#cobblemon:natural",
                Identifier("minecraft", "diamond_block"),
            ),
        )
    }

    @Test
    fun `tag references delegate to the external resolver`() {
        val jungle = Identifier("minecraft", "jungle")
        assertTrue(
            registry.matches(
                "biome",
                "#cobblemon:is_jungle",
                jungle,
                external = { type, tag, id -> type == "biome" && tag == "minecraft:is_jungle" && id == jungle },
            ),
            "#cobblemon:is_jungle includes #minecraft:is_jungle",
        )
        assertFalse(
            registry.matches(
                "biome",
                "#cobblemon:is_jungle",
                jungle,
                external = { _, _, _ -> false },
            ),
            "Without the Minecraft resolver the reference cannot match",
        )
        assertTrue(
            registry.matches(
                "block",
                "#cobblemon:natural",
                Identifier("minecraft", "stone"),
                external = { type, tag, _ -> type == "block" && tag == "minecraft:base_stone_overworld" },
            ),
        )
    }
}
