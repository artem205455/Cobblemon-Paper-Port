package com.cobblemon.paper.plugin.blocks

import com.cobblemon.paper.engine.behaviour.OwnedBehaviour
import com.cobblemon.paper.engine.behaviour.SaccharineLogRules
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.Particle
import org.bukkit.Sound
import org.bukkit.SoundCategory
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.scheduler.BukkitTask
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Original `SaccharineLogSlatheredInfluence` / `SaccharineLogSlatheredDetector`
 * on Paper. Slathered logs are tracked while their chunks are loaded, a wild
 * Pokémon spawning within 32 blocks receives the original honey-drenched
 * aspect and hidden-ability/shiny/alpha rolls, the first nearby spawn consumes
 * the slathering into a normal log with the same axis and the log reverts when
 * the fluid facing it reaches it.
 */
object SaccharineLogService {
    private data class SlatheredLog(
        val worldName: String,
        val x: Int,
        val y: Int,
        val z: Int,
        val axis: String,
        val facing: BlockFace,
        val honeyType: Int,
    )

    private val slathered = ConcurrentHashMap<String, SlatheredLog>()
    @Volatile private var pluginRef: CobblemonPaperPlugin? = null
    @Volatile private var lastEmptyScanNanos: Long = 0L
    private var task: BukkitTask? = null

    private fun key(world: String, x: Int, y: Int, z: Int): String = "$world;$x;$y;$z"

    private fun blockKey(block: Block): String =
        key(block.world.name, block.x, block.y, block.z)

