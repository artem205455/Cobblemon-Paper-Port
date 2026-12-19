package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.entity.Player
import org.bukkit.plugin.messaging.PluginMessageListener

/** Receives duel plugin messages forwarded by the Velocity duel router. */
class DuelMessageListener(private val plugin: CobblemonPaperPlugin) : PluginMessageListener {
    override fun onPluginMessageReceived(channel: String, player: Player, message: ByteArray) {
        if (channel != DuelProtocol.CHANNEL) return
        plugin.duels?.handlePluginMessage(message)
    }
}
