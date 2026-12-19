package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.duel.state.DuelBattleStarts
import com.cobblemon.paper.duel.state.DuelPhase
import com.cobblemon.paper.duel.state.DuelSelection
import com.cobblemon.paper.duel.state.DuelSession
import com.cobblemon.paper.duel.state.DuelStateMachine
import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.command.PokemonCommands
import com.cobblemon.paper.plugin.gui.PokemonGui
import com.cobblemon.paper.plugin.gui.PokemonStorageHolder
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.scheduler.BukkitTask
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * `/duel <player>` invitation, simultaneous Pokémon selection and shared
 * countdown. Both players are on the Paper server where `/duel` is used: the
 * challenged player accepts or declines, both choose in the existing
 * [PokemonGui] with a two-click selection, wait on the shared waiting and
 * countdown screen, and after the countdown the final REQUEST with both
 * locked Pokémon is sent through Velocity. Velocity validates both selections,
 * redirects both players to the Duels server and forwards START with both
 * selections; the Duels server receives START and starts the existing Showdown
 * PvP battle with exactly those Pokémon for each player.
 */
class DuelService(private val plugin: CobblemonPaperPlugin) {
    private data class PendingStart(
        val message: DuelProtocol.DuelMessage,
        val createdAt: Long,
    )

    private val state = DuelStateMachine()
    private val pendingStarts = ConcurrentHashMap<String, PendingStart>()
    private val battleStarts = DuelBattleStarts()
    private val suppressedCloses = ConcurrentHashMap.newKeySet<UUID>()
    private var retryTask: BukkitTask? = null
    private var tickTask: BukkitTask? = null

    init {
        ensureTickTask()
    }

    /** True while [playerId] is choosing a Pokémon in the existing storage GUI. */
    fun isSelecting(playerId: UUID): Boolean {
        val session = state.sessionForPlayer(playerId) ?: return false
        return session.phase == DuelPhase.SELECTING && session.selectionOf(playerId) == null
    }

    /** True when [slotType]/[slot] is the first-click highlight of [playerId]. */
    fun isHighlighted(playerId: UUID, slotType: StoreType, slot: Int): Boolean {
        val session = state.sessionForPlayer(playerId) ?: return false
        if (session.phase != DuelPhase.SELECTING) return false
        val highlight = session.highlightOf(playerId) ?: return false
        return highlight.slotType.equals(slotType.name, ignoreCase = true) && highlight.slot == slot
    }

    /**
     * Sends a duel invitation from [player] to [targetName]. Both players must
     * be online, outside battles and have loaded Pokémon data. The challenged
     * player gets the accept/decline screen and the requester waits.
     */
    fun openDuel(player: Player, targetName: String): Boolean {
        val target = Bukkit.getOnlinePlayers().firstOrNull {
            it.name.equals(targetName, ignoreCase = true)
        }
        if (target == null) {
            player.sendMessage(Component.text("Player '$targetName' is not online.", NamedTextColor.RED))
            return false
        }
        if (target === player) {
            player.sendMessage(Component.text("You cannot duel yourself.", NamedTextColor.RED))
            return false
        }
        if (BattleManager.battleByPlayer(player.uniqueId) != null ||
            BattleManager.battleByPlayer(target.uniqueId) != null
        ) {
            player.sendMessage(Component.text("Both players must be outside battles.", NamedTextColor.RED))
            return false
        }
        if (PokemonCommands.requireLoadedSession(plugin, player) == null) return false
        if (PokemonCommands.requireLoadedSession(plugin, target) == null) return false
        if (plugin.codec == null) {
            player.sendMessage(Component.text("Cobblemon is still loading. Try again in a moment.", NamedTextColor.YELLOW))
            return false
        }
        val outcome = state.invite(
            requesterId = player.uniqueId,
            requesterName = player.name,
            targetId = target.uniqueId,
            targetName = target.name,
            now = System.currentTimeMillis(),
        )
        val error = outcome.error
        if (error != null) {
            player.sendMessage(Component.text(error, NamedTextColor.RED))
            return false
        }
        val session = outcome.session ?: return false
        if (!DuelScreens.openInvite(plugin, target, session)) {
            val cancelled = state.cancel(
                session.duelId,
                "Duel cancelled: the invitation screen could not be opened.",
            ).session
            if (cancelled != null) handleCancelled(cancelled)
            return false
        }
        player.sendMessage(Component.text(
            "Duel invitation sent to ${target.name}. Waiting for a response...",
            NamedTextColor.GREEN,
        ))
        target.sendMessage(Component.text(
            "${player.name} challenged you to a duel! Accept or decline in the invitation window.",
            NamedTextColor.GOLD,
        ))
        ensureTickTask()
        return true
    }

