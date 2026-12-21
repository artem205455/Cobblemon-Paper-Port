package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.behaviour.WildActivity
import com.cobblemon.paper.engine.behaviour.WildCombat
import com.cobblemon.paper.engine.behaviour.WildController
import com.cobblemon.paper.engine.behaviour.WildReaction
import com.cobblemon.paper.engine.behaviour.WildState
import com.cobblemon.paper.engine.behaviour.WildTarget
import com.cobblemon.paper.engine.behaviour.WildWorld
import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.movement.FollowerTerrain
import com.cobblemon.paper.engine.movement.MoveMedium
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.visual.PoseState
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.PokemonDisplay
import org.bukkit.Difficulty
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Creeper
import org.bukkit.entity.Enemy
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Piglin
import org.bukkit.entity.PiglinBrute
import org.bukkit.entity.Player
import org.bukkit.entity.Slime
import org.bukkit.scheduler.BukkitTask
import java.util.UUID
import java.util.logging.Level
import kotlin.math.abs

internal class ActiveWild(
    val standId: UUID,
    var pokemon: Pokemon,
    var controller: WildController,
    val world: BukkitWildWorld,
    var lastLocation: Location,
    var worldName: String,
    var health: Int,
    var lastPose: PoseState? = null,
)

/**
 * Server-side wild Pokémon behaviour.
 *
 * The wild marker ArmorStand remains the carrier/hitbox and its original rig
 * only renders the state. [WildController] owns wandering, species speeds,
 * water/land/hover movement, resting, herds, fleeing and fighting; this service
 * applies that state to the Paper entity, starts Showdown battles when an
 * aggressive wild Pokémon is attacked by an eligible player, and pauses the
 * wild AI while a Showdown battle is active.
 */
class WildBehaviourService(private val plugin: CobblemonPaperPlugin) {
    private val active = HashMap<UUID, ActiveWild>()
    private val followerCounts = HashMap<UUID, Int>()
    private var task: BukkitTask? = null
    private var tickCounter = 0L

    internal val activeEntries: Collection<ActiveWild> get() = active.values

    internal fun followersOf(standId: UUID): Int = followerCounts[standId] ?: 0

    fun start() {
        if (task != null) return
        task = plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
        if (!plugin.isEngineReady) return
        for (world in plugin.server.worlds.toList()) {
            for (entity in world.entities.toList()) {
                val stand = entity as? ArmorStand ?: continue
                val wild = plugin.games?.readWildPokemon(stand) ?: continue
                PokemonDisplay.attach(plugin, stand, wild)
                register(stand, wild)
            }
        }
    }

    fun shutdown() {
        task?.cancel()
        task = null
        active.clear()
        followerCounts.clear()
    }

    fun restoreIfWild(stand: ArmorStand) {
        if (!plugin.isAcceptingTasks || !plugin.isEngineReady) return
        if (!stand.isValid) return
        if (active.containsKey(stand.uniqueId)) return
        val wild = plugin.games?.readWildPokemon(stand) ?: return
        register(stand, wild)
    }

    fun register(stand: ArmorStand, pokemon: Pokemon) {
        if (!plugin.isAcceptingTasks || !stand.isValid) return
        val world = stand.world
        val existing = active[stand.uniqueId]
        if (existing != null) {
            existing.pokemon = pokemon
            existing.controller.pokemon = pokemon
            existing.world.world = world
            return
        }
        // Keep the marker damageable so left-clicks fire EntityDamageByEntityEvent;
        // WildEntityListener cancels the actual damage and forwards the hit.
        stand.setInvulnerable(false)
        stand.addScoreboardTag(WILD_TAG)
        val bukkitWorld = BukkitWildWorld(plugin, this, world, stand.uniqueId)
        val controller = WildController(
            pokemon = pokemon,
            world = bukkitWorld,
            x = stand.location.x,
            y = stand.location.y,
            z = stand.location.z,
            yaw = stand.location.yaw,
        )
        val entry = ActiveWild(
            standId = stand.uniqueId,
            pokemon = pokemon,
            controller = controller,
            world = bukkitWorld,
            lastLocation = stand.location.clone(),
            worldName = world.name,
            health = WildCombat.maxHealth(pokemon.maxHealth),
        )
        active[stand.uniqueId] = entry
    }

