package com.cobblemon.paper.plugin.command

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture

object DuelCommands {
    fun duelCommand(plugin: CobblemonPaperPlugin): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("duel")
            .requires { it.sender.hasPermission(Permissions.COMMAND_DUEL) }
            .then(
                Commands.argument("player", StringArgumentType.word())
                    .suggests { _, builder ->
                        val prefix = builder.remaining.lowercase()
                        Bukkit.getOnlinePlayers()
                            .map { it.name }
                            .filter { it.lowercase().startsWith(prefix) }
                            .sorted()
                            .forEach { builder.suggest(it) }
                        CompletableFuture.completedFuture(builder.build())
                    }
                    .executes { context ->
                        val sender = context.source.sender
                        val player = sender as? Player
                        if (player == null) {
                            sender.sendMessage(
                                Component.text("Only players can use /duel.", NamedTextColor.RED),
                            )
                            return@executes 0
                        }
                        val service = plugin.duels
                        if (service == null) {
                            player.sendMessage(Component.text("Duel service is unavailable.", NamedTextColor.RED))
                            return@executes 0
                        }
                        val target = StringArgumentType.getString(context, "player")
                        if (service.openSelection(player, target)) Command.SINGLE_SUCCESS else 0
                    },
            )
}
