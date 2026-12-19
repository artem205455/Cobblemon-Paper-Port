package com.cobblemon.paper.velocity

import com.velocitypowered.api.command.SimpleCommand
import com.velocitypowered.api.proxy.Player

/** Proxy `/duels` command: sends the player directly to the Duels backend server. */
class DuelsCommand(private val coordinator: DuelCoordinator) : SimpleCommand {
    override fun execute(invocation: SimpleCommand.Invocation) {
        val source = invocation.source()
        val player = source as? Player
        if (player == null) {
            source.sendPlainMessage("Only players can use /duels.")
            return
        }
        if (invocation.arguments().isNotEmpty()) {
            source.sendPlainMessage("Usage: /duels")
            return
        }
        coordinator.connectDirectly(player.uniqueId)
    }
}
