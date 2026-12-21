package com.cobblemon.paper.plugin.blocks

import com.cobblemon.paper.engine.behaviour.HostileMob
import com.cobblemon.paper.engine.behaviour.ObtainableItem
import com.cobblemon.paper.engine.behaviour.OwnedBehaviour
import com.cobblemon.paper.engine.behaviour.PickupRules
import com.cobblemon.paper.engine.behaviour.PokemonBehaviourBundle
import com.cobblemon.paper.engine.behaviour.PokemonBehaviourFactory
import com.cobblemon.paper.engine.behaviour.PokemonQueryState
import com.cobblemon.paper.engine.behaviour.RoamBox
import com.cobblemon.paper.engine.behaviour.WoolVisibility
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.movement.FollowerController
import com.cobblemon.paper.engine.movement.FollowerPlacement
import com.cobblemon.paper.engine.movement.FollowerTerrain
import com.cobblemon.paper.engine.movement.MoveMedium
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.visual.PoseState
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.PokemonDisplay
import com.cobblemon.paper.plugin.gui.GameGuis
import com.cobblemon.paper.plugin.session.Placement
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Bukkit
import org.bukkit.GameRules
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.Sound
import org.bukkit.block.Block
import org.bukkit.block.TileState
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Creeper
import org.bukkit.entity.Enemy
import org.bukkit.entity.Item
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Mob
import org.bukkit.entity.Piglin
import org.bukkit.entity.PiglinBrute
import org.bukkit.entity.Player
import org.bukkit.entity.Slime
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.scheduler.BukkitTask
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The Pasture block stores pastured Pokémon on the block entity's
 * PersistentDataContainer and represents each one with a marker ArmorStand
 * around the block. The Pasture GUI moves party Pokémon in and out.
 *
 * Pastured Pokémon are owned, non-party Pokémon: this service runs the
 * original owned/pasture brain behaviour on their marker entities using the
 * shared [FollowerController] pathfinder and real Paper world queries:
 * tethering inside the original 32-block roam box, out-of-box rescue behind the
 * pasture block, conflict targeting/attacking of hostile mobs, item pickup and
 * held-item eating (including foxes' original pickup list), `mobGriefing`,
 * metabolism cooldowns, pose/animation updates and persistence through the
 * block/marker payloads.
 */
object PastureService {
    const val CAPACITY = 16
    const val MARKER_KEY = "pasture_marker"
    const val MARKER_POKEMON_KEY = "pasture_marker_pokemon"
    const val PASTURE_TAG = "cobblemonpaper_pasture"
    private const val TICK_PERIOD = 2L
    private const val MARKER_CHUNK_RADIUS = 64.0

    data class PastureState(val pokemon: MutableList<Pokemon>)

    private class ActiveCreature(
        val markerId: UUID,
        var pokemon: Pokemon,
        var blockKey: String,
        val terrain: PastureTerrain,
        var controller: FollowerController,
        var worldName: String,
        var lastLocation: Location,
        var targetId: UUID? = null,
        var itemTargetId: UUID? = null,
        var wanderX: Double = Double.NaN,
        var wanderY: Double = 0.0,
        var wanderZ: Double = 0.0,
        var nextWanderTick: Long = 0L,
        var lastAttackTick: Long = 0L,
        var lastEatSoundTick: Long = 0L,
        var eatUntilTick: Long = 0L,
        var eatCooldownUntil: Long = 0L,
        var eatingItem: String? = null,
        var lastPose: PoseState? = null,
        var lastSyncTick: Long = 0L,
        var pickupItems: List<ObtainableItem> = emptyList(),
        var behaviour: PokemonBehaviourBundle? = null,
    )

    private class PastureTerrain(
        private val plugin: CobblemonPaperPlugin,
        @Volatile var world: org.bukkit.World?,
    ) : FollowerTerrain {
        override fun isSolid(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z).isSolid

        override fun isWater(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) == Material.WATER

        override fun isLava(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) == Material.LAVA

        override fun isHazard(x: Int, y: Int, z: Int): Boolean = typeAt(x, y, z) in HAZARDS

        override fun isSaccharineLeaves(x: Int, y: Int, z: Int): Boolean {
            val world = world ?: return false
            if (!isChunkLoaded(x, z)) return false
            if (y < world.minHeight || y >= world.maxHeight) return false
            return WorldBlockService.identify(plugin, world.getBlockAt(x, y, z)) == "saccharine_leaves"
        }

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

    private val creatures = ConcurrentHashMap<UUID, ActiveCreature>()
    @Volatile private var task: BukkitTask? = null
    private var tickCounter = 0L

    fun blockKey(block: Block): String =
        "${block.world.name};${block.x};${block.y};${block.z}"

    fun blockFromKey(plugin: CobblemonPaperPlugin, key: String?): Block? {
        if (key.isNullOrBlank()) return null
        val parts = key.split(';')
        if (parts.size != 4) return null
        val world = plugin.server.getWorld(parts[0]) ?: return null
        val x = parts[1].toIntOrNull() ?: return null
        val y = parts[2].toIntOrNull() ?: return null
        val z = parts[3].toIntOrNull() ?: return null
        val block = world.getBlockAt(x, y, z)
        return block.takeIf { WorldBlockService.identify(plugin, it) == "pasture" }
    }

    private fun keyCoords(key: String): IntArray? {
        val parts = key.split(';')
        if (parts.size != 4) return null
        val x = parts[1].toIntOrNull() ?: return null
        val y = parts[2].toIntOrNull() ?: return null
        val z = parts[3].toIntOrNull() ?: return null
        return intArrayOf(x, y, z)
    }

    private fun markerKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, MARKER_KEY)

    private fun markerPokemonKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, MARKER_POKEMON_KEY)

    fun start(plugin: CobblemonPaperPlugin) {
        if (task != null) return
        task = plugin.server.scheduler.runTaskTimer(plugin, Runnable { tick(plugin) }, TICK_PERIOD, TICK_PERIOD)
        for (world in plugin.server.worlds.toList()) {
            for (entity in world.entities.toList()) {
                val stand = entity as? ArmorStand ?: continue
                restoreIfPastureMarker(plugin, stand)
            }
        }
    }

    fun shutdown() {
        task?.cancel()
        task = null
        for (creature in creatures.values) {
            try {
                creature.behaviour?.brain?.shutdown()
            } catch (_: RuntimeException) {
                // Best-effort cleanup on shutdown.
            }
        }
        creatures.clear()
    }

    fun read(plugin: CobblemonPaperPlugin, block: Block): MutableList<Pokemon> {
        val state = block.state as? TileState ?: return mutableListOf()
        val raw = WorldBlockService.readData(plugin, state, WorldBlockService.PASTURE_KEY)
            ?: return mutableListOf()
        val codec = plugin.games?.codec ?: return mutableListOf()
        return try {
            val parsed = com.google.gson.JsonParser.parseString(raw)
            if (!parsed.isJsonArray) return mutableListOf()
            parsed.asJsonArray.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                try {
                    codec.decode(element.asJsonObject)
                } catch (_: RuntimeException) {
                    null
                }
            }.toMutableList()
        } catch (_: RuntimeException) {
            mutableListOf()
        }
    }

    fun write(plugin: CobblemonPaperPlugin, block: Block, pokemon: List<Pokemon>) {
        val state = block.state as? TileState ?: return
        val raw = encode(plugin, pokemon)
        WorldBlockService.writeData(plugin, state, WorldBlockService.PASTURE_KEY, raw)
    }

    private fun encode(plugin: CobblemonPaperPlugin, pokemon: List<Pokemon>): String {
        val codec = plugin.games?.codec
        val array = com.google.gson.JsonArray()
        if (codec != null) {
            pokemon.forEach { array.add(codec.encode(it)) }
        }
        return array.toString()
    }

    fun open(plugin: CobblemonPaperPlugin, player: Player, block: Block) {
        GameGuis.openPasture(plugin, player, block)
    }

    fun deposit(
        plugin: CobblemonPaperPlugin,
        player: Player,
        block: Block,
        partySlot: Int,
    ): Boolean {
        val session = plugin.sessions?.session(player.uniqueId) ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return false
        }
        val stores = session.stores ?: return false
        val pokemon = stores.party.get(partySlot) ?: run {
            player.sendMessage(Component.text("That party slot is empty.", NamedTextColor.RED))
            return false
        }
        val current = read(plugin, block)
        if (current.size >= CAPACITY) {
            player.sendMessage(Component.text("The Pasture is full ($CAPACITY Pokémon).", NamedTextColor.RED))
            return false
        }
        ensurePastureOwner(plugin, player, block)
        session.stores = stores.withStore(stores.party.withSlot(partySlot, null))
        session.markDirty()
        current.add(pokemon)
        write(plugin, block, current)
        spawnMarkers(plugin, block)
        plugin.sessions?.saveNow(session)
        player.sendMessage(Component.text(
            "Moved ${pokemon.describe()} to the Pasture (${current.size}/$CAPACITY).",
            NamedTextColor.GREEN,
        ))
        return true
    }

    private fun ensurePastureOwner(plugin: CobblemonPaperPlugin, player: Player, block: Block) {
        val state = block.state as? TileState ?: return
        if (WorldBlockService.readData(plugin, state, WorldBlockService.PASTURE_OWNER_KEY) == null) {
            WorldBlockService.writeData(
                plugin,
                state,
                WorldBlockService.PASTURE_OWNER_KEY,
                player.uniqueId.toString(),
            )
        }
        if (WorldBlockService.readData(plugin, state, WorldBlockService.PASTURE_FACING_KEY) == null) {
            WorldBlockService.writeData(
                plugin,
                state,
                WorldBlockService.PASTURE_FACING_KEY,
                player.facing.oppositeFace.name,
            )
        }
        if (WorldBlockService.readData(plugin, state, WorldBlockService.PASTURE_CONFLICT_KEY) == null) {
            WorldBlockService.writeData(plugin, state, WorldBlockService.PASTURE_CONFLICT_KEY, "true")
        }
    }

    fun withdraw(
        plugin: CobblemonPaperPlugin,
        player: Player,
        block: Block,
        index: Int,
    ): Boolean {
        val session = plugin.sessions?.session(player.uniqueId) ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return false
        }
        if (session.stores == null) return false
        val current = read(plugin, block)
        val pokemon = current.getOrNull(index) ?: run {
            player.sendMessage(Component.text("That Pasture slot is empty.", NamedTextColor.RED))
            return false
        }
        val placement: Placement? = try {
            session.place(pokemon)
        } catch (e: IllegalStateException) {
            player.sendMessage(Component.text(e.message ?: "Could not store Pokémon.", NamedTextColor.RED))
            return false
        }
        if (placement == null) {
            player.sendMessage(Component.text("Your party and PC are full.", NamedTextColor.RED))
            return false
        }
        current.removeAt(index)
        write(plugin, block, current)
        spawnMarkers(plugin, block)
        plugin.sessions?.saveNow(session)
        val where = if (placement.type == com.cobblemon.paper.engine.storage.StoreType.PARTY) "Party" else "PC"
        player.sendMessage(Component.text(
            "Withdrew ${pokemon.describe()} to $where slot ${placement.slot + 1}.",
            NamedTextColor.GREEN,
        ))
        return true
    }

    fun spawnMarkers(plugin: CobblemonPaperPlugin, block: Block) {
        removeMarkers(plugin, block)
        val game = plugin.games ?: return
        val pokemon = read(plugin, block)
        if (pokemon.isEmpty()) return
        val key = blockKey(block)
        val center = block.location.clone().add(0.5, 0.0, 0.5)
        pokemon.forEachIndexed { index, mon ->
            val angle = Math.toRadians((index * 360.0) / CAPACITY.coerceAtLeast(1))
            val radius = 2.5
            val location = Location(
                block.world,
                center.x + cos(angle) * radius,
                block.y + 1.0,
                center.z + sin(angle) * radius,
                (angle * 180.0 / Math.PI).toFloat(),
                0f,
            )
            val stand = block.world.spawn(location, ArmorStand::class.java)
            configureStand(stand)
            stand.customName(Component.text(
                "Pasture: ${mon.describe()}",
                if (mon.shiny) NamedTextColor.GOLD else NamedTextColor.GREEN,
            ))
            stand.persistentDataContainer.set(markerKey(plugin), PersistentDataType.STRING, key)
            stand.persistentDataContainer.set(
                markerPokemonKey(plugin), PersistentDataType.STRING,
                try {
                    game.codec.encode(mon).toString()
                } catch (_: RuntimeException) {
                    mon.uuid.toString()
                },
            )
            PokemonDisplay.attach(plugin, stand, mon)
            registerCreature(plugin, stand, mon, key)
        }
    }

    fun removeMarkers(plugin: CobblemonPaperPlugin, block: Block) {
        val key = blockKey(block)
        creatures.entries.removeIf { it.value.blockKey == key }
        val entities = block.world.getNearbyEntities(
            block.location.clone().add(0.5, 1.0, 0.5), 8.0, 8.0, 8.0,
        ).filterIsInstance<ArmorStand>()
        for (entity in entities) {
            val marker = entity.persistentDataContainer
                .get(markerKey(plugin), PersistentDataType.STRING)
            if (marker == key) {
                creatures.remove(entity.uniqueId)
                PokemonDisplay.remove(plugin, entity)
                entity.remove()
            }
        }
    }

    private fun configureStand(stand: ArmorStand) {
        stand.setMarker(false)
        stand.setBasePlate(false)
        stand.setVisible(false)
        stand.setGravity(false)
        stand.setInvulnerable(true)
        stand.setPersistent(true)
        stand.setCustomNameVisible(true)
        stand.addScoreboardTag(PASTURE_TAG)
    }

    /** Restores a pastured Pokémon marker loaded from a chunk/entity load event. */
    fun restoreIfPastureMarker(plugin: CobblemonPaperPlugin, stand: ArmorStand) {
        if (!plugin.isAcceptingTasks || !plugin.isEngineReady) return
        if (!stand.isValid) return
        if (creatures.containsKey(stand.uniqueId)) return
        if (!stand.scoreboardTags.contains(PASTURE_TAG)) return
        val key = stand.persistentDataContainer.get(markerKey(plugin), PersistentDataType.STRING)
            ?: return
        val raw = stand.persistentDataContainer.get(markerPokemonKey(plugin), PersistentDataType.STRING)
            ?: return
        val block = blockFromKey(plugin, key) ?: return
        val codec = plugin.codec ?: return
        val mon = try {
            codec.decode(com.google.gson.JsonParser.parseString(raw).asJsonObject)
        } catch (_: RuntimeException) {
            return
        }
        val stored = read(plugin, block)
        if (stored.none { it.uuid == mon.uuid }) return
        configureStand(stand)
        registerCreature(plugin, stand, mon, key)
    }

    private fun registerCreature(
        plugin: CobblemonPaperPlugin,
        stand: ArmorStand,
        pokemon: Pokemon,
        key: String,
    ) {
        if (!plugin.isAcceptingTasks || !stand.isValid) return
        val world = stand.world
        val existing = creatures[stand.uniqueId]
        if (existing != null) {
            existing.pokemon = pokemon
            existing.blockKey = key
            existing.terrain.world = world
            existing.controller.profile = pokemon.form.moving.profile(pokemon)
            refreshBehaviour(plugin, existing)
            return
        }
        val terrain = PastureTerrain(plugin, world)
        val profile = pokemon.form.moving.profile(pokemon)
        val controller = FollowerController(
            profile,
            terrain,
            stand.location.x,
            stand.location.y,
            stand.location.z,
            stand.location.yaw,
        )
        val created = ActiveCreature(
            markerId = stand.uniqueId,
            pokemon = pokemon,
            blockKey = key,
            terrain = terrain,
            controller = controller,
            worldName = world.name,
            lastLocation = stand.location.clone(),
        )
        creatures[stand.uniqueId] = created
        refreshBehaviour(plugin, created)
    }

    /**
     * Builds the original behaviour brain for a pastured Pokémon, runs the
     * original auto/species configuration scripts (`apply_species_properties`,
     * `apply_fox_properties`, `apply_bee_properties`, onAdd scripts) and reads
     * the script-produced pickup item config. Falls back to the parsed rules
     * if a script cannot execute.
     */
    private fun refreshBehaviour(plugin: CobblemonPaperPlugin, creature: ActiveCreature) {
        val registry = plugin.games?.behaviours ?: return
        val pokemon = creature.pokemon
        val block = blockFromKey(plugin, creature.blockKey)
        val conflict = block?.let { WorldBlockService.pastureConflictEnabled(plugin, it) } ?: false
        val previous = creature.behaviour
        if (previous != null && previous.pokemon === pokemon) {
            val state = previous.state
            state.isWild = false
            state.isInParty = false
            state.isPastured = true
            state.pastureConflictEnabled = conflict
            state.forcedAspects = pokemon.forcedAspects
            try {
                previous.brain.reapply()
            } catch (e: RuntimeException) {
                plugin.logger.log(java.util.logging.Level.FINE, "Could not refresh Pokémon behaviour brain", e)
            }
            val scripted = previous.pickupItems()
            creature.pickupItems = if (scripted.isNotEmpty()) scripted else PickupRules.effectiveItems(pokemon)
            return
        }
        val state = PokemonQueryState().apply {
            isWild = false
            isInParty = false
            isPastured = true
            pastureConflictEnabled = conflict
            forcedAspects = pokemon.forcedAspects
        }
        val bundle = try {
            PokemonBehaviourFactory.create(registry, pokemon, state)
        } catch (e: RuntimeException) {
            plugin.logger.log(java.util.logging.Level.FINE, "Could not initialize Pokémon behaviour brain", e)
            return
        }
        if (previous != null) {
            try {
                previous.brain.shutdown()
            } catch (_: RuntimeException) {
                // Best-effort cleanup of the replaced brain.
            }
        }
        creature.behaviour = bundle
        val scripted = bundle.pickupItems()
        creature.pickupItems = if (scripted.isNotEmpty()) scripted else PickupRules.effectiveItems(pokemon)
    }

    private fun tick(plugin: CobblemonPaperPlugin) {
        if (!plugin.isEngineReady || !plugin.isAcceptingTasks) return
        if (creatures.isEmpty()) return
        tickCounter += TICK_PERIOD
        for (creature in creatures.values.toList()) {
            if (creatures[creature.markerId] !== creature) continue
            try {
                tickCreature(plugin, creature)
            } catch (e: RuntimeException) {
                plugin.logger.log(java.util.logging.Level.WARNING, "Pasture Pokémon tick failed", e)
            }
        }
    }

    private fun tickCreature(plugin: CobblemonPaperPlugin, creature: ActiveCreature) {
        val marker = try {
            Bukkit.getEntity(creature.markerId) as? ArmorStand
        } catch (_: RuntimeException) {
            null
        }
        if (marker == null || !marker.isValid) {
            creatures.remove(creature.markerId)
            return
        }
        val world = marker.world
        if (creature.worldName != world.name) {
            creature.worldName = world.name
            creature.terrain.world = world
        }
        val coords = keyCoords(creature.blockKey) ?: run {
            creatures.remove(creature.markerId)
            return
        }
        if (!world.isChunkLoaded(coords[0] shr 4, coords[2] shr 4)) return
        val block = world.getBlockAt(coords[0], coords[1], coords[2])
        if (WorldBlockService.identify(plugin, block) != "pasture") {
            removeCreature(plugin, creature, marker)
            return
        }
        if (tickCounter - creature.lastSyncTick >= 40L) {
            creature.lastSyncTick = tickCounter
            val stored = read(plugin, block).firstOrNull { it.uuid == creature.pokemon.uuid }
            if (stored == null) {
                removeCreature(plugin, creature, marker)
                return
            }
            if (stored !== creature.pokemon) {
                creature.pokemon = stored
                creature.controller.profile = stored.form.moving.profile(stored)
                refreshBehaviour(plugin, creature)
            }
        }
        val nearbyPlayer = world.players.any {
            it.isOnline && it.world === world &&
                it.location.distanceSquared(marker.location) <= MARKER_CHUNK_RADIUS * MARKER_CHUNK_RADIUS
        }
        if (!nearbyPlayer) return

        val pokemon = creature.pokemon
        var lifecycleChanged = false
        if (pokemon.currentFullness > 0) {
            val fullness = pokemon.currentFullness
            val cycle = pokemon.metabolismCycle
            pokemon.tickMetabolism(TICK_PERIOD.toInt())
            if (pokemon.currentFullness != fullness || pokemon.metabolismCycle != cycle) {
                lifecycleChanged = true
            }
        }
        if (pokemon.interactionCooldowns.isNotEmpty()) {
            val cooldowns = LinkedHashMap(pokemon.interactionCooldowns)
            pokemon.tickInteractionCooldown(TICK_PERIOD.toInt())
            if (cooldowns != pokemon.interactionCooldowns) {
                lifecycleChanged = true
            }
        }
        if (lifecycleChanged) {
            updateStoredPokemon(plugin, block, creature, marker, pokemon)
        }
        if (pokemon.isFainted) {
            val remaining = read(plugin, block).filter { it.uuid != pokemon.uuid }
            removeCreature(plugin, creature, marker)
            write(plugin, block, remaining)
            return
        }
        val box = RoamBox.around(block.x, block.y, block.z)
        creature.terrain.world = world

        if (!box.contains(marker.location.x, marker.location.y, marker.location.z)) {
            rescue(plugin, creature, marker, block)
            return
        }

        if (creature.eatUntilTick > 0L) {
            if (tickCounter < creature.eatUntilTick) {
                tickEatingEffects(plugin, creature, marker)
                tickIdleMovement(plugin, creature, marker, tickCounter)
                return
            }
            finishEating(plugin, creature, marker, block)
            tickIdleMovement(plugin, creature, marker, tickCounter)
            return
        }

        val items = creature.pickupItems.ifEmpty { PickupRules.effectiveItems(pokemon) }
        val mobGriefing = world.getGameRuleValue(GameRules.MOB_GRIEFING) ?: true

        val conflict = WorldBlockService.pastureConflictEnabled(plugin, block)
        creature.behaviour?.let { bundle ->
            if (bundle.state.pastureConflictEnabled != conflict) {
                bundle.state.pastureConflictEnabled = conflict
                try {
                    bundle.brain.reapply()
                } catch (e: RuntimeException) {
                    plugin.logger.log(java.util.logging.Level.FINE, "Could not reapply pasture behaviour", e)
                }
            }
            val aspectsBefore = pokemon.forcedAspects.toSet()
            try {
                bundle.brain.tick(tickCounter)
                if (pokemon.forcedAspects != aspectsBefore) {
                    updateStoredPokemon(plugin, block, creature, marker, pokemon)
                }
            } catch (e: RuntimeException) {
                plugin.logger.log(java.util.logging.Level.FINE, "Pasture Pokémon brain tick failed", e)
            }
        }
        if (conflict) {
            val target = findHostileTarget(world, marker.location, box)
            if (target != null) {
                creature.targetId = target.uniqueId
                creature.itemTargetId = null
                creature.controller.completionRange = 1.5
                creature.controller.startFollowDistance = 2.0
                creature.controller.teleportDistance = 64.0
                val state = creature.controller.tick(
                    target.location.x,
                    target.location.y,
                    target.location.z,
                    target.isOnGround,
                    tickCounter,
                )
                applyMovement(plugin, creature, marker, state)
                val distanceSq = marker.location.distanceSquared(target.location)
                if (distanceSq <= OwnedBehaviour.ATTACK_RANGE * OwnedBehaviour.ATTACK_RANGE &&
                    tickCounter >= creature.lastAttackTick
                ) {
                    attack(plugin, creature, marker, target)
                }
                return
            }
            creature.targetId = null
        }

        val heldId = pokemon.heldItem?.toString()?.let { normalizeItemId(it) }
        val heldConfig = matchItem(items, heldId, pokemon)
        val heldMaterial = materialOf(heldId)
        val canEat = !heldId.isNullOrBlank() &&
            (heldMaterial?.isEdible == true || heldConfig?.onUseEffect != null)
        if (mobGriefing && canEat && items.isNotEmpty() && !pokemon.isFull() &&
            tickCounter >= creature.eatCooldownUntil
        ) {
            creature.eatingItem = heldId
            creature.eatUntilTick = tickCounter + OwnedBehaviour.EAT_MAX_DURATION_TICKS
            creature.eatCooldownUntil = tickCounter + OwnedBehaviour.EAT_COOLDOWN_TICKS
            creature.lastEatSoundTick = 0L
            tickEatingEffects(plugin, creature, marker)
            tickIdleMovement(plugin, creature, marker, tickCounter)
            return
        }

        if (mobGriefing && items.isNotEmpty() && pokemon.canDropHeldItem) {
            val currentHeldPriority = heldPriority(items, heldId, heldMaterial)
            if (!PickupRules.holdingBestItem(items, currentHeldPriority)) {
                val item = findWantedItem(world, marker, items, currentHeldPriority)
                if (item != null) {
                    creature.itemTargetId = item.uniqueId
                    creature.controller.completionRange = 1.0
                    creature.controller.startFollowDistance = 1.5
                    creature.controller.teleportDistance = 64.0
                    val state = creature.controller.tick(
                        item.location.x,
                        item.location.y,
                        item.location.z,
                        true,
                        tickCounter,
                    )
                    applyMovement(plugin, creature, marker, state)
                    if (marker.location.distanceSquared(item.location) <= 1.5 * 1.5 &&
                        PickupRules.canPickUp(
                            alive = !item.isDead,
                            condition = true,
                            distance = marker.location.distance(item.location),
                            maxReach = 1.5,
                            canDropHeldItem = pokemon.canDropHeldItem,
                        )
                    ) {
                        pickUpItem(plugin, block, creature, marker, item, items, pokemon)
                    }
                    return
                }
                creature.itemTargetId = null
            }
        }

        if (creature.wanderX.isNaN() || tickCounter >= creature.nextWanderTick) {
            chooseWanderTarget(creature, marker, block, box)
        }
        if (!creature.wanderX.isNaN()) {
            creature.controller.completionRange = 0.8
            creature.controller.startFollowDistance = 1.0
            creature.controller.teleportDistance = 64.0
            val state = creature.controller.tick(
                creature.wanderX,
                creature.wanderY,
                creature.wanderZ,
                true,
                tickCounter,
            )
            applyMovement(plugin, creature, marker, state)
            return
        }
        tickIdleMovement(plugin, creature, marker, tickCounter)
    }

    private fun removeCreature(
        plugin: CobblemonPaperPlugin,
        creature: ActiveCreature,
        marker: ArmorStand,
    ) {
        creatures.remove(creature.markerId)
        try {
            creature.behaviour?.brain?.shutdown()
        } catch (_: RuntimeException) {
            // The marker or world may already be shutting down.
        }
        PokemonDisplay.remove(plugin, marker)
        if (marker.isValid) marker.remove()
    }

    private fun rescue(
        plugin: CobblemonPaperPlugin,
        creature: ActiveCreature,
        marker: ArmorStand,
        block: Block,
    ) {
        val facing = WorldBlockService.pastureFacing(plugin, block)
        val width = ceil(creature.pokemon.form.hitbox.width.toDouble().coerceAtLeast(1.0)).toInt() + 1
        val targetX = block.x + 0.5 + facing.modX * width
        val targetZ = block.z + 0.5 + facing.modZ * width
        val targetY = block.y + 0.5 + OwnedBehaviour.PASTURE_TELEPORT_HEIGHT_ALLOWANCE
        val target = Location(block.world, targetX, targetY, targetZ, marker.location.yaw, 0f)
        val teleported = try {
            marker.teleport(target)
        } catch (_: RuntimeException) {
            false
        }
        if (!teleported) {
            val safeY = block.world.getHighestBlockYAt(targetX.toInt(), targetZ.toInt()) + 1
            val fallback = Location(block.world, targetX, safeY.toDouble(), targetZ, marker.location.yaw, 0f)
            if (!marker.teleport(fallback)) {
                removeCreature(plugin, creature, marker)
                return
            }
            creature.controller.teleportTo(fallback.x, fallback.y, fallback.z, fallback.yaw, tickCounter)
            creature.lastLocation = fallback.clone()
        } else {
            creature.controller.teleportTo(targetX, targetY, targetZ, marker.location.yaw, tickCounter)
            creature.lastLocation = target.clone()
        }
        creature.wanderX = Double.NaN
        creature.itemTargetId = null
        creature.targetId = null
    }

    private fun tickIdleMovement(
        plugin: CobblemonPaperPlugin,
        creature: ActiveCreature,
        marker: ArmorStand,
        nowTick: Long,
    ) {
        creature.controller.completionRange = 3.0
        creature.controller.startFollowDistance = 5.0
        creature.controller.teleportDistance = 64.0
        val state = creature.controller.tick(
            marker.location.x,
            marker.location.y,
            marker.location.z,
            true,
            nowTick,
        )
        applyMovement(plugin, creature, marker, state)
    }

    private fun findHostileTarget(
        world: org.bukkit.World,
        center: Location,
        box: RoamBox,
    ): LivingEntity? {
        val entities = try {
            world.getNearbyEntities(center, 36.0, 36.0, 36.0)
        } catch (_: RuntimeException) {
            return null
        }
        val byId = HashMap<String, LivingEntity>()
        val candidates = mutableListOf<HostileMob>()
        for (entity in entities) {
            if (entity !is LivingEntity) continue
            if (entity is Player || entity is ArmorStand) continue
            if (entity.isDead || entity.health <= 0.0) continue
            if (entity !is Mob) continue
            val candidate = HostileMob(
                id = entity.uniqueId.toString(),
                x = entity.location.x,
                y = entity.location.y,
                z = entity.location.z,
                alive = true,
                isMob = true,
                isEnemy = entity is Enemy,
                isSlime = entity is Slime,
                isPiglin = entity is Piglin || entity is PiglinBrute,
                isCreeper = entity is Creeper,
            )
            byId[candidate.id] = entity
            candidates.add(candidate)
        }
        val target = com.cobblemon.paper.engine.behaviour.OwnedTaskRules.nearestHostile(
            center.x,
            center.y,
            center.z,
            candidates,
            box,
        ) ?: return null
        return byId[target.id]
    }

    private fun attack(
        plugin: CobblemonPaperPlugin,
        creature: ActiveCreature,
        marker: ArmorStand,
        target: LivingEntity,
    ) {
        if (target.isDead || target.health <= 0.0) return
        creature.lastAttackTick = tickCounter + OwnedBehaviour.ATTACK_COOLDOWN_TICKS
        PokemonDisplay.playStandState(plugin, marker.uniqueId, PoseState.ATTACK, 1.0)
        val damage = com.cobblemon.paper.engine.behaviour.WildCombat
            .attackDamage(creature.pokemon.attack)
            .coerceAtLeast(1)
            .toDouble()
        try {
            target.damage(damage, marker)
        } catch (_: RuntimeException) {
            // Target may have been removed between lookup and damage.
        }
    }

    private fun findWantedItem(
        world: org.bukkit.World,
        marker: ArmorStand,
        items: List<ObtainableItem>,
        heldPriority: Int,
    ): Item? {
        val entities = try {
            world.getNearbyEntities(
                marker.location,
                OwnedBehaviour.ITEM_SENSOR_RADIUS,
                OwnedBehaviour.ITEM_SENSOR_VERTICAL_RADIUS,
                OwnedBehaviour.ITEM_SENSOR_RADIUS,
            )
        } catch (_: RuntimeException) {
            return null
        }
        return entities.asSequence()
            .filterIsInstance<Item>()
            .filter { !it.isDead && !it.itemStack.type.isAir }
            .filter { item ->
                val id = itemIdOf(item.itemStack)
                val priority = pickupPriority(items, id, item.itemStack.type)
                priority > heldPriority &&
                    item.location.distance(marker.location) <= OwnedBehaviour.ITEM_MAX_TRAVEL_DISTANCE &&
                    marker.hasLineOfSight(item)
            }
            .minByOrNull { it.location.distanceSquared(marker.location) }
    }

    private fun pickUpItem(
        plugin: CobblemonPaperPlugin,
        block: Block,
        creature: ActiveCreature,
        marker: ArmorStand,
        item: Item,
        items: List<ObtainableItem>,
        pokemon: Pokemon,
    ) {
        val stack = item.itemStack.clone()
        if (stack.amount <= 1) {
            item.remove()
        } else {
            stack.amount = stack.amount - 1
            item.itemStack = stack
        }
        val pickedId = itemIdOf(stack)
        val pickedIdentifier = Identifier.tryParse(pickedId, Identifier.MINECRAFT_NAMESPACE)
        val priority = pickupPriority(items, pickedId, stack.type)
        val oldHeld = pokemon.swapHeldItem(pickedIdentifier, aiCanDrop = true)
        creature.itemTargetId = null
        creature.controller.clearPath()
        if (priority < 0 && pokemon.heldItem != null) {
            val dropped = pokemon.swapHeldItem(oldHeld, aiCanDrop = true)
            updateStoredPokemon(plugin, block, creature, marker, pokemon)
            if (dropped != null) dropHeldItem(marker, dropped.toString())
        } else {
            updateStoredPokemon(plugin, block, creature, marker, pokemon)
            if (oldHeld != null) dropHeldItem(marker, oldHeld.toString())
        }
        PokemonDisplay.playNamedAnimation(
            plugin,
            marker.uniqueId,
            WoolVisibility.eatClips(pokemon.species.id.path),
            0.6,
        )
    }

    private fun dropHeldItem(marker: ArmorStand, id: String) {
        val material = materialOf(normalizeItemId(id)) ?: return
        val world = marker.world
        val item = world.dropItem(marker.location.clone().add(0.0, 0.8, 0.0), ItemStack(material))
        item.pickupDelay = PickupRules.DROPPED_ITEM_PICKUP_DELAY_TICKS
        item.velocity = marker.location.direction.multiply(0.25).setY(0.2)
        playSound(marker, Sound.ENTITY_FOX_SPIT, 1.0F, 1.0F)
    }

    private fun tickEatingEffects(
        plugin: CobblemonPaperPlugin,
        creature: ActiveCreature,
        marker: ArmorStand,
    ) {
        if (tickCounter - creature.lastEatSoundTick < 10L) return
        creature.lastEatSoundTick = tickCounter
        val world = marker.world
        world.playSound(
            marker.location.clone().add(0.0, 0.7, 0.0),
            Sound.ENTITY_GENERIC_EAT,
            org.bukkit.SoundCategory.NEUTRAL,
            0.7F,
            1.0F,
        )
        try {
            world.spawnParticle(
                org.bukkit.Particle.CRIT,
                marker.location.clone().add(0.0, 0.8, 0.0),
                5,
                0.15,
                0.15,
                0.15,
                0.02,
            )
        } catch (_: RuntimeException) {
            // The world may be shutting down.
        }
        val clips = WoolVisibility.eatClips(creature.pokemon.species.id.path)
        if (clips.isNotEmpty()) {
            PokemonDisplay.playNamedAnimation(plugin, marker.uniqueId, clips, 0.3)
        }
    }

    private fun finishEating(
        plugin: CobblemonPaperPlugin,
        creature: ActiveCreature,
        marker: ArmorStand,
        block: Block,
    ) {
        val pokemon = creature.pokemon
        val original = creature.eatingItem ?: pokemon.heldItem?.toString()
        val items = creature.pickupItems.ifEmpty { PickupRules.effectiveItems(pokemon) }
        val config = matchItem(items, original?.let(::normalizeItemId), pokemon)
        val finishResult = when (normalizeItemId(original ?: "")) {
            "potion" -> "minecraft:glass_bottle"
            else -> null
        }
        val resultPriority = if (finishResult != null) {
            pickupPriority(items, normalizeItemId(finishResult), materialOf(finishResult))
        } else {
            null
        }
        val result = PickupRules.finishEating(original, finishResult, config, resultPriority)
        pokemon.swapHeldItem(
            result.itemId?.let { Identifier.tryParse(normalizeItemId(it), Identifier.MINECRAFT_NAMESPACE) },
            aiCanDrop = true,
        )
        applyOnUseEffect(pokemon, result.onUseEffect)
        if (result.fullness > 0) {
            pokemon.feedPokemon(result.fullness, playSound = false)
        }
        creature.eatingItem = null
        creature.eatUntilTick = 0L
        updateStoredPokemon(plugin, block, creature, marker, pokemon)
        val resultItemId = result.itemId
        if (result.dropItem && resultItemId != null) {
            val dropped = pokemon.swapHeldItem(null, aiCanDrop = true)
            updateStoredPokemon(plugin, block, creature, marker, pokemon)
            val droppedId = dropped?.toString() ?: resultItemId
            dropHeldItem(marker, droppedId)
        }
    }

    private fun applyOnUseEffect(pokemon: Pokemon, effect: String?) {
        if (effect.isNullOrBlank()) return
        val match = Regex("""heal\(\s*(\d+)\s*\)""").find(effect) ?: return
        val amount = match.groupValues[1].toIntOrNull() ?: return
        if (amount <= 0 || pokemon.isFainted) return
        pokemon.currentHealth = (pokemon.currentHealth + amount).coerceAtMost(pokemon.maxHealth)
    }

    private fun updateStoredPokemon(
        plugin: CobblemonPaperPlugin,
        block: Block,
        creature: ActiveCreature,
        marker: ArmorStand,
        pokemon: Pokemon,
    ) {
        val list = read(plugin, block)
        val index = list.indexOfFirst { it.uuid == pokemon.uuid }
        if (index >= 0) {
            list[index] = pokemon
            write(plugin, block, list)
        }
        val codec = plugin.codec ?: return
        try {
            marker.persistentDataContainer.set(
                markerPokemonKey(plugin),
                PersistentDataType.STRING,
                codec.encode(pokemon).toString(),
            )
        } catch (_: RuntimeException) {
            // The marker may have been removed.
        }
    }

    private fun chooseWanderTarget(
        creature: ActiveCreature,
        marker: ArmorStand,
        block: Block,
        box: RoamBox,
    ) {
        val random = Random.Default
        val current = marker.location
        for (attempt in 0 until 10) {
            val angle = random.nextDouble(0.0, Math.PI * 2.0)
            val radius = random.nextDouble(2.0, 9.0)
            val x = (current.x + cos(angle) * radius).toInt()
            val z = (current.z + sin(angle) * radius).toInt()
            if (!box.canRoamTo(x, current.blockY, z)) continue
            val standableY = FollowerPlacement.findStandableY(
                terrain = creature.terrain,
                profile = creature.controller.profile,
                x = x,
                z = z,
                hintY = current.blockY,
                maxUp = 3,
                maxDown = 6,
            ) ?: continue
            if (!box.canRoamTo(x, standableY, z)) continue
            creature.wanderX = x + 0.5
            creature.wanderY = standableY.toDouble()
            creature.wanderZ = z + 0.5
            creature.nextWanderTick = tickCounter + random.nextLong(80L, 220L)
            return
        }
        creature.nextWanderTick = tickCounter + 40L
    }

    private fun applyMovement(
        plugin: CobblemonPaperPlugin,
        creature: ActiveCreature,
        marker: ArmorStand,
        state: FollowerController.State,
    ) {
        val world = marker.world
        val location = Location(world, state.x, state.y, state.z, state.yaw, 0f)
        val current = marker.location
        val moved = current.world !== world ||
            kotlin.math.abs(current.x - location.x) > 0.0005 ||
            kotlin.math.abs(current.y - location.y) > 0.0005 ||
            kotlin.math.abs(current.z - location.z) > 0.0005 ||
            kotlin.math.abs(current.yaw - location.yaw) > 0.05F
        if (moved) {
            try {
                marker.teleport(location)
            } catch (_: RuntimeException) {
                // The world may be shutting down.
            }
        }
        creature.lastLocation = location.clone()
        if (!creature.wanderX.isNaN()) {
            val dx = state.x - creature.wanderX
            val dz = state.z - creature.wanderZ
            if (dx * dx + dz * dz <= 0.81) {
                creature.wanderX = Double.NaN
                creature.nextWanderTick = tickCounter + 80L
            }
        }
        val pose = when {
            state.moving && (state.medium == MoveMedium.WATER || state.medium == MoveMedium.LAVA) ->
                PoseState.SWIM
            state.moving && state.medium == MoveMedium.AIR -> PoseState.FLY
            state.moving && state.running -> PoseState.RUN
            state.moving -> PoseState.WALK
            state.medium == MoveMedium.AIR -> PoseState.HOVER
            else -> null
        }
        if (pose != creature.lastPose || state.moving) {
            PokemonDisplay.setStandMovement(plugin, marker.uniqueId, pose, 0.35)
            creature.lastPose = pose
        }
    }

    private fun matchItem(
        items: List<ObtainableItem>,
        itemId: String?,
        pokemon: Pokemon,
    ): ObtainableItem? {
        if (itemId == null) return null
        val material = materialOf(itemId)
        return items.firstOrNull { item ->
            val byItem = item.item?.let { normalizeItemId(it) == itemId } ?: false
            val byTag = item.tag?.let { tagMatches(it, material) } ?: false
            val byCondition = item.condition?.let { conditionMatches(it, material) } ?: false
            byItem || byTag || byCondition
        }
    }

    private fun heldPriority(
        items: List<ObtainableItem>,
        heldId: String?,
        material: Material?,
    ): Int {
        if (heldId.isNullOrBlank()) return 0
        return pickupPriority(items, heldId, material)
    }

    private fun pickupPriority(
        items: List<ObtainableItem>,
        itemId: String,
        material: Material?,
    ): Int {
        val normalized = normalizeItemId(itemId)
        for (item in items) {
            val explicit = item.item
            if (explicit != null) {
                if (normalizeItemId(explicit) == normalized) return item.pickupPriority
                continue
            }
            val tag = item.tag
            if (tag != null) {
                if (tagMatches(tag, material)) return item.pickupPriority
                continue
            }
            val condition = item.condition
            if (condition != null && conditionMatches(condition, material)) {
                return item.pickupPriority
            }
        }
        return 0
    }

    private fun tagMatches(tag: String, material: Material?): Boolean {
        val material = material ?: return false
        val normalized = tag.trim().lowercase(Locale.ROOT).removePrefix("#")
        return when (normalized.removePrefix("minecraft:")) {
            "fox_food" -> material == Material.SWEET_BERRIES || material == Material.GLOW_BERRIES
            else -> try {
                val key = NamespacedKey.fromString(normalized) ?: return false
                val bukkitTag = Bukkit.getTag("items", key, Material::class.java) ?: return false
                bukkitTag.isTagged(material)
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    private fun conditionMatches(condition: String, material: Material?): Boolean {
        val text = condition.trim().lowercase(Locale.ROOT)
        if (text == "true" || text == "1") return true
        if (text.contains("is_food")) return material?.isEdible == true
        if (text.contains("is_block")) return material?.isBlock == true
        return false
    }

    private fun materialOf(itemId: String?): Material? {
        if (itemId.isNullOrBlank()) return null
        val normalized = normalizeItemId(itemId)
        return try {
            Material.matchMaterial(normalized)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun itemIdOf(stack: ItemStack): String =
        "minecraft:" + stack.type.name.lowercase(Locale.ROOT)

    private fun normalizeItemId(value: String): String =
        value.trim().lowercase(Locale.ROOT).removePrefix("minecraft:")

    private fun playSound(location: Location, sound: Sound, volume: Float, pitch: Float) {
        try {
            val world = location.world ?: return
            world.playSound(location, sound, org.bukkit.SoundCategory.NEUTRAL, volume, pitch)
        } catch (_: RuntimeException) {
            // The world may be shutting down.
        }
    }

    private fun playSound(marker: ArmorStand, sound: Sound, volume: Float, pitch: Float) {
        playSound(marker.location.clone().add(0.0, 0.8, 0.0), sound, volume, pitch)
    }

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
