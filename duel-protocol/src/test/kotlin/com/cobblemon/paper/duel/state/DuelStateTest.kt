package com.cobblemon.paper.duel.state

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class DuelStateTest {
    private val requester = UUID.fromString("00000001-0002-0003-0004-000500000006")
    private val target = UUID.fromString("11111111-2222-3333-4444-555555555555")

    private fun selection(
        slotType: String = "party",
        slot: Int = 0,
        summary: String = "Pikachu Lv.25",
    ) = DuelSelection(slotType, slot, """{"species":"cobblemon:pikachu","summary":"$summary"}""", summary)

    private fun selecting(now: Long = 1_000L, machine: DuelStateMachine = DuelStateMachine()): DuelSession {
        val invited = machine.invite(requester, "Ash", target, "Misty", now = 0L).session
            ?: error("invite failed")
        val accepted = machine.accept(invited.duelId, target, now).session ?: error("accept failed")
        assertEquals(DuelPhase.SELECTING, accepted.phase)
        return accepted
    }

    private fun bothConfirmed(
        machine: DuelStateMachine = DuelStateMachine(),
        firstAt: Long = 2_000L,
        secondAt: Long = 3_000L,
    ): DuelSession {
        val session = selecting(now = 1_000L, machine = machine)
        machine.highlightSelection(session.duelId, requester, selection(slot = 0, summary = "Pikachu Lv.25"))
        machine.confirmSelection(session.duelId, requester, selection(slot = 0, summary = "Pikachu Lv.25"), firstAt)
        machine.highlightSelection(
            session.duelId,
            target,
            selection(slotType = "pc", slot = 899, summary = "Bulbasaur Lv.20"),
        )
        return machine.confirmSelection(
            session.duelId,
            target,
            selection(slotType = "pc", slot = 899, summary = "Bulbasaur Lv.20"),
            secondAt,
        ).session ?: error("both confirmations failed")
    }

    @Test
    fun `invitation can be accepted declined or expired`() {
        val machine = DuelStateMachine()
        val invited = machine.invite(requester, "Ash", target, "Misty", now = 100L).session
            ?: error("invite failed")
        assertEquals(DuelPhase.INVITED, invited.phase)
        assertEquals(requester, invited.requesterId)
        assertEquals(target, invited.targetId)
        assertEquals(1, machine.activeCount())
        assertNotNull(machine.accept(invited.duelId, requester, 500L).error)

        val accepted = machine.accept(invited.duelId, target, now = 1_000L).session
        assertNotNull(accepted)
        assertEquals(DuelPhase.SELECTING, accepted?.phase)
        assertTrue(machine.tick(100L + 60_000L).isEmpty)

        val declineMachine = DuelStateMachine()
        val invite = declineMachine.invite(requester, "Ash", target, "Misty", now = 0L).session
            ?: error("invite failed")
        val declined = declineMachine.decline(invite.duelId, target).session ?: error("decline failed")
        assertEquals(DuelPhase.CANCELLED, declined.phase)
        assertTrue(declined.cancelReason?.contains("declined") == true)
        assertNull(declineMachine.sessionForPlayer(requester))
        assertEquals(0, declineMachine.activeCount())

        val expiryMachine = DuelStateMachine()
        val expiring = expiryMachine.invite(requester, "Ash", target, "Misty", now = 0L).session
            ?: error("invite failed")
        val tick = expiryMachine.tick(60_000L)
        assertEquals(listOf(expiring.duelId), tick.expiredInvites.map { it.duelId })
        assertEquals(DuelPhase.CANCELLED, tick.expiredInvites.single().phase)
        assertTrue(tick.expiredInvites.single().cancelReason?.contains("expired") == true)
        assertEquals(0, expiryMachine.activeCount())
        assertNotNull(expiryMachine.accept(expiring.duelId, target, 61_000L).error)
    }

    @Test
    fun `two click selection highlights independently and confirms on second click`() {
        val machine = DuelStateMachine()
        val session = selecting(now = 1_000L, machine = machine)
        val requesterHighlight = machine.highlightSelection(
            session.duelId,
            requester,
            selection(slot = 0, summary = "Pikachu Lv.25"),
        ).session ?: error("highlight failed")
        assertEquals(DuelPhase.SELECTING, requesterHighlight.phase)
        assertEquals(0, requesterHighlight.requesterHighlight?.slot)
        assertNull(requesterHighlight.requesterSelection)
        assertNull(requesterHighlight.targetHighlight)

        val targetHighlight = machine.highlightSelection(
            session.duelId,
            target,
            selection(slotType = "pc", slot = 899, summary = "Bulbasaur Lv.20"),
        ).session ?: error("target highlight failed")
        assertEquals(899, targetHighlight.targetHighlight?.slot)
        assertNull(targetHighlight.targetSelection)
        assertEquals(0, targetHighlight.requesterHighlight?.slot)
        assertNull(targetHighlight.requesterSelection)

        val requesterConfirmed = machine.confirmSelection(
            session.duelId,
            requester,
            selection(slot = 0, summary = "Pikachu Lv.25"),
            now = 2_000L,
        ).session ?: error("requester confirm failed")
        assertEquals(DuelPhase.SELECTING, requesterConfirmed.phase)
        assertEquals("Pikachu Lv.25", requesterConfirmed.requesterSelection?.summary)
        assertNull(requesterConfirmed.targetSelection)
        assertNull(requesterConfirmed.requesterHighlight)
        assertEquals("Bulbasaur Lv.20", requesterConfirmed.targetHighlight?.summary)

        val bothConfirmed = machine.confirmSelection(
            session.duelId,
            target,
            selection(slotType = "pc", slot = 899, summary = "Bulbasaur Lv.20"),
            now = 3_000L,
        ).session ?: error("target confirm failed")
        assertEquals(DuelPhase.COUNTDOWN, bothConfirmed.phase)
        assertEquals("Pikachu Lv.25", bothConfirmed.requesterSelection?.summary)
        assertEquals("Bulbasaur Lv.20", bothConfirmed.targetSelection?.summary)
    }

    @Test
    fun `one confirmed player waits and cannot change the locked selection`() {
        val machine = DuelStateMachine()
        val session = selecting(now = 1_000L, machine = machine)
        machine.highlightSelection(session.duelId, requester, selection(slot = 0, summary = "Pikachu Lv.25"))
        val first = machine.confirmSelection(
            session.duelId,
            requester,
            selection(slot = 0, summary = "Pikachu Lv.25"),
            now = 2_000L,
        ).session ?: error("confirm failed")
        assertEquals(DuelPhase.SELECTING, first.phase)
        assertNull(first.waitingScreen(target, 2_000L))
        val waiting = first.waitingScreen(requester, 2_000L)
            ?: error("the confirmed player must see the waiting screen")
        assertEquals("Duel — Waiting", waiting.title)
        assertEquals(requester, waiting.viewerId)
        assertEquals("Ash", waiting.ownName)
        assertEquals("Pikachu Lv.25", waiting.ownConfirmedSummary)
        assertEquals(target, waiting.opponentId)
        assertEquals("Misty", waiting.opponentName)
        assertNull(waiting.opponentConfirmedSummary)
        assertNull(waiting.countdownSeconds)

        assertNotNull(machine.highlightSelection(session.duelId, requester, selection(slot = 1)).error)
        assertNotNull(
            machine.confirmSelection(session.duelId, requester, selection(slot = 1, summary = "Raichu Lv.25"), 2_500L).error,
        )
        val unchanged = machine.session(session.duelId) ?: error("session disappeared")
        assertEquals("Pikachu Lv.25", unchanged.requesterSelection?.summary)
        assertTrue(machine.tick(5_000L).isEmpty)

        val targetHighlight = machine.highlightSelection(
            session.duelId,
            target,
            selection(slot = 1, summary = "Ivysaur Lv.20"),
        ).session ?: error("target highlight failed")
        assertNull(targetHighlight.waitingScreen(target, 2_600L))
        val second = machine.confirmSelection(
            session.duelId,
            target,
            selection(slot = 1, summary = "Ivysaur Lv.20"),
            now = 3_000L,
        ).session ?: error("target confirm failed")
        assertEquals(DuelPhase.COUNTDOWN, second.phase)
        val requesterScreen = second.waitingScreen(requester, 3_000L)
            ?: error("missing requester countdown screen")
        val targetScreen = second.waitingScreen(target, 3_000L)
            ?: error("missing target countdown screen")
        assertEquals(5, requesterScreen.countdownSeconds)
        assertEquals(5, targetScreen.countdownSeconds)
        assertEquals("Duel — Starting in 5s", requesterScreen.title)
        assertEquals("Duel — Starting in 5s", targetScreen.title)
        assertEquals("Pikachu Lv.25", requesterScreen.ownConfirmedSummary)
        assertEquals("Ivysaur Lv.20", requesterScreen.opponentConfirmedSummary)
        assertEquals("Ivysaur Lv.20", targetScreen.ownConfirmedSummary)
        assertEquals("Pikachu Lv.25", targetScreen.opponentConfirmedSummary)
    }

    @Test
    fun `second click requires the highlighted slot and rejects double confirmation`() {
        val machine = DuelStateMachine()
        val session = selecting(now = 1_000L, machine = machine)
        assertNotNull(
            machine.confirmSelection(session.duelId, requester, selection(slot = 0), now = 1_500L).error,
            "confirm without a highlight must be rejected",
        )
        machine.highlightSelection(session.duelId, requester, selection(slot = 0, summary = "Pikachu Lv.25"))
        val moved = machine.highlightSelection(
            session.duelId,
            requester,
            selection(slot = 1, summary = "Raichu Lv.25"),
        ).session ?: error("second highlight failed")
        assertEquals(1, moved.requesterHighlight?.slot)
        assertNotNull(
            machine.confirmSelection(session.duelId, requester, selection(slot = 0, summary = "Pikachu Lv.25"), 1_600L).error,
        )
        val confirmed = machine.confirmSelection(
            session.duelId,
            requester,
            selection(slot = 1, summary = "Raichu Lv.25"),
            now = 1_700L,
        ).session ?: error("confirm failed")
        assertEquals("Raichu Lv.25", confirmed.requesterSelection?.summary)
        assertNotNull(
            machine.confirmSelection(session.duelId, requester, selection(slot = 1, summary = "Raichu Lv.25"), 1_800L).error,
        )
        assertNotNull(
            machine.highlightSelection(session.duelId, target, selection(slotType = "party", slot = 6)).error,
        )
        assertNotNull(
            machine.highlightSelection(
                session.duelId,
                target,
                DuelSelection("party", 0, " ", "Pikachu"),
            ).error,
        )
    }

    @Test
    fun `countdown starts only after both confirm and both screens share the timer`() {
        val machine = DuelStateMachine()
        val session = selecting(now = 1_000L, machine = machine)
        machine.highlightSelection(session.duelId, requester, selection(slot = 0, summary = "Pikachu Lv.25"))
        val first = machine.confirmSelection(
            session.duelId,
            requester,
            selection(slot = 0, summary = "Pikachu Lv.25"),
            now = 2_000L,
        ).session ?: error("first confirm failed")
        assertEquals(DuelPhase.SELECTING, first.phase)
        assertTrue(machine.tick(10_000L).isEmpty)

        machine.highlightSelection(
            session.duelId,
            target,
            selection(slotType = "pc", slot = 899, summary = "Bulbasaur Lv.20"),
        )
        val both = machine.confirmSelection(
            session.duelId,
            target,
            selection(slotType = "pc", slot = 899, summary = "Bulbasaur Lv.20"),
            now = 4_000L,
        ).session ?: error("second confirm failed")
        assertEquals(DuelPhase.COUNTDOWN, both.phase)
        assertEquals(9_000L, both.countdownEndsAt)
        assertTrue(machine.tick(4_999L).countdowns.isEmpty())
        assertTrue(machine.tick(4_999L).ready.isEmpty())

        val update = machine.tick(5_000L)
        assertEquals(1, update.countdowns.size)
        val updated = update.countdowns.single()
        assertEquals(4, updated.secondsRemaining(5_000L))
        assertEquals(4, updated.waitingScreen(requester, 5_000L)?.countdownSeconds)
        assertEquals(4, updated.waitingScreen(target, 5_000L)?.countdownSeconds)
        assertEquals("Duel — Starting in 4s", updated.waitingScreen(requester, 5_000L)?.title)

        val last = machine.tick(8_000L)
        assertEquals(1, last.countdowns.size)
        assertEquals(1, last.countdowns.single().secondsRemaining(8_000L))
        assertTrue(last.ready.isEmpty())

        val done = machine.tick(9_000L)
        assertEquals(1, done.ready.size)
        assertEquals(DuelPhase.READY, done.ready.single().phase)
        assertNull(done.ready.single().waitingScreen(requester, 9_000L))

        val redirected = machine.markRedirected(session.duelId, 9_000L).session
            ?: error("redirect failed")
        assertEquals(DuelPhase.REDIRECTING, redirected.phase)
        assertNotNull(machine.markRedirected(session.duelId, 9_100L).error)
    }

    @Test
    fun `quit cancels invitation selection and countdown`() {
        val inviteMachine = DuelStateMachine()
        val invited = inviteMachine.invite(requester, "Ash", target, "Misty", now = 0L).session
            ?: error("invite failed")
        val quitInvite = inviteMachine.onPlayerQuit(target) ?: error("quit must cancel the invite")
        assertTrue(quitInvite.cancelled)
        assertEquals(DuelPhase.CANCELLED, quitInvite.session.phase)
        assertTrue(quitInvite.session.cancelReason?.contains("disconnected") == true)
        assertEquals(0, inviteMachine.activeCount())

        val selectionMachine = DuelStateMachine()
        val selectingSession = selecting(now = 1_000L, machine = selectionMachine)
        selectionMachine.highlightSelection(selectingSession.duelId, requester, selection(slot = 0))
        selectionMachine.confirmSelection(
            selectingSession.duelId,
            requester,
            selection(slot = 0),
            now = 2_000L,
        )
        val quitSelection = selectionMachine.onPlayerQuit(target)
            ?: error("quit must cancel the selection")
        assertTrue(quitSelection.cancelled)
        assertEquals(DuelPhase.CANCELLED, quitSelection.session.phase)
        assertEquals(0, selectionMachine.activeCount())

        val countdownMachine = DuelStateMachine()
        bothConfirmed(countdownMachine)
        val quitCountdown = countdownMachine.onPlayerQuit(requester)
            ?: error("quit must cancel the countdown")
        assertTrue(quitCountdown.cancelled)
        assertEquals(DuelPhase.CANCELLED, quitCountdown.session.phase)
        assertEquals(0, countdownMachine.activeCount())
        assertNull(countdownMachine.onPlayerQuit(requester))
    }

    @Test
    fun `quit during redirect detaches without cancelling`() {
        val machine = DuelStateMachine()
        val session = bothConfirmed(machine)
        assertEquals(DuelPhase.COUNTDOWN, session.phase)
        machine.tick(8_000L)
        val redirected = machine.markRedirected(session.duelId, 8_000L).session
            ?: error("redirect failed")
        assertEquals(DuelPhase.REDIRECTING, redirected.phase)
        val quit = machine.onPlayerQuit(requester) ?: error("expected the redirect session")
        assertFalse(quit.cancelled)
        assertEquals(DuelPhase.REDIRECTING, quit.session.phase)
        assertNull(quit.session.cancelReason)
        assertNull(machine.sessionForPlayer(requester))
        assertNull(machine.sessionForPlayer(target))
        assertEquals(0, machine.activeCount())
    }

    @Test
    fun `duplicate actions and stale sessions are rejected`() {
        val machine = DuelStateMachine()
        val session = selecting(now = 1_000L, machine = machine)
        assertNotNull(
            machine.invite(requester, "Ash", UUID.randomUUID(), "Brock", now = 2_000L).error,
        )
        assertNotNull(
            machine.invite(UUID.randomUUID(), "Brock", target, "Misty", now = 2_000L).error,
        )
        val cancelled = machine.cancel(session.duelId, "Duel cancelled: test.").session
            ?: error("cancel failed")
        assertEquals(DuelPhase.CANCELLED, cancelled.phase)
        assertNotNull(machine.accept(session.duelId, target, 3_000L).error)
        assertNotNull(machine.decline(session.duelId, target).error)
        assertNotNull(machine.highlightSelection(session.duelId, requester, selection()).error)
        assertNotNull(machine.confirmSelection(session.duelId, requester, selection(), now = 3_000L).error)
        assertNotNull(machine.markRedirected(session.duelId, 3_000L).error)
        assertTrue(machine.tick(999_999L).isEmpty)
        val next = machine.invite(requester, "Ash", target, "Misty", now = 4_000L).session
        assertNotNull(next, "cancelling must free both players for a new duel")
    }

    @Test
    fun `redirect timeout releases players stuck after a failed transfer`() {
        val machine = DuelStateMachine()
        val session = bothConfirmed(machine)
        machine.tick(8_000L)
        machine.markRedirected(session.duelId, 8_000L)
        val tick = machine.tick(8_000L + 60_000L)
        assertEquals(1, tick.timedOutRedirects.size)
        assertEquals(DuelPhase.CANCELLED, tick.timedOutRedirects.single().phase)
        assertTrue(tick.timedOutRedirects.single().cancelReason?.contains("timed out") == true)
        assertEquals(0, machine.activeCount())
        assertNotNull(machine.invite(requester, "Ash", target, "Misty", now = 100_000L).session)
    }

    @Test
    fun `battle start claim accepts one start per request`() {
        val starts = DuelBattleStarts(capacity = 2)
        assertTrue(starts.claim("duel-1"))
        assertFalse(starts.claim("duel-1"))
        assertTrue(starts.contains("duel-1"))
        assertTrue(starts.claim("duel-2"))
        assertTrue(starts.claim("duel-3"))
        assertFalse(starts.contains("duel-1"))
        assertEquals(2, starts.size())
        starts.release("duel-2")
        assertTrue(starts.claim("duel-2"))
        starts.clear()
        assertEquals(0, starts.size())
    }
}
