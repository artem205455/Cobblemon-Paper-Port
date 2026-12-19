package com.cobblemon.paper.velocity

import com.cobblemon.paper.duel.protocol.DuelProtocol
import java.util.UUID

/** Minimal player info used by the coordinator; keeps the routing logic testable without Velocity. */
data class DuelPlayerInfo(val uuid: UUID, val name: String)

/**
 * Routes `/duel` requests between Paper servers. A request arrives from the
 * main Paper server after both players confirmed their Pokémon and the shared
 * countdown finished; Velocity validates both selections, redirects both
 * players to the registered Duels server and forwards a START message with both
 * selected Pokémon payloads once both players are connected there. Duplicate
 * requests and duplicate deliveries are rejected, and a disconnect cancels a
 * pending duel. The coordinator has no Velocity API dependency so it can be
 * unit tested with fake callbacks.
 */
class DuelCoordinator(
    private val duelsServer: String = DEFAULT_DUELS_SERVER,
    private val lookupPlayer: (UUID) -> DuelPlayerInfo?,
    private val serverRegistered: () -> Boolean,
    private val currentServerName: (UUID) -> String?,
    private val connect: (UUID) -> Boolean,
    private val sendMessage: (UUID, String) -> Unit,
    private val sendToCurrentServer: (UUID, ByteArray) -> Boolean,
) {
    private data class PendingDuel(
        val message: DuelProtocol.DuelMessage,
        val arrived: MutableSet<UUID> = linkedSetOf(),
        var delivered: Boolean = false,
    )

    private val pendingByRequest = linkedMapOf<String, PendingDuel>()
    private val pendingByPlayer = hashMapOf<UUID, String>()
    private val deliveredRequests = linkedSetOf<String>()

    /**
     * Handles a validated duel request from [sourcePlayerId]. Returns true only
     * when both players were sent to the Duels server.
     */
    @Synchronized
    fun handleRequest(message: DuelProtocol.DuelMessage, sourcePlayerId: UUID): Boolean {
        if (message.type != DuelProtocol.Type.REQUEST) return false
        if (message.requesterId != sourcePlayerId) return false
        val requester = lookupPlayer(message.requesterId)
        if (requester == null) {
            sendMessage(message.requesterId, "Your player connection was not found.")
            return false
        }
        val target = lookupPlayer(message.targetId)
        if (target == null) {
            sendMessage(requester.uuid, "Player '${message.targetName}' is not online on Velocity.")
            return false
        }
        if (requester.uuid == target.uuid) {
            sendMessage(requester.uuid, "You cannot duel yourself.")
            return false
        }
        val invalid = try {
            DuelProtocol.validate(message)
            null
        } catch (e: RuntimeException) {
            e.message ?: "invalid duel message"
        }
        if (invalid != null) {
            sendMessage(requester.uuid, "The duel request is invalid: $invalid")
            return false
        }
        if (!serverRegistered()) {
            sendMessage(requester.uuid, "Duels server '$duelsServer' is not registered on Velocity.")
            return false
        }
        if (pendingByRequest.containsKey(message.requestId) ||
            pendingByPlayer.containsKey(requester.uuid) ||
            pendingByPlayer.containsKey(target.uuid) ||
            deliveredRequests.contains(message.requestId)
        ) {
            sendMessage(requester.uuid, "A duel request is already pending for one of the players.")
            return false
        }

        val pending = PendingDuel(message)
        pendingByRequest[message.requestId] = pending
        pendingByPlayer[requester.uuid] = message.requestId
        pendingByPlayer[target.uuid] = message.requestId

        sendMessage(requester.uuid, "Duel against ${target.name} accepted. Teleporting to $duelsServer...")
        sendMessage(
            target.uuid,
            "${requester.name} challenged you to a duel with ${message.selectedSummary} " +
                "vs ${message.targetSelectedSummary}! Teleporting to $duelsServer...",
        )

        if (isOnDuels(requester.uuid)) pending.arrived.add(requester.uuid)
        if (isOnDuels(target.uuid)) pending.arrived.add(target.uuid)

        val requesterStarted = pending.arrived.contains(requester.uuid) || connect(requester.uuid)
        val targetStarted = pending.arrived.contains(target.uuid) || connect(target.uuid)
        if (!requesterStarted || !targetStarted) {
            cancelPending(pending, "Could not connect both players to $duelsServer.")
            return false
        }
        deliverIfReady(pending)
        return true
    }

    /** Called after a player successfully switches to a backend server. */
    @Synchronized
    fun onServerConnected(playerId: UUID): Boolean {
        val requestId = pendingByPlayer[playerId] ?: return false
        val pending = pendingByRequest[requestId] ?: return false
        if (!isOnDuels(playerId)) return false
        pending.arrived.add(playerId)
        deliverIfReady(pending)
        return true
    }

    /** Cancels a pending duel if one of its players disconnects. */
    @Synchronized
    fun onDisconnect(playerId: UUID) {
        val requestId = pendingByPlayer[playerId] ?: return
        val pending = pendingByRequest[requestId] ?: return
        val other = if (playerId == pending.message.requesterId) {
            pending.message.targetId
        } else {
            pending.message.requesterId
        }
        removePending(pending)
        sendMessage(other, "Duel cancelled: opponent disconnected.")
    }

    /** Handles the proxy `/duels` command by sending the player to the Duels server. */
    @Synchronized
    fun connectDirectly(playerId: UUID): Boolean {
        val player = lookupPlayer(playerId)
        if (player == null) {
            sendMessage(playerId, "Your player connection was not found.")
            return false
        }
        if (!serverRegistered()) {
            sendMessage(playerId, "Duels server '$duelsServer' is not registered on Velocity.")
            return false
        }
        if (isOnDuels(playerId)) {
            sendMessage(playerId, "You are already connected to $duelsServer.")
            return true
        }
        if (!connect(playerId)) {
            sendMessage(playerId, "Could not connect you to $duelsServer.")
            return false
        }
        return true
    }

    @Synchronized
    fun pendingCount(): Int = pendingByRequest.size

    private fun isOnDuels(playerId: UUID): Boolean =
        currentServerName(playerId)?.equals(duelsServer, ignoreCase = true) == true

    private fun deliverIfReady(pending: PendingDuel) {
        if (pending.delivered) return
        val message = pending.message
        if (!pending.arrived.contains(message.requesterId) ||
            !pending.arrived.contains(message.targetId)
        ) {
            return
        }
        val start = message.copy(type = DuelProtocol.Type.START)
        val payload = try {
            DuelProtocol.encode(start)
        } catch (e: RuntimeException) {
            removePending(pending)
            sendMessage(message.requesterId, "Could not encode the duel data: ${e.message}")
            sendMessage(message.targetId, "Could not encode the duel data: ${e.message}")
            return
        }
        val delivered = sendToCurrentServer(message.requesterId, payload) ||
            sendToCurrentServer(message.targetId, payload)
        pending.delivered = true
        removePending(pending)
        if (delivered) {
            rememberDelivered(message.requestId)
        } else {
            sendMessage(message.requesterId, "Could not deliver the duel data to $duelsServer.")
            sendMessage(message.targetId, "Could not deliver the duel data to $duelsServer.")
        }
    }

    private fun rememberDelivered(requestId: String) {
        deliveredRequests.add(requestId)
        while (deliveredRequests.size > MAX_REMEMBERED_DELIVERIES) {
            val iterator = deliveredRequests.iterator()
            iterator.next()
            iterator.remove()
        }
    }

    private fun cancelPending(pending: PendingDuel, reason: String) {
        removePending(pending)
        sendMessage(pending.message.requesterId, reason)
        sendMessage(pending.message.targetId, reason)
    }

    private fun removePending(pending: PendingDuel) {
        pendingByRequest.remove(pending.message.requestId)
        if (pendingByPlayer[pending.message.requesterId] == pending.message.requestId) {
            pendingByPlayer.remove(pending.message.requesterId)
        }
        if (pendingByPlayer[pending.message.targetId] == pending.message.requestId) {
            pendingByPlayer.remove(pending.message.targetId)
        }
    }

    companion object {
        const val DEFAULT_DUELS_SERVER = "Duels"
        private const val MAX_REMEMBERED_DELIVERIES = 512
    }
}
