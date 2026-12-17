package com.cobblemon.paper.engine.pokedex

import com.cobblemon.paper.engine.core.Identifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PokedexTest {
    private val registry = PokedexRegistry.loadFromClasspath()
    private val service = PokedexService(registry)

    @Test
    fun `original dex registry loads every dex and kanto entries`() {
        assertEquals(12, registry.size)
        val kanto = registry.require(Identifier.cobblemon("kanto"))
        assertEquals(151, kanto.size)
        assertTrue(kanto.contains(Identifier.cobblemon("pikachu")))
        assertTrue(kanto.contains(Identifier.cobblemon("mew")))
        assertNotNull(registry.get("national"))
        assertTrue(registry.get("national")!!.size >= 1000)
        assertTrue(registry.forSpecies(Identifier.cobblemon("pikachu")).any { it.id == Identifier.cobblemon("kanto") })
        assertEquals(registry.all().map { it.sortOrder }, registry.all().map { it.sortOrder }.sorted())
        assertTrue(registry.all().map { it.sortOrder }.distinct().size > 1)
    }

    @Test
    fun `seen and caught progress is tracked per dex`() {
        val pokedex = PlayerPokedex()
        val pikachu = Identifier.cobblemon("pikachu")
        val charizard = Identifier.cobblemon("charizard")
        assertEquals(0, pokedex.seenCount())

        assertTrue(service.markSeen(pokedex, pikachu))
        assertFalse(service.markSeen(pokedex, pikachu))
        assertTrue(pokedex.isSeen(pikachu))
        assertFalse(pokedex.isCaught(pikachu))

        assertTrue(service.markCaught(pokedex, pikachu))
        assertFalse(service.markCaught(pokedex, pikachu))
        assertTrue(pokedex.isCaught(pikachu))
        service.markSeen(pokedex, charizard)

        val kanto = registry.require(Identifier.cobblemon("kanto"))
        val progress = service.progress(pokedex, kanto)
        assertEquals(2, progress.seen)
        assertEquals(1, progress.caught)
        assertEquals(151, progress.total)
        assertFalse(progress.complete)
        assertFalse(progress.isCaughtAll)
        assertEquals(2F / 151F, progress.fractionSeen, 0.0001F)
        assertEquals(12, service.allProgress(pokedex).size)
        assertEquals(1, service.caughtCount(pokedex))
    }

    @Test
    fun `player pokedex json round trips seen and caught sets`() {
        val pokedex = PlayerPokedex()
        service.markCaught(pokedex, Identifier.cobblemon("pikachu"))
        service.markSeen(pokedex, Identifier.cobblemon("bulbasaur"))
        val encoded = PlayerPokedexJsonCodec.encode(pokedex)
        val decoded = PlayerPokedexJsonCodec.decode(encoded)

        assertEquals(pokedex.seen(), decoded.seen())
        assertEquals(pokedex.caught(), decoded.caught())
        assertTrue(decoded.isCaught(Identifier.cobblemon("pikachu")))
        assertTrue(decoded.isSeen(Identifier.cobblemon("pikachu")))
        assertTrue(decoded.isSeen(Identifier.cobblemon("bulbasaur")))
        assertEquals(encoded, PlayerPokedexJsonCodec.encode(decoded))

        val caughtOnly = PlayerPokedex(caught = setOf(Identifier.cobblemon("eevee")))
        assertTrue(caughtOnly.isSeen(Identifier.cobblemon("eevee")))
        assertTrue(caughtOnly.isCaught(Identifier.cobblemon("eevee")))
    }
}