    fun start(plugin: CobblemonPaperPlugin) {
        pluginRef = plugin
        if (task != null) return
        task = plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick(plugin) }, 20L, 20L)
        for (world in plugin.server.worlds.toList()) {
            for (chunk in world.loadedChunks.toList()) {
                try {
                    for (state in chunk.tileEntities.toList()) {
                        val block = state.block
                        if (WorldBlockService.identify(plugin, block) == "saccharine_log_slathered") {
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
        task?.cancel()
        task = null
        slathered.clear()
        pluginRef = null
    }

    fun register(plugin: CobblemonPaperPlugin, block: Block) {
        if (!plugin.isAcceptingTasks) return
        val state = block.state as? org.bukkit.block.TileState ?: return
        val axis = WorldBlockService.readData(plugin, state, WorldBlockService.SACCHARINE_AXIS_KEY)
            ?: "y"
        val facingName = WorldBlockService.readData(plugin, state, WorldBlockService.SACCHARINE_FACING_KEY)
            ?: BlockFace.NORTH.name
        val facing = try {
            BlockFace.valueOf(facingName.uppercase(Locale.ROOT))
        } catch (_: IllegalArgumentException) {
            BlockFace.NORTH
        }
        val honeyType = (WorldBlockService.readData(
            plugin,
            state,
            WorldBlockService.SACCHARINE_HONEY_TYPE_KEY,
        ) ?: "0").toIntOrNull()?.coerceIn(0, 5) ?: 0
        slathered[blockKey(block)] = SlatheredLog(
            worldName = block.world.name,
            x = block.x,
            y = block.y,
            z = block.z,
            axis = axis,
            facing = facing,
            honeyType = honeyType,
        )
    }

    fun unregister(block: Block) {
        slathered.remove(blockKey(block))
    }

    private fun tick(plugin: CobblemonPaperPlugin) {
        if (!plugin.isAcceptingTasks || !plugin.isEngineReady) return
        for ((key, log) in slathered.entries.toList()) {
            val world = plugin.server.getWorld(log.worldName) ?: run {
                slathered.remove(key)
                continue
            }
            if (!world.isChunkLoaded(log.x shr 4, log.z shr 4)) {
                slathered.remove(key)
                continue
            }
            val block = world.getBlockAt(log.x, log.y, log.z)
            if (WorldBlockService.identify(plugin, block) != "saccharine_log_slathered") {
                slathered.remove(key)
                continue
            }
            val adjacent = world.getBlockAt(
                log.x + log.facing.modX,
                log.y,
                log.z + log.facing.modZ,
            ).type
            if (adjacent == Material.WATER || adjacent == Material.LAVA) {
                slathered.remove(key)
                WorldBlockService.convertSlatheredToLog(plugin, block)
                block.world.playSound(
                    block.location.clone().add(0.5, 0.5, 0.5),
                    Sound.ENTITY_GENERIC_SPLASH,
                    SoundCategory.BLOCKS,
                    1F,
                    1F,
                )
            }
        }
    }

    /**
     * Applies the slathered-log spawn influence to [pokemon] at [location].
     * Returns the safe spawn location chosen behind the log, or null when no
     * slathered log is in range.
     */
    fun influenceSpawn(
        plugin: CobblemonPaperPlugin,
        pokemon: Pokemon,
        location: Location,
    ): Location? {
        val world = location.world ?: return null
        val match = try {
            nearestSlathered(plugin, location)
        } catch (e: RuntimeException) {
            plugin.logger.log(java.util.logging.Level.WARNING, "Could not find slathered saccharine log", e)
            null
        } ?: return null
        val hasHoney = pokemon.forcedAspects.any {
            it.equals(SaccharineLogRules.HONEY_DRENCHED_ASPECT, ignoreCase = true)
        }
        if (!SaccharineLogRules.shouldAffectSpawn(hasHoney, abilityIsLowestPriority = false)) return null
        val random = Random.Default
        if (SaccharineLogRules.rollOneIn(random, OwnedBehaviour.HONEY_SLATHER_SHINY_CHANCE)) {
            pokemon.shiny = true
        }
        if (SaccharineLogRules.rollOneIn(random, OwnedBehaviour.HONEY_SLATHER_ALPHA_CHANCE)) {
            pokemon.isAlpha = true
        }
        if (SaccharineLogRules.rollHiddenAbility(random)) {
            SaccharineLogRules.applyHiddenAbility(pokemon, random, chance = 1.0)
        }
        SaccharineLogRules.applyForcedAspect(pokemon)

        val block = world.getBlockAt(match.x, match.y, match.z)
        val logLocation = block.location.clone().add(0.5, 0.5, 0.5)
        val inWater = world.getBlockAt(
            location.blockX,
            location.blockY,
            location.blockZ,
        ).type == Material.WATER
        val safe = SaccharineLogRules.attemptSafeMove(
            startX = match.x,
            startY = match.y,
            startZ = match.z,
            directionX = match.facing.modX,
            directionY = 0,
            directionZ = match.facing.modZ,
            isSafe = { x, y, z ->
                try {
                    if (!world.isChunkLoaded(x shr 4, z shr 4)) return@attemptSafeMove false
                    if (y <= world.minHeight + 1 || y >= world.maxHeight - 1) return@attemptSafeMove false
                    val feet = world.getBlockAt(x, y, z)
                    val head = world.getBlockAt(x, y + 1, z)
                    if (feet.type.isSolid) return@attemptSafeMove false
                    if (head.type.isSolid) return@attemptSafeMove false
                    if (feet.type == Material.LAVA || head.type == Material.LAVA) return@attemptSafeMove false
                    val below = world.getBlockAt(x, y - 1, z)
                    if (inWater) {
                        below.type == Material.WATER
                    } else {
                        !below.type.isAir && (below.type.isSolid || below.type == Material.WATER)
                    }
                } catch (_: RuntimeException) {
                    false
                }
            },
        )

        slathered.remove(key(match.worldName, match.x, match.y, match.z))
        WorldBlockService.convertSlatheredToLog(plugin, block)

        val burst = if (safe != null) {
            Location(world, safe.first + 0.5, safe.second.toDouble() + 0.5, safe.third + 0.5)
        } else {
            logLocation
        }
        val faceCenter = logLocation.clone().add(
            match.facing.modX * 0.55,
            0.0,
            match.facing.modZ * 0.55,
        )
        try {
            world.spawnParticle(
                Particle.BLOCK,
                faceCenter,
                15,
                0.35,
                0.35,
                0.35,
                0.0,
                Material.HONEY_BLOCK.createBlockData(),
            )
            world.spawnParticle(Particle.FALLING_HONEY, faceCenter, 15, 0.35, 0.35, 0.35, 0.02)
            if (safe != null) {
                world.spawnParticle(Particle.POOF, burst, 5, 0.25, 0.25, 0.25, 0.0)
            }
            world.playSound(
                logLocation,
                Sound.ENTITY_PLAYER_BURP,
                SoundCategory.NEUTRAL,
                1F,
                1F,
            )
        } catch (_: RuntimeException) {
            // The world may be shutting down while a spawn is being applied.
        }
        if (safe == null) return null
        return Location(
            world,
            safe.first + 0.5,
            safe.second.toDouble(),
            safe.third + 0.5,
            location.yaw,
            location.pitch,
        )
    }

    private fun nearestSlathered(
        plugin: CobblemonPaperPlugin,
        location: Location,
    ): SlatheredLog? {
        val world = location.world ?: return null
        val range = SaccharineLogRules.DETECTION_RANGE.toDouble()
        var best: SlatheredLog? = null
        var bestDistance = range * range
        for (log in slathered.values) {
            if (log.worldName != world.name) continue
            val dx = (log.x + 0.5) - location.x
            val dy = (log.y + 0.5) - location.y
            val dz = (log.z + 0.5) - location.z
            val distance = dx * dx + dy * dy + dz * dz
            if (distance <= bestDistance) {
                bestDistance = distance
                best = log
            }
        }
        if (best != null) return best
        if (slathered.isNotEmpty()) return null
        // If no log is tracked yet (for example a chunk loaded before this
        // service started), scan a small radius around the spawn. This slow
        // path is throttled and only used while the tracking map is empty so
        // wild spawns never pay a full block scan on the main thread.
        val now = System.nanoTime()
        if (now - lastEmptyScanNanos < 5_000_000_000L) return null
        lastEmptyScanNanos = now
        val scanRadius = 5
        val baseX = location.blockX
        val baseY = location.blockY
        val baseZ = location.blockZ
        for (x in baseX - scanRadius..baseX + scanRadius) {
            for (z in baseZ - scanRadius..baseZ + scanRadius) {
                if (!world.isChunkLoaded(x shr 4, z shr 4)) continue
                for (y in baseY - 3..baseY + 3) {
                    val block = world.getBlockAt(x, y, z)
                    if (WorldBlockService.identify(plugin, block) != "saccharine_log_slathered") continue
                    register(plugin, block)
                    val dx = (x + 0.5) - location.x
                    val dy = (y + 0.5) - location.y
                    val dz = (z + 0.5) - location.z
                    val distance = dx * dx + dy * dy + dz * dz
                    if (distance <= range * range && distance <= bestDistance) {
                        bestDistance = distance
                        best = slathered[key(world.name, x, y, z)]
                    }
                }
            }
        }
        return best
    }
}
