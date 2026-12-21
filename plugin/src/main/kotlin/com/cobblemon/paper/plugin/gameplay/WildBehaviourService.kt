package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.behaviour.AlphaLevelMatching
import com.cobblemon.paper.engine.behaviour.PokemonBehaviourBundle
import com.cobblemon.paper.engine.behaviour.PokemonBehaviourFactory
import com.cobblemon.paper.engine.behaviour.PokemonQueryState
import com.cobblemon.paper.engine.behaviour.WildActivity
import com.cobblemon.paper.engine.behaviour.WildCombat
import com.cobblemon.paper.engine.behaviour.WildController
import com.cobblemon.paper.engine.behaviour.WildReaction
import com.cobblemon.paper.engine.behaviour.WildState
import com.cobblemon.paper.engine.behaviour.WildTarget
import com.cobblemon.paper.engine.behaviour.WildWorld
import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.movement.BlockPosition
import com.cobblemon.paper.engine.movement.FollowerTerrain
import com.cobblemon.paper.engine.movement.MoveMedium
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.visual.PoseState
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.audio.CobblemonSounds
import com.cobblemon.paper.plugin.blocks.WorldBlockService
import com.cobblemon.paper.plugin.game.GameItemStacks
import com.cobblemon.paper.plugin.game.PokemonDisplay
import com.cobblemon.paper.plugin.game.SnowstormEffects
import org.bukkit.Difficulty
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.block.TileState
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Creeper
import org.bukkit.entity.Enemy
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Piglin
import org.bukkit.entity.PiglinBrute
import org.bukkit.entity.Player
import org.bukkit.entity.Slime
import org.bukkit.persistence.PersistentDataType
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
    var lastAspects: Set<String> = pokemon.activeAspects,
    var lastHeldItem: Identifier? = pokemon.heldItem,
    var lastLevel: Int = pokemon.level,
    var lastMatchingPlayerId: UUID? = null,
    var behaviour: PokemonBehaviourBundle? = null,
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
        for (entry in active.values) {
            try {
                entry.behaviour?.brain?.shutdown()
            } catch (_: RuntimeException) {
                // Best-effort cleanup on shutdown.
            }
        }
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
            refreshBehaviour(plugin, existing, stand)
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
            lastAspects = pokemon.activeAspects,
            lastHeldItem = pokemon.heldItem,
            lastLevel = pokemon.level,
        )
        active[stand.uniqueId] = entry
        refreshBehaviour(plugin, entry, stand)
    }

    /**
     * Builds the original behaviour brain for a wild Pokémon and executes the
     * original auto/species scripts (`apply_species_properties`,
     * `apply_fox_properties`, `apply_bee_properties`, onAdd/onRemove).
     */
    private fun refreshBehaviour(plugin: CobblemonPaperPlugin, entry: ActiveWild, stand: ArmorStand?) {
        val registry = plugin.games?.behaviours ?: return
        val pokemon = entry.pokemon
        val world = stand?.world ?: entry.world.world ?: return
        val previous = entry.behaviour
        if (previous != null && previous.pokemon === pokemon) {
            updateBehaviourState(entry, world, previous.state)
            try {
                previous.brain.reapply()
            } catch (e: RuntimeException) {
                plugin.logger.log(Level.FINE, "Could not refresh wild Pokémon behaviour", e)
            }
            return
        }
        val state = PokemonQueryState()
        updateBehaviourState(entry, world, state)
        state.forcedAspects = pokemon.forcedAspects
        val bundle = try {
            PokemonBehaviourFactory.create(registry, pokemon, state)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.FINE, "Could not initialize wild Pokémon behaviour brain", e)
            return
        }
        if (previous != null) {
            try {
                previous.brain.shutdown()
            } catch (_: RuntimeException) {
                // Best-effort cleanup of the replaced brain.
            }
        }
        entry.behaviour = bundle
    }

    private fun updateBehaviourState(entry: ActiveWild, world: World, state: PokemonQueryState) {
        state.isWild = true
        state.isInParty = false
        state.isPastured = false
        state.isInBattle = entry.controller.inBattle
        state.isInWater = entry.controller.medium == MoveMedium.WATER || entry.controller.medium == MoveMedium.LAVA
        state.isOnGround = entry.controller.medium == MoveMedium.LAND
        state.worldTime = world.fullTime
        state.timeOfDay = world.time.toInt()
        state.isRaining = world.hasStorm()
        state.biomeTags.clear()
        when (world.environment) {
            World.Environment.NORMAL -> state.biomeTags.add("minecraft:is_overworld")
            World.Environment.NETHER -> state.biomeTags.add("minecraft:is_nether")
            World.Environment.THE_END -> state.biomeTags.add("minecraft:is_end")
            else -> Unit
        }
        state.forcedAspects = entry.pokemon.forcedAspects
    }

    fun unregister(standId: UUID) {
        val entry = active.remove(standId) ?: return
        try {
            entry.behaviour?.brain?.shutdown()
        } catch (_: RuntimeException) {
            // Best-effort cleanup when a wild marker is removed.
        }
        PokemonDisplay.setStandMovement(plugin, standId, null, 0.0)
        val stand = findStand(standId)
        if (stand != null && stand.isValid) stand.removeScoreboardTag(WILD_TAG)
    }

    fun syncPokemon(pokemon: Pokemon) {
        val entry = active.values.firstOrNull { it.pokemon.uuid == pokemon.uuid } ?: return
        entry.pokemon = pokemon
        entry.controller.pokemon = pokemon
        entry.lastAspects = pokemon.activeAspects
        entry.lastHeldItem = pokemon.heldItem
        entry.lastLevel = pokemon.level
        refreshBehaviour(plugin, entry, findStand(entry.standId))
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

    /** Original `hit_by_pokeball` callback: a wild Pokémon remembers its thrower. */
    fun onPokeballHit(stand: ArmorStand, wild: Pokemon, thrower: Player) {
        val entry = active[stand.uniqueId] ?: run {
            register(stand, wild)
            active[stand.uniqueId]
        } ?: return
        entry.controller.onPokeballHit(thrower.uniqueId, tickCounter)
    }

    /**
     * Handles the original shears interaction with a wild Pokémon. Returns
     * true when the Pokémon was shearable and the interaction was consumed.
     */
    fun shear(stand: ArmorStand, wild: Pokemon, player: Player): Boolean {
        val entry = active[stand.uniqueId] ?: run {
            register(stand, wild)
            active[stand.uniqueId]
        } ?: return false
        if (!entry.controller.readyForShearing()) return false
        if (!entry.controller.shear()) return false
        entry.lastAspects = entry.pokemon.activeAspects
        entry.lastHeldItem = entry.pokemon.heldItem
        entry.lastLevel = entry.pokemon.level
        plugin.games?.updateWildEntity(entry.pokemon)
        return true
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
                val removed = active.remove(entry.standId)
                if (removed != null) {
                    try {
                        removed.behaviour?.brain?.shutdown()
                    } catch (_: RuntimeException) {
                        // Best-effort cleanup for an invalid marker.
                    }
                }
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
            entry.behaviour?.let { bundle ->
                updateBehaviourState(entry, world, bundle.state)
                try {
                    bundle.brain.tick(now)
                } catch (e: RuntimeException) {
                    plugin.logger.log(Level.FINE, "Wild Pokémon brain tick failed", e)
                }
            }
            val state = entry.controller.tick(now)
            applyMovement(entry, stand, state)
            applyPose(entry, stand, state)
            state.attackTarget?.let { handleAttack(entry, stand, it) }
            syncChangedState(entry, stand)
        }
        tickAlphaLevelMatching(now)
    }

    private fun syncChangedState(entry: ActiveWild, stand: ArmorStand) {
        val aspects = entry.pokemon.activeAspects
        val heldItem = entry.pokemon.heldItem
        val level = entry.pokemon.level
        if (entry.lastAspects == aspects && entry.lastHeldItem == heldItem && entry.lastLevel == level) return
        entry.lastAspects = aspects
        entry.lastHeldItem = heldItem
        entry.lastLevel = level
        plugin.games?.updateWildEntity(entry.pokemon)
    }

    private fun tickAlphaLevelMatching(now: Long) {
        if (now % ALPHA_SENSOR_INTERVAL_TICKS != 0L) return
        val game = plugin.games ?: return
        val registry = plugin.species ?: return
        if (!plugin.isEngineReady) return
        for (entry in active.values.toList()) {
            val pokemon = entry.pokemon
            if (!pokemon.isAlpha || entry.controller.inBattle) {
                entry.lastMatchingPlayerId = null
                continue
            }
            val stand = findStand(entry.standId) ?: continue
            val world = stand.world
            val nearestPlayer = try {
                world.players
                    .filter { it.isOnline && !it.isDead && it.world === world }
                    .minByOrNull { it.location.distanceSquared(stand.location) }
            } catch (_: RuntimeException) {
                null
            }
            if (nearestPlayer == null ||
                nearestPlayer.location.distanceSquared(stand.location) > AlphaLevelMatching.RADIUS_SQR
            ) {
                entry.lastMatchingPlayerId = null
                continue
            }
            if (entry.lastMatchingPlayerId != nearestPlayer.uniqueId) {
                entry.lastMatchingPlayerId = nearestPlayer.uniqueId
                CobblemonSounds.playCry(
                    stand.location,
                    pokemon.species.id.path,
                    pokemon.form.name,
                    0.8F,
                )
                SnowstormEffects.playParticle(
                    plugin,
                    "cobblemon:statup_actor",
                    stand.location,
                )
            }
            val session = plugin.sessions?.session(nearestPlayer.uniqueId) ?: continue
            val strongest = session.partyPokemon().maxOfOrNull { it.level } ?: continue
            val oldMax = WildCombat.maxHealth(pokemon.maxHealth)
            val newLevel = AlphaLevelMatching.applyLevelMatching(pokemon, strongest) { id ->
                registry.get(id)
            } ?: continue
            val newMax = WildCombat.maxHealth(pokemon.maxHealth)
            if (oldMax > 0 && newMax > 0) {
                val ratio = entry.health.toDouble() / oldMax
                entry.health = kotlin.math.ceil(ratio * newMax).toInt().coerceAtLeast(1)
            }
            entry.controller.pokemon = pokemon
            entry.lastLevel = newLevel
            entry.lastAspects = pokemon.activeAspects
            game.updateWildEntity(pokemon)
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
        private const val ALPHA_SENSOR_INTERVAL_TICKS = 20L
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

    override fun mobGriefing(): Boolean =
        world?.getGameRuleValue(org.bukkit.GameRules.MOB_GRIEFING) ?: true

    override fun isFlower(x: Int, y: Int, z: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        val material = block.type
        if (material.isAir) return false
        return try {
            val data = block.blockData
            if (data is org.bukkit.block.data.Waterlogged && data.isWaterlogged) return false
            if (!org.bukkit.Tag.FLOWERS.isTagged(material)) return false
            if (material == Material.SUNFLOWER) {
                return (data as? org.bukkit.block.data.Bisected)?.half ==
                    org.bukkit.block.data.Bisected.Half.TOP
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun blockAge(x: Int, y: Int, z: Int): Int {
        val block = blockAt(x, y, z) ?: return 0
        if (isSaccharineLeaves(x, y, z)) return WorldBlockService.saccharineAge(plugin, block)
        return try {
            (block.blockData as? org.bukkit.block.data.Ageable)?.age ?: 0
        } catch (_: RuntimeException) {
            0
        }
    }

    override fun blockHasGlowBerries(x: Int, y: Int, z: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        return try {
            (block.blockData as? org.bukkit.block.data.type.CaveVinesPlant)?.hasBerries() == true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun clearGlowBerries(x: Int, y: Int, z: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        return try {
            val data = block.blockData as? org.bukkit.block.data.type.CaveVinesPlant ?: return false
            data.setBerries(false)
            block.setBlockData(data)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun setBlockAge(x: Int, y: Int, z: Int, age: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        if (isSaccharineLeaves(x, y, z)) return WorldBlockService.setSaccharineAge(plugin, block, age)
        return try {
            val data = block.blockData as? org.bukkit.block.data.Ageable ?: return false
            data.age = age.coerceIn(0, data.maximumAge)
            block.setBlockData(data)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun setBlock(x: Int, y: Int, z: Int, spec: String): Boolean {
        val block = blockAt(x, y, z) ?: return false
        val material = Material.matchMaterial(spec) ?: return false
        return try {
            block.setType(material, false)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun destroyBlock(x: Int, y: Int, z: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        return try {
            block.setType(Material.AIR, false)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun dropItem(x: Int, y: Int, z: Int, item: String, count: Int): Boolean {
        val world = world ?: return false
        if (count <= 0) return false
        val stack = Material.matchMaterial(item)?.let { material ->
            if (material.isAir) null else org.bukkit.inventory.ItemStack(material, count.coerceAtMost(64))
        } ?: GameItemStacks.create(plugin, item, count) ?: return false
        return try {
            world.dropItemNaturally(Location(world, x + 0.5, y + 0.5, z + 0.5), stack)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun playSound(
        x: Double,
        y: Double,
        z: Double,
        sound: String,
        volume: Float,
        pitch: Float,
    ): Boolean {
        val world = world ?: return false
        val key = if (sound.contains(':')) sound else "minecraft:$sound"
        val event = net.kyori.adventure.sound.Sound.sound(
            net.kyori.adventure.key.Key.key(key),
            net.kyori.adventure.sound.Sound.Source.NEUTRAL,
            volume,
            pitch,
        )
        return try {
            for (player in world.players) {
                if (player.location.distanceSquared(Location(world, x, y, z)) <= 64.0 * 64.0) {
                    player.playSound(event, x, y, z)
                }
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    override fun playAnimation(name: String): Boolean =
        PokemonDisplay.playNamedAnimation(plugin, standId, listOf(name), 1.0)

    override fun isSaccharineLeaves(x: Int, y: Int, z: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        return WorldBlockService.identify(plugin, block) == "saccharine_leaves"
    }

    override fun nearbyHives(x: Int, y: Int, z: Int, radius: Int): List<BlockPosition> {
        val world = world ?: return emptyList()
        val result = mutableListOf<BlockPosition>()
        val r = radius.coerceIn(1, 32)
        for (dx in -r..r) {
            for (dz in -r..r) {
                val tx = x + dx
                val tz = z + dz
                if (!isChunkLoaded(tx, tz)) continue
                for (dy in -4..4) {
                    val ty = y + dy
                    if (!isHive(tx, ty, tz)) continue
                    result.add(BlockPosition(tx, ty, tz))
                }
            }
        }
        return result
    }

    override fun hiveHasSpace(x: Int, y: Int, z: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        val state = block.state
        if (state is org.bukkit.block.Beehive && state.isFull) return false
        return hiveEntries(block).size < HIVE_CAPACITY
    }

    override fun hiveIsFireNearby(x: Int, y: Int, z: Int): Boolean {
        for (dx in -2..2) {
            for (dy in -1..1) {
                for (dz in -2..2) {
                    val material = typeAt(x + dx, y + dy, z + dz)
                    if (material == Material.FIRE || material == Material.SOUL_FIRE) return true
                }
            }
        }
        return false
    }

    override fun hiveAddOccupant(x: Int, y: Int, z: Int, hasNectar: Boolean): Boolean {
        val block = blockAt(x, y, z) ?: return false
        if (!hiveHasSpace(x, y, z)) return false
        val state = block.state as? TileState ?: return false
        val entries = hiveEntries(block)
        val world = world ?: return false
        entries.add(world.fullTime + if (hasNectar) HIVE_NECTAR_DURATION_TICKS else HIVE_EMPTY_DURATION_TICKS)
        state.persistentDataContainer.set(
            hiveEntriesKey(),
            PersistentDataType.STRING,
            entries.joinToString(","),
        )
        state.update()
        if (hasNectar) {
            val increment = if (java.util.concurrent.ThreadLocalRandom.current().nextInt(100) == 0) 2 else 1
            val current = hiveHoneyLevel(x, y, z)
            hiveSetHoneyLevel(x, y, z, current + increment)
        }
        return true
    }

    override fun hiveHoneyLevel(x: Int, y: Int, z: Int): Int {
        val block = blockAt(x, y, z) ?: return 0
        return try {
            (block.blockData as? org.bukkit.block.data.type.Beehive)?.honeyLevel ?: 0
        } catch (_: RuntimeException) {
            0
        }
    }

    override fun hiveSetHoneyLevel(x: Int, y: Int, z: Int, level: Int): Boolean {
        val block = blockAt(x, y, z) ?: return false
        return try {
            val data = block.blockData as? org.bukkit.block.data.type.Beehive ?: return false
            data.honeyLevel = level.coerceIn(0, data.maximumHoneyLevel)
            block.setBlockData(data)
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun isHive(x: Int, y: Int, z: Int): Boolean {
        val material = typeAt(x, y, z)
        return material == Material.BEEHIVE || material == Material.BEE_NEST
    }

    private fun hiveEntriesKey(): NamespacedKey = NamespacedKey(plugin, "wild_hive_entries")

    private fun hiveEntries(block: org.bukkit.block.Block): MutableList<Long> {
        val state = block.state as? TileState ?: return mutableListOf()
        val now = world?.fullTime ?: 0L
        val raw = state.persistentDataContainer
            .get(hiveEntriesKey(), PersistentDataType.STRING)
            ?: return mutableListOf()
        return raw.split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { it > now }
            .toMutableList()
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
        private const val HIVE_CAPACITY = 3
        private const val HIVE_NECTAR_DURATION_TICKS = 2400L
        private const val HIVE_EMPTY_DURATION_TICKS = 600L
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
