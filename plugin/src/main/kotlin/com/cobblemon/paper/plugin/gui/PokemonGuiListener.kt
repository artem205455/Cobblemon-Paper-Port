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
        val holder = event.view.topInventory.holder
        if (holder !is PokemonStorageHolder && holder !is GameGuiHolder) {
            return
        }
        event.isCancelled = true
        when (holder) {
            is PokemonStorageHolder -> PokemonGui.handleClick(plugin, event)
            is GameGuiHolder -> GameGuis.handleClick(plugin, event, holder)
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onInventoryDrag(event: InventoryDragEvent) {
        val holder = event.view.topInventory.holder
        if (holder !is PokemonStorageHolder && holder !is GameGuiHolder) {
            return
        }
        event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onInventoryClose(event: InventoryCloseEvent) {
        val holder = event.inventory.holder
        if (holder !is PokemonStorageHolder && holder !is GameGuiHolder) {
            return
        }
        val player = event.player as? Player ?: return
        if (holder is PokemonStorageHolder) {
            // Opening another inventory re-renders the GUI and closes the old
            // view with OPEN_NEW; that must keep the current selection.
            if (event.reason == InventoryCloseEvent.Reason.OPEN_NEW) return
            PokemonGui.handleClose(player)
        }
    }
}
