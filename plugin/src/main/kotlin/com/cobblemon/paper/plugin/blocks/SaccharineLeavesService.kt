package com.cobblemon.paper.plugin.blocks

import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.block.Block
import org.bukkit.block.TileState
import org.bukkit.scheduler.BukkitTask
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Original SaccharineLeafBlock random-tick, waterlogging and ambient-drip
 * behaviour on Paper. Leaves stay persistent tile-state carriers (AGE in PDC),
 * random ticks move one honey level from a higher leaf block to the saccharine
 * leaves below it, flowing water waterlogs the block and resets its honey,
 * and older honey leaves emit the original DRIPPING_HONEY ambient particles.
 */
object SaccharineLeavesService {
    private data class LeavesPos(
        val worldName: String,
        val x: Int,
        val y: Int,
        val z: Int,
    )

    private val leaves = ConcurrentHashMap<String, LeavesPos>()
    private var tickTask: BukkitTask? = null
    private var effectTask: BukkitTask? = null
    private var tickCounter = 0L

    private fun key(world: String, x: Int, y: Int, z: Int): String = "$world;$x;$y;$z"

    private fun blockKey(block: Block): String =
        key(block.world.name, block.x, block.y, block.z)

    fun start(plugin: CobblemonPaperPlugin) {
        if (tickTask != null) return
        tickTask = plugin.server.scheduler.runTaskTimer(
            plugin,
            Runnable { tickRandom(plugin) },
            20L,
            20L,
        )
        effectTask = plugin.server.scheduler.runTaskTimer(
            plugin,
            Runnable { tickAmbient(plugin) },
            5L,
            5L,
        )
        for (world in plugin.server.worlds.toList()) {
            for (chunk in world.loadedChunks.toList()) {
                try {
                    for (state in chunk.tileEntities.toList()) {
                        val block = state.block
                        if (WorldBlockService.identify(plugin, block) == "saccharine_leaves") {
                            register(plugin, block)
                        }
                    }
                } catch (_: RuntimeException) {
                    // A chunk may unload while scanning.
                }
            }
        }
    }

    fun shutdown() {
        tickTask?.cancel()
        tickTask = null
        effectTask?.cancel()
        effectTask = null
        leaves.clear()
    }

    fun register(plugin: CobblemonPaperPlugin, block: Block) {
        if (!plugin.isAcceptingTasks) return
        leaves[blockKey(block)] = LeavesPos(block.world.name, block.x, block.y, block.z)
    }

    fun unregister(block: Block) {
        leaves.remove(blockKey(block))
    }

    fun isWaterlogged(plugin: CobblemonPaperPlugin, block: Block): Boolean {
        val state = block.state as? TileState ?: return false
        return WorldBlockService.readData(
            plugin,
            state,
            WorldBlockService.SACCHARINE_WATERLOGGED_KEY,
        )?.trim()?.lowercase(Locale.ROOT) == "true"
    }

    fun setWaterlogged(plugin: CobblemonPaperPlugin, block: Block, waterlogged: Boolean) {
        val state = block.state as? TileState ?: return
        WorldBlockService.writeData(
            plugin,
            state,
            WorldBlockService.SACCHARINE_WATERLOGGED_KEY,
            if (waterlogged) "true" else "false",
        )
    }

    private fun tickRandom(plugin: CobblemonPaperPlugin) {
        if (!plugin.isAcceptingTasks || !plugin.isEngineReady) return
        tickCounter += 20L
        for ((key, pos) in leaves.entries.toList()) {
            val world = plugin.server.getWorld(pos.worldName) ?: run {
                leaves.remove(key)
                continue
            }
            if (!world.isChunkLoaded(pos.x shr 4, pos.z shr 4)) {
                leaves.remove(key)
                continue
            }
            val block = world.getBlockAt(pos.x, pos.y, pos.z)
            if (WorldBlockService.identify(plugin, block) != "saccharine_leaves") {
                leaves.remove(key)
                continue
            }
            waterlogIfNeeded(plugin, block)
            if (isWaterlogged(plugin, block)) continue
            val age = WorldBlockService.saccharineAge(plugin, block)
            if (age <= 0 || Random.nextInt(2) != 0) continue
            transferHoneyDown(plugin, block, age)
        }
    }

