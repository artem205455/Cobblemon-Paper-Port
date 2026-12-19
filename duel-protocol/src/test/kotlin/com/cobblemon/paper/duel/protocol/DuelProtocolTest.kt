package com.cobblemon.paper.duel.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class DuelProtocolTest {
    private val requester = UUID.fromString("00000001-0002-0003-0004-000500000006")
    private val target = UUID.fromString("11111111-2222-3333-4444-555555555555")

    private fun message(
        type: DuelProtocol.Type = DuelProtocol.Type.REQUEST,
        slotType: String = "party",
        slot: Int = 2,
        targetSlotType: String = "pc",
        targetSlot: Int = 899,
    ) = DuelProtocol.DuelMessage(
        type = type,
        requestId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
        requesterId = requester,
        requesterName = "Ash",
        targetId = target,
        targetName = "Misty",
        selectedSlotType = slotType,
        selectedSlot = slot,
        selectedPokemonJson = """{"uuid":"$requester","species":"cobblemon:pikachu","nickname":"Chu"}""",
        selectedSummary = "Pikachu Lv.25",
        targetSelectedSlotType = targetSlotType,
        targetSelectedSlot = targetSlot,
        targetSelectedPokemonJson = """{"uuid":"$target","species":"cobblemon:bulbasaur","nickname":"Bulba"}""",
        targetSelectedSummary = "Bulbasaur Lv.20",
    )

    @Test
    fun `request and start messages round trip both selected pokemon through the binary wire format`() {
        val request = message()
        val decoded = DuelProtocol.decode(DuelProtocol.encode(request))
        assertEquals(request, decoded)
        assertEquals(DuelProtocol.Type.REQUEST, decoded.type)
        assertEquals("party", decoded.selectedSlotType)
        assertEquals("pc", decoded.targetSelectedSlotType)
        assertEquals(899, decoded.targetSelectedSlot)

        val start = message(
            type = DuelProtocol.Type.START,
            slotType = "pc",
            slot = 899,
            targetSlotType = "party",
            targetSlot = 5,
        )
        val decodedStart = DuelProtocol.decode(DuelProtocol.encode(start))
        assertEquals(start, decodedStart)
        assertEquals("pc", decodedStart.selectedSlotType)
        assertEquals(899, decodedStart.selectedSlot)
        assertEquals("party", decodedStart.targetSelectedSlotType)
        assertEquals(5, decodedStart.targetSelectedSlot)
        assertEquals(2, DuelProtocol.VERSION)
    }

    @Test
    fun `messages carry UTF-8 names and both selected pokemon payloads`() {
        val original = message().copy(
            requesterName = "Игрок",
            selectedPokemonJson = """{"species":"cobblemon:pikachu","name":"Пикачу"}""",
            selectedSummary = "Пикачу Lv.25",
            targetName = "Соперник",
            targetSelectedPokemonJson = """{"species":"cobblemon:bulbasaur","name":"Бульбазавр"}""",
            targetSelectedSummary = "Бульбазавр Lv.20",
        )
        val decoded = DuelProtocol.decode(DuelProtocol.encode(original))
        assertEquals("Игрок", decoded.requesterName)
        assertEquals("Пикачу Lv.25", decoded.selectedSummary)
        assertTrue(decoded.selectedPokemonJson.contains("Пикачу"))
        assertEquals("Соперник", decoded.targetName)
        assertEquals("Бульбазавр Lv.20", decoded.targetSelectedSummary)
        assertTrue(decoded.targetSelectedPokemonJson.contains("Бульбазавр"))

        val encoded = DuelProtocol.encode(original)
        assertTrue(encoded.size <= DuelProtocol.MAX_MESSAGE_BYTES)
        assertEquals(DuelProtocol.CHANNEL, "cobblemonpaper:duel")
    }

    @Test
    fun `invalid and truncated messages are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { DuelProtocol.decode(byteArrayOf()) }
        val encoded = DuelProtocol.encode(message())
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.decode(encoded.copyOf(encoded.size - 3))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.decode(byteArrayOf(0, 0, 0, 1, 0, 0, 0, 0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.decode(byteArrayOf(0, 0, 0, 2, 0, 0, 0, 0))
        }
    }

    @Test
    fun `message validation rejects bad slots identities and missing selections`() {
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message(slotType = "party", slot = 6))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message(slotType = "pc", slot = 900))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message(targetSlotType = "party", targetSlot = 6))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message(targetSlotType = "pc", targetSlot = 900))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message().copy(selectedSlotType = "other"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message().copy(targetSelectedSlotType = "other"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message().copy(selectedPokemonJson = " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message().copy(targetSelectedPokemonJson = " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message().copy(targetSelectedSummary = " "))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message().copy(selectedSummary = "x".repeat(257)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message().copy(targetId = requester))
        }
        assertThrows(IllegalArgumentException::class.java) {
            DuelProtocol.encode(message().copy(requestId = "not-a-uuid"))
        }
    }
}
