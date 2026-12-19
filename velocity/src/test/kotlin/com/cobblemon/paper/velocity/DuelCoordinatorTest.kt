package com.cobblemon.paper.velocity

import com.cobblemon.paper.duel.protocol.DuelProtocol
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class DuelCoordinatorTest {
    private class FakeVelocity {
        val players = linkedMapOf<UUID, DuelPlayerInfo>()
        val messages = mutableListOf<Pair<UUID, String>>()
        val connections = mutableListOf<UUID>()
        val forwarded = mutableListOf<Pair<UUID, ByteArray>>()
        val currentServers = mutableMapOf<UUID, String>()
        var serverRegistered = true
        val coordinator: DuelCoordinator = DuelCoordinator(
            lookupPlayer = { players[it] },
            serverRegistered = { serverRegistered },
            currentServerName = { currentServers[it] },
            connect = { uuid ->
                connections.add(uuid)
                players.containsKey(uuid)
            },
            sendMessage = { uuid, text -> messages.add(uuid to text) },
            sendToCurrentServer = { uuid, data ->
                if (currentServers[uuid] == DuelCoordinator.DEFAULT_DUELS_SERVER &&
                    players.containsKey(uuid)
                ) {
                    forwarded.add(uuid to data)
                    true
                } else {
                    false
                }
            },
        )

        fun addPlayer(name: String): UUID {
            val uuid = UUID.randomUUID()
            players[uuid] = DuelPlayerInfo(uuid, name)
            currentServers[uuid] = "Main"
            return uuid
        }

        fun completeConnect(uuid: UUID) {
            currentServers[uuid] = DuelCoordinator.DEFAULT_DUELS_SERVER
            coordinator.onServerConnected(uuid)
        }

        fun messagesFor(uuid: UUID): List<String> =
            messages.filter { it.first == uuid }.map { it.second }
    }

    private fun request(
        requester: UUID,
        target: UUID,
        selectedJson: String = """{"uuid":"$requester","species":"cobblemon:pikachu"}""",
        summary: String = "Pikachu Lv.25",
        targetSelectedJson: String = """{"uuid":"$target","species":"cobblemon:bulbasaur"}""",
        targetSummary: String = "Bulbasaur Lv.20",
        requestId: String = UUID.randomUUID().toString(),
    ) = DuelProtocol.DuelMessage(
        type = DuelProtocol.Type.REQUEST,
        requestId = requestId,
        requesterId = requester,
        requesterName = "Ash",
        targetId = target,
        targetName = "Misty",
        selectedSlotType = "party",
        selectedSlot = 0,
        selectedPokemonJson = selectedJson,
        selectedSummary = summary,
        targetSelectedSlotType = "party",
        targetSelectedSlot = 1,
        targetSelectedPokemonJson = targetSelectedJson,
        targetSelectedSummary = targetSummary,
    )

    @Test
    fun `duel request redirects both players and forwards start data after both connect`() {
        val fake = FakeVelocity()
        val requester = fake.addPlayer("Ash")
        val target = fake.addPlayer("Misty")
        val message = request(requester, target)

        assertTrue(fake.coordinator.handleRequest(message, requester))
        assertEquals(listOf(requester, target), fake.connections)
        assertTrue(fake.forwarded.isEmpty())
        assertTrue(fake.messagesFor(requester).any { it.contains("Teleporting to Duels") })
        assertTrue(fake.messagesFor(target).any { it.contains("challenged you to a duel") })
        assertTrue(fake.messagesFor(target).any { it.contains("Bulbasaur Lv.20") })

        fake.completeConnect(requester)
        assertTrue(fake.forwarded.isEmpty())
        fake.completeConnect(target)

        assertEquals(1, fake.forwarded.size)
        assertEquals(requester, fake.forwarded.single().first)
        val start = DuelProtocol.decode(fake.forwarded.single().second)
        assertEquals(DuelProtocol.Type.START, start.type)
        assertEquals(message.requestId, start.requestId)
        assertEquals(message.selectedPokemonJson, start.selectedPokemonJson)
        assertEquals(message.selectedSummary, start.selectedSummary)
        assertEquals(message.targetSelectedSlotType, start.targetSelectedSlotType)
        assertEquals(message.targetSelectedSlot, start.targetSelectedSlot)
        assertEquals(message.targetSelectedPokemonJson, start.targetSelectedPokemonJson)
        assertEquals(message.targetSelectedSummary, start.targetSelectedSummary)
        assertEquals(0, fake.coordinator.pendingCount())
    }

    @Test
    fun `target already on Duels receives data as soon as requester connects`() {
        val fake = FakeVelocity()
        val requester = fake.addPlayer("Ash")
        val target = fake.addPlayer("Misty")
        fake.currentServers[target] = DuelCoordinator.DEFAULT_DUELS_SERVER

        assertTrue(fake.coordinator.handleRequest(request(requester, target), requester))
        assertEquals(listOf(requester), fake.connections)
        assertTrue(fake.forwarded.isEmpty())
        fake.completeConnect(requester)

        assertEquals(1, fake.forwarded.size)
        val start = DuelProtocol.decode(fake.forwarded.single().second)
        assertEquals(DuelProtocol.Type.START, start.type)
        assertTrue(start.targetSelectedPokemonJson.contains("bulbasaur"))
        assertEquals(0, fake.coordinator.pendingCount())
    }

    @Test
    fun `requests are rejected when Duels is missing or the source is spoofed`() {
        val fake = FakeVelocity()
        val requester = fake.addPlayer("Ash")
        val target = fake.addPlayer("Misty")
        fake.serverRegistered = false
        assertFalse(fake.coordinator.handleRequest(request(requester, target), requester))
        assertTrue(fake.connections.isEmpty())
        assertTrue(fake.messagesFor(requester).any { it.contains("not registered") })

        fake.serverRegistered = true
        assertFalse(fake.coordinator.handleRequest(request(requester, target), target))
        assertTrue(fake.connections.isEmpty())

        val missing = request(requester, UUID.randomUUID())
        assertFalse(fake.coordinator.handleRequest(missing, requester))
        assertTrue(fake.connections.isEmpty())
        assertTrue(fake.messagesFor(requester).any { it.contains("not online on Velocity") })
    }

    @Test
    fun `requests without both selected pokemon are rejected`() {
        val fake = FakeVelocity()
        val requester = fake.addPlayer("Ash")
        val target = fake.addPlayer("Misty")

        assertFalse(
            fake.coordinator.handleRequest(
                request(requester, target, targetSelectedJson = " "),
                requester,
            ),
        )
        assertTrue(fake.messagesFor(requester).any { it.contains("invalid") })
        assertFalse(
            fake.coordinator.handleRequest(
                request(requester, target, targetSummary = " "),
                requester,
            ),
        )
        val badSlot = request(requester, target).copy(targetSelectedSlotType = "box")
        assertFalse(fake.coordinator.handleRequest(badSlot, requester))
        val badTargetSlot = request(requester, target).copy(targetSelectedSlot = 900)
        assertFalse(fake.coordinator.handleRequest(badTargetSlot, requester))
        assertTrue(fake.connections.isEmpty())
        assertTrue(fake.forwarded.isEmpty())
        assertEquals(0, fake.coordinator.pendingCount())
    }

    @Test
    fun `invalid pending states duplicate requests and self duels are rejected`() {
        val fake = FakeVelocity()
        val requester = fake.addPlayer("Ash")
        val target = fake.addPlayer("Misty")
        assertTrue(fake.coordinator.handleRequest(request(requester, target), requester))
        assertFalse(fake.coordinator.handleRequest(request(requester, target), requester))
        assertTrue(fake.messagesFor(requester).any { it.contains("already pending") })
        assertFalse(fake.coordinator.handleRequest(request(requester, requester), requester))
        assertTrue(fake.messagesFor(requester).any { it.contains("cannot duel yourself") })
    }

    @Test
    fun `duplicate requests after delivery do not forward another start`() {
        val fake = FakeVelocity()
        val requester = fake.addPlayer("Ash")
        val target = fake.addPlayer("Misty")
        val message = request(requester, target)
        assertTrue(fake.coordinator.handleRequest(message, requester))
        fake.completeConnect(requester)
        fake.completeConnect(target)
        assertEquals(1, fake.forwarded.size)
        assertEquals(2, fake.connections.size)

        assertFalse(fake.coordinator.handleRequest(message, requester))
        assertTrue(fake.messagesFor(requester).any { it.contains("already pending") })
        assertEquals(1, fake.forwarded.size)
        assertEquals(2, fake.connections.size)
        assertEquals(0, fake.coordinator.pendingCount())
    }

    @Test
    fun `disconnect cancels a pending duel and notifies the other player`() {
        val fake = FakeVelocity()
        val requester = fake.addPlayer("Ash")
        val target = fake.addPlayer("Misty")
        assertTrue(fake.coordinator.handleRequest(request(requester, target), requester))

        fake.coordinator.onDisconnect(requester)
        assertEquals(0, fake.coordinator.pendingCount())
        fake.completeConnect(target)
        assertTrue(fake.forwarded.isEmpty())
        assertTrue(fake.messagesFor(target).any { it.contains("Duel cancelled") })
    }

    @Test
    fun `duels command connects player directly to Duels`() {
        val fake = FakeVelocity()
        val player = fake.addPlayer("Ash")
        assertTrue(fake.coordinator.connectDirectly(player))
        assertEquals(listOf(player), fake.connections)
        fake.currentServers[player] = DuelCoordinator.DEFAULT_DUELS_SERVER
        assertTrue(fake.coordinator.connectDirectly(player))
        assertEquals(1, fake.connections.size)
        assertTrue(fake.messagesFor(player).any { it.contains("already connected") })

        fake.serverRegistered = false
        assertFalse(fake.coordinator.connectDirectly(player))
        assertTrue(fake.messagesFor(player).any { it.contains("not registered") })
    }
}