    /** Handles a click on the duel invitation or waiting/countdown screen. */
    fun handleScreenClick(player: Player, holder: DuelGuiHolder, rawSlot: Int) {
        if (holder.kind != DuelScreenKind.INVITE) return
        val session = state.session(holder.duelId) ?: return
        if (session.phase != DuelPhase.INVITED || player.uniqueId != session.targetId) return
        when (rawSlot) {
            DuelScreens.INVITE_ACCEPT_SLOT -> acceptInvitation(player, session)
            DuelScreens.INVITE_DECLINE_SLOT -> declineInvitation(player, session)
        }
    }

    private fun acceptInvitation(player: Player, session: DuelSession) {
        val now = System.currentTimeMillis()
        val outcome = state.accept(session.duelId, player.uniqueId, now)
        val error = outcome.error
        if (error != null) {
            player.sendMessage(Component.text(error, NamedTextColor.RED))
            return
        }
        val accepted = outcome.session ?: return
        if (accepted.phase == DuelPhase.CANCELLED) {
            handleCancelled(accepted, skipCloseId = player.uniqueId)
            closeScreen(player)
            return
        }
        closeScreen(player)
        if (!openSelectionGuis(accepted)) return
        val text = "Duel accepted! Choose a Pokémon: first click highlights, second click confirms."
        Bukkit.getPlayer(accepted.requesterId)?.sendMessage(Component.text(text, NamedTextColor.GOLD))
        Bukkit.getPlayer(accepted.targetId)?.sendMessage(Component.text(text, NamedTextColor.GOLD))
        ensureTickTask()
    }

    private fun openSelectionGuis(session: DuelSession): Boolean {
        val requester = Bukkit.getPlayer(session.requesterId)
        val target = Bukkit.getPlayer(session.targetId)
        if (requester == null || target == null) {
            cancelAndNotify(session.duelId, "Duel cancelled: a player went offline.")
            return false
        }
        if (plugin.sessions?.session(requester.uniqueId)?.stores == null ||
            plugin.sessions?.session(target.uniqueId)?.stores == null
        ) {
            cancelAndNotify(session.duelId, "Duel cancelled: Pokémon data is not loaded.")
            return false
        }
        PokemonGui.open(plugin, requester, StoreType.PARTY)
        PokemonGui.open(plugin, target, StoreType.PARTY)
        return true
    }

    private fun declineInvitation(player: Player, session: DuelSession) {
        val outcome = state.decline(session.duelId, player.uniqueId)
        val error = outcome.error
        if (error != null) {
            player.sendMessage(Component.text(error, NamedTextColor.RED))
            return
        }
        val cancelled = outcome.session ?: return
        handleCancelled(cancelled, skipCloseId = player.uniqueId)
        closeScreen(player)
    }

