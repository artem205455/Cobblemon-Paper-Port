package com.cobblemon.paper.plugin.listener

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.PokeballItems
import com.cobblemon.paper.plugin.game.StarterService
import org.bukkit.Material
import org.bukkit.entity.ArmorStand
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.inventory.EquipmentSlot

/** Handles right-clicks on wild Pokémon entities and protects their marker stands. */
class WildEntityListener(private val plugin: CobblemonPaperPlugin) : Listener {
    @EventHandler(priority = EventPriority.HIGH)
    fun onInteract(event: PlayerInteractAtEntityEvent) {
        // The visible ItemDisplay can absorb the click; resolve its owner stand.
        val stand = event.rightClicked as? ArmorStand
            ?: com.cobblemon.paper.plugin.game.PokemonDisplay.owner(plugin, event.rightClicked)
            ?: return
        val game = plugin.games ?: return
        val wild = game.readWildPokemon(stand) ?: return
        event.isCancelled = true
        val player = event.player
        val session = plugin.sessions?.session(player.uniqueId)
        if (session == null || session.stores == null) {
            player.sendMessage(net.kyori.adventure.text.Component.text(
                "Your Pokémon data is not loaded yet.",
                net.kyori.adventure.text.format.NamedTextColor.YELLOW,
            ))
            return
        }
        if (event.hand != EquipmentSlot.HAND) return
        val handItem = player.inventory.getItem(event.hand)
        if (handItem != null && handItem.type == Material.SHEARS &&
            plugin.wildBehaviour?.shear(stand, wild, player) == true
        ) {
            if (player.gameMode != org.bukkit.GameMode.CREATIVE) {
                val meta = handItem.itemMeta
                if (meta is org.bukkit.inventory.meta.Damageable) {
                    meta.damage = meta.damage + 1
                    handItem.itemMeta = meta
                }
            }
            return
        }
        if (StarterService.releaseHeldBall(plugin, player)) return
        val ball = PokeballItems.identify(plugin, player.inventory.itemInMainHand)
        if (ball != null) {
            game.attemptWorldCapture(player, wild, stand, ball)
        } else {
            game.startWildBattle(player, wild, stand)
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onDamage(event: EntityDamageByEntityEvent) {
        val stand = event.entity as? ArmorStand ?: return
        val game = plugin.games ?: return
        val wild = game.readWildPokemon(stand) ?: return
        event.isCancelled = true
        plugin.wildBehaviour?.onDamaged(stand, wild, event.damager)
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onAnyDamage(event: EntityDamageEvent) {
        if (event is EntityDamageByEntityEvent) return
        val stand = event.entity as? ArmorStand ?: return
        val game = plugin.games ?: return
        if (game.readWildPokemon(stand) != null) {
            event.isCancelled = true
        }
    }
}
