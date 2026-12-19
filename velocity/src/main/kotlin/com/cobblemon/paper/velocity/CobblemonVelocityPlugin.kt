package com.cobblemon.paper.velocity

import com.cobblemon.paper.duel.protocol.DuelProtocol
import com.google.inject.Inject
import com.velocitypowered.api.event.Subscribe
import com.velocitypowered.api.event.connection.DisconnectEvent
import com.velocitypowered.api.event.connection.PluginMessageEvent
import com.velocitypowered.api.event.player.ServerPostConnectEvent
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent
import com.velocitypowered.api.plugin.Plugin
import com.velocitypowered.api.proxy.Player
import com.velocitypowered.api.proxy.ProxyServer
import com.velocitypowered.api.proxy.ServerConnection
import com.velocitypowered.api.proxy.messages.ChannelIdentifier
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.slf4j.Logger
import java.util.UUID

/**
 * Velocity-side duel router. Paper sends a `cobblemonpaper:duel` plugin message
 * after a player chooses a Pokémon; this plugin redirects both players to the
 * `Duels` backend server and forwards the duel payload to that server once
 * both clients are connected there. `/duels` directly connects a player to the
 * same server.
 */
@Plugin(
    id = "cobblemonpaper-velocity",
    name = "CobblemonPaperVelocity",
    version = "0.1.0-SNAPSHOT",
    description = "Routes Cobblemon Paper duel requests to the Duels backend server",
    authors = ["Cobblemon Paper Port"],
)
class CobblemonVelocityPlugin @Inject constructor(
    private val proxy: ProxyServer,
    private val logger: Logger,
) {
    private val channel: ChannelIdentifier = MinecraftChannelIdentifier.from(DuelProtocol.CHANNEL)
    private lateinit var coordinator: DuelCoordinator

    @Subscribe
    fun onProxyInitialize(event: ProxyInitializeEvent) {
        proxy.channelRegistrar.register(channel)
        coordinator = DuelCoordinator(
            duelsServer = DUELS_SERVER,
            lookupPlayer = ::lookupPlayer,
            serverRegistered = ::isDuelsRegistered,
            currentServerName = ::currentServerName,
            connect = ::connectPlayer,
            sendMessage = ::sendMessage,
            sendToCurrentServer = ::sendToCurrentServer,
        )
        try {
            proxy.commandManager.register(
                proxy.commandManager.metaBuilder("duels").plugin(this).build(),
                DuelsCommand(coordinator),
            )
        } catch (e: RuntimeException) {
            logger.warn("Could not register /duels on Velocity", e)
        }
        logger.info("Duel router ready (channel {}, server {})", DuelProtocol.CHANNEL, DUELS_SERVER)
    }

    @Subscribe
    fun onPluginMessage(event: PluginMessageEvent) {
        if (event.identifier != channel) return
        val connection = event.source as? ServerConnection ?: return
        event.result = PluginMessageEvent.ForwardResult.handled()
        val message = try {
            DuelProtocol.decode(event.data)
        } catch (e: RuntimeException) {
            logger.warn("Ignoring invalid duel message from {}: {}", connection.player.username, e.message)
            return
        }
        if (message.type != DuelProtocol.Type.REQUEST) return
        if (!::coordinator.isInitialized) return
        coordinator.handleRequest(message, connection.player.uniqueId)
    }

    @Subscribe
    fun onServerPostConnect(event: ServerPostConnectEvent) {
        if (!::coordinator.isInitialized) return
        coordinator.onServerConnected(event.player.uniqueId)
    }

    @Subscribe
    fun onDisconnect(event: DisconnectEvent) {
        if (!::coordinator.isInitialized) return
        coordinator.onDisconnect(event.player.uniqueId)
    }

    private fun lookupPlayer(uuid: UUID): DuelPlayerInfo? =
        proxy.getPlayer(uuid).orElse(null)?.let { DuelPlayerInfo(it.uniqueId, it.username) }

    private fun isDuelsRegistered(): Boolean =
        proxy.getServer(DUELS_SERVER).isPresent

    private fun currentServerName(uuid: UUID): String? =
        proxy.getPlayer(uuid).orElse(null)?.currentServer
            ?.map { it.serverInfo.name }
            ?.orElse(null)

    private fun connectPlayer(uuid: UUID): Boolean {
        val player = proxy.getPlayer(uuid).orElse(null) ?: return false
        if (player.currentServer.map { it.serverInfo.name.equals(DUELS_SERVER, true) }.orElse(false)) {
            return true
        }
        val server = proxy.getServer(DUELS_SERVER).orElse(null) ?: return false
        return try {
            player.createConnectionRequest(server).connect().whenComplete { _, error ->
                if (error != null) {
                    logger.warn("Could not redirect {} to {}", player.username, DUELS_SERVER, error)
                }
            }
            true
        } catch (e: RuntimeException) {
            logger.warn("Could not redirect {} to {}", player.username, DUELS_SERVER, e)
            false
        }
    }

    private fun sendMessage(uuid: UUID, text: String) {
        proxy.getPlayer(uuid).orElse(null)?.sendMessage(
            Component.text(text, NamedTextColor.GOLD),
        )
    }

    private fun sendToCurrentServer(uuid: UUID, payload: ByteArray): Boolean {
        val player = proxy.getPlayer(uuid).orElse(null) ?: return false
        val connection = player.currentServer.orElse(null) ?: return false
        if (!connection.serverInfo.name.equals(DUELS_SERVER, true)) return false
        return try {
            connection.sendPluginMessage(channel, payload)
        } catch (e: RuntimeException) {
            logger.warn("Could not send duel data through {}", player.username, e)
            false
        }
    }

    companion object {
        const val DUELS_SERVER = DuelCoordinator.DEFAULT_DUELS_SERVER
    }
}