    private fun waterlogIfNeeded(plugin: CobblemonPaperPlugin, block: Block) {
        if (isWaterlogged(plugin, block)) return
        val world = block.world
        val adjacent = listOf(
            block.getRelative(org.bukkit.block.BlockFace.UP),
            block.getRelative(org.bukkit.block.BlockFace.NORTH),
            block.getRelative(org.bukkit.block.BlockFace.SOUTH),
            block.getRelative(org.bukkit.block.BlockFace.EAST),
            block.getRelative(org.bukkit.block.BlockFace.WEST),
        )
        if (adjacent.none { it.type == Material.WATER }) return
        val age = WorldBlockService.saccharineAge(plugin, block)
        val (hadHoney, newAge) = com.cobblemon.paper.engine.behaviour.SaccharineLeafRules.waterlogged(age)
        setWaterlogged(plugin, block, true)
        if (hadHoney) {
            spawnHoneyBurst(block, com.cobblemon.paper.engine.behaviour.SaccharineLeafRules
                .destroyParticleAmount(age))
            WorldBlockService.setSaccharineAge(plugin, block, newAge)
        }
    }

    private fun transferHoneyDown(
        plugin: CobblemonPaperPlugin,
        block: Block,
        age: Int,
    ) {
        val belowBlocks = mutableListOf<Block>()
        val belowAges = mutableListOf<Int?>()
        for (i in 1..10) {
            val below = block.getRelative(0, -i, 0)
            val type = below.type
            if (type.isAir) {
                belowAges.add(null)
                continue
            }
            if (WorldBlockService.identify(plugin, below) != "saccharine_leaves") {
                belowAges.add(-1)
                break
            }
            belowBlocks.add(below)
            belowAges.add(WorldBlockService.saccharineAge(plugin, below))
        }
        val transfer = com.cobblemon.paper.engine.behaviour.SaccharineLeafRules
            .findTransfer(age, belowAges) ?: return
        WorldBlockService.setSaccharineAge(plugin, block, transfer.newAge)
        val below = belowBlocks.getOrNull(transfer.belowLeafIndex) ?: return
        WorldBlockService.setSaccharineAge(plugin, below, transfer.belowAge)
    }

    private fun tickAmbient(plugin: CobblemonPaperPlugin) {
        if (!plugin.isAcceptingTasks || !plugin.isEngineReady) return
        val random = Random.Default
        for ((key, pos) in leaves.entries.toList()) {
            val world = plugin.server.getWorld(pos.worldName) ?: continue
            if (!world.isChunkLoaded(pos.x shr 4, pos.z shr 4)) continue
            val block = world.getBlockAt(pos.x, pos.y, pos.z)
            if (WorldBlockService.identify(plugin, block) != "saccharine_leaves") continue
            if (isWaterlogged(plugin, block)) continue
            val age = WorldBlockService.saccharineAge(plugin, block)
            if (age <= 0) continue
            // Original animateTick uses 0.025 (age 1) / 0.05 (age 2) per tick
            // with a 0..2 particle count; this task runs four times per second.
            val chance = if (age >= 2) 0.25 else 0.125
            if (random.nextDouble() >= chance) continue
            val nearPlayer = world.players.any {
                it.isOnline && it.world === world &&
                    it.location.distanceSquared(Location(world, pos.x + 0.5, pos.y + 0.5, pos.z + 0.5)) <= 48.0 * 48.0
            }
            if (!nearPlayer) continue
            val below = block.getRelative(0, -1, 0)
            val height = if (below.type.isAir || below.type == Material.WATER) {
                pos.y.toDouble() - 0.05
            } else {
                pos.y.toDouble() + 0.95
            }
            val location = Location(
                world,
                pos.x + 0.5 + random.nextDouble(-0.45, 0.45),
                height,
                pos.z + 0.5 + random.nextDouble(-0.45, 0.45),
            )
            try {
                world.spawnParticle(Particle.DRIPPING_HONEY, location, 1, 0.0, 0.0, 0.0, 0.0)
            } catch (_: RuntimeException) {
                // The world may be shutting down.
            }
        }
    }

    fun spawnDestroyParticles(plugin: CobblemonPaperPlugin, block: Block) {
        val age = WorldBlockService.saccharineAge(plugin, block)
        val amount = com.cobblemon.paper.engine.behaviour.SaccharineLeafRules.destroyParticleAmount(age)
        if (amount > 0) spawnHoneyBurst(block, amount)
    }

    private fun spawnHoneyBurst(block: Block, amount: Int) {
        val world = block.world
        val random = Random.Default
        for (i in 0 until amount) {
            val offsetX = random.nextDouble(-0.6, 0.6)
            val offsetY = random.nextDouble(-0.6, 0.6)
            val offsetZ = random.nextDouble(-0.6, 0.6)
            val location = Location(
                world,
                block.x + 0.5 + offsetX,
                block.y + 0.5 + offsetY,
                block.z + 0.5 + offsetZ,
            )
            try {
                world.spawnParticle(Particle.FALLING_HONEY, location, 1, 0.0, 1.0, 0.0, 0.0)
            } catch (_: RuntimeException) {
                return
            }
        }
    }
}
