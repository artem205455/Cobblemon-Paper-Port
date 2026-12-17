package com.cobblemon.paper.plugin.session

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.experience.ExperienceGroup
import com.cobblemon.paper.engine.pokemon.Hitbox
import com.cobblemon.paper.engine.pokemon.Learnset
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.engine.storage.PlayerStores
import com.cobblemon.paper.engine.storage.StorageSizes
import com.cobblemon.paper.engine.storage.StoreType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class PlayerSessionTest {
    private fun species(id: String): Species = Species(
        id = Identifier.cobblemon(id),
        name = id,
        nationalPokedexNumber = 1,
        implemented = true,
        primaryType = Identifier.cobblemon("normal"),
        secondaryType = null,
        maleRatio = 0.5F,
        baseStats = Stats.PERMANENT.associateWith { 50 },
        evYield = emptyMap(),
        baseExperienceYield = 64,
        experienceGroup = ExperienceGroup.MEDIUM_FAST,
        catchRate = 45,
        eggCycles = 20,
        baseFriendship = 70,
        baseScale = 1F,
        height = 1F,
        weight = 1F,
        hitbox = Hitbox(),
        abilities = emptyList(),
        moves = Learnset(),
        eggGroups = emptySet(),
        labels = emptySet(),
        pokedex = emptyList(),
        aspects = emptySet(),
    )

    private fun pokemon(index: Int): Pokemon =
        PokemonFactory.create(species("testmon$index"), level = 10)

    private fun freshSession(): PlayerSession {
        val session = PlayerSession(UUID.randomUUID(), "Tester")
        session.stores = PlayerStores.fresh(session.uuid)
        return session
    }

    @Test
    fun `place fills the party before the pc`() {
        val session = freshSession()
        val placed = (0 until 8).map { session.place(pokemon(it)) }

        assertEquals(StoreType.PARTY, placed[0]?.type)
        assertEquals(0, placed[0]?.slot)
        assertEquals(StoreType.PARTY, placed[5]?.type)
        assertEquals(5, placed[5]?.slot)
        assertEquals(StoreType.PC, placed[6]?.type)
        assertEquals(0, placed[6]?.slot)
        assertEquals(StoreType.PC, placed[7]?.type)
        assertEquals(1, placed[7]?.slot)
        assertEquals(6, session.stores?.party?.slots?.size)
        assertEquals(2, session.stores?.pc?.slots?.size)
        assertEquals(8L, session.mutationVersion)
    }

    @Test
    fun `move swaps within a store and across stores`() {
        val session = freshSession()
        repeat(7) { session.place(pokemon(it)) }
        val stores = session.stores
        assertNotNull(stores)
        val partyZero = stores!!.party.get(0)
        val pcZero = stores.pc.get(0)
        assertNotNull(partyZero)
        assertNotNull(pcZero)

        assertTrue(session.move(StoreType.PARTY, 0, StoreType.PC, 0))
        assertSame(pcZero, session.stores?.party?.get(0))
        assertSame(partyZero, session.stores?.pc?.get(0))

        val partyThree = session.stores?.party?.get(3)
        assertNotNull(partyThree)
        assertTrue(session.move(StoreType.PARTY, 3, StoreType.PC, 5))
        assertNull(session.stores?.party?.get(3))
        assertSame(partyThree, session.stores?.pc?.get(5))
        assertTrue(session.dirty)

        val unchanged = session.stores
        assertFalse(session.move(StoreType.PARTY, 2, StoreType.PC, StorageSizes.PC_SLOTS))
        assertSame(unchanged, session.stores)
        assertFalse(session.move(StoreType.PARTY, 3, StoreType.PC, 4))
        assertSame(unchanged, session.stores)
    }

    @Test
    fun `move to first free moves between stores`() {
        val session = freshSession()
        repeat(6) { session.place(pokemon(it)) }
        val partyZero = session.stores?.party?.get(0)
        assertNotNull(partyZero)

        val toPc = session.moveToFirstFree(StoreType.PARTY, 0, StoreType.PC)
        assertEquals(Placement(StoreType.PC, 0), toPc)
        assertNull(session.stores?.party?.get(0))
        assertSame(partyZero, session.stores?.pc?.get(0))

        val toParty = session.moveToFirstFree(StoreType.PC, 0, StoreType.PARTY)
        assertEquals(Placement(StoreType.PARTY, 0), toParty)
        assertSame(partyZero, session.stores?.party?.get(0))
        assertTrue(session.stores?.pc?.slots?.isEmpty() == true)

        repeat(StorageSizes.PC_SLOTS) { session.place(pokemon(100 + it)) }
        val fullBefore = session.stores
        assertNull(session.moveToFirstFree(StoreType.PARTY, 0, StoreType.PC))
        assertSame(fullBefore, session.stores)
    }

    @Test
    fun `invalid move leaves stores unchanged`() {
        val session = freshSession()
        val before = session.stores

        assertFalse(session.move(StoreType.PARTY, 0, StoreType.PC, 0))
        assertFalse(session.move(StoreType.PARTY, 0, StoreType.PC, 30))
        assertFalse(session.move(StoreType.PC, StorageSizes.PC_SLOTS, StoreType.PARTY, 0))
        assertNull(session.moveToFirstFree(StoreType.PARTY, 0, StoreType.PC))
        assertSame(before, session.stores)
        assertFalse(session.dirty)
    }
}
