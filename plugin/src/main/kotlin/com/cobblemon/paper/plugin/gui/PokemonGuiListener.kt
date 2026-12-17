package com.cobblemon.paper.plugin.gui

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryDragEvent

class PokemonGuiListener(private val plugin: CobblemonPaperPlugin) : Listener {
    @EventHandler(priority = EventPriority.HIGH)
    fun onInventoryClick(event: InventoryClickEvent) {
        if (event.view.topInventory.holder !is PokemonStorageHolder) {
            return
        }
        event.isCancelled = true
        PokemonGui.handleClick(plugin, event)
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onInventoryDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.holder !is PokemonStorageHolder) {
            return
        }
        event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onInventoryClose(event: InventoryCloseEvent) {
        if (event.inventory.holder !is PokemonStorageHolder) {
            return
        }
        val player = event.player as? Player ?: return
        PokemonGui.handleClose(player)
    }
}
