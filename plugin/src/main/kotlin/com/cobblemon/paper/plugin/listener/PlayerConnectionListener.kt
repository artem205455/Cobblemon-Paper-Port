package com.cobblemon.paper.plugin.listener

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.config.ResourcePackSettings
import com.cobblemon.paper.plugin.gui.PokemonGui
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
        plugin.duels?.onQuit(event.player.uniqueId)
        PokemonGui.clearState(event.player.uniqueId)
        plugin.games?.onPlayerQuit(event.player)
        plugin.sessions?.onQuit(event.player)
    }

    /**
     * Sends the configured resource pack tier. `auto` prefers the ViaVersion
     * pack when ViaVersion is installed, otherwise modern, then legacy. When
     * no URL is configured and the built-in host is running, its generated
     * ZIP URL and SHA1 are used for modern clients.
     */
    private fun sendResourcePack(player: Player) {
        val settings = plugin.resourcePackSettings
        val hostUrl = plugin.resourcePackHostUrl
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
