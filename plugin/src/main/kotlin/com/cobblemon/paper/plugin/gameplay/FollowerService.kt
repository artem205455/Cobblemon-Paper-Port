package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.battles.BattleManager
import com.cobblemon.paper.engine.behaviour.OwnedAttacker
import com.cobblemon.paper.engine.behaviour.OwnedBehaviour
import com.cobblemon.paper.engine.behaviour.OwnedTaskRules
import com.cobblemon.paper.engine.behaviour.PokemonBehaviourBundle
import com.cobblemon.paper.engine.behaviour.PokemonBehaviourFactory
import com.cobblemon.paper.engine.behaviour.PokemonQueryState
import com.cobblemon.paper.engine.behaviour.WildCombat
import com.cobblemon.paper.engine.movement.FollowerController
import com.cobblemon.paper.engine.movement.FollowerPlacement
import com.cobblemon.paper.engine.movement.FollowerTerrain
import com.cobblemon.paper.engine.movement.MoveMedium
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.visual.PoseState
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.PokemonDisplay
import com.cobblemon.paper.plugin.game.VisualEffects
import com.cobblemon.paper.plugin.session.PlayerSession
import com.google.gson.JsonParser
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.scheduler.BukkitTask
import java.util.UUID
import java.util.logging.Level
import kotlin.math.abs
import kotlin.math.floor

/**
 * Caught Pokémon followers in the world.
 *
 * A released party Pokémon is represented by one invisible persistent marker
 * ArmorStand (its server-side carrier) and the original animated rig attached
 * by [PokemonDisplay]. The [FollowerController] owns all navigation and
 * movement; ItemDisplay rig parts only render the result and never navigate.
 * State is stored on the carrier's PersistentDataContainer, so a released
 * follower survives a server restart and is restored when its chunk loads.
 * Recall removes the carrier and its visual rig and frees their resources.
 */
class FollowerService(private val plugin: CobblemonPaperPlugin) {
    private class ActiveFollower(
        val ownerId: UUID,
        var pokemon: Pokemon,
        var partySlot: Int,
        var standId: UUID,
        val controller: FollowerController,
        val terrain: BukkitTerrain,
        var worldName: String,
        var lastLocation: Location,
        var defendTargetId: UUID? = null,
        var lastAttackTick: Long = 0L,
        var behaviour: PokemonBehaviourBundle? = null,
    )

    private class BukkitTerrain(var world: World?) : FollowerTerrain {
        override fun isSolid(x: Int, y: Int, z: Int): Boolean {
            val world = world ?: return true
            if (!isChunkLoaded(x, z)) return true
            if (y < world.minHeight || y >= world.maxHeight) return false
            return world.getBlockAt(x, y, z).type.isSolid
        }

        override fun isWater(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) == Material.WATER

        override fun isLava(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) == Material.LAVA

        override fun isHazard(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) in HAZARDS

        override fun isChunkLoaded(x: Int, z: Int): Boolean {
            val world = world ?: return false
            return world.isChunkLoaded(x shr 4, z shr 4)
        }

        override fun minY(): Int = world?.minHeight ?: -64

        override fun maxY(): Int = world?.maxHeight ?: 320

        private fun typeAt(x: Int, y: Int, z: Int): Material {
            val world = world ?: return Material.AIR
            if (!isChunkLoaded(x, z)) return Material.AIR
            if (y < world.minHeight || y >= world.maxHeight) return Material.AIR
            return world.getBlockAt(x, y, z).type
        }
    }

    private val followers = HashMap<UUID, ActiveFollower>()
    private var task: BukkitTask? = null
    private var tickCounter = 0L

    private fun ownerKey(): NamespacedKey = NamespacedKey(plugin, FOLLOWER_OWNER_KEY)
    private fun pokemonKey(): NamespacedKey = NamespacedKey(plugin, FOLLOWER_POKEMON_KEY)
    private fun slotKey(): NamespacedKey = NamespacedKey(plugin, FOLLOWER_SLOT_KEY)

