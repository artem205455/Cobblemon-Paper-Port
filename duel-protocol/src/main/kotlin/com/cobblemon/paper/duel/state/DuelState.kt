package com.cobblemon.paper.duel.state

import java.util.Locale
import java.util.UUID

/** Lifecycle of one `/duel` request shared by the Paper server GUI flow. */
enum class DuelPhase {
    INVITED,
    SELECTING,
    COUNTDOWN,
    READY,
    REDIRECTING,
    CANCELLED,
}

/**
 * One player's Pokémon choice in the wire format used by [DuelProtocol]. Keeping
 * the same string fields lets the state machine stay free of engine classes and
 * build protocol messages without re-encoding the Pokémon.
 */
data class DuelSelection(
    val slotType: String,
    val slot: Int,
    val pokemonJson: String,
    val summary: String,
)

/** Immutable snapshot of an active or just-cancelled duel. */
data class DuelSession(
    val duelId: String,
    val phase: DuelPhase,
    val requesterId: UUID,
    val requesterName: String,
    val targetId: UUID,
    val targetName: String,
    val requesterHighlight: DuelSelection?,
    val targetHighlight: DuelSelection?,
    val requesterSelection: DuelSelection?,
    val targetSelection: DuelSelection?,
    val createdAt: Long,
    val countdownEndsAt: Long,
    val cancelReason: String?,
) {
    fun involved(playerId: UUID): Boolean = playerId == requesterId || playerId == targetId

    fun opponentOf(playerId: UUID): UUID? = when (playerId) {
        requesterId -> targetId
        targetId -> requesterId
        else -> null
    }

    fun selectionOf(playerId: UUID): DuelSelection? = when (playerId) {
        requesterId -> requesterSelection
        targetId -> targetSelection
        else -> null
    }

    fun highlightOf(playerId: UUID): DuelSelection? = when (playerId) {
        requesterId -> requesterHighlight
        targetId -> targetHighlight
        else -> null
    }

    fun opponentSelectionOf(playerId: UUID): DuelSelection? {
        val other = opponentOf(playerId) ?: return null
        return selectionOf(other)
    }

    fun nameOf(playerId: UUID): String? = when (playerId) {
        requesterId -> requesterName
        targetId -> targetName
        else -> null
    }

    /** Whole seconds shown on the shared countdown; null outside COUNTDOWN. */
    fun secondsRemaining(now: Long): Int? {
        if (phase != DuelPhase.COUNTDOWN) return null
        val remaining = countdownEndsAt - now
        if (remaining <= 0L) return 0
        return ((remaining + 999L) / 1000L).toInt()
    }

    /**
     * Waiting-screen model for [viewerId], or null when the viewer is still
     * choosing in the storage GUI. The confirmed player waits while the other
     * one is choosing, and both players get the shared countdown screen.
     */
    fun waitingScreen(viewerId: UUID, now: Long): DuelScreenModel? {
        if (!involved(viewerId)) return null
        if (phase != DuelPhase.SELECTING && phase != DuelPhase.COUNTDOWN) return null
        val own = selectionOf(viewerId)
        if (phase == DuelPhase.SELECTING && own == null) return null
        val opponent = opponentOf(viewerId) ?: return null
        return DuelScreenModel(
            duelId = duelId,
            phase = phase,
            viewerId = viewerId,
            ownName = nameOf(viewerId) ?: "",
            ownConfirmedSummary = own?.summary,
            opponentId = opponent,
            opponentName = nameOf(opponent) ?: "",
            opponentConfirmedSummary = selectionOf(opponent)?.summary,
            countdownSeconds = secondsRemaining(now),
        )
    }
}

/** Waiting-screen model; heads show the confirmed summary or a waiting status. */
data class DuelScreenModel(
    val duelId: String,
    val phase: DuelPhase,
    val viewerId: UUID,
    val ownName: String,
    val ownConfirmedSummary: String?,
    val opponentId: UUID,
    val opponentName: String,
    val opponentConfirmedSummary: String?,
    val countdownSeconds: Int?,
) {
    val title: String
        get() = if (countdownSeconds != null) "Duel — Starting in ${countdownSeconds}s" else "Duel — Waiting"
}

data class DuelOutcome(val session: DuelSession?, val error: String? = null)

data class DuelQuitOutcome(val session: DuelSession, val cancelled: Boolean)