    /**
     * Called by [PokemonGui] for a click in duel selection mode. The first
     * click on a Pokémon highlights it and rerenders the GUI; clicking the
     * highlighted Pokémon again confirms the locked choice. A confirmed
     * player can no longer change it.
     */
    fun choosePokemon(player: Player, slotType: StoreType, slot: Int, pokemon: Pokemon): Boolean {
        val session = state.sessionForPlayer(player.uniqueId) ?: return false
        if (session.phase != DuelPhase.SELECTING) return false
        if (session.selectionOf(player.uniqueId) != null) {
            player.sendMessage(Component.text("Your selection is already confirmed.", NamedTextColor.YELLOW))
            return false
        }
        if (pokemon.isFainted) {
            player.sendMessage(Component.text(
                "${pokemon.describe()} has fainted. Choose another Pokémon.",
                NamedTextColor.RED,
            ))
            return false
        }
        val codec = plugin.codec ?: run {
            player.sendMessage(Component.text("Cobblemon is still loading. Try again in a moment.", NamedTextColor.YELLOW))
            return false
        }
        val json = try {
            codec.encode(pokemon).toString()
        } catch (e: RuntimeException) {
            player.sendMessage(Component.text(
                "Could not prepare ${pokemon.describe()}: ${e.message}",
                NamedTextColor.RED,
            ))
            return false
        }
        val selection = DuelSelection(
            slotType = slotType.name.lowercase(Locale.ROOT),
            slot = slot,
            pokemonJson = json,
            summary = pokemon.describe(),
        )
        val highlighted = session.highlightOf(player.uniqueId)
        val same = highlighted != null &&
            highlighted.slotType.equals(selection.slotType, ignoreCase = true) &&
            highlighted.slot == selection.slot
        if (!same) {
            val outcome = state.highlightSelection(session.duelId, player.uniqueId, selection)
            val error = outcome.error
            if (error != null) {
                player.sendMessage(Component.text(error, NamedTextColor.RED))
                return false
            }
            val updated = outcome.session ?: return false
            refreshSelection(player)
            return true
        }
        val now = System.currentTimeMillis()
        val outcome = state.confirmSelection(session.duelId, player.uniqueId, selection, now)
        val error = outcome.error
        if (error != null) {
            player.sendMessage(Component.text(error, NamedTextColor.RED))
            return false
        }
        val updated = outcome.session ?: return false
        val opponent = Bukkit.getPlayer(updated.opponentOf(player.uniqueId) ?: return false)
        closeScreen(player)
        player.sendMessage(Component.text(
            "Selection confirmed: ${selection.summary}.",
            NamedTextColor.GREEN,
        ))
        opponent?.sendMessage(Component.text(
            "${player.name} confirmed ${selection.summary}.",
            NamedTextColor.GOLD,
        ))
        if (updated.phase == DuelPhase.COUNTDOWN) {
            openWaitingScreens(updated, now)
            val seconds = updated.secondsRemaining(now) ?: 5
            val text = "Both players confirmed! Duel starts in ${seconds}s..."
            Bukkit.getPlayer(updated.requesterId)?.sendMessage(Component.text(text, NamedTextColor.GOLD))
            Bukkit.getPlayer(updated.targetId)?.sendMessage(Component.text(text, NamedTextColor.GOLD))
        } else {
            openWaitingFor(updated, player, now)
        }
        return true
    }

    private fun refreshSelection(player: Player) {
        val holder = player.openInventory.topInventory.holder as? PokemonStorageHolder ?: return
        if (!holder.duel) return
        PokemonGui.refreshSelection(plugin, player, holder)
    }

    private fun openWaitingScreens(session: DuelSession, now: Long) {
        for (id in listOf(session.requesterId, session.targetId)) {
            val player = Bukkit.getPlayer(id) ?: continue
            openWaitingFor(session, player, now)
        }
    }

    private fun openWaitingFor(session: DuelSession, player: Player, now: Long) {
        val model = session.waitingScreen(player.uniqueId, now) ?: return
        DuelScreens.openWaiting(plugin, player, model)
    }

    /** Handles a duel invitation or waiting/countdown screen being closed. */
    fun onScreenClosed(player: Player, holder: DuelGuiHolder, reason: InventoryCloseEvent.Reason) {
        if (reason == InventoryCloseEvent.Reason.OPEN_NEW) return
        if (player.uniqueId in suppressedCloses) return
        val session = state.session(holder.duelId) ?: return
        if (!session.involved(player.uniqueId)) return
        when (holder.kind) {
            DuelScreenKind.INVITE -> {
                if (session.phase != DuelPhase.INVITED || player.uniqueId != session.targetId) return
                val outcome = state.decline(session.duelId, player.uniqueId)
                if (outcome.error != null) return
                val cancelled = outcome.session ?: return
                handleCancelled(cancelled, skipCloseId = player.uniqueId)
            }
            DuelScreenKind.WAITING -> {
                if (session.phase != DuelPhase.SELECTING && session.phase != DuelPhase.COUNTDOWN) return
                reopenWaiting(holder.duelId, player.uniqueId)
            }
        }
    }

    private fun reopenWaiting(duelId: String, playerId: UUID) {
        try {
            plugin.server.scheduler.runTask(plugin, Runnable {
                val current = state.session(duelId) ?: return@Runnable
                if (current.phase != DuelPhase.SELECTING && current.phase != DuelPhase.COUNTDOWN) return@Runnable
                val player = Bukkit.getPlayer(playerId) ?: return@Runnable
                openWaitingFor(current, player, System.currentTimeMillis())
            })
        } catch (_: RuntimeException) {
            // The plugin was disabled before the screen could be reopened.
        }
    }

    /** Called when the storage selection GUI closes without a confirmed choice. */
    fun onGuiClosed(playerId: UUID) {
        if (playerId in suppressedCloses) return
        val session = state.sessionForPlayer(playerId) ?: return
        if (session.phase != DuelPhase.SELECTING) return
        if (session.selectionOf(playerId) != null) return
        val outcome = state.cancelForPlayer(
            playerId,
            "Duel selection cancelled: a player closed the selection.",
        )
        val cancelled = outcome.session ?: return
        if (cancelled.phase == DuelPhase.CANCELLED) {
            handleCancelled(cancelled, skipCloseId = playerId)
        }
    }