    fun start() {
        if (task != null) return
        task = plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick() }, 1L, 1L)
        restoreLoaded()
    }

    fun shutdown() {
        task?.cancel()
        task = null
        for (follower in followers.values.toList()) {
            val stand = findStand(follower)
            if (stand != null && stand.isValid) {
                writePayload(stand, follower)
            }
            try {
                follower.behaviour?.brain?.shutdown()
            } catch (_: RuntimeException) {
                // Best-effort cleanup on shutdown.
            }
        }
        followers.clear()
    }

    fun onPlayerQuit(player: Player) {
        val follower = followers[player.uniqueId] ?: return
        val stand = findStand(follower)
        if (stand != null && stand.isValid) {
            writePayload(stand, follower)
            PokemonDisplay.setStandMovement(plugin, stand.uniqueId, null, 0.0)
        }
        follower.controller.clearPath()
    }

    fun onSessionLoaded(player: Player, session: PlayerSession) {
        val follower = followers[player.uniqueId] ?: return
        val stores = session.stores ?: return
        val slot = session.partySlotOf(follower.pokemon.uuid)
        if (slot == null) {
            recallInternal(player, follower, notify = false)
            return
        }
        val current = stores.party.get(slot)
        if (current == null || current.uuid != follower.pokemon.uuid) {
            recallInternal(player, follower, notify = false)
            return
        }
        follower.partySlot = slot
        follower.pokemon = current
        refreshFollowerBehaviour(plugin, follower, findStand(follower), player)
        writePayloadIfValid(follower)
    }

    /** Restores a follower carrier loaded from a chunk/world entity load event. */
    fun restoreIfFollower(stand: ArmorStand) {
        if (!plugin.isAcceptingTasks) return
        if (!stand.isValid) return
        val ownerRaw = stand.persistentDataContainer.get(ownerKey(), PersistentDataType.STRING) ?: return
        val pokemonRaw = stand.persistentDataContainer.get(pokemonKey(), PersistentDataType.STRING) ?: return
        val codec = plugin.codec ?: return
        val ownerId = try {
            UUID.fromString(ownerRaw)
        } catch (_: IllegalArgumentException) {
            return
        }
        val decoded = try {
            codec.decode(JsonParser.parseString(pokemonRaw).asJsonObject)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Invalid follower Pokémon payload on ${stand.uniqueId}", e)
            return
        }
        var pokemon = decoded
        var slot = stand.persistentDataContainer.get(slotKey(), PersistentDataType.INTEGER) ?: 0
        val existing = followers[ownerId]
        if (existing != null && existing.standId != stand.uniqueId) {
            val oldStand = findStand(existing)
            if (oldStand != null && oldStand.isValid) {
                PokemonDisplay.remove(plugin, oldStand)
                oldStand.remove()
            }
        }
        val previousOwner = followers.entries.firstOrNull {
            it.value.standId == stand.uniqueId && it.key != ownerId
        }
        if (previousOwner != null) {
            followers.remove(previousOwner.key)
        }
        val session = plugin.sessions?.session(ownerId)
        if (session != null) {
            val stores = session.stores
            if (stores != null) {
                val liveSlot = session.partySlotOf(pokemon.uuid)
                if (liveSlot == null) {
                    PokemonDisplay.remove(plugin, stand)
                    if (stand.isValid) stand.remove()
                    followers.remove(ownerId)
                    return
                }
                val live = stores.party.get(liveSlot)
                if (live != null && live.uuid == pokemon.uuid) {
                    pokemon = live
                    slot = liveSlot
                }
            }
        }
        configureStand(stand)
        val terrain = BukkitTerrain(stand.world)
        val profile = pokemon.form.moving.profile(pokemon)
        val controller = FollowerController(
            profile,
            terrain,
            stand.location.x,
            stand.location.y,
            stand.location.z,
            stand.location.yaw,
        )
        val follower = ActiveFollower(
            ownerId = ownerId,
            pokemon = pokemon,
            partySlot = slot,
            standId = stand.uniqueId,
            controller = controller,
            terrain = terrain,
            worldName = stand.world.name,
            lastLocation = stand.location.clone(),
        )
        followers[follower.ownerId] = follower
        PokemonDisplay.attach(plugin, stand, pokemon)
        refreshFollowerBehaviour(plugin, follower, stand, plugin.server.getPlayer(ownerId))
        writePayload(stand, follower)
    }

    fun release(player: Player, slotNumber: Int): Boolean {
        if (!plugin.isEngineReady) {
            player.sendMessage(Component.text("Cobblemon engine is not ready yet.", NamedTextColor.RED))
            return false
        }
        val session = plugin.sessions?.session(player.uniqueId) ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return false
        }
        val stores = session.stores ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return false
        }
        val slot = slotNumber - 1
        val pokemon = stores.party.get(slot) ?: run {
            player.sendMessage(Component.text("Party slot $slotNumber is empty.", NamedTextColor.RED))
            return false
        }
        if (pokemon.isFainted) {
            player.sendMessage(Component.text("${pokemon.describe()} is fainted and cannot be sent out.", NamedTextColor.RED))
            return false
        }
        if (BattleManager.battleByPlayer(player.uniqueId) != null) {
            player.sendMessage(Component.text("You cannot send out a follower during a battle.", NamedTextColor.YELLOW))
            return false
        }
        if (plugin.riding?.isRiding(player.uniqueId) == true) {
            player.sendMessage(Component.text("Dismount before sending out a follower.", NamedTextColor.YELLOW))
            return false
        }
        followers[player.uniqueId]?.let { existing ->
            recallInternal(player, existing, notify = false)
        }
        val terrain = BukkitTerrain(player.world)
        val profile = pokemon.form.moving.profile(pokemon)
        val spot = FollowerPlacement.findReleaseSpot(
            profile = profile,
            terrain = terrain,
            centerX = player.location.x,
            centerY = player.location.y,
            centerZ = player.location.z,
            yawDegrees = player.location.yaw,
            distance = 3.0,
            ownerOnGround = player.isOnGround,
        ) ?: run {
            player.sendMessage(Component.text("There is no suitable place to send out ${pokemon.describe()}.", NamedTextColor.RED))
            return false
        }
        val location = Location(
            player.world,
            spot.x + 0.5,
            spot.y.toDouble(),
            spot.z + 0.5,
            player.location.yaw + 180F,
            0F,
        )
        val stand = spawnCarrier(location, pokemon, player.uniqueId, slot) ?: run {
            player.sendMessage(Component.text("Could not create the follower entity.", NamedTextColor.RED))
            return false
        }
        val controller = FollowerController(
            profile,
            terrain,
            location.x,
            location.y,
            location.z,
            location.yaw,
        )
        val follower = ActiveFollower(
            ownerId = player.uniqueId,
            pokemon = pokemon,
            partySlot = slot,
            standId = stand.uniqueId,
            controller = controller,
            terrain = terrain,
            worldName = player.world.name,
            lastLocation = location.clone(),
        )
        followers[player.uniqueId] = follower
        PokemonDisplay.attach(plugin, stand, pokemon)
        refreshFollowerBehaviour(plugin, follower, stand, player)
        VisualEffects.sendOut(
            plugin,
            location,
            pokemon.caughtBall?.path ?: "poke_ball",
            pokemon.species.id.path,
            pokemon.form.name,
            pokemon.shiny,
            battle = false,
        )
        player.sendMessage(Component.text(
            "${pokemon.describe()} was sent out and will follow you. " +
                "Use /pokemon recall to return it.",
            NamedTextColor.GREEN,
        ))
        return true
    }

    fun recall(player: Player): Boolean {
        val follower = followers[player.uniqueId] ?: run {
            player.sendMessage(Component.text("You do not have a follower out.", NamedTextColor.YELLOW))
            return false
        }
        return recallInternal(player, follower, notify = true)
    }

    /**
     * Records the mob that just hurt an owner. The original
     * `DefendOwnerSensor` reads this as `NEAREST_VISIBLE_ATTACKER` on its
     * ten-tick sensor; the next follower tick feeds it to the owner-defence
     * task when the species has `willDefendOwner`.
     */
    fun onOwnerDamaged(player: Player, attacker: org.bukkit.entity.Entity) {
        if (attacker === player || attacker is Player) return
        if (attacker !is LivingEntity || attacker.isDead || attacker.health <= 0.0) return
        val follower = followers[player.uniqueId] ?: return
        follower.defendTargetId = attacker.uniqueId
    }

    private fun findBed(player: Player): Location? {
        val base = player.location.block
        val world = base.world
        for (dx in -2..2) {
            for (dy in -1..2) {
                for (dz in -2..2) {
                    val block = world.getBlockAt(base.x + dx, base.y + dy, base.z + dz)
                    if (!org.bukkit.Tag.BEDS.isTagged(block.type)) continue
                    return block.location.clone().add(0.5, 0.5, 0.5)
                }
            }
        }
        return null
    }

    /** Recalls the follower before a riding mount replaces it in the world. */
    fun recallForRiding(player: Player) {
        val follower = followers[player.uniqueId] ?: return
        recallInternal(player, follower, notify = false)
    }

    private fun recallInternal(player: Player, follower: ActiveFollower, notify: Boolean): Boolean {
        if (followers[follower.ownerId] === follower) {
            followers.remove(follower.ownerId)
        }
        try {
            follower.behaviour?.brain?.shutdown()
        } catch (_: RuntimeException) {
            // Best-effort cleanup when a follower is recalled.
        }
        var stand = findStand(follower)
        if (stand == null) {
            val world = plugin.server.getWorld(follower.worldName)
            if (world != null) {
                try {
                    // A recall of a dormant follower may need its chunk loaded
                    // so the persistent carrier can be removed.
                    world.getChunkAt(follower.lastLocation.blockX shr 4, follower.lastLocation.blockZ shr 4)
                } catch (_: RuntimeException) {
                    // The world may be shutting down.
                }
                stand = findStand(follower)
            }
        }
        if (stand != null && stand.isValid) {
            VisualEffects.recall(stand.location)
            PokemonDisplay.setStandMovement(plugin, stand.uniqueId, null, 0.0)
            PokemonDisplay.remove(plugin, stand)
            stand.remove()
        }
        if (notify && player.isOnline) {
            player.sendMessage(Component.text(
                "${follower.pokemon.describe()} was returned to its Poké Ball.",
                NamedTextColor.GREEN,
            ))
        }
        return true
    }

    private fun tick() {
        if (!plugin.isEngineReady || !plugin.isAcceptingTasks) return
        if (followers.isEmpty()) return
        tickCounter++
        for (follower in followers.values.toList()) {
            if (followers[follower.ownerId] !== follower) continue
            tickFollower(follower)
        }
    }

    private fun tickFollower(follower: ActiveFollower) {
        val stand = findStand(follower)
        val player = plugin.server.getPlayer(follower.ownerId)
        if (player != null && player.isOnline && player.world.name != follower.worldName) {
            relocate(follower, stand, player)
            return
        }
        if (stand == null || !stand.isValid) {
            val world = plugin.server.getWorld(follower.worldName)
            if (world == null || world.isChunkLoaded(
                    follower.lastLocation.blockX shr 4,
                    follower.lastLocation.blockZ shr 4,
                )
            ) {
                if (followers[follower.ownerId] === follower) {
                    val removed = followers.remove(follower.ownerId)
                    if (removed != null) {
                        try {
                            removed.behaviour?.brain?.shutdown()
                        } catch (_: RuntimeException) {
                            // Best-effort cleanup for an invalid marker.
                        }
                    }
                }
            }
            return
        }
        if (player == null || !player.isOnline) return
        if (stand.world !== player.world) {
            relocate(follower, stand, player)
            return
        }
        if (BattleManager.battleByPlayer(player.uniqueId) != null ||
            plugin.riding?.isRiding(player.uniqueId) == true
        ) {
            PokemonDisplay.setStandMovement(plugin, stand.uniqueId, null, 0.0)
            return
        }
        val session = plugin.sessions?.session(player.uniqueId) ?: return
        val stores = session.stores ?: return
        val slot = session.partySlotOf(follower.pokemon.uuid)
        if (slot == null) {
            recallInternal(player, follower, notify = false)
            return
        }
        val current = stores.party.get(slot)
        if (current == null || current.uuid != follower.pokemon.uuid) {
            recallInternal(player, follower, notify = false)
            return
        }
        follower.partySlot = slot
        follower.pokemon = current
        refreshFollowerBehaviour(plugin, follower, stand, player)
        if (current.isFainted) {
            recallInternal(player, follower, notify = false)
            return
        }
        follower.terrain.world = player.world
        val variables = speedVariables(current, stand.location, follower.terrain)
        val profile = current.form.moving.profile(current, variables)
        follower.controller.profile = profile

        if (stand.location.y < player.world.minHeight - 2.0) {
            val spot = FollowerPlacement.findSafeSpot(
                profile,
                follower.terrain,
                player.location.x,
                player.location.y,
                player.location.z,
                radius = 3,
                verticalRange = 12,
                includeCenter = true,
                preferAir = profile.canFly && !player.isOnGround,
            )
            if (spot != null) {
                val location = Location(
                    player.world,
                    spot.x + 0.5,
                    spot.y.toDouble(),
                    spot.z + 0.5,
                    stand.location.yaw,
                    0F,
                )
                stand.teleport(location)
                follower.controller.teleportTo(location.x, location.y, location.z, location.yaw, tickCounter)
                follower.lastLocation = location.clone()
            }
        }

        val now = tickCounter
        var targetX = player.location.x
        var targetY = player.location.y
        var targetZ = player.location.z
        var completion = 3.0
        var startFollow = 5.0
        var teleportDistance = 32.0
        var specialTarget = false
        var sleepingPose = false
        val combat = current.form.behaviour.combat
        val resting = current.form.behaviour.resting

        if (OwnedTaskRules.appliesDefendOwner(
                isWild = false,
                isInParty = true,
                willDefendOwner = combat.willDefendOwner,
            )
        ) {
            val attacker = follower.defendTargetId?.let { id ->
                try {
                    plugin.server.getEntity(id) as? LivingEntity
                } catch (_: RuntimeException) {
                    null
                }
            }
            if (attacker != null && !attacker.isDead && attacker.health > 0.0 &&
                attacker.world === player.world &&
                attacker.location.distanceSquared(player.location) <=
                OwnedBehaviour.OWNED_DEFEND_RANGE * OwnedBehaviour.OWNED_DEFEND_RANGE
            ) {
                val candidate = OwnedAttacker(
                    id = attacker.uniqueId.toString(),
                    x = attacker.location.x,
                    y = attacker.location.y,
                    z = attacker.location.z,
                    isPlayer = false,
                    alive = true,
                    visible = stand.hasLineOfSight(attacker),
                    lastHurtOwner = true,
                    targetingOwner = false,
                    attackTargetOwner = false,
                    distanceSq = stand.location.distanceSquared(attacker.location),
                )
                if (OwnedTaskRules.nearestOwnerAttacker(listOf(candidate)) != null) {
                    specialTarget = true
                    targetX = attacker.location.x
                    targetY = attacker.location.y
                    targetZ = attacker.location.z
                    completion = 1.5
                    startFollow = 2.0
                    teleportDistance = 40.0
                    if (stand.location.distanceSquared(attacker.location) <=
                        OwnedBehaviour.ATTACK_RANGE * OwnedBehaviour.ATTACK_RANGE &&
                        now >= follower.lastAttackTick
                    ) {
                        follower.lastAttackTick = now + OwnedBehaviour.ATTACK_COOLDOWN_TICKS
                        PokemonDisplay.playStandState(plugin, stand.uniqueId, PoseState.ATTACK, 1.0)
                        val damage = WildCombat.attackDamage(current.attack)
                            .coerceAtLeast(1)
                            .toDouble()
                        try {
                            attacker.damage(damage, stand)
                        } catch (_: RuntimeException) {
                            // The attacker may have died between validation and damage.
                        }
                    }
                } else {
                    follower.defendTargetId = null
                }
            } else {
                follower.defendTargetId = null
            }
        } else {
            follower.defendTargetId = null
        }

        if (!specialTarget && resting.willSleepOnBed && player.isSleeping &&
            OwnedTaskRules.shouldGoToTrainerBed(
                player.isSleeping,
                stand.location.distance(player.location),
            )
        ) {
            val bed = findBed(player)
            if (bed != null) {
                specialTarget = true
                val spot = FollowerPlacement.findSafeSpot(
                    profile,
                    follower.terrain,
                    bed.x,
                    bed.y,
                    bed.z,
                    radius = 2,
                    verticalRange = 3,
                    includeCenter = true,
                    preferAir = profile.canFly && !player.isOnGround,
                )
                if (spot != null) {
                    targetX = spot.x + 0.5
                    targetY = spot.y.toDouble()
                    targetZ = spot.z + 0.5
                } else {
                    targetX = bed.x
                    targetY = bed.y
                    targetZ = bed.z
                }
                completion = 0.8
                startFollow = 1.0
                teleportDistance = 48.0
                sleepingPose = stand.location.distanceSquared(bed) <=
                    OwnedBehaviour.SLEEP_DISTANCE * OwnedBehaviour.SLEEP_DISTANCE
            }
        }
        follower.controller.completionRange = completion
        follower.controller.startFollowDistance = startFollow
        follower.controller.teleportDistance = teleportDistance
        val state = follower.controller.tick(
            ownerX = targetX,
            ownerY = targetY,
            ownerZ = targetZ,
            ownerOnGround = if (specialTarget) true else player.isOnGround,
            nowTick = now,
        )
        val location = Location(player.world, state.x, state.y, state.z, state.yaw, 0F)
        val currentLocation = stand.location
        if (currentLocation.world !== location.world ||
            currentLocation.x != location.x ||
            currentLocation.y != location.y ||
            currentLocation.z != location.z ||
            abs(currentLocation.yaw - location.yaw) > 0.05F
        ) {
            try {
                stand.teleport(location)
            } catch (e: RuntimeException) {
                plugin.logger.log(Level.WARNING, "Could not move follower stand for ${player.name}", e)
            }
        }
        follower.lastLocation = location.clone()
        follower.worldName = player.world.name
        val pose = when {
            sleepingPose -> PoseState.SLEEP
            state.moving && (state.medium == MoveMedium.WATER || state.medium == MoveMedium.LAVA) ->
                PoseState.SWIM
            state.moving && state.medium == MoveMedium.AIR -> PoseState.FLY
            state.moving && state.running -> PoseState.RUN
            state.moving -> PoseState.WALK
            state.medium == MoveMedium.AIR -> PoseState.HOVER
            else -> null
        }
        PokemonDisplay.setStandMovement(
            plugin,
            stand.uniqueId,
            pose,
            if (sleepingPose) 1.0 else 0.35,
        )
    }

    /**
     * Builds and ticks the original behaviour brain for a released party
     * Pokémon: original auto/species configurations and scripts execute with
     * `is_in_party = true` and the live owner state, while the existing
     * follower controller still owns movement and owner defence.
     */
    private fun refreshFollowerBehaviour(
        plugin: CobblemonPaperPlugin,
        follower: ActiveFollower,
        stand: ArmorStand?,
        player: Player?,
    ) {
        if (stand == null || !stand.isValid) return
        val registry = plugin.games?.behaviours ?: return
        val pokemon = follower.pokemon
        val world = player?.world ?: stand.world
        val state = follower.behaviour?.takeIf { it.pokemon === pokemon }?.state ?: PokemonQueryState()
        state.isWild = false
        state.isInParty = true
        state.isPastured = false
        state.ownerPresent = player != null
        state.ownerUuid = follower.ownerId.toString()
        state.ownerDistance = player?.let { stand.location.distance(it.location) } ?: Double.MAX_VALUE
        state.ownerVisible = player?.let { stand.hasLineOfSight(it) } ?: false
        state.isInBattle = BattleManager.battleByPlayer(follower.ownerId) != null
        state.isInWater = stand.location.block.type == Material.WATER || stand.location.block.type == Material.LAVA
        state.isOnGround = (player?.isOnGround ?: true) && !state.isInWater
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
        state.forcedAspects = pokemon.forcedAspects

        val previous = follower.behaviour
        if (previous != null && previous.pokemon === pokemon) {
            val aspects = pokemon.forcedAspects.toSet()
            try {
                previous.brain.tick(tickCounter)
                if (pokemon.forcedAspects != aspects) writePayloadIfValid(follower)
            } catch (e: RuntimeException) {
                plugin.logger.log(Level.FINE, "Follower Pokémon brain tick failed", e)
            }
            return
        }
        if (previous != null) {
            try {
                previous.brain.shutdown()
            } catch (_: RuntimeException) {
                // Best-effort cleanup of the replaced brain.
            }
        }
        val bundle = try {
            PokemonBehaviourFactory.create(registry, pokemon, state)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.FINE, "Could not initialize follower Pokémon behaviour brain", e)
            return
        }
        follower.behaviour = bundle
        try {
            bundle.brain.tick(tickCounter)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.FINE, "Follower Pokémon brain tick failed", e)
        }
    }

    private fun relocate(follower: ActiveFollower, stand: ArmorStand?, player: Player) {
        follower.terrain.world = player.world
        val profile = follower.pokemon.form.moving.profile(follower.pokemon)
        val spot = FollowerPlacement.findSafeSpot(
            profile,
            follower.terrain,
            player.location.x,
            player.location.y,
            player.location.z,
            radius = 3,
            verticalRange = 12,
            includeCenter = true,
            preferAir = profile.canFly && !player.isOnGround,
        ) ?: return
        val location = Location(
            player.world,
            spot.x + 0.5,
            spot.y.toDouble(),
            spot.z + 0.5,
            player.location.yaw + 180F,
            0F,
        )
        if (stand != null && stand.isValid) {
            VisualEffects.recall(stand.location)
            PokemonDisplay.remove(plugin, stand)
            stand.remove()
        }
        val newStand = spawnCarrier(
            location,
            follower.pokemon,
            follower.ownerId,
            follower.partySlot,
        ) ?: return
        follower.standId = newStand.uniqueId
        follower.worldName = player.world.name
        follower.lastLocation = location.clone()
        follower.controller.teleportTo(location.x, location.y, location.z, location.yaw, tickCounter)
        PokemonDisplay.attach(plugin, newStand, follower.pokemon)
        VisualEffects.sendOut(
            plugin,
            location,
            follower.pokemon.caughtBall?.path ?: "poke_ball",
            follower.pokemon.species.id.path,
            follower.pokemon.form.name,
            follower.pokemon.shiny,
            battle = false,
        )
    }

    private fun speedVariables(
        pokemon: Pokemon,
        location: Location,
        terrain: BukkitTerrain,
    ): Map<String, Double> {
        val world = location.world ?: return emptyMap()
        val x = floor(location.x).toInt()
        val y = floor(location.y - 0.1).toInt()
        val z = floor(location.z).toInt()
        val below = if (terrain.isChunkLoaded(x, z)) {
            world.getBlockAt(x, y, z).type
        } else {
            Material.AIR
        }
        val standingOnSand = below == Material.SAND || below == Material.RED_SAND
        val sheared = pokemon.hasFlagFeature("sheared")
        val values = linkedMapOf<String, Double>()
        values["q.is_standing_on_blocks"] = if (standingOnSand) 1.0 else 0.0
        values["query.is_standing_on_blocks"] = values["q.is_standing_on_blocks"] ?: 0.0
        values["q.has_aspect"] = if (sheared) 1.0 else 0.0
        values["query.has_aspect"] = values["q.has_aspect"] ?: 0.0
        return values
    }

    private fun spawnCarrier(
        location: Location,
        pokemon: Pokemon,
        ownerId: UUID,
        slot: Int,
    ): ArmorStand? {
        val world = location.world ?: return null
        val stand = try {
            world.spawn(location, ArmorStand::class.java)
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Could not spawn follower carrier", e)
            return null
        }
        configureStand(stand)
        writePayload(stand, pokemon, ownerId, slot)
        return stand
    }

    private fun configureStand(stand: ArmorStand) {
        stand.setMarker(false)
        stand.setBasePlate(false)
        stand.setVisible(false)
        stand.setGravity(false)
        stand.setInvulnerable(true)
        stand.setPersistent(true)
        stand.setCustomNameVisible(false)
        stand.setSilent(true)
        stand.addScoreboardTag(FOLLOWER_TAG)
    }

    private fun findStand(follower: ActiveFollower): ArmorStand? {
        return try {
            plugin.server.getEntity(follower.standId) as? ArmorStand
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun writePayloadIfValid(follower: ActiveFollower) {
        val stand = findStand(follower)
        if (stand != null && stand.isValid) writePayload(stand, follower)
    }

    private fun writePayload(stand: ArmorStand, follower: ActiveFollower) {
        writePayload(stand, follower.pokemon, follower.ownerId, follower.partySlot)
    }

    private fun writePayload(stand: ArmorStand, pokemon: Pokemon, ownerId: UUID, slot: Int) {
        val codec = plugin.codec ?: return
        if (!stand.isValid) return
        val encoded = try {
            codec.encode(pokemon).toString()
        } catch (e: RuntimeException) {
            plugin.logger.log(Level.WARNING, "Could not encode follower Pokémon", e)
            return
        }
        stand.persistentDataContainer.set(pokemonKey(), PersistentDataType.STRING, encoded)
        stand.persistentDataContainer.set(ownerKey(), PersistentDataType.STRING, ownerId.toString())
        stand.persistentDataContainer.set(slotKey(), PersistentDataType.INTEGER, slot)
    }

    private fun restoreLoaded() {
        if (plugin.codec == null) return
        for (world in plugin.server.worlds.toList()) {
            for (entity in world.entities.toList()) {
                if (entity is ArmorStand) restoreIfFollower(entity)
            }
        }
    }

    companion object {
        const val FOLLOWER_OWNER_KEY = "follower_owner"
        const val FOLLOWER_POKEMON_KEY = "follower_pokemon"
        const val FOLLOWER_SLOT_KEY = "follower_party_slot"
        const val FOLLOWER_TAG = "cobblemonpaper_follower"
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
