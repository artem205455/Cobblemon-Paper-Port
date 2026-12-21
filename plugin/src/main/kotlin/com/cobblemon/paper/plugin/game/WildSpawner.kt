package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.moves.MoveSetBuilder
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.spawning.SpawnContext
import com.cobblemon.paper.engine.spawning.SpawnSelector
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.blocks.SaccharineLogService
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.block.Biome
import org.bukkit.entity.ArmorStand
import org.bukkit.scheduler.BukkitTask
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Spawns wild Pokémon around online players using the original
 * spawn_pool_world data, the spawn context (biome, light, time, weather and
 * blocks) and the weighted SpawnSelector. Wild Pokémon are represented by
 * persistent invisible marker ArmorStands whose payload is the encoded Pokémon.
 */
class WildSpawner(
    private val plugin: CobblemonPaperPlugin,
    private val game: GameService,
) {
    private var task: BukkitTask? = null

    fun start() {
        if (!plugin.spawnerEnabled) return
        val interval = plugin.spawnerIntervalTicks.coerceAtLeast(1)
        task = plugin.server.scheduler.runTaskTimer(
            plugin,
            Runnable { tick() },
            interval.toLong(),
            interval.toLong(),
        )
    }

    fun stop() {
        task?.cancel()
        task = null
    }

    private fun tick() {
        if (!plugin.isEngineReady || !plugin.isAcceptingTasks) return
        val radius = plugin.spawnerRadius.coerceIn(8, 128)
        val minDistance = plugin.spawnerMinDistance.coerceIn(1, radius)
        val maxWild = plugin.spawnerMaxWildPerPlayer.coerceAtLeast(0)
        if (maxWild == 0) return
        for (player in plugin.server.onlinePlayers) {
            if (!player.isOnline) continue
            if (BattleManager.battleByPlayer(player.uniqueId) != null) continue
            val count = countWildNear(player, radius)
            if (count >= maxWild) continue
            spawnOne(player, radius, minDistance)
        }
    }

    private fun countWildNear(player: org.bukkit.entity.Player, radius: Int): Int =
        player.world.getNearbyEntities(player.location, radius.toDouble(), 32.0, radius.toDouble())
            .count { it is ArmorStand && game.readWildPokemon(it) != null }

    /** Spawns one wild Pokémon at an exact location, used by fishing and commands. */
    fun spawnAt(
        species: com.cobblemon.paper.engine.pokemon.Species,
        level: Int,
        location: Location,
        random: Random = Random.Default,
    ): Boolean {
        val form = species.standardForm
        val moves = MoveSetBuilder.build(form.moves, level, Moves::getByName)
        val pokemon = PokemonFactory.create(
            species = species,
            level = level,
            form = form,
            moves = moves,
            random = random,
        )
        com.cobblemon.paper.engine.battles.BattleMoveSetPreparer.ensureMoves(pokemon)
        val spawnLocation = SaccharineLogService.influenceSpawn(plugin, pokemon, location) ?: location
        val world = spawnLocation.world ?: return false
        val stand = world.spawn(spawnLocation, ArmorStand::class.java)
        configureStand(stand)
        game.registerWildEntity(pokemon.uuid, stand.uniqueId)
        game.writeWildPayload(stand, pokemon)
        PokemonDisplay.attach(plugin, stand, pokemon)
        plugin.wildBehaviour?.register(stand, pokemon)
        return true
    }

    private fun spawnOne(
        player: org.bukkit.entity.Player,
        radius: Int,
        minDistance: Int,
    ): Boolean {
        val random = Random.Default
        val world = player.world
        val center = player.location
        repeat(12) {
            val candidates = findCandidates(player, world, center, radius, minDistance, random)
            if (candidates.isEmpty()) return@repeat
            for (candidate in candidates.shuffled(random)) {
                val pick = SpawnSelector.choose(game.spawnRegistry, candidate.context, random) ?: continue
                val species = game.species.get(pick.entry.species) ?: continue
                val form = species.getForm(pick.entry.aspects)
                val moves = MoveSetBuilder.build(form.moves, pick.level, Moves::getByName)
                val pokemon = PokemonFactory.create(
                    species = species,
                    level = pick.level,
                    form = form,
                    moves = moves,
                    random = random,
                )
                com.cobblemon.paper.engine.battles.BattleMoveSetPreparer.ensureMoves(pokemon)
                val spawnLocation = SaccharineLogService.influenceSpawn(plugin, pokemon, candidate.location)
                    ?: candidate.location
                val stand = world.spawn(spawnLocation, ArmorStand::class.java)
                configureStand(stand)
                game.registerWildEntity(pokemon.uuid, stand.uniqueId)
                game.writeWildPayload(stand, pokemon)
                PokemonDisplay.attach(plugin, stand, pokemon)
                plugin.wildBehaviour?.register(stand, pokemon)
                return true
            }
        }
        return false
    }

    private fun configureStand(stand: ArmorStand) {
        // A marker armor stand has no reachable hitbox, so it cannot be
        // right-clicked. Keep a normal (invisible, invulnerable) hitbox instead.
        stand.setMarker(false)
        stand.setBasePlate(false)
        stand.setVisible(false)
        stand.setGravity(false)
        stand.setInvulnerable(true)
        stand.setPersistent(true)
        stand.setCustomNameVisible(true)
    }

    private data class Candidate(val location: Location, val context: SpawnContext)

    /**
     * Builds every valid position at a random (x, z) column: the surface
     * (grounded or surface water), submerged water, a random cave floor
     * below the surface and the seafloor under an ocean water column.
     */
    private fun findCandidates(
        player: org.bukkit.entity.Player,
        world: World,
        center: Location,
        radius: Int,
        minDistance: Int,
        random: Random,
    ): List<Candidate> {
        val dx = random.nextInt(-radius, radius + 1)
        val dz = random.nextInt(-radius, radius + 1)
        if (dx * dx + dz * dz < minDistance * minDistance) return emptyList()
        val x = center.blockX + dx
        val z = center.blockZ + dz
        if (!world.isChunkLoaded(x shr 4, z shr 4)) return emptyList()
        val topY = world.getHighestBlockYAt(x, z)
        val top = world.getBlockAt(x, topY, z)
        val above = world.getBlockAt(x, topY + 1, z)
        val candidates = mutableListOf<Candidate>()
        if (top.type == Material.WATER) {
            val surfaceY = topY + 1
            val belowWater = world.getBlockAt(x, topY - 1, z).type == Material.WATER
            if (belowWater && random.nextBoolean()) {
                candidates.add(candidate(
                    positionType = "submerged",
                    location = Location(world, x + 0.5, (topY - 1).toDouble(), z + 0.5),
                    floorY = topY - 1,
                    depth = (world.seaLevel - topY).coerceAtLeast(0),
                    random = random,
                ))
            } else {
                candidates.add(candidate(
                    positionType = "surface",
                    location = Location(world, x + 0.5, topY.toDouble(), z + 0.5),
                    floorY = topY,
                    depth = (world.seaLevel - topY).coerceAtLeast(0),
                    random = random,
                ))
            }
            seafloorCandidate(world, x, z, topY, random)?.let(candidates::add)
        } else if (top.type.isSolid && above.type.isAir) {
            candidates.add(candidate(
                positionType = "grounded",
                location = Location(world, x + 0.5, (topY + 1).toDouble(), z + 0.5),
                floorY = topY,
                depth = 0,
                random = random,
            ))
        } else {
            return emptyList()
        }
        caveCandidate(world, x, z, topY, random)?.let(candidates::add)
        return candidates
    }

    private fun candidate(
        positionType: String,
        location: Location,
        floorY: Int,
        depth: Int,
        random: Random,
        canSeeSky: Boolean = positionType == "surface" || positionType == "grounded",
    ): Candidate {
        val world = location.world ?: return Candidate(location, emptySpawnContext(positionType))
        val block = location.block
        val baseMaterial = world.getBlockAt(location.blockX, floorY, location.blockZ).type
        val skyLight = world.getBlockAt(location.blockX, location.blockY, location.blockZ).lightFromSky.toInt()
        val blockLight = block.lightFromBlocks.toInt()
        val biome = world.getBiome(location)
        val context = SpawnContext(
            positionType = positionType,
            biomeMatches = { spec -> game.matchesBiome(biome, spec) },
            baseBlockMatches = { spec -> game.blockMatches(baseMaterial, spec) },
            nearbyBlockMatches = { spec -> nearbyMatches(world, location, spec) },
            structureMatches = { spec -> game.structureMatches(world, location, spec) },
            skyLight = skyLight,
            blockLight = blockLight,
            y = location.blockY,
            depth = depth.coerceAtLeast(0),
            timeOfDay = (world.time % 24000).toInt(),
            isRaining = world.hasStorm(),
            isThundering = world.isThundering(),
            isPokeSnack = false,
            isFishing = false,
            dimension = game.dimensionOf(world),
            canSeeSky = canSeeSky,
            fluidMatches = { spec ->
                val id = spec.lowercase()
                when {
                    location.block.type == Material.WATER -> id.contains("water")
                    location.block.type == Material.LAVA -> id.contains("lava")
                    else -> false
                }
            },
        )
        return Candidate(location, context)
    }

    private fun emptySpawnContext(positionType: String) = SpawnContext(
        positionType = positionType,
        biomeMatches = { false },
        baseBlockMatches = { false },
        nearbyBlockMatches = { false },
        skyLight = 0,
        blockLight = 0,
        y = 0,
        timeOfDay = 0,
        isRaining = false,
        isThundering = false,
    )

    /** Finds the first solid block under the water column at (x, z). */
    private fun seafloorCandidate(world: World, x: Int, z: Int, topY: Int, random: Random): Candidate? {
        var y = topY - 1
        val minY = world.minHeight.coerceAtLeast(1)
        var waterDepth = 1
        while (y >= minY) {
            val material = world.getBlockAt(x, y, z).type
            if (material == Material.WATER) {
                waterDepth++
                y--
                continue
            }
            if (material.isAir) return null
            if (!material.isSolid) return null
            if (waterDepth < 2) return null
            val location = Location(world, x + 0.5, (y + 1).toDouble(), z + 0.5)
            return candidate(
                positionType = "seafloor",
                location = location,
                floorY = y,
                depth = (world.seaLevel - (y + 1)).coerceAtLeast(0),
                random = random,
                canSeeSky = false,
            )
        }
        return null
    }

    /** Looks for a solid floor with two air blocks above it below the surface. */
    private fun caveCandidate(world: World, x: Int, z: Int, topY: Int, random: Random): Candidate? {
        val minY = (world.minHeight + 1).coerceAtLeast(1)
        if (topY - 2 <= minY) return null
        val floors = mutableListOf<Int>()
        var y = topY - 2
        while (y > minY && floors.size < 24) {
            val floor = world.getBlockAt(x, y, z).type
            if (floor.isSolid && !floor.isAir) {
                val first = world.getBlockAt(x, y + 1, z).type
                val second = world.getBlockAt(x, y + 2, z).type
                if (first.isAir && second.isAir) {
                    floors.add(y)
                    y -= 3
                    continue
                }
            }
            y--
        }
        if (floors.isEmpty()) return null
        val floorY = floors[random.nextInt(floors.size)]
        return candidate(
            positionType = "grounded",
            location = Location(world, x + 0.5, (floorY + 1).toDouble(), z + 0.5),
            floorY = floorY,
            depth = 0,
            random = random,
            canSeeSky = false,
        )
    }

    private fun nearbyMatches(world: World, location: Location, spec: String): Boolean {
        val baseX = location.blockX
        val baseY = location.blockY
        val baseZ = location.blockZ
        for (x in baseX - 2..baseX + 2) {
            for (y in baseY - 1..baseY + 1) {
                for (z in baseZ - 2..baseZ + 2) {
                    val material = world.getBlockAt(x, y, z).type
                    if (game.blockMatches(material, spec)) return true
                }
            }
        }
        return false
    }
}