    /** Cancels an active duel when a player opens another menu such as `/pokemon`. */
    fun cancelSelection(playerId: UUID) {
        val outcome = state.cancelForPlayer(
            playerId,
            "Duel cancelled: a player opened another menu.",
        )
        val session = outcome.session ?: return
        if (session.phase == DuelPhase.CANCELLED) {
            handleCancelled(session, skipCloseId = playerId)
        }
    }

    /** Called when a player quits; cancels pending duels or detaches after redirect. */
    fun onQuit(playerId: UUID) {
        val quit = state.onPlayerQuit(playerId) ?: return
        if (!quit.cancelled) return
        handleCancelled(quit.session, skipCloseId = playerId, skipNotifyId = playerId)
    }

    /** Handles a plugin message received from Velocity (START forwarding). */
    fun handlePluginMessage(bytes: ByteArray) {
        val message = try {
            DuelProtocol.decode(bytes)
        } catch (e: RuntimeException) {
            plugin.logger.warning("Ignoring invalid duel plugin message: ${e.message}")
            return
        }
        if (message.type != DuelProtocol.Type.START) return
        try {
            if (Bukkit.isPrimaryThread()) {
                receiveStart(message)
            } else {
                plugin.server.scheduler.runTask(plugin, Runnable { receiveStart(message) })
            }
        } catch (_: RuntimeException) {
            // The plugin was disabled before the message could be handled.
        }
    }

    private fun receiveStart(message: DuelProtocol.DuelMessage) {
        if (pendingStarts.containsKey(message.requestId) || battleStarts.contains(message.requestId)) {
            plugin.logger.info("Ignoring duplicate duel start ${message.requestId}.")
            return
        }
        pendingStarts[message.requestId] = PendingStart(message, System.currentTimeMillis())
        ensureRetryTask()
        tryStartPending()
    }

    /** Attempts to start pending duels as soon as both players and data are ready. */
    private fun tryStartPending() {
        for ((requestId, pending) in pendingStarts.toList()) {
            val message = pending.message
            if (System.currentTimeMillis() - pending.createdAt > START_TIMEOUT_MS) {
                pendingStarts.remove(requestId)
                notifyBoth(
                    message,
                    "Duel start timed out: both players did not reach the Duels server.",
                    NamedTextColor.RED,
                )
                continue
            }
            val requester = Bukkit.getPlayer(message.requesterId) ?: continue
            val target = Bukkit.getPlayer(message.targetId) ?: continue
            val game = plugin.games ?: continue
            if (!game.isBattleReady) continue
            val requesterSession = plugin.sessions?.session(requester.uniqueId) ?: continue
            val targetSession = plugin.sessions?.session(target.uniqueId) ?: continue
            if (requesterSession.stores == null || targetSession.stores == null) continue
            val codec = plugin.codec ?: continue
            val selected = try {
                DuelPayloads.decodeSelections(message, codec)
            } catch (e: RuntimeException) {
                pendingStarts.remove(requestId)
                notifyBoth(
                    message,
                    "Duel cancelled: invalid selected Pokémon data (${e.message}).",
                    NamedTextColor.RED,
                )
                continue
            }
            val requesterPokemon = selected.first
            val targetPokemon = selected.second
            if (requesterPokemon.isFainted || targetPokemon.isFainted) {
                pendingStarts.remove(requestId)
                notifyBoth(
                    message,
                    "Duel cancelled: a selected Pokémon has fainted.",
                    NamedTextColor.RED,
                )
                continue
            }
            pendingStarts.remove(requestId)
            if (!battleStarts.claim(requestId)) {
                plugin.logger.info("Ignoring duplicate duel start $requestId.")
                continue
            }
            val battle = game.startPvpBattle(requester, target, requesterPokemon, targetPokemon)
            if (battle == null) {
                battleStarts.release(requestId)
                continue
            }
            requester.sendMessage(Component.text(
                "Duel started! ${requesterPokemon.describe()} vs ${targetPokemon.describe()}.",
                NamedTextColor.GOLD,
            ))
            target.sendMessage(Component.text(
                "Duel started! ${requesterPokemon.describe()} vs ${targetPokemon.describe()}.",
                NamedTextColor.GOLD,
            ))
        }
        cancelRetryIfIdle()
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        val result = state.tick(now)
        for (session in result.expiredInvites) {
            handleCancelled(session)
        }
        for (session in result.countdowns) {
            for (id in listOf(session.requesterId, session.targetId)) {
                val player = Bukkit.getPlayer(id) ?: continue
                openWaitingFor(session, player, now)
            }
        }
        for (session in result.timedOutRedirects) {
            handleCancelled(session)
        }
        for (session in result.ready) {
            sendRequest(session)
        }
    }

