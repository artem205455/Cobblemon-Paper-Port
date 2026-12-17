package com.cobblemon.paper.plugin.resource

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

class GeneratedResourcePackTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `generated pack contains own models textures and metadata`() {
        val output = tempDir.resolve("pack.zip")
        val pack = GeneratedResourcePack.generateForItems(
            output,
            listOf("tm_thunderbolt", "cheri_berry", "helix_fossil", "poke_rod", "potion"),
        )
        assertEquals(5, pack.items.size)
        assertTrue(Files.isRegularFile(output))
        assertEquals(40, pack.sha1.length)
        assertEquals(1 + 5 * 2, pack.fileCount)

        ZipFile(output.toFile()).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertTrue("pack.mcmeta" in names)
            assertTrue("assets/cobblemonpaper/models/item/tm_thunderbolt.json" in names)
            assertTrue("assets/cobblemonpaper/textures/item/cheri_berry.png" in names)
            assertEquals(pack.fileCount, names.size)

            val model = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/models/item/tm_thunderbolt.json"),
            ).readBytes().toString(Charsets.UTF_8)
            assertTrue(model.contains("cobblemonpaper:item/tm_thunderbolt"))
            assertTrue(model.contains("minecraft:item/generated"))

            val png = zip.getInputStream(
                zip.getEntry("assets/cobblemonpaper/textures/item/cheri_berry.png"),
            ).readBytes()
            assertArrayEquals(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47),
                png.copyOfRange(0, 4),
            )
            assertTrue(png.size > 50)

            val meta = zip.getInputStream(zip.getEntry("pack.mcmeta")).readBytes().toString(Charsets.UTF_8)
            assertTrue(meta.contains("Cobblemon Paper Port generated item pack"))
        }
    }

    @Test
    fun `generated pack is deterministic and contains no original cobblemon assets`() {
        val first = GeneratedResourcePack.generateForItems(
            tempDir.resolve("first.zip"),
            listOf("cheri_berry", "poke_rod"),
        )
        val second = GeneratedResourcePack.generateForItems(
            tempDir.resolve("second.zip"),
            listOf("cheri_berry", "poke_rod"),
        )
        assertEquals(first.sha1, second.sha1)

        ZipFile(tempDir.resolve("first.zip").toFile()).use { zip ->
            for (entry in zip.entries()) {
                val name = entry.name.lowercase()
                assertFalse(name.contains("assets/cobblemon/"), "Original Cobblemon asset found: $name")
                assertFalse(name.endsWith(".ogg"), "Sound asset found: $name")
                assertFalse(name.endsWith(".geo.json"), "Original model found: $name")
                assertFalse(name.endsWith(".animation.json"), "Original animation found: $name")
            }
        }

        val all = GeneratedResourcePack.generate(tempDir.resolve("all.zip"))
        assertTrue(all.items.size > 500, "Expected all game items, found ${all.items.size}")
        assertTrue(all.fileCount > 1000, "Expected model and texture entries, found ${all.fileCount}")
    }
}
