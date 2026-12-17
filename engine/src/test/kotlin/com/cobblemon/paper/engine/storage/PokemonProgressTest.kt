package com.cobblemon.paper.engine.storage

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokedex.PokedexKey
import com.cobblemon.paper.engine.pokedex.PokedexProgress
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.UUID

class PokemonProgressTest {
    companion object {
        private lateinit var species: SpeciesRegistry
        private lateinit var codec: PokemonJsonCodec

        @JvmStatic
        @BeforeAll
        fun load() {
            species = SpeciesRegistry.loadFromClasspath()
            codec = PokemonJsonCodec(species)
        }
    }

    @Test
    fun `pokedex progress payload round trips`() {
        val owner = UUID.randomUUID()
        val progress = PokedexProgress(owner)
        val key = PokedexKey(Identifier.cobblemon("pikachu"), "Normal")
        assertTrue(progress.record(key, caught = true))
        assertTrue(progress.record(PokedexKey(Identifier.cobblemon("eevee"), "Normal"), caught = false))

        val encoded = PokedexProgress.encode(progress)
        val decoded = PokedexProgress.decode(owner, encoded)

        assertEquals(owner, decoded.owner)
        assertEquals(progress.records(), decoded.records())
        assertTrue(decoded.isCaught(key))
        assertTrue(decoded.isSeen(PokedexKey(Identifier.cobblemon("eevee"))))
        assertEquals(encoded, PokedexProgress.encode(decoded))
        assertTrue(PokedexProgress.decode(owner, com.google.gson.JsonObject()).records().isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            PokedexProgress.decode(
                owner,
                com.google.gson.JsonParser.parseString("""{"records":[{"species":"bad space"}]}""").asJsonObject,
            )
        }
    }

    @Test
    fun `pc boxes default names wallpapers and rename`() {
        val boxes = PcBoxes.defaults()
        assertEquals(PcBoxes.BOX_COUNT, boxes.all().size)
        assertEquals("Box 1", boxes.get(0).name)
        assertEquals("default", boxes.get(0).wallpaper)

        val changed = boxes.withName(1, "  Favorites ").withWallpaper(1, "moon")
        assertEquals("Favorites", changed.get(1).name)
        assertEquals("moon", changed.get(1).wallpaper)
        assertEquals("Box 1", changed.get(0).name)
        assertThrows(IllegalArgumentException::class.java) { boxes.withName(0, " ") }
        assertThrows(IllegalArgumentException::class.java) { boxes.withName(PcBoxes.BOX_COUNT, "Out") }
        assertThrows(IllegalArgumentException::class.java) { boxes.withWallpaper(0, "not-a-wallpaper") }

        val encoded = PcBoxes.encode(changed)
        val decoded = PcBoxes.decode(encoded)
        assertEquals(changed, decoded)
        assertEquals("Favorites", decoded.get(1).name)
        assertEquals("moon", decoded.get(1).wallpaper)
        assertEquals(PcBoxes.defaults(), PcBoxes.decode(com.google.gson.JsonObject()))
    }

    @Test
    fun `player stores codec includes pokedex and pc boxes`() {
        val owner = UUID.randomUUID()
        val pokemon = com.cobblemon.paper.engine.pokemon.PokemonFactory.create(
            species.require("pikachu"),
            level = 10,
        )
        val fresh = PlayerStores.fresh(owner)
        var stores = fresh.withStore(fresh.party.withSlot(0, pokemon))
        stores.pokedex.recordCaught(pokemon)
        stores = stores.withPcBoxes(stores.pcBoxes.withName(2, "Team").withWallpaper(2, "forest"))
        stores.pokedex.revision = 4L
        stores.pcBoxes.revision = 6L

        val stored = codec.encodePlayerStores(stores)
        assertTrue(stored.pokedex.payload.has("records"))
        assertTrue(stored.pcBoxes.payload.has("boxes"))
        assertEquals(4L, stored.pokedex.revision)
        assertEquals(6L, stored.pcBoxes.revision)
        val decoded = codec.decodePlayerStores(stored)

        assertEquals(1, decoded.pokedex.caughtCount())
        assertTrue(decoded.pokedex.isCaught(PokedexKey.of(pokemon)))
        assertEquals(4L, decoded.pokedex.revision)
        assertEquals(6L, decoded.pcBoxes.revision)
        assertEquals("Team", decoded.pcBoxes.get(2).name)
        assertEquals("forest", decoded.pcBoxes.get(2).wallpaper)
        assertEquals("Box 1", decoded.pcBoxes.get(0).name)
        assertEquals(pokemon.uuid, decoded.party.get(0)?.uuid)
        assertFalse(decoded.pcBoxes.get(3).name == "Team")
        assertEquals(stored, codec.encodePlayerStores(decoded))
        assertEquals(StorageSizes.PC_SLOTS, StorageSizes.PC_BOX_SIZE * StorageSizes.PC_BOX_COUNT)
        assertEquals(0, StorageSizes.pcBoxOf(29))
        assertEquals(1, StorageSizes.pcBoxOf(30))
        assertEquals(29, StorageSizes.pcSlotOf(899))
        assertEquals(899, StorageSizes.pcSlot(29, 29))
    }
}