    private fun sendRequest(session: DuelSession) {
        val requester = Bukkit.getPlayer(session.requesterId)
        val target = Bukkit.getPlayer(session.targetId)
        if (requester == null || target == null) {
            cancelAndNotify(session.duelId, "Duel cancelled: a player went offline.")
            return
        }
        val message = try {
            DuelPayloads.createRequest(session)
        } catch (e: RuntimeException) {
            cancelAndNotify(session.duelId, "Duel cancelled: ${e.message}")
            return
        }
        val payload = try {
            DuelProtocol.encode(message)
        } catch (e: RuntimeException) {
            cancelAndNotify(session.duelId, "Duel cancelled: could not encode the duel data (${e.message}).")
            return
        }
        try {
            requester.sendPluginMessage(plugin, DuelProtocol.CHANNEL, payload)
        } catch (e: RuntimeException) {
            cancelAndNotify(session.duelId, "Duel cancelled: could not send the duel data (${e.message}).")
            return
        }
        val redirected = state.markRedirected(session.duelId, System.currentTimeMillis()).session ?: return
        for (id in listOf(redirected.requesterId, redirected.targetId)) {
            val player = Bukkit.getPlayer(id) ?: continue
            closeScreen(player)
            player.sendMessage(Component.text(
                "Duel starting! Teleporting both players to Duels...",
                NamedTextColor.GOLD,
            ))
        }
    }

    private fun cancelAndNotify(duelId: String, reason: String): DuelSession? {
        val cancelled = state.cancel(duelId, reason).session ?: return null
        handleCancelled(cancelled)
        return cancelled
    }

    private fun handleCancelled(
        session: DuelSession,
        skipCloseId: UUID? = null,
        skipNotifyId: UUID? = null,
    ) {
        val text = session.cancelReason ?: "Duel cancelled."
        for (id in listOf(session.requesterId, session.targetId)) {
            val player = Bukkit.getPlayer(id) ?: continue
            if (id != skipCloseId) closeScreen(player)
            if (id != skipNotifyId) {
                player.sendMessage(Component.text(text, NamedTextColor.RED))
            }
        }
    }

    private fun closeScreen(player: Player) {
        if (!player.isOnline) return
        suppressedCloses.add(player.uniqueId)
        try {
            player.closeInventory()
        } catch (_: RuntimeException) {
            // The inventory may already be closed.
        } finally {
            suppressedCloses.remove(player.uniqueId)
        }
    }

    private fun notifyBoth(message: DuelProtocol.DuelMessage, text: String, color: NamedTextColor) {
        Bukkit.getPlayer(message.requesterId)?.sendMessage(Component.text(text, color))
        Bukkit.getPlayer(message.targetId)?.sendMessage(Component.text(text, color))
    }

    private fun ensureTickTask() {
        if (tickTask != null) return
        try {
            tickTask = plugin.server.scheduler.runTaskTimer(
                plugin,
                Runnable { tick() },
                TICK_INTERVAL_TICKS,
                TICK_INTERVAL_TICKS,
            )
        } catch (_: RuntimeException) {
            // The plugin was disabled before the tick task could be scheduled.
        }
    }

    private fun ensureRetryTask() {
        if (retryTask != null || pendingStarts.isEmpty()) return
        try {
            retryTask = plugin.server.scheduler.runTaskTimer(
                plugin,
                Runnable { tryStartPending() },
                RETRY_TICKS,
                RETRY_TICKS,
            )
        } catch (_: RuntimeException) {
            // The plugin was disabled before the retry task could be scheduled.
        }
    }

    private fun cancelRetryIfIdle() {
        if (pendingStarts.isNotEmpty()) return
        retryTask?.cancel()
        retryTask = null
    }

    fun shutdown() {
        retryTask?.cancel()
        retryTask = null
        tickTask?.cancel()
        tickTask = null
        pendingStarts.clear()
        battleStarts.clear()
        suppressedCloses.clear()
        state.clear()
    }

    companion object {
        private const val RETRY_TICKS = 10L
        private const val TICK_INTERVAL_TICKS = 20L
        private const val START_TIMEOUT_MS = 60_000L
    }
}
