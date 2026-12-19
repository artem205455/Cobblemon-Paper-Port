package com.cobblemon.paper.plugin.duel

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryDragEvent

/** Handles clicks, drags and closes for duel invitation and waiting screens. */
class DuelGuiListener(private val plugin: CobblemonPaperPlugin) : Listener {
    @EventHandler(priority = EventPriority.HIGH)
    fun onInventoryClick(event: InventoryClickEvent) {
        val holder = event.view.topInventory.holder as? DuelGuiHolder ?: return
        val player = event.whoClicked as? Player ?: return
        event.isCancelled = true
        event.setCursor(null)
        plugin.duels?.handleScreenClick(player, holder, event.rawSlot)
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onInventoryDrag(event: InventoryDragEvent) {
        if (event.view.topInventory.holder !is DuelGuiHolder) return
        event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onInventoryClose(event: InventoryCloseEvent) {
        val holder = event.inventory.holder as? DuelGuiHolder ?: return
        val player = event.player as? Player ?: return
        plugin.duels?.onScreenClosed(player, holder, event.reason)
    }
}
