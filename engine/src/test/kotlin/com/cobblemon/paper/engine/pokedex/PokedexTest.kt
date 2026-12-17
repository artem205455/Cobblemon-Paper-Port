package com.cobblemon.paper.engine.pokedex

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

class PokedexTest {
    companion object {
        private lateinit var pokedex: PokedexRegistry
        private lateinit var species: SpeciesRegistry

        @JvmStatic
        @BeforeAll
        fun load() {
            pokedex = PokedexRegistry.loadFromClasspath()
            species = SpeciesRegistry.loadFromClasspath()
        }
    }

    @Test
    fun `original dexes and entries load`() {
        assertTrue(pokedex.dexCount >= 10, "Expected all regional dexes, found ${pokedex.dexCount}")
        assertTrue(pokedex.entryCount >= 1000, "Expected all dex entries, found ${pokedex.entryCount}")
        val kanto = pokedex.getDex("cobblemon:kanto")
        assertNotNull(kanto)
        assertTrue(kanto!!.entries.any { it.path == "pikachu" })
        assertTrue(pokedex.getDex("cobblemon:national") != null)
        val entry = pokedex.entryFor(Identifier.cobblemon("pikachu"))
        assertNotNull(entry)
        assertEquals("Normal", entry!!.forms.first().displayForm)
        assertTrue(entry.forms.any { it.displayForm == "Gmax" })
        assertNull(pokedex.entryFor(Identifier.cobblemon("missingno")))
    }

    @Test
    fun `seen and caught progress is monotonic`() {
        val progress = PokedexProgress(UUID.randomUUID())
        val pikachu = PokemonFactory.create(species.require("pikachu"), level = 10, random = Random(1))
        val key = PokedexKey.of(pikachu)

        assertTrue(progress.recordSeen(pikachu))
        assertFalse(progress.recordSeen(pikachu), "Seeing a Pokémon twice must not report a change")
        assertTrue(progress.isSeen(key))
        assertFalse(progress.isCaught(key))
        assertEquals(1, progress.seenCount())
        assertEquals(0, progress.caughtCount())

        assertTrue(progress.recordCaught(pikachu))
        assertTrue(progress.recordCaught(pikachu) == false)
        assertTrue(progress.isSeen(key))
        assertTrue(progress.isCaught(key))
        assertEquals(1, progress.seenCount())
        assertEquals(1, progress.caughtCount())

        val eevee = PokedexKey(Identifier.cobblemon("eevee"))
        assertTrue(
            progress.merge(listOf(PokedexProgress.Record(eevee, seen = false, caught = true))),
            "Merging a caught record must record it as seen too",
        )
        assertTrue(progress.isSeen(eevee))
        assertTrue(progress.isCaught(eevee))
        assertFalse(
            progress.merge(listOf(PokedexProgress.Record(eevee, seen = true, caught = true))),
        )
    }

    @Test
    fun `dex forms unlock only for their caught forms`() {
        val entry = pokedex.entryFor(Identifier.cobblemon("pikachu"))!!
        val gmaxIndex = entry.forms.indexOfFirst { it.displayForm.equals("Gmax", true) }
        assertTrue(gmaxIndex > 0, "Pikachu must have a Gmax display form")
        val progress = PokedexProgress(UUID.randomUUID())
        val pikachu = species.require("pikachu")
        val normal = PokemonFactory.create(pikachu, level = 5, random = Random(1))

        progress.recordSeen(normal)
        assertTrue(entry.isUnlocked(progress, 0, caught = false))
        assertFalse(entry.isUnlocked(progress, 0, caught = true))
        assertFalse(entry.isUnlocked(progress, gmaxIndex, caught = true))

        progress.recordCaught(normal)
        assertTrue(entry.isUnlocked(progress, 0, caught = true))
        assertFalse(entry.isUnlocked(progress, gmaxIndex, caught = true))

        val gmax = PokemonFactory.create(
            pikachu,
            level = 50,
            form = pikachu.getFormOrThrow("Gmax"),
            random = Random(1),
        )
        progress.recordCaught(gmax)
        assertTrue(entry.isUnlocked(progress, gmaxIndex, caught = true))
        assertTrue(entry.isUnlocked(progress, 0, caught = true))
    }
}