/** Work returned by [DuelStateMachine.tick] for the Paper service to act on. */
data class DuelTickResult(
    val expiredInvites: List<DuelSession> = emptyList(),
    val countdowns: List<DuelSession> = emptyList(),
    val ready: List<DuelSession> = emptyList(),
    val timedOutRedirects: List<DuelSession> = emptyList(),
) {
    val isEmpty: Boolean
        get() = expiredInvites.isEmpty() && countdowns.isEmpty() && ready.isEmpty() && timedOutRedirects.isEmpty()
}

/**
 * Pure duel session state machine: invitation → simultaneous selection →
 * waiting → countdown → redirect. It has no Bukkit or engine dependencies so
 * the complete flow can be unit tested; [DuelService] drives the GUIs, plugin
 * messages and battles from the snapshots returned here.
 */
class DuelStateMachine(
    private val inviteTimeoutMs: Long = DEFAULT_INVITE_TIMEOUT_MS,
    private val countdownMs: Long = DEFAULT_COUNTDOWN_MS,
    private val redirectTimeoutMs: Long = DEFAULT_REDIRECT_TIMEOUT_MS,
) {
    private class MutableSession(
        val duelId: String,
        val requesterId: UUID,
        val requesterName: String,
        val targetId: UUID,
        val targetName: String,
        val createdAt: Long,
    ) {
        var phase: DuelPhase = DuelPhase.INVITED
        var requesterHighlight: DuelSelection? = null
        var targetHighlight: DuelSelection? = null
        var requesterSelection: DuelSelection? = null
        var targetSelection: DuelSelection? = null
        var countdownEndsAt: Long = 0L
        var redirectedAt: Long = 0L
        var cancelReason: String? = null
        var lastCountdownSeconds: Int = -1

        fun involved(playerId: UUID): Boolean = playerId == requesterId || playerId == targetId

        fun selectionFor(playerId: UUID): DuelSelection? = when (playerId) {
            requesterId -> requesterSelection
            targetId -> targetSelection
            else -> null
        }

        fun highlightFor(playerId: UUID): DuelSelection? = when (playerId) {
            requesterId -> requesterHighlight
            targetId -> targetHighlight
            else -> null
        }

        fun snapshot(): DuelSession = DuelSession(
            duelId = duelId,
            phase = phase,
            requesterId = requesterId,
            requesterName = requesterName,
            targetId = targetId,
            targetName = targetName,
            requesterHighlight = requesterHighlight,
            targetHighlight = targetHighlight,
            requesterSelection = requesterSelection,
            targetSelection = targetSelection,
            createdAt = createdAt,
            countdownEndsAt = countdownEndsAt,
            cancelReason = cancelReason,
        )
    }

    private val sessions = LinkedHashMap<String, MutableSession>()
    private val playerToDuel = HashMap<UUID, String>()

    @Synchronized
    fun invite(
        requesterId: UUID,
        requesterName: String,
        targetId: UUID,
        targetName: String,
        now: Long,
        duelId: String = UUID.randomUUID().toString(),
    ): DuelOutcome {
        if (requesterId == targetId) return DuelOutcome(null, "You cannot duel yourself.")
        if (requesterName.isBlank() || targetName.isBlank()) {
            return DuelOutcome(null, "Player names must not be blank.")
        }
        if (playerToDuel.containsKey(requesterId) || playerToDuel.containsKey(targetId)) {
            return DuelOutcome(null, "A duel is already pending for one of the players.")
        }
        val session = MutableSession(duelId, requesterId, requesterName, targetId, targetName, now)
        sessions[duelId] = session
        playerToDuel[requesterId] = duelId
        playerToDuel[targetId] = duelId
        return DuelOutcome(session.snapshot())
    }

    @Synchronized
    fun accept(duelId: String, playerId: UUID, now: Long): DuelOutcome {
        val session = sessions[duelId] ?: return DuelOutcome(null, "The duel invitation is no longer active.")
        if (session.phase != DuelPhase.INVITED) return DuelOutcome(null, "The duel invitation is no longer active.")
        if (playerId != session.targetId) return DuelOutcome(null, "Only the challenged player can accept the duel.")
        if (now - session.createdAt >= inviteTimeoutMs) {
            return DuelOutcome(cancelInternal(session, "Duel invitation from ${session.requesterName} expired."))
        }
        session.phase = DuelPhase.SELECTING
        return DuelOutcome(session.snapshot())
    }

    @Synchronized
    fun decline(duelId: String, playerId: UUID): DuelOutcome {
        val session = sessions[duelId] ?: return DuelOutcome(null, "The duel invitation is no longer active.")
        if (session.phase != DuelPhase.INVITED) return DuelOutcome(null, "The duel invitation is no longer active.")
        if (playerId != session.targetId) return DuelOutcome(null, "Only the challenged player can decline the duel.")
        return DuelOutcome(cancelInternal(session, "${session.targetName} declined the duel."))
    }

    @Synchronized
    fun highlightSelection(duelId: String, playerId: UUID, selection: DuelSelection): DuelOutcome {
        val session = sessions[duelId] ?: return DuelOutcome(null, "The duel is no longer active.")
        if (session.phase != DuelPhase.SELECTING) return DuelOutcome(null, "The duel is not accepting selections.")
        if (!session.involved(playerId)) return DuelOutcome(null, "You are not part of this duel.")
        if (session.selectionFor(playerId) != null) {
            return DuelOutcome(null, "Your selection is already confirmed.")
        }
        val problem = selectionProblem(selection)
        if (problem != null) return DuelOutcome(null, problem)
        val normalized = selection.copy(slotType = selection.slotType.lowercase(Locale.ROOT))
        if (playerId == session.requesterId) {
            session.requesterHighlight = normalized
        } else {
            session.targetHighlight = normalized
        }
        return DuelOutcome(session.snapshot())
    }

    @Synchronized
    fun confirmSelection(duelId: String, playerId: UUID, selection: DuelSelection, now: Long): DuelOutcome {
        val session = sessions[duelId] ?: return DuelOutcome(null, "The duel is no longer active.")
        if (session.phase != DuelPhase.SELECTING) return DuelOutcome(null, "The duel is not accepting selections.")
        if (!session.involved(playerId)) return DuelOutcome(null, "You are not part of this duel.")
        if (session.selectionFor(playerId) != null) {
            return DuelOutcome(null, "Your selection is already confirmed.")
        }
        val problem = selectionProblem(selection)
        if (problem != null) return DuelOutcome(null, problem)
        val normalized = selection.copy(slotType = selection.slotType.lowercase(Locale.ROOT))
        val highlight = session.highlightFor(playerId)
            ?: return DuelOutcome(null, "Highlight a Pokémon before confirming.")
        if (!highlight.slotType.equals(normalized.slotType, ignoreCase = true) || highlight.slot != normalized.slot) {
            return DuelOutcome(null, "Confirm the highlighted Pokémon.")
        }
        if (playerId == session.requesterId) {
            session.requesterSelection = normalized
            session.requesterHighlight = null
        } else {
            session.targetSelection = normalized
            session.targetHighlight = null
        }
        if (session.requesterSelection != null && session.targetSelection != null) {
            session.phase = DuelPhase.COUNTDOWN
            session.countdownEndsAt = now + countdownMs
            session.lastCountdownSeconds = ((countdownMs + 999L) / 1000L).toInt()
        }
        return DuelOutcome(session.snapshot())
    }

    @Synchronized
    fun cancel(duelId: String, reason: String): DuelOutcome {
        val session = sessions[duelId] ?: return DuelOutcome(null, "The duel is no longer active.")
        return DuelOutcome(cancelInternal(session, reason))
    }

    /**
     * Cancels the session involving [playerId], for example when another GUI
     * replaces the selection. During a redirect the session is detached
     * without the cancellation reason so the teleport is not announced as an
     * error.
     */
    @Synchronized
    fun cancelForPlayer(playerId: UUID, reason: String): DuelOutcome {
        val duelId = playerToDuel[playerId] ?: return DuelOutcome(null, null)
        val session = sessions[duelId] ?: run {
            playerToDuel.remove(playerId)
            return DuelOutcome(null, null)
        }
        if (session.phase == DuelPhase.REDIRECTING) {
            val snapshot = session.snapshot()
            removeIndex(session)
            return DuelOutcome(snapshot)
        }
        return DuelOutcome(cancelInternal(session, reason))
    }

    @Synchronized
    fun markRedirected(duelId: String, now: Long): DuelOutcome {
        val session = sessions[duelId] ?: return DuelOutcome(null, "The duel is no longer active.")
        if (session.phase != DuelPhase.READY) return DuelOutcome(null, "The duel countdown has not finished.")
        session.phase = DuelPhase.REDIRECTING
        session.redirectedAt = now
        return DuelOutcome(session.snapshot())
    }

    /**
     * Handles a player quitting. Invitations, selections and countdowns are
     * cancelled and reported as cancelled; players leaving during the redirect
     * to Duels are detached without cancelling the duel.
     */
    @Synchronized
    fun onPlayerQuit(playerId: UUID): DuelQuitOutcome? {
        val duelId = playerToDuel[playerId] ?: return null
        val session = sessions[duelId] ?: run {
            playerToDuel.remove(playerId)
            return null
        }
        if (session.phase == DuelPhase.REDIRECTING || session.phase == DuelPhase.READY) {
            val snapshot = session.snapshot()
            removeIndex(session)
            return DuelQuitOutcome(snapshot, cancelled = false)
        }
        val name = if (playerId == session.requesterId) session.requesterName else session.targetName
        val reason = when (session.phase) {
            DuelPhase.INVITED -> "Duel invitation cancelled: $name disconnected."
            else -> "Duel cancelled: $name disconnected."
        }
        return DuelQuitOutcome(cancelInternal(session, reason), cancelled = true)
    }

    @Synchronized
    fun tick(now: Long): DuelTickResult {
        val expiredInvites = mutableListOf<DuelSession>()
        val countdowns = mutableListOf<DuelSession>()
        val ready = mutableListOf<DuelSession>()
        val timedOutRedirects = mutableListOf<DuelSession>()
        for (session in sessions.values.toList()) {
            when (session.phase) {
                DuelPhase.INVITED -> {
                    if (now - session.createdAt >= inviteTimeoutMs) {
                        expiredInvites.add(cancelInternal(session, "Duel invitation from ${session.requesterName} expired."))
                    }
                }
                DuelPhase.COUNTDOWN -> {
                    if (now >= session.countdownEndsAt) {
                        session.phase = DuelPhase.READY
                        session.lastCountdownSeconds = 0
                        ready.add(session.snapshot())
                    } else {
                        val seconds = session.snapshot().secondsRemaining(now) ?: 0
                        if (seconds != session.lastCountdownSeconds) {
                            session.lastCountdownSeconds = seconds
                            countdowns.add(session.snapshot())
                        }
                    }
                }
                DuelPhase.REDIRECTING -> {
                    if (now - session.redirectedAt >= redirectTimeoutMs) {
                        timedOutRedirects.add(cancelInternal(session, "Duel redirect timed out."))
                    }
                }
                else -> Unit
            }
        }
        return DuelTickResult(
            expiredInvites = expiredInvites,
            countdowns = countdowns,
            ready = ready,
            timedOutRedirects = timedOutRedirects,
        )
    }

    @Synchronized
    fun session(duelId: String): DuelSession? = sessions[duelId]?.snapshot()

    @Synchronized
    fun sessionForPlayer(playerId: UUID): DuelSession? {
        val duelId = playerToDuel[playerId] ?: return null
        return sessions[duelId]?.snapshot()
    }

    @Synchronized
    fun activeSessions(): List<DuelSession> = sessions.values.map { it.snapshot() }

    @Synchronized
    fun activeCount(): Int = sessions.size

    @Synchronized
    fun clear() {
        sessions.clear()
        playerToDuel.clear()
    }

    private fun cancelInternal(session: MutableSession, reason: String): DuelSession {
        session.phase = DuelPhase.CANCELLED
        session.cancelReason = reason
        val snapshot = session.snapshot()
        removeIndex(session)
        return snapshot
    }

    private fun removeIndex(session: MutableSession) {
        sessions.remove(session.duelId)
        if (playerToDuel[session.requesterId] == session.duelId) playerToDuel.remove(session.requesterId)
        if (playerToDuel[session.targetId] == session.duelId) playerToDuel.remove(session.targetId)
    }

    private fun selectionProblem(selection: DuelSelection): String? {
        val type = selection.slotType.lowercase(Locale.ROOT)
        if (type != "party" && type != "pc") return "Selected slot type must be 'party' or 'pc'."
        if (type == "party" && selection.slot !in 0..5) return "Party slot must be in 0..5."
        if (type == "pc" && selection.slot !in 0..899) return "PC slot must be in 0..899."
        if (selection.pokemonJson.isBlank()) return "Selected Pokémon data must not be blank."
        if (selection.summary.isBlank()) return "Selected Pokémon summary must not be blank."
        if (selection.summary.length > MAX_SUMMARY_LENGTH) return "Selected Pokémon summary is too long."
        return null
    }

    companion object {
        const val DEFAULT_INVITE_TIMEOUT_MS = 60_000L
        const val DEFAULT_COUNTDOWN_MS = 5_000L
        const val DEFAULT_REDIRECT_TIMEOUT_MS = 60_000L
        private const val MAX_SUMMARY_LENGTH = 256
    }
}
