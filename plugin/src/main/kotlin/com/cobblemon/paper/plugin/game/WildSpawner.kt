package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.moves.MoveSetBuilder
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.spawning.SpawnContext
import com.cobblemon.paper.engine.spawning.SpawnSelector
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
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
    private val wildCounts = java.util.concurrent.ConcurrentHashMap<UUID, Int>()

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
            if (spawnOne(player, radius, minDistance)) {
                wildCounts[player.uniqueId] = count + 1
            }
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
        val world = location.world ?: return false
        val stand = world.spawn(location, ArmorStand::class.java)
        configureStand(stand)
        game.registerWildEntity(pokemon.uuid, stand.uniqueId)
        game.writeWildPayload(stand, pokemon)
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
            val candidate = findCandidate(player, world, center, radius, minDistance, random) ?: return@repeat
            val pick = SpawnSelector.choose(game.spawnRegistry, candidate.context, random) ?: return@repeat
            val species = game.species.get(pick.entry.species) ?: return@repeat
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
            val stand = world.spawn(candidate.location, ArmorStand::class.java)
            configureStand(stand)
            game.registerWildEntity(pokemon.uuid, stand.uniqueId)
            game.writeWildPayload(stand, pokemon)
            return true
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
        stand.setCustomNameVisible(true)
    }

    private data class Candidate(val location: Location, val context: SpawnContext)

    private fun findCandidate(
        player: org.bukkit.entity.Player,
        world: World,
        center: Location,
        radius: Int,
        minDistance: Int,
        random: Random,
    ): Candidate? {
        val dx = random.nextInt(-radius, radius + 1)
        val dz = random.nextInt(-radius, radius + 1)
        if (dx * dx + dz * dz < minDistance * minDistance) return null
        val x = center.blockX + dx
        val z = center.blockZ + dz
        if (!world.isChunkLoaded(x shr 4, z shr 4)) return null
        val topY = world.getHighestBlockYAt(x, z)
        val top = world.getBlockAt(x, topY, z)
        val above = world.getBlockAt(x, topY + 1, z)
        val spawnLocation: Location
        val positionType: String
        val depth: Int
        when {
            top.type == Material.WATER -> {
                val belowWater = world.getBlockAt(x, topY - 1, z).type == Material.WATER
                if (belowWater && random.nextBoolean()) {
                    positionType = "submerged"
                    spawnLocation = Location(world, x + 0.5, (topY - 1).toDouble(), z + 0.5)
                } else {
                    positionType = "surface"
                    spawnLocation = Location(world, x + 0.5, topY.toDouble(), z + 0.5)
                }
                depth = (world.seaLevel - topY).coerceAtLeast(0)
            }
            top.type.isSolid && above.type.isAir -> {
                positionType = "grounded"
                spawnLocation = Location(world, x + 0.5, (topY + 1).toDouble(), z + 0.5)
                depth = 0
            }
            else -> return null
        }
        val blockLight = spawnLocation.block.lightFromBlocks.toInt()
        val skyLight = world.getBlockAt(x, topY, z).lightFromSky.toInt()
        val biome = world.getBiome(spawnLocation)
        val baseMaterial = world.getBlockAt(x, spawnLocation.blockY - 1, z).type
        val context = SpawnContext(
            positionType = positionType,
            biomeMatches = { spec -> game.matchesBiome(biome, spec) },
            baseBlockMatches = { spec -> game.blockMatches(baseMaterial, spec) },
            nearbyBlockMatches = { spec -> nearbyMatches(world, spawnLocation, spec) },
            structureMatches = { spec -> game.structureMatches(world, spawnLocation, spec) },
            skyLight = skyLight,
            blockLight = blockLight,
            y = spawnLocation.blockY,
            depth = depth,
            timeOfDay = (world.time % 24000).toInt(),
            isRaining = world.hasStorm(),
            isThundering = world.isThundering(),
            isPokeSnack = false,
            isFishing = false,
            dimension = game.dimensionOf(world),
        )
        return Candidate(spawnLocation, context)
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