    fun unregister(standId: UUID) {
        active.remove(standId) ?: return
        PokemonDisplay.setStandMovement(plugin, standId, null, 0.0)
        val stand = findStand(standId)
        if (stand != null && stand.isValid) stand.removeScoreboardTag(WILD_TAG)
    }

    fun syncPokemon(pokemon: Pokemon) {
        val entry = active.values.firstOrNull { it.pokemon.uuid == pokemon.uuid } ?: return
        entry.pokemon = pokemon
        entry.controller.pokemon = pokemon
    }

    fun pauseForBattle(standId: UUID) {
        val entry = active[standId] ?: return
        entry.controller.onBattleStarted()
        PokemonDisplay.setStandMovement(plugin, standId, null, 0.0)
        entry.lastPose = null
    }

    fun resumeAfterBattle(standId: UUID) {
        val entry = active[standId] ?: return
        entry.controller.onBattleEnded(tickCounter)
        PokemonDisplay.setStandMovement(plugin, standId, null, 0.0)
        entry.lastPose = null
    }

    fun onDamaged(stand: ArmorStand, wild: Pokemon, damager: Entity) {
        val entry = active[stand.uniqueId] ?: run {
            register(stand, wild)
            active[stand.uniqueId]
        } ?: return
        val attacker = targetFor(damager) ?: return
        val reaction = entry.controller.onAttacked(attacker, tickCounter)
        if (reaction == WildReaction.RETALIATE && damager is Player) {
            maybeStartAggressiveBattle(damager, wild, stand)
        }
    }

    private fun maybeStartAggressiveBattle(player: Player, wild: Pokemon, stand: ArmorStand) {
        if (!plugin.isEngineReady || player.isDead || !player.isOnline) return
        if (player.gameMode == GameMode.SPECTATOR) return
        val game = plugin.games ?: return
        if (!game.isBattleReady) return
        if (BattleManager.battleByPlayer(player.uniqueId) != null) return
        val entry = active[stand.uniqueId] ?: return
        if (entry.controller.inBattle) return
        val session = plugin.sessions?.session(player.uniqueId) ?: return
        if (session.stores == null) return
        if (session.partyPokemon().none { !it.isFainted }) return
        game.startWildBattle(player, wild, stand)
    }

    internal fun locationOf(standId: UUID): Location? {
        val entry = active[standId] ?: return null
        val world = entry.world.world ?: return null
        return Location(world, entry.controller.x, entry.controller.y, entry.controller.z)
    }

    private fun targetFor(entity: Entity): WildTarget? {
        if (entity is Player) return playerTarget(entity)
        if (entity !is LivingEntity) return null
        val wildEntry = active[entity.uniqueId]
        val pokemon = wildEntry?.pokemon
            ?: (entity as? ArmorStand)?.let { plugin.games?.readWildPokemon(it) }
        return WildTarget(
            id = entity.uniqueId,
            x = entity.location.x,
            y = entity.location.y,
            z = entity.location.z,
            isPlayer = false,
            pokemon = pokemon,
            alive = !entity.isDead && entity.health > 0.0,
            inBattle = wildEntry?.controller?.inBattle == true,
        )
    }

    fun playerTarget(player: Player): WildTarget {
        val session = plugin.sessions?.session(player.uniqueId)
        val hasParty = session?.partyPokemon()?.any { !it.isFainted } == true
        return WildTarget(
            id = player.uniqueId,
            x = player.location.x,
            y = player.location.y,
            z = player.location.z,
            isPlayer = true,
            alive = player.isOnline && !player.isDead,
            hasParty = hasParty,
            inBattle = BattleManager.battleByPlayer(player.uniqueId) != null,
            sneaking = player.isSneaking,
            spectator = player.gameMode == GameMode.SPECTATOR,
        )
    }

    private fun wildTarget(entry: ActiveWild, followers: Int): WildTarget {
        val statePokemon = entry.pokemon
        return WildTarget(
            id = entry.standId,
            x = entry.controller.x,
            y = entry.controller.y,
            z = entry.controller.z,
            isPlayer = false,
            pokemon = statePokemon,
            alive = entry.health > 0,
            inBattle = entry.controller.inBattle,
            herdMaxSize = statePokemon.form.behaviour.herd.maxSize,
            herdFollowers = followers,
            herdLeaderId = entry.controller.herdLeaderId,
            drowsy = entry.controller.drowsy,
            sleeping = entry.controller.sleeping,
            moving = entry.controller.moving,
            medium = entry.controller.medium,
        )
    }

