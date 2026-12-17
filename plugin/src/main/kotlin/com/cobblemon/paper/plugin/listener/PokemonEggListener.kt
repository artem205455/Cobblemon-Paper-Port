package com.cobblemon.paper.plugin.listener

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.PokemonEggItems
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerMoveEvent

/** Counts walked blocks for carried eggs and hatches them when they reach zero. */
class PokemonEggListener(private val plugin: CobblemonPaperPlugin) : Listener {
    @EventHandler(ignoreCancelled = true)
    fun onPlayerMove(event: PlayerMoveEvent) {
        val from = event.from
        val to = event.to
        if (from.world != to.world) return
        if (from.blockX == to.blockX && from.blockY == to.blockY && from.blockZ == to.blockZ) return
        if (!plugin.isEngineReady) return
        val player = event.player
        val session = plugin.sessions?.session(player.uniqueId) ?: return
        if (session.stores == null) return

        val inventory = player.inventory
        var sessionChanged = false
        for (slot in 0 until inventory.size) {
            val stack = inventory.getItem(slot) ?: continue
            if (!PokemonEggItems.isEgg(plugin, stack)) continue
            val currentSteps = PokemonEggItems.steps(plugin, stack) ?: continue
            val remaining = (currentSteps - 1).coerceAtLeast(0)
            if (remaining > 0) {
                PokemonEggItems.setSteps(plugin, stack, remaining)
                continue
            }
            val pokemon = PokemonEggItems.hatch(plugin, stack)
            if (pokemon == null) {
                inventory.setItem(slot, null)
                continue
            }
            pokemon.originalTrainer = player.uniqueId.toString()
            pokemon.originalTrainerName = player.name
            if (session.place(pokemon) == null) {
                PokemonEggItems.setSteps(plugin, stack, 0)
                player.sendMessage(Component.text(
                    "Your party and PC are full; the egg cannot hatch yet.",
                    NamedTextColor.RED,
                ))
                continue
            }
            session.markSeen(pokemon)
            session.markCaught(pokemon)
            inventory.setItem(slot, null)
            sessionChanged = true
            player.sendMessage(Component.text("${pokemon.describe()} hatched!", NamedTextColor.GREEN))
        }
        if (sessionChanged) {
            plugin.sessions?.saveNow(session)
        }
    }
}
