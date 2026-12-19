package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.storage.StoreType
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.command.PokemonCommands
import com.cobblemon.paper.plugin.gui.PokemonGui
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.scheduler.BukkitTask
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * `/duel <player>` integration. The initiating player chooses a Pokémon in
 * the existing [PokemonGui] party/PC inventory; the choice is encoded with
 * [DuelPayloads] and sent to Velocity on `cobblemonpaper:duel`, where the
 * Velocity plugin redirects both players to the Duels server with the duel
 * data. On the Duels server the same plugin receives the forwarded start
 * message and starts the existing Showdown PvP battle with the selected
 * Pokémon for the challenger and the first usable party Pokémon of the
 * opponent.
 */
class DuelService(private val plugin: CobblemonPaperPlugin) {
    private data class DuelTarget(val uuid: UUID, val name: String)

    private data class PendingStart(
        val message: DuelProtocol.DuelMessage,
        val createdAt: Long,
    )

    private val targets = ConcurrentHashMap<UUID, DuelTarget>()
    private val pendingStarts = ConcurrentHashMap<String, PendingStart>()
    private var retryTask: BukkitTask? = null

    /** True while [playerId] is choosing a Pokémon in the existing storage GUI. */
    fun isSelecting(playerId: UUID): Boolean = targets.containsKey(playerId)

    /**
     * Opens the existing Party/PC selection GUI for [player] and remembers
     * [targetName] as the opponent. Returns false when the request cannot be
     * started (missing target, self duel, battle in progress or unloaded data).
     */
    fun openSelection(player: Player, targetName: String): Boolean {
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

        targets[player.uniqueId] = DuelTarget(target.uniqueId, target.name)
        PokemonGui.open(plugin, player, StoreType.PARTY)
        player.sendMessage(Component.text(
            "Select a Pokémon for the duel against ${target.name}.",
            NamedTextColor.GOLD,
        ))
        return true
    }

    /** Called by [PokemonGui] when a Pokémon is clicked in duel selection mode. */
    fun choosePokemon(
        player: Player,
        slotType: StoreType,
        slot: Int,
        pokemon: Pokemon,
    ): Boolean {
        val target = targets[player.uniqueId] ?: return false
        if (pokemon.isFainted) {
            player.sendMessage(Component.text(
                "${pokemon.describe()} has fainted. Choose another Pokémon.",
                NamedTextColor.RED,
            ))
            return false
        }
        val targetPlayer = Bukkit.getPlayer(target.uuid)
        if (targetPlayer == null) {
            targets.remove(player.uniqueId)
            player.sendMessage(Component.text("${target.name} is no longer online.", NamedTextColor.RED))
            player.closeInventory()
            return false
        }
        val codec = plugin.codec ?: run {
            player.sendMessage(Component.text("Cobblemon is still loading. Try again in a moment.", NamedTextColor.YELLOW))
            return false
        }
        val message = try {
            DuelPayloads.createRequest(
                requestId = UUID.randomUUID(),
                requesterId = player.uniqueId,
                requesterName = player.name,
                targetId = targetPlayer.uniqueId,
                targetName = targetPlayer.name,
                slotType = slotType,
                slot = slot,
                pokemon = pokemon,
                codec = codec,
            )
        } catch (e: RuntimeException) {
            player.sendMessage(Component.text(
                "Could not prepare the duel request: ${e.message}",
                NamedTextColor.RED,
            ))
            return false
        }
        val payload = try {
            DuelProtocol.encode(message)
        } catch (e: RuntimeException) {
            player.sendMessage(Component.text(
                "Could not encode the duel request: ${e.message}",
                NamedTextColor.RED,
            ))
            return false
        }
        return try {
            player.sendPluginMessage(plugin, DuelProtocol.CHANNEL, payload)
            targets.remove(player.uniqueId)
            player.closeInventory()
            player.sendMessage(Component.text(
                "Duel request sent for ${pokemon.describe()}. Teleporting to Duels...",
                NamedTextColor.GREEN,
            ))
            targetPlayer.sendMessage(Component.text(
                "${player.name} challenged you to a duel with ${pokemon.describe()}!",
                NamedTextColor.GOLD,
            ))
            true
        } catch (e: RuntimeException) {
            player.sendMessage(Component.text(
                "Could not send the duel request: ${e.message}",
                NamedTextColor.RED,
            ))
            false
        }
    }

