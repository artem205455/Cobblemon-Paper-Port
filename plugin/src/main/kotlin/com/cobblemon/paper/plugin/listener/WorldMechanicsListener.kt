package com.cobblemon.paper.plugin.listener

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.entity.ArmorStand
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.player.PlayerBedLeaveEvent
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
        plugin.blocks?.onChunkLoad(plugin, event.chunk)
    }

    /** Restores follower and wild Pokémon models when marker stands are loaded from the world. */
    @EventHandler
    fun onEntitiesLoad(event: org.bukkit.event.world.EntitiesLoadEvent) {
        val followers = plugin.followers
        if (followers != null && plugin.isAcceptingTasks) {
            for (entity in event.entities) {
                val stand = entity as? ArmorStand ?: continue
                try {
                    followers.restoreIfFollower(stand)
                } catch (e: RuntimeException) {
                    plugin.logger.log(java.util.logging.Level.WARNING, "Could not restore follower stand", e)
                }
            }
        }
        if (plugin.isAcceptingTasks && plugin.isEngineReady) {
            for (entity in event.entities) {
                val stand = entity as? ArmorStand ?: continue
                try {
                    com.cobblemon.paper.plugin.blocks.PastureService.restoreIfPastureMarker(plugin, stand)
                } catch (e: RuntimeException) {
                    plugin.logger.log(java.util.logging.Level.WARNING, "Could not restore pasture marker", e)
                }
            }
        }
        val game = plugin.games ?: return
        if (!plugin.isEngineReady) return
        for (entity in event.entities) {
            val stand = entity as? ArmorStand ?: continue
            val wild = game.readWildPokemon(stand) ?: continue
            com.cobblemon.paper.plugin.game.PokemonDisplay.attach(plugin, stand, wild)
            plugin.wildBehaviour?.restoreIfWild(stand)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onPlayerDamaged(event: EntityDamageByEntityEvent) {
        val player = event.entity as? org.bukkit.entity.Player ?: return
        val attacker = event.damager
        if (attacker is org.bukkit.entity.Player) return
        if (attacker is org.bukkit.entity.LivingEntity) {
            plugin.followers?.onOwnerDamaged(player, attacker)
        }
    }

    /**
     * Original `ServerPlayer.didSleep`: waking up at dawn while not in a battle
     * restores half health, cures status conditions and partially restores PP
     * for the whole party.
     */
    @EventHandler(priority = EventPriority.MONITOR)
    fun onPlayerBedLeave(event: PlayerBedLeaveEvent) {
        val player = event.player
        if (player.world.time % 24000L != 0L) return
        if (com.cobblemon.paper.engine.battles.BattleManager.battleByPlayer(player.uniqueId) != null) return
        plugin.sessions?.session(player.uniqueId)?.healPartyOnSleep()
    }

    /** Applies the mob effects recorded on a cooked Campfire Pot item when it is eaten. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onConsume(event: org.bukkit.event.player.PlayerItemConsumeEvent) {
        val cooked = com.cobblemon.paper.plugin.blocks.CampfirePotService.readCooked(plugin, event.item)
            ?: return
        for (effect in cooked.mobEffects) {
            val key = org.bukkit.NamespacedKey.fromString(effect.effect.toString()) ?: continue
            val type = org.bukkit.Registry.EFFECT.get(key) ?: continue
            val duration = effect.duration.coerceAtLeast(1)
            event.player.addPotionEffect(org.bukkit.potion.PotionEffect(
                type,
                duration,
                effect.amplifier.coerceAtLeast(0),
                effect.ambient,
                effect.visible,
                effect.showIcon,
            ))
        }
    }
}
