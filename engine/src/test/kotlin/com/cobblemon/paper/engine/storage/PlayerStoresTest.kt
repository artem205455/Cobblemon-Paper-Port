package com.cobblemon.paper.engine.storage

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.experience.ExperienceGroup
import com.cobblemon.paper.engine.pokemon.Hitbox
import com.cobblemon.paper.engine.pokemon.Learnset
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.Stats
import com.google.gson.JsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class PlayerStoresTest {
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

    @Test
    fun `fresh stores have deterministic ids and zero revisions`() {
        val owner = UUID.randomUUID()
        val first = PlayerStores.fresh(owner)
        val second = PlayerStores.fresh(owner)

        assertEquals(0L, first.party.revision)
        assertEquals(0L, first.pc.revision)
        assertTrue(first.party.slots.isEmpty())
        assertTrue(first.pc.slots.isEmpty())
        assertEquals(StorageSizes.PARTY_SLOTS, first.party.capacity)
        assertEquals(StorageSizes.PC_SLOTS, first.pc.capacity)

        assertEquals(first.party.uuid, second.party.uuid)
        assertEquals(first.pc.uuid, second.pc.uuid)
        assertTrue(first.party.uuid != first.pc.uuid)
        assertEquals(StorageSizes.defaultStoreUuid(owner, StoreType.PARTY), first.party.uuid)
        assertEquals(StorageSizes.defaultStoreUuid(owner, StoreType.PC), first.pc.uuid)
    }

    @Test
    fun `slots are filled in order and overflow into the next store`() {
        val owner = UUID.randomUUID()
        var stores = PlayerStores.fresh(owner)
        val party = mutableListOf<Pokemon>()
        val pc = mutableListOf<Pokemon>()

        repeat(StorageSizes.PARTY_SLOTS + 2) { index ->
            val member = pokemon(index)
            val partySlot = stores.party.firstFreeSlot()
            if (partySlot != null) {
                stores = stores.withStore(stores.party.withSlot(partySlot, member))
                party.add(member)
            } else {
                val pcSlot = stores.pc.firstFreeSlot()
                assertNotNull(pcSlot)
                stores = stores.withStore(stores.pc.withSlot(pcSlot!!, member))
                pc.add(member)
            }
        }

        assertEquals(StorageSizes.PARTY_SLOTS, stores.party.slots.size)
        assertEquals(2, stores.pc.slots.size)
        assertSame(party.first(), stores.party.get(0))
        assertSame(party.last(), stores.party.get(StorageSizes.PARTY_SLOTS - 1))
        assertSame(pc[0], stores.pc.get(0))
        assertSame(pc[1], stores.pc.get(1))
        assertNull(stores.party.firstFreeSlot())
    }

    @Test
    fun `placing the same pokemon again moves it instead of duplicating it`() {
        val owner = UUID.randomUUID()
        val first = pokemon(1)
        val second = pokemon(2)
        val fresh = PlayerStores.fresh(owner)
        val filled = fresh
            .withStore(fresh.party.withSlot(0, first))
            .withStore(fresh.party.withSlot(0, first).withSlot(1, second))

        assertEquals(setOf(0, 1), filled.party.slots.keys)
        assertSame(first, filled.party.get(0))
        assertSame(second, filled.party.get(1))

        val moved = fresh.withStore(fresh.party.withSlot(3, second).withSlot(5, second))
        assertEquals(setOf(5), moved.party.slots.keys)
        assertSame(second, moved.party.get(5))
    }

    @Test
    fun `a pokemon cannot be in both party and pc`() {
        val owner = UUID.randomUUID()
        val member = pokemon(1)
        val fresh = PlayerStores.fresh(owner)
        val party = fresh.party.withSlot(0, member)
        val pc = fresh.pc.withSlot(0, member)

        val exception = assertThrows(IllegalArgumentException::class.java) {
            PlayerStores(owner, party, pc)
        }
        assertTrue(exception.message.orEmpty().contains("same Pokémon"))
    }

    @Test
    fun `slot indexes outside the capacity are rejected`() {
        val owner = UUID.randomUUID()
        val fresh = PlayerStores.fresh(owner)

        assertThrows(IllegalArgumentException::class.java) {
            fresh.party.withSlot(StorageSizes.PARTY_SLOTS, pokemon(1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PokemonStoreSnapshot(
                uuid = UUID.randomUUID(),
                owner = owner,
                type = StoreType.PARTY,
                position = "party",
                capacity = 2,
                slots = mapOf(2 to pokemon(1)),
            )
        }
    }

    @Test
    fun `store capacity must match its type`() {
        val owner = UUID.randomUUID()
        val fresh = PlayerStores.fresh(owner)
        val party = fresh.party.copy(revision = 4)

        assertEquals(4L, PlayerStores(owner, party, fresh.pc).party.revision)
        assertThrows(IllegalArgumentException::class.java) {
            PlayerStores(owner, party.copy(capacity = 1), fresh.pc)
        }
        assertThrows(IllegalArgumentException::class.java) {
            fresh.withStore(fresh.pc.copy(type = StoreType.PARTY))
        }
    }

    @Test
    fun `stored player stores rebase revisions without touching content`() {
        val owner = UUID.randomUUID()
        val savedPokemon = StoredPokemon(
            uuid = UUID.randomUUID(),
            species = Identifier.cobblemon("testmon"),
            form = "Normal",
            level = 10,
            payload = JsonObject(),
        )
        val base = StoredPlayerStores(
            owner = owner,
            party = StoredStore(
                uuid = StorageSizes.defaultStoreUuid(owner, StoreType.PARTY),
                owner = owner,
                type = StoreType.PARTY,
                position = "party",
                capacity = StorageSizes.PARTY_SLOTS,
                revision = 1,
                slots = mapOf(0 to savedPokemon),
            ),
            pc = StoredStore(
                uuid = StorageSizes.defaultStoreUuid(owner, StoreType.PC),
                owner = owner,
                type = StoreType.PC,
                position = "pc",
                capacity = StorageSizes.PC_SLOTS,
                revision = 3,
            ),
        )
        val saved = base.copy(
            party = base.party.copy(revision = 2),
            pc = base.pc.copy(revision = 4),
        )

        val rebased = base.rebaseRevisions(saved)

        assertEquals(2L, rebased.party.revision)
        assertEquals(4L, rebased.pc.revision)
        assertEquals(base.party.slots, rebased.party.slots)
        assertEquals(base.pc.slots, rebased.pc.slots)
    }
}