    private fun tick() {
        if (!plugin.isEngineReady || !plugin.isAcceptingTasks) return
        if (active.isEmpty()) return
        tickCounter++
        val now = tickCounter
        followerCounts.clear()
        for (entry in active.values) {
            val leaderId = entry.controller.herdLeaderId ?: continue
            followerCounts[leaderId] = (followerCounts[leaderId] ?: 0) + 1
        }
        for (entry in active.values.toList()) {
            if (active[entry.standId] !== entry) continue
            val stand = findStand(entry.standId)
            if (stand == null || !stand.isValid) {
                active.remove(entry.standId)
                continue
            }
            if (stand.world !== entry.world.world) {
                entry.world.world = stand.world
                entry.worldName = stand.world.name
                entry.lastLocation = stand.location.clone()
            }
            val world = stand.world
            val nearPlayer = world.players.any {
                it.isOnline && it.world === world && it.location.distanceSquared(stand.location) <= 48.0 * 48.0
            }
            if (!nearPlayer && !entry.controller.inBattle) {
                clearPose(entry)
                continue
            }
            val state = entry.controller.tick(now)
            applyMovement(entry, stand, state)
            applyPose(entry, stand, state)
            state.attackTarget?.let { handleAttack(entry, stand, it) }
        }
    }

    private fun applyMovement(entry: ActiveWild, stand: ArmorStand, state: WildState) {
        val world = stand.world
        val current = stand.location
        if (current.world === world &&
            abs(current.x - state.x) <= 0.0001 &&
            abs(current.y - state.y) <= 0.0001 &&
            abs(current.z - state.z) <= 0.0001 &&
            abs(current.yaw - state.yaw) <= 0.05F
        ) {
            entry.lastLocation = Location(world, state.x, state.y, state.z, state.yaw, 0F)
            return
        }
        val location = Location(world, state.x, state.y, state.z, state.yaw, 0F)
        try {
            stand.teleport(location)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Could not move wild Pokémon ${entry.standId}", e)
        }
        entry.lastLocation = location
    }

    private fun applyPose(entry: ActiveWild, stand: ArmorStand, state: WildState) {
        val pose = poseFor(state)
        if (pose == null) {
            clearPose(entry)
            return
        }
        val refresh = pose != entry.lastPose ||
            state.moving ||
            pose == PoseState.SLEEP ||
            pose == PoseState.HOVER
        if (!refresh) return
        val seconds = if (pose == PoseState.SLEEP) 1.0 else 0.35
        PokemonDisplay.setStandMovement(plugin, stand.uniqueId, pose, seconds)
        entry.lastPose = pose
    }

    private fun clearPose(entry: ActiveWild) {
        if (entry.lastPose == null) return
        PokemonDisplay.setStandMovement(plugin, entry.standId, null, 0.0)
        entry.lastPose = null
    }

    private fun poseFor(state: WildState): PoseState? {
        if (state.activity == WildActivity.BATTLE) return null
        if (state.sleeping) return PoseState.SLEEP
        if (state.moving) {
            return when {
                state.medium == MoveMedium.WATER || state.medium == MoveMedium.LAVA -> PoseState.SWIM
                state.medium == MoveMedium.AIR -> PoseState.FLY
                state.running -> PoseState.RUN
                else -> PoseState.WALK
            }
        }
        if (state.medium == MoveMedium.AIR) return PoseState.HOVER
        return null
    }

    private fun handleAttack(entry: ActiveWild, stand: ArmorStand, target: WildTarget) {
        val damage = WildCombat.attackDamage(entry.pokemon.attack).toDouble()
        PokemonDisplay.playStandState(plugin, stand.uniqueId, PoseState.ATTACK, 1.0)
        if (target.isPlayer) {
            val player = plugin.server.getPlayer(target.id) ?: return
            if (!player.isOnline || player.isDead || player.gameMode == GameMode.SPECTATOR) return
            player.damage(damage, stand)
            return
        }
        val targetEntry = active[target.id] ?: return
        targetEntry.health -= WildCombat.attackDamage(entry.pokemon.attack)
        if (targetEntry.health <= 0) {
            plugin.games?.removeWildEntity(targetEntry.pokemon.uuid)
            return
        }
        val attacker = WildTarget(
            id = stand.uniqueId,
            x = entry.controller.x,
            y = entry.controller.y,
            z = entry.controller.z,
            isPlayer = false,
            pokemon = entry.pokemon,
            alive = true,
            inBattle = entry.controller.inBattle,
            medium = entry.controller.medium,
            moving = entry.controller.moving,
        )
        targetEntry.controller.onAttacked(attacker, tickCounter)
    }

