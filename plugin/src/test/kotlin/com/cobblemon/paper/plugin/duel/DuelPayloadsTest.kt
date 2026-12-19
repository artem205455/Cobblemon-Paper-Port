package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.engine.battles.BattleMoveSetPreparer
import com.cobblemon.paper.engine.data.PokemonJsonCodec
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.storage.StoreType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.random.Random

class DuelPayloadsTest {
    private val species = SpeciesRegistry.loadFromClasspath()
    private val codec = PokemonJsonCodec(species)

    @Test
    fun `selected pokemon request keeps the canonical payload and summary`() {
        val owner = UUID.randomUUID()
        val target = UUID.randomUUID()
        val pikachu = PokemonFactory.create(species.require("pikachu"), level = 25, random = Random(1))
        BattleMoveSetPreparer.ensureMoves(pikachu)

        val message = DuelPayloads.createRequest(
            requestId = UUID.randomUUID(),
            requesterId = owner,
            requesterName = "Ash",
            targetId = target,
            targetName = "Misty",
            slotType = StoreType.PARTY,
            slot = 0,
            pokemon = pikachu,
            codec = codec,
        )

        assertEquals(DuelProtocol.Type.REQUEST, message.type)
        assertEquals("party", message.selectedSlotType)
        assertEquals(0, message.selectedSlot)
        assertTrue(message.selectedSummary.contains("Pikachu"))
        assertTrue(message.selectedSummary.contains("Lv.25"))
        assertTrue(message.selectedPokemonJson.contains("cobblemon:pikachu"))
        val roundTrip = DuelProtocol.decode(DuelProtocol.encode(message))
        assertEquals(message, roundTrip)

        val decoded = DuelPayloads.decodeSelected(roundTrip, codec)
        assertEquals(pikachu.uuid, decoded.uuid)
        assertEquals("pikachu", decoded.species.id.path)
        assertEquals(25, decoded.level)
        assertEquals(pikachu.moves.size, decoded.moves.size)
        assertEquals(pikachu.moves.first().move, decoded.moves.first().move)
    }

    @Test
    fun `PC selection preserves the global PC slot and rejects invalid payloads`() {
        val owner = UUID.randomUUID()
        val bulbasaur = PokemonFactory.create(species.require("bulbasaur"), level = 10, random = Random(2))
        BattleMoveSetPreparer.ensureMoves(bulbasaur)
        val message = DuelPayloads.createRequest(
            requestId = UUID.randomUUID(),
            requesterId = owner,
            requesterName = "Ash",
            targetId = UUID.randomUUID(),
            targetName = "Misty",
            slotType = StoreType.PC,
            slot = 899,
            pokemon = bulbasaur,
            codec = codec,
        )
        assertEquals("pc", message.selectedSlotType)
        assertEquals(899, message.selectedSlot)
        assertEquals("bulbasaur", DuelPayloads.decodeSelected(message, codec).species.id.path)

        assertThrows(IllegalArgumentException::class.java) {
            DuelPayloads.decodeSelected(message.copy(selectedPokemonJson = "not-json"), codec)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelPayloads.decodeSelected(message.copy(selectedPokemonJson = "[]"), codec)
        }
    }
}
