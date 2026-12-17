package com.cobblemon.paper.plugin.listener

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.config.ResourcePackSettings
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent

class PlayerConnectionListener(private val plugin: CobblemonPaperPlugin) : Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    fun onPlayerJoin(event: PlayerJoinEvent) {
        sendResourcePack(event.player)
        plugin.sessions?.onJoin(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onPlayerQuit(event: PlayerQuitEvent) {
        plugin.games?.onPlayerQuit(event.player)
        plugin.sessions?.onQuit(event.player)
    }

    /**
     * Sends the configured resource pack tier. `auto` prefers the ViaVersion
     * pack when ViaVersion is installed, otherwise modern, then legacy.
     */
    private fun sendResourcePack(player: Player) {
        val settings = plugin.resourcePackSettings
        if (!settings.hasAnyUrl()) return
        val viaInstalled = plugin.server.pluginManager.getPlugin("ViaVersion") != null
        val tier = plugin.visualTier
        val (url, hash) = pickPack(settings, tier, viaInstalled)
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

    private fun pickPack(
        settings: ResourcePackSettings,
        tier: String,
        viaInstalled: Boolean,
    ): Pair<String, String> = when (tier) {
        "modern" -> settings.modernUrl to settings.modernHash
        "via" -> if (viaInstalled) settings.viaUrl to settings.viaHash else "" to ""
        "legacy" -> settings.legacyUrl to settings.legacyHash
        else -> when {
            viaInstalled && settings.viaUrl.isNotBlank() -> settings.viaUrl to settings.viaHash
            settings.modernUrl.isNotBlank() -> settings.modernUrl to settings.modernHash
            settings.legacyUrl.isNotBlank() -> settings.legacyUrl to settings.legacyHash
            else -> "" to ""
        }
    }
}
