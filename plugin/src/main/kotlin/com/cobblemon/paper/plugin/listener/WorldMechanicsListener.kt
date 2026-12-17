package com.cobblemon.paper.plugin.listener

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.entity.ArmorStand
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.player.PlayerInteractAtEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.inventory.EquipmentSlot

/** Handles world machine blocks and world trainer entities. */
class WorldMechanicsListener(private val plugin: CobblemonPaperPlugin) : Listener {
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockPlace(event: org.bukkit.event.block.BlockPlaceEvent) {
        plugin.blocks?.onPlace(plugin, event)
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockBreak(event: org.bukkit.event.block.BlockBreakEvent) {
        plugin.blocks?.onBreak(plugin, event)
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onBlockInteract(event: PlayerInteractEvent) {
        if (event.action == Action.RIGHT_CLICK_BLOCK) {
            plugin.blocks?.onInteract(plugin, event)
        }
        if (event.action == Action.LEFT_CLICK_BLOCK) {
            val block = event.clickedBlock ?: return
            if (plugin.blocks?.identify(plugin, block) != null) {
                event.isCancelled = true
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    fun onNpcInteract(event: PlayerInteractAtEntityEvent) {
        val stand = event.rightClicked as? ArmorStand ?: return
        val npc = plugin.worldNpcs ?: return
        if (!npc.isNpc(stand)) return
        event.isCancelled = true
        if (event.hand != EquipmentSlot.HAND) return
        npc.onInteract(event.player, stand)
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onNpcDamage(event: EntityDamageByEntityEvent) {
        val npc = plugin.worldNpcs ?: return
        if (npc.isNpc(event.entity)) {
            event.isCancelled = true
        }
    }

    @EventHandler
    fun onChunkLoad(event: ChunkLoadEvent) {
        plugin.worldNpcs?.spawnInChunk(event.chunk)
    }
}
