package com.cobblemon.paper.plugin.listener

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent

class PlayerConnectionListener(private val plugin: CobblemonPaperPlugin) : Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    fun onPlayerJoin(event: PlayerJoinEvent) {
        plugin.sessions?.onJoin(event.player)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onPlayerQuit(event: PlayerQuitEvent) {
        BattleManager.onPlayerQuit(event.player.uniqueId)
        plugin.sessions?.onQuit(event.player)
    }
}
