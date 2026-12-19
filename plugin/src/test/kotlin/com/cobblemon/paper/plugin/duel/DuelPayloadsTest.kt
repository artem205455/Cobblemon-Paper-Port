package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.duel.state.DuelPhase
import com.cobblemon.paper.duel.state.DuelSelection
import com.cobblemon.paper.duel.state.DuelStateMachine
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

    private fun pokemon(speciesId: String, level: Int, seed: Int) =
        PokemonFactory.create(species.require(speciesId), level = level, random = Random(seed)).also {
            BattleMoveSetPreparer.ensureMoves(it)
        }

    @Test
    fun `request carries both selected pokemon payloads and summaries`() {
        val owner = UUID.randomUUID()
        val target = UUID.randomUUID()
        val pikachu = pokemon("pikachu", 25, 1)
        val bulbasaur = pokemon("bulbasaur", 20, 2)

        val message = DuelPayloads.createRequest(
            requestId = UUID.randomUUID(),
            requesterId = owner,
            requesterName = "Ash",
            targetId = target,
            targetName = "Misty",
            requester = DuelPayloads.selection(StoreType.PARTY, 0, pikachu),
            target = DuelPayloads.selection(StoreType.PC, 899, bulbasaur),
            codec = codec,
        )

        assertEquals(DuelProtocol.Type.REQUEST, message.type)
        assertEquals("party", message.selectedSlotType)
        assertEquals(0, message.selectedSlot)
        assertTrue(message.selectedSummary.contains("Pikachu"))
        assertTrue(message.selectedSummary.contains("Lv.25"))
        assertTrue(message.selectedPokemonJson.contains("cobblemon:pikachu"))
        assertEquals("pc", message.targetSelectedSlotType)
        assertEquals(899, message.targetSelectedSlot)
        assertTrue(message.targetSelectedSummary.contains("Bulbasaur"))
        assertTrue(message.targetSelectedSummary.contains("Lv.20"))
        assertTrue(message.targetSelectedPokemonJson.contains("cobblemon:bulbasaur"))

        val roundTrip = DuelProtocol.decode(DuelProtocol.encode(message))
        assertEquals(message, roundTrip)
        val selections = DuelPayloads.decodeSelections(roundTrip, codec)
        assertEquals(pikachu.uuid, selections.first.uuid)
        assertEquals("pikachu", selections.first.species.id.path)
        assertEquals(25, selections.first.level)
        assertEquals(pikachu.moves.size, selections.first.moves.size)
        assertEquals(bulbasaur.uuid, selections.second.uuid)
        assertEquals("bulbasaur", selections.second.species.id.path)
        assertEquals(20, selections.second.level)
        assertEquals(bulbasaur.moves.size, selections.second.moves.size)
    }

    @Test
    fun `PC selection preserves the global slot and rejects invalid payloads`() {
        val owner = UUID.randomUUID()
        val bulbasaur = pokemon("bulbasaur", 10, 2)
        val pikachu = pokemon("pikachu", 10, 3)
        val message = DuelPayloads.createRequest(
            requestId = UUID.randomUUID(),
            requesterId = owner,
            requesterName = "Ash",
            targetId = UUID.randomUUID(),
            targetName = "Misty",
            requester = DuelPayloads.selection(StoreType.PC, 899, bulbasaur),
            target = DuelPayloads.selection(StoreType.PARTY, 1, pikachu),
            codec = codec,
        )
        assertEquals("pc", message.selectedSlotType)
        assertEquals(899, message.selectedSlot)
        assertEquals("party", message.targetSelectedSlotType)
        assertEquals(1, message.targetSelectedSlot)
        assertEquals("bulbasaur", DuelPayloads.decodeSelected(message, codec).species.id.path)
        assertEquals("pikachu", DuelPayloads.decodeTargetSelected(message, codec).species.id.path)

        assertThrows(IllegalArgumentException::class.java) {
            DuelPayloads.decodeSelected(message.copy(selectedPokemonJson = "not-json"), codec)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelPayloads.decodeSelected(message.copy(selectedPokemonJson = "[]"), codec)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelPayloads.decodeTargetSelected(message.copy(targetSelectedPokemonJson = "not-json"), codec)
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelPayloads.decodeTargetSelected(message.copy(targetSelectedPokemonJson = "[]"), codec)
        }
    }

    @Test
    fun `state machine produces the final request with both locked choices`() {
        val owner = UUID.randomUUID()
        val target = UUID.randomUUID()
        val pikachu = pokemon("pikachu", 30, 4)
        val bulbasaur = pokemon("bulbasaur", 30, 5)
        val machine = DuelStateMachine()
        val invite = machine.invite(owner, "Ash", target, "Misty", now = 1_000L).session
            ?: error("invite failed")
        val selecting = machine.accept(invite.duelId, target, now = 2_000L).session
            ?: error("accept failed")
        assertEquals(DuelPhase.SELECTING, selecting.phase)

        val requesterSelection = DuelSelection("party", 0, codec.encode(pikachu).toString(), pikachu.describe())
        val targetSelection = DuelSelection("party", 2, codec.encode(bulbasaur).toString(), bulbasaur.describe())
        machine.highlightSelection(invite.duelId, owner, requesterSelection)
        val first = machine.confirmSelection(invite.duelId, owner, requesterSelection, now = 3_000L).session
            ?: error("first confirm failed")
        assertEquals(DuelPhase.SELECTING, first.phase)
        machine.highlightSelection(invite.duelId, target, targetSelection)
        val countdown = machine.confirmSelection(invite.duelId, target, targetSelection, now = 4_000L).session
            ?: error("second confirm failed")
        assertEquals(DuelPhase.COUNTDOWN, countdown.phase)

        val request = DuelPayloads.createRequest(countdown)
        val decoded = DuelProtocol.decode(DuelProtocol.encode(request))
        val selections = DuelPayloads.decodeSelections(decoded, codec)
        assertEquals(pikachu.uuid, selections.first.uuid)
        assertEquals(bulbasaur.uuid, selections.second.uuid)
        assertEquals("pikachu", selections.first.species.id.path)
        assertEquals("bulbasaur", selections.second.species.id.path)
    }
}