    /** Removes a pending selection without a message; used when another GUI opens. */
    fun cancelSelection(playerId: UUID) {
        targets.remove(playerId)
    }

    /** Called when the storage GUI closes without a choice. */
    fun onGuiClosed(playerId: UUID) {
        if (targets.remove(playerId) != null) {
            Bukkit.getPlayer(playerId)?.sendMessage(
                Component.text("Duel selection cancelled.", NamedTextColor.GRAY),
            )
        }
    }

    /** Called when a player quits; clears selections and pending duel starts. */
    fun onQuit(playerId: UUID) {
        targets.remove(playerId)
        for ((requestId, pending) in pendingStarts.toList()) {
            val message = pending.message
            if (message.requesterId != playerId && message.targetId != playerId) continue
            pendingStarts.remove(requestId)
            val otherId = if (message.requesterId == playerId) message.targetId else message.requesterId
            val quittingName = if (message.requesterId == playerId) message.requesterName else message.targetName
            Bukkit.getPlayer(otherId)?.sendMessage(Component.text(
                "Duel cancelled: $quittingName disconnected.",
                NamedTextColor.RED,
            ))
        }
        cancelRetryIfIdle()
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
                notifyBoth(message, "Duel start timed out: both players did not reach the Duels server.", NamedTextColor.RED)
                continue
            }
            val requester = Bukkit.getPlayer(message.requesterId) ?: continue
            val target = Bukkit.getPlayer(message.targetId) ?: continue
            val game = plugin.games ?: continue
            if (!game.isBattleReady) continue
            val session1 = plugin.sessions?.session(requester.uniqueId) ?: continue
            val session2 = plugin.sessions?.session(target.uniqueId) ?: continue
            if (session1.stores == null || session2.stores == null) continue
            val codec = plugin.codec ?: continue
            val selected = try {
                DuelPayloads.decodeSelected(message, codec)
            } catch (e: RuntimeException) {
                pendingStarts.remove(requestId)
                notifyBoth(
                    message,
                    "Duel cancelled: invalid selected Pokémon data (${e.message}).",
                    NamedTextColor.RED,
                )
                continue
            }
            if (selected.isFainted) {
                pendingStarts.remove(requestId)
                notifyBoth(
                    message,
                    "Duel cancelled: the selected Pokémon has fainted.",
                    NamedTextColor.RED,
                )
                continue
            }
            pendingStarts.remove(requestId)
            val battle = game.startPvpBattle(requester, target, selected)
            if (battle != null) {
                requester.sendMessage(Component.text(
                    "Duel started! ${selected.describe()} vs ${target.name}.",
                    NamedTextColor.GOLD,
                ))
                target.sendMessage(Component.text(
                    "Duel started! ${requester.name}'s ${selected.describe()} challenges you.",
                    NamedTextColor.GOLD,
                ))
            }
        }
        cancelRetryIfIdle()
    }

    private fun notifyBoth(message: DuelProtocol.DuelMessage, text: String, color: NamedTextColor) {
        Bukkit.getPlayer(message.requesterId)?.sendMessage(Component.text(text, color))
        Bukkit.getPlayer(message.targetId)?.sendMessage(Component.text(text, color))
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
        pendingStarts.clear()
        targets.clear()
    }

    companion object {
        private const val RETRY_TICKS = 10L
        private const val START_TIMEOUT_MS = 60_000L
    }
}