    private fun findStand(standId: UUID): ArmorStand? = try {
        plugin.server.getEntity(standId) as? ArmorStand
    } catch (_: RuntimeException) {
        null
    }

    companion object {
        const val WILD_TAG = "cobblemonpaper_wild"
    }
}

internal class BukkitWildWorld(
    private val plugin: CobblemonPaperPlugin,
    private val service: WildBehaviourService,
    var world: World?,
    private val standId: UUID,
) : WildWorld {    override fun isSolid(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z).isSolid

    override fun isWater(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) == Material.WATER

    override fun isLava(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) == Material.LAVA

    override fun isHazard(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) in HAZARDS

    override fun isChunkLoaded(x: Int, z: Int): Boolean {
        val world = world ?: return false
        return world.isChunkLoaded(x shr 4, z shr 4)
    }

    override fun minY(): Int = world?.minHeight ?: -64

    override fun maxY(): Int = world?.maxHeight ?: 320

    override fun timeOfDay(): Int = ((world?.time ?: 0L) % 24000L).toInt()

    override fun isRaining(): Boolean = world?.hasStorm() == true

    override fun isThundering(): Boolean = world?.isThundering() == true

    override fun difficultyPeaceful(): Boolean = world?.difficulty == Difficulty.PEACEFUL

    override fun blockLight(x: Int, y: Int, z: Int): Int = blockAt(x, y, z)?.lightFromBlocks?.toInt() ?: 0

    override fun skyLight(x: Int, y: Int, z: Int): Int = blockAt(x, y, z)?.lightFromSky?.toInt() ?: 0

    override fun canSeeSky(x: Int, y: Int, z: Int): Boolean {
        val world = world ?: return false
        if (!isChunkLoaded(x, z)) return false
        return y > world.getHighestBlockYAt(x, z)
    }

    override fun isAir(x: Int, y: Int, z: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        return block.type.isAir
    }

    override fun isEmptyFluid(x: Int, y: Int, z: Int): Boolean {
        val type = typeAt(x, y, z)
        return type != Material.WATER && type != Material.LAVA
    }

    override fun blockMatches(x: Int, y: Int, z: Int, spec: String): Boolean {
        val game = plugin.games ?: return false
        return game.blockMatches(typeAt(x, y, z), spec)
    }

    override fun biomeMatches(x: Int, y: Int, z: Int, spec: String): Boolean {
        val world = world ?: return false
        val game = plugin.games ?: return false
        if (!isChunkLoaded(x, z)) return false
        return game.matchesBiome(world.getBiome(x, y, z), spec)
    }

    override fun fluidMatches(x: Int, y: Int, z: Int, spec: String): Boolean {
        val id = spec.trim().lowercase().substringAfter(':')
        val type = typeAt(x, y, z)
        return when {
            id == "empty" -> type != Material.WATER && type != Material.LAVA
            id.contains("water") -> type == Material.WATER
            id.contains("lava") -> type == Material.LAVA
            else -> false
        }
    }

    override fun nearbyPlayers(): List<WildTarget> {
        val world = world ?: return emptyList()
        val location = service.locationOf(standId) ?: return emptyList()
        return try {
            world.getNearbyEntities(location, NEARBY_RADIUS, NEARBY_RADIUS, NEARBY_RADIUS)
                .filterIsInstance<Player>()
                .filter { it.isOnline && !it.isDead && it.gameMode != GameMode.SPECTATOR }
                .map(service::playerTarget)
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    override fun nearbyPokemon(): List<WildTarget> {
        val location = service.locationOf(standId) ?: return emptyList()
        val world = world ?: return emptyList()
        val result = mutableListOf<WildTarget>()
        for (entry in service.activeEntries) {
            if (entry.standId == standId) continue
            if (entry.worldName != world.name) continue
            if (entry.controller.x == location.x && entry.controller.z == location.z) continue
            val dx = entry.controller.x - location.x
            val dy = entry.controller.y - location.y
            val dz = entry.controller.z - location.z
            if (dx * dx + dy * dy + dz * dz > NEARBY_RADIUS * NEARBY_RADIUS) continue
            result.add(serviceTarget(entry, service.followersOf(entry.standId)))
        }
        return result
    }

    private fun serviceTarget(entry: ActiveWild, followers: Int): WildTarget {
        val pokemon = entry.pokemon
        return WildTarget(
            id = entry.standId,
            x = entry.controller.x,
            y = entry.controller.y,
            z = entry.controller.z,
            isPlayer = false,
            pokemon = pokemon,
            alive = entry.health > 0,
            inBattle = entry.controller.inBattle,
            herdMaxSize = pokemon.form.behaviour.herd.maxSize,
            herdFollowers = followers,
            herdLeaderId = entry.controller.herdLeaderId,
            drowsy = entry.controller.drowsy,
            sleeping = entry.controller.sleeping,
            moving = entry.controller.moving,
            medium = entry.controller.medium,
        )
    }

    override fun nearbyAttackers(): List<WildTarget> {
        val world = world ?: return emptyList()
        val location = service.locationOf(standId) ?: return emptyList()
        return try {
            world.getNearbyEntities(location, NEARBY_RADIUS, NEARBY_RADIUS, NEARBY_RADIUS)
                .filterIsInstance<LivingEntity>()
                .filter { it !is Player && it !is ArmorStand && !it.isDead && it.health > 0.0 }
                .mapNotNull { entity ->
                    val activeEntry = service.activeEntries.firstOrNull { it.standId == entity.uniqueId }
                    WildTarget(
                        id = entity.uniqueId,
                        x = entity.location.x,
                        y = entity.location.y,
                        z = entity.location.z,
                        isPlayer = false,
                        pokemon = activeEntry?.pokemon,
                        alive = true,
                        inBattle = activeEntry?.controller?.inBattle == true,
                        medium = activeEntry?.controller?.medium ?: MoveMedium.LAND,
                    )
                }
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    override fun nearbyHostiles(): List<WildTarget> {
        val world = world ?: return emptyList()
        val location = service.locationOf(standId) ?: return emptyList()
        return try {
            world.getNearbyEntities(location, HOSTILE_RANGE, HOSTILE_RANGE, HOSTILE_RANGE)
                .filterIsInstance<LivingEntity>()
                .filter { entity ->
                    entity is Enemy &&
                        entity !is Creeper &&
                        entity !is Slime &&
                        entity !is Piglin &&
                        entity !is PiglinBrute &&
                        !entity.isDead &&
                        entity.health > 0.0
                }
                .map { entity ->
                    WildTarget(
                        id = entity.uniqueId,
                        x = entity.location.x,
                        y = entity.location.y,
                        z = entity.location.z,
                        isPlayer = false,
                        alive = true,
                    )
                }
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

    override fun worldSpawn(): com.cobblemon.paper.engine.movement.BlockPosition? {
        val world = world ?: return null
        return try {
            val spawn = world.spawnLocation
            com.cobblemon.paper.engine.movement.BlockPosition(spawn.blockX, spawn.blockY, spawn.blockZ)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun blockAt(x: Int, y: Int, z: Int): org.bukkit.block.Block? {
        val world = world ?: return null
        if (!isChunkLoaded(x, z)) return null
        if (y < world.minHeight || y >= world.maxHeight) return null
        return world.getBlockAt(x, y, z)
    }

    private fun typeAt(x: Int, y: Int, z: Int): Material =
        blockAt(x, y, z)?.type ?: Material.AIR

    companion object {
        private const val NEARBY_RADIUS = 24.0
        private const val HOSTILE_RANGE = 8.0
        private val HAZARDS = setOf(
            Material.FIRE,
            Material.SOUL_FIRE,
            Material.MAGMA_BLOCK,
            Material.CACTUS,
            Material.SWEET_BERRY_BUSH,
            Material.WITHER_ROSE,
            Material.POWDER_SNOW,
            Material.CAMPFIRE,
            Material.SOUL_CAMPFIRE,
            Material.POINTED_DRIPSTONE,
        )
    }
}
