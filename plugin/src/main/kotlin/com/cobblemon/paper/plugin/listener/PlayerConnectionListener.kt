package com.cobblemon.paper.plugin.listener

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.config.ResourcePackSettings
import com.cobblemon.paper.plugin.game.SpawnEggItems
import com.cobblemon.paper.plugin.game.StarterService
import com.cobblemon.paper.plugin.gui.PokemonGui
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot

class PlayerConnectionListener(private val plugin: CobblemonPaperPlugin) : Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    fun onPlayerJoin(event: PlayerJoinEvent) {
        sendResourcePack(event.player)
        plugin.sessions?.onJoin(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onPlayerQuit(event: PlayerQuitEvent) {
        plugin.duels?.onQuit(event.player.uniqueId)
        PokemonGui.clearState(event.player.uniqueId)
        plugin.followers?.onPlayerQuit(event.player)
        plugin.games?.onPlayerQuit(event.player)
        plugin.sessions?.onQuit(event.player)
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onPlayerInteract(event: PlayerInteractEvent) {
        if (event.hand != EquipmentSlot.HAND) return
        val player = event.player
        val stack = event.item ?: return
        if (StarterService.releaseHeldBall(plugin, player)) {
            event.isCancelled = true
            return
        }
        if (event.action != Action.RIGHT_CLICK_BLOCK) return
        if (!SpawnEggItems.isSpawnEgg(plugin, stack)) return
        val block = event.clickedBlock ?: return
        val location = block.location.add(0.5, 1.0, 0.5)
        if (!SpawnEggItems.use(plugin, player, stack, location)) return
        event.isCancelled = true
        if (player.gameMode != GameMode.CREATIVE) {
            val remaining = stack.amount - 1
            if (remaining <= 0) {
                player.inventory.setItemInMainHand(null)
            } else {
                stack.amount = remaining
                player.inventory.setItemInMainHand(stack)
            }
        }
    }

    /**
     * Sends the configured resource pack tier. `auto` prefers the ViaVersion
     * pack when ViaVersion is installed, otherwise modern, then legacy. When
     * no URL is configured and the built-in host is running, its generated
     * ZIP URL and SHA1 are used for modern clients.
     */
    private fun sendResourcePack(player: Player) {
        val settings = plugin.resourcePackSettings
        val hostUrl = plugin.resourcePackHost?.takeIf { it.isRunning }?.urlFor(connectedHost(player))
            ?: plugin.resourcePackHostUrl
        val hostHash = plugin.resourcePackHostSha1
        if (!settings.hasAnyUrl() && hostUrl.isBlank()) return
        val viaInstalled = plugin.server.pluginManager.getPlugin("ViaVersion") != null
        val tier = plugin.visualTier
        val (url, hash) = pickPack(settings, tier, viaInstalled, hostUrl, hostHash)
        if (url.isBlank()) return
        try {
            if (hash.isBlank()) {
                player.setResourcePack(url)
            } else {
                player.setResourcePack(url, hash)
            }
        } catch (e: RuntimeException) {
            plugin.logger.warning("Could not send the resource pack to ${player.name}: ${e.message}")
        }
    }

    private fun connectedHost(player: Player): String? {
        return try {
            val method = player.javaClass.methods.firstOrNull {
                it.name == "getVirtualHost" && it.parameterCount == 0
            } ?: return null
            when (val value = method.invoke(player)) {
                is java.net.InetSocketAddress -> value.hostString
                is String -> value
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun pickPack(
        settings: ResourcePackSettings,
        tier: String,
        viaInstalled: Boolean,
        hostUrl: String,
        hostHash: String,
    ): Pair<String, String> {
        fun modern(): Pair<String, String> = when {
            settings.modernUrl.isNotBlank() -> settings.modernUrl to settings.modernHash
            hostUrl.isNotBlank() -> hostUrl to hostHash
            else -> "" to ""
        }
        return when (tier) {
            "modern" -> modern()
            "via" -> if (viaInstalled) settings.viaUrl to settings.viaHash else "" to ""
            "legacy" -> settings.legacyUrl to settings.legacyHash
            else -> when {
                viaInstalled && settings.viaUrl.isNotBlank() -> settings.viaUrl to settings.viaHash
                settings.modernUrl.isNotBlank() -> settings.modernUrl to settings.modernHash
                hostUrl.isNotBlank() -> hostUrl to hostHash
                settings.legacyUrl.isNotBlank() -> settings.legacyUrl to settings.legacyHash
                else -> "" to ""
            }
        }
    }
}
