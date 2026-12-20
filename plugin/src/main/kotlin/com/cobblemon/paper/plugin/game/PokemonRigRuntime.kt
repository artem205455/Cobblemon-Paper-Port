package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.visual.AnimationClip
import com.cobblemon.paper.engine.visual.BedrockAnimation
import com.cobblemon.paper.engine.visual.BonePose
import com.cobblemon.paper.engine.visual.PoseState
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.resource.PokemonAnimations
import com.cobblemon.paper.plugin.resource.PokemonModels
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.joml.Matrix4f
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Server-side implementation of the original Cobblemon visual rig.
 *
 * Every cube-bearing bone of the original Bedrock geometry is rendered as its
 * own ItemDisplay with the original converted cubes as a per-bone item model.
 * Each tick the server evaluates the original animation controller (poser)
 * and the original animation clips (Molang keyframes) and sends the composed
 * bone transform to the client through the vanilla ItemDisplay transformation
 * matrix. No client mod is required; the resource pack provides the original
 * textures and the generated per-bone models.
 */
object PokemonRigRuntime {
    private const val DISPLAY_OWNER_KEY = "pokemon_display_owner"
    private const val RIG_KEY = "pokemon_rig_key"
    private const val RIG_BONE_KEY = "pokemon_rig_bone"
    private const val TAG = PokemonModels.DISPLAY_TAG
    private const val VIEW_DISTANCE = 48.0
    private const val NEAR_DISTANCE = 24.0

    private class WorldBone(
        val position: Vector3f,
        val rotation: Quaternionf,
        val scale: Float,
    )

    private class ActiveRig(
        val rootId: UUID,
        val rig: PokemonModels.Rig,
        val loaded: PokemonAnimations.Loaded,
        val standId: UUID?,
        val ownerId: UUID,
        val displays: MutableMap<String, ItemDisplay>,
        var pokemon: Pokemon,
        var location: Location,
        var syncedLocation: Location = location.clone(),
        var syncedYaw: Float = Float.NaN,
        var stateStartNanos: Long = System.nanoTime(),
        var activeState: PoseState? = null,
        var activeUntilNanos: Long = 0L,
        var movingUntilNanos: Long = 0L,
        var moveUntilLocation: Location? = null,
        var nextQuirkNanos: Long = 0L,
        var quirkStartNanos: Long = 0L,
        var quirkClip: String? = null,
        var quirkIndex: Int = 0,
        var lastRenderNanos: Long = 0L,
    )

    private val rigs = ConcurrentHashMap<UUID, ActiveRig>()
    @Volatile private var pluginRef: CobblemonPaperPlugin? = null

    private fun ownerKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, DISPLAY_OWNER_KEY)

    private fun rigKey(plugin: CobblemonPaperPlugin): NamespacedKey = NamespacedKey(plugin, RIG_KEY)
    private fun boneKey(plugin: CobblemonPaperPlugin): NamespacedKey = NamespacedKey(plugin, RIG_BONE_KEY)

    fun activeRigCount(): Int = rigs.size

    /** Attaches an animated original rig to a Pokémon marker stand, if possible. */
    fun attach(plugin: CobblemonPaperPlugin, stand: ArmorStand, pokemon: Pokemon): Boolean {
        if (!stand.isValid) return false
        pluginRef = plugin
        val rig = PokemonModels.rigFor(
            speciesId = pokemon.species.id.path,
            formName = pokemon.form.name,
            aspects = pokemon.form.aspects,
            gender = pokemon.gender,
            shiny = pokemon.shiny,
        ) ?: return false
        val loaded = PokemonAnimations.load(
            speciesId = pokemon.species.id.path,
            formName = pokemon.form.name,
            aspects = pokemon.form.aspects,
            gender = pokemon.gender,
            shiny = pokemon.shiny,
        ) ?: return false
        val existing = rigs.values.firstOrNull { it.standId == stand.uniqueId }
        if (existing != null && existing.rig.keyBase == rig.keyBase &&
            existing.displays.isNotEmpty() && existing.displays.values.all { it.isValid }
        ) {
            existing.pokemon = pokemon
            existing.location = stand.location.clone()
            stand.persistentDataContainer.set(
                NamespacedKey(plugin, "pokemon_display_entity"),
                PersistentDataType.STRING,
                existing.rootId.toString(),
            )
            return true
        }
        existing?.let(::cleanup)
        removeOwnerDisplays(plugin, stand.uniqueId, stand.location)
        val created = createRig(plugin, rig, loaded, stand.location, pokemon, stand.uniqueId, stand.uniqueId)
            ?: return false
        stand.persistentDataContainer.set(
            NamespacedKey(plugin, "pokemon_display_entity"),
            PersistentDataType.STRING,
            created.rootId.toString(),
        )
        return true
    }

    /** Spawns a standalone animated rig (for a riding mount). Returns the root display UUID. */
    fun spawn(
        plugin: CobblemonPaperPlugin,
        location: Location,
        pokemon: Pokemon,
        persistent: Boolean = false,
    ): UUID? {
        pluginRef = plugin
        val rig = PokemonModels.rigFor(
            speciesId = pokemon.species.id.path,
            formName = pokemon.form.name,
            aspects = pokemon.form.aspects,
            gender = pokemon.gender,
            shiny = pokemon.shiny,
        ) ?: return null
        val loaded = PokemonAnimations.load(
            speciesId = pokemon.species.id.path,
            formName = pokemon.form.name,
            aspects = pokemon.form.aspects,
            gender = pokemon.gender,
            shiny = pokemon.shiny,
        ) ?: return null
        // The synthetic owner of a standalone rig is its root display id, so
        // the displays are removed together when the mount is removed.
        val created = createRig(plugin, rig, loaded, location, pokemon, null, null)
        return created?.rootId
    }

    private fun createRig(
        plugin: CobblemonPaperPlugin,
        rig: PokemonModels.Rig,
        loaded: PokemonAnimations.Loaded,
        location: Location,
        pokemon: Pokemon,
        standId: UUID?,
        fixedOwner: UUID?,
    ): ActiveRig? {
        val world = location.world ?: return null
        val displays = linkedMapOf<String, ItemDisplay>()
        for (bone in rig.bones) {
            val itemKey = bone.itemKey ?: continue
            val display = world.spawn(location, ItemDisplay::class.java)
            display.addScoreboardTag(TAG)
            display.isPersistent = false
            display.isInvulnerable = true
            display.setItemStack(itemFor(itemKey))
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
            display.setRotation(location.yaw + 180F, 0F)
            display.persistentDataContainer.set(rigKey(plugin), PersistentDataType.STRING, rig.keyBase)
            display.persistentDataContainer.set(boneKey(plugin), PersistentDataType.STRING, bone.name)
            displays[bone.name] = display
        }
        if (displays.isEmpty()) return null
        val root = displays.values.first()
        val owner = fixedOwner ?: root.uniqueId
        for (display in displays.values) {
            display.persistentDataContainer.set(ownerKey(plugin), PersistentDataType.STRING, owner.toString())
        }
        val state = ActiveRig(
            rootId = root.uniqueId,
            rig = rig,
            loaded = loaded,
            standId = standId,
            ownerId = owner,
            displays = displays,
            pokemon = pokemon,
            location = location.clone(),
        )
        rigs[root.uniqueId] = state
        render(plugin, state, System.nanoTime())
        return state
    }

    /** Keeps a riding mount's animated rig at the mount location. */
    fun sync(
        plugin: CobblemonPaperPlugin,
        displayId: UUID?,
        location: Location,
        pokemon: Pokemon,
    ): UUID? {
        val state = displayId?.let { rigs[it] }
        val root = displayId?.let { Bukkit.getEntity(it) as? ItemDisplay }
        if (state != null && root != null && root.isValid) {
            val now = System.nanoTime()
            val dx = location.x - state.location.x
            val dy = location.y - state.location.y
            val dz = location.z - state.location.z
            val moved = dx * dx + dy * dy + dz * dz
            if (moved > 0.0004) {
                state.movingUntilNanos = now + 300_000_000L
            }
            state.location = location.clone()
            state.pokemon = pokemon
            return state.rootId
        }
        return spawn(plugin, location, pokemon, persistent = false)
    }

    /** Plays a one-shot original pose state (attack or faint) on a marker stand's rig. */
    fun playStandState(
        plugin: CobblemonPaperPlugin,
        standId: UUID,
        state: PoseState,
        seconds: Double,
    ) {
        val rig = rigs.values.firstOrNull { it.standId == standId } ?: return
        val now = System.nanoTime()
        rig.activeState = state
        rig.stateStartNanos = now
        rig.activeUntilNanos = now + (seconds.coerceIn(0.2, 10.0) * 1_000_000_000.0).toLong()
        rig.lastRenderNanos = 0L
        render(plugin, rig, now)
    }

    /** Cancels a one-shot state and returns the rig to its pose controller state. */
    fun clearStandState(plugin: CobblemonPaperPlugin, standId: UUID) {
        val rig = rigs.values.firstOrNull { it.standId == standId } ?: return
        rig.activeState = null
        rig.stateStartNanos = System.nanoTime()
        rig.lastRenderNanos = 0L
        render(plugin, rig, rig.stateStartNanos)
    }

    fun removeById(displayId: UUID?) {
        if (displayId == null) return
        val entity = try {
            Bukkit.getEntity(displayId) as? ItemDisplay
        } catch (_: RuntimeException) {
            null
        }
        val state = rigs.remove(displayId)
            ?: rigs.values.firstOrNull { it.rootId == displayId }
        if (state != null) cleanup(state)
        val plugin = pluginRef
        val owner = if (plugin != null) {
            entity?.persistentDataContainer
                ?.get(ownerKey(plugin), PersistentDataType.STRING)
                ?.let { raw -> try { UUID.fromString(raw) } catch (_: IllegalArgumentException) { null } }
        } else {
            null
        }
        if (plugin != null && owner != null && entity != null) {
            removeOwnerDisplays(plugin, owner, entity.location)
        }
        entity?.takeIf { it.isValid }?.remove()
    }

    fun removeStand(plugin: CobblemonPaperPlugin, stand: ArmorStand) {
        pluginRef = plugin
        val states = rigs.values.filter { it.standId == stand.uniqueId }
        states.forEach(::cleanup)
        removeOwnerDisplays(plugin, stand.uniqueId, stand.location)
    }

    private fun cleanup(state: ActiveRig) {
        rigs.remove(state.rootId)
        for (display in state.displays.values) {
            if (display.isValid) display.remove()
        }
        state.displays.clear()
    }

    private fun removeOwnerDisplays(plugin: CobblemonPaperPlugin, owner: UUID, location: Location) {
        val world = location.world ?: return
        try {
            world.getNearbyEntities(location, 5.0, 7.0, 5.0)
                .filterIsInstance<ItemDisplay>()
                .filter { !it.scoreboardTags.contains(PokemonModels.NPC_DISPLAY_TAG) }
                .filter {
                    it.persistentDataContainer.get(ownerKey(plugin), PersistentDataType.STRING) ==
                        owner.toString()
                }
                .forEach { if (it.isValid) it.remove() }
        } catch (_: RuntimeException) {
            // The world may be shutting down.
        }
    }

    /**
     * Advances the original animation for all active rigs. Called once per
     * server tick on the server thread.
     */
    fun animate(plugin: CobblemonPaperPlugin) {
        pluginRef = plugin
        if (rigs.isEmpty()) return
        val now = System.nanoTime()
        for (state in rigs.values.toList()) {
            val root = try {
                Bukkit.getEntity(state.rootId) as? ItemDisplay
            } catch (_: RuntimeException) {
                null
            }
            var stand: ArmorStand? = null
            if (state.standId != null) {
                stand = try {
                    Bukkit.getEntity(state.standId) as? ArmorStand
                } catch (_: RuntimeException) {
                    null
                }
                if (stand == null || !stand.isValid) {
                    cleanup(state)
                    continue
                }
                state.location = stand.location.clone()
                plugin.games?.readWildPokemon(stand)?.let { state.pokemon = it }
            } else if (root == null || !root.isValid) {
                cleanup(state)
                continue
            }
            if (root == null || !root.isValid) {
                cleanup(state)
                continue
            }
            val world = state.location.world
            val players = try { world?.players } catch (_: RuntimeException) { null }
            val nearestSquared = players?.minOfOrNull { it.location.distanceSquared(state.location) }
                ?: Double.MAX_VALUE
            // Do not evaluate Molang or send metadata for Pokémon nobody can see.
            if (nearestSquared > VIEW_DISTANCE * VIEW_DISTANCE) continue
            // Far-but-visible rigs update at 10 Hz, close rigs at full tick rate.
            if (nearestSquared > NEAR_DISTANCE * NEAR_DISTANCE &&
                now - state.lastRenderNanos < 80_000_000L
            ) {
                continue
            }
            state.lastRenderNanos = now
            syncDisplays(state)
            render(plugin, state, now)
        }
    }

    private fun syncDisplays(state: ActiveRig) {
        val location = state.location
        val yaw = location.yaw + 180F
        val moved = state.syncedLocation.world != location.world ||
            state.syncedLocation.distanceSquared(location) > 1e-6
        val rotated = state.syncedYaw.isNaN() || abs(yaw - state.syncedYaw) > 0.01F
        if (!moved && !rotated) return
        for (display in state.displays.values) {
            if (!display.isValid) continue
            if (moved) display.teleport(location)
            if (rotated) display.setRotation(yaw, 0F)
        }
        state.syncedLocation = location.clone()
        state.syncedYaw = yaw
    }

    private fun render(plugin: CobblemonPaperPlugin, state: ActiveRig, now: Long) {
        val rig = state.rig
        val loaded = state.loaded
        var poseState = currentPoseState(state, now)
        if (state.activeState != null && now >= state.activeUntilNanos) {
            state.activeState = null
            state.stateStartNanos = now
            poseState = currentPoseState(state, now)
        }
        var selection = loaded.poser.selectionFor(poseState)
        if (selection.clips.isEmpty() && poseState != PoseState.IDLE) {
            selection = loaded.poser.selectionFor(PoseState.IDLE)
            poseState = PoseState.IDLE
        }
        if (selection.clips.isEmpty()) return
        val seconds = ((now - state.stateStartNanos).coerceAtLeast(0L)) / 1_000_000_000.0
        val poseClips = selection.clips.mapNotNull { loaded.clips[it] }
        if (poseClips.isEmpty()) return
        val timeline = poseClips.map { it to seconds }.toMutableList()
        updateQuirk(state, selection.quirkClips, now)?.let { (clip, quirkSeconds) ->
            timeline.add(clip to quirkSeconds)
        }
        val sampled = BedrockAnimation.sampleEach(timeline)
        val look = lookRotation(state, poseState, selection.lookBones)
        val boneMap = rig.bones.associateBy { it.name }
        val world = linkedMapOf<String, WorldBone>()
        val lookBones = selection.lookBones.toSet()
        fun resolveBone(bone: PokemonModels.RigBone, visiting: Set<String>): WorldBone {
            world[bone.name]?.let { return it }
            val pose = sampled[bone.name] ?: DEFAULT_POSE
            val rx = bone.rotation[0] + pose.rotation[0]
            val ry = bone.rotation[1] + pose.rotation[1]
            val rz = bone.rotation[2] + pose.rotation[2]
            val lookPitch = if (bone.name in lookBones && look != null) look[0] else 0.0
            val lookYaw = if (bone.name in lookBones && look != null) look[1] else 0.0
            val local = Quaternionf().rotationXYZ(
                Math.toRadians(rx + lookPitch).toFloat(),
                Math.toRadians(ry + lookYaw).toFloat(),
                Math.toRadians(rz).toFloat(),
            )
            val localScale = averageScale(pose.scale)
            val delta = Vector3f(
                (pose.position[0] * rig.fit).toFloat(),
                (pose.position[1] * rig.fit).toFloat(),
                (pose.position[2] * rig.fit).toFloat(),
            )
            val parentBone = bone.parent?.let { boneMap[it] }
            val parent = if (parentBone != null && parentBone.name != bone.name &&
                parentBone.name !in visiting
            ) {
                resolveBone(parentBone, visiting + bone.name)
            } else {
                null
            }
            val result = if (parent != null && parentBone != null) {
                val offset = Vector3f(
                    (bone.pivot[0] - parentBone.pivot[0]).toFloat() + delta.x,
                    (bone.pivot[1] - parentBone.pivot[1]).toFloat() + delta.y,
                    (bone.pivot[2] - parentBone.pivot[2]).toFloat() + delta.z,
                ).mul(parent.scale)
                parent.rotation.transform(offset)
                offset.add(parent.position)
                val quat = Quaternionf(parent.rotation).mul(local)
                WorldBone(offset, quat, parent.scale * localScale)
            } else {
                val position = Vector3f(
                    bone.pivot[0].toFloat() + delta.x,
                    bone.pivot[1].toFloat() + delta.y,
                    bone.pivot[2].toFloat() + delta.z,
                )
                WorldBone(position, local, localScale)
            }
            world[bone.name] = result
            return result
        }
        for (bone in rig.bones) {
            resolveBone(bone, emptySet())
        }
        val targetHeight = (state.pokemon.form.height.coerceAtLeast(0.1F) / 10.0).toDouble()
        val height = rig.height.coerceAtLeast(1e-6)
        val scale = (targetHeight / height).toFloat()
        for (bone in rig.bones) {
            if (bone.itemKey == null) continue
            val display = state.displays[bone.name] ?: continue
            if (!display.isValid) continue
            val transformed = world[bone.name] ?: continue
            val matrix = Matrix4f()
                .translate(
                    transformed.position.x * scale,
                    transformed.position.y * scale,
                    transformed.position.z * scale,
                )
                .rotate(transformed.rotation)
                .scale((scale * transformed.scale).coerceAtLeast(0.0001F))
            try {
                display.setTransformationMatrix(matrix)
            } catch (_: RuntimeException) {
                // An entity removed between validation and update.
            }
        }
    }

    /**
     * Schedules the original `q.bedrock_quirk` clips (blink, idle quirks and
     * similar) at a short random-looking interval and returns the currently
     * playing quirk with its own timeline position.
     */
    private fun updateQuirk(
        state: ActiveRig,
        quirkClips: List<String>,
        now: Long,
    ): Pair<AnimationClip, Double>? {
        if (quirkClips.isEmpty()) {
            state.quirkClip = null
            return null
        }
        val current = state.quirkClip?.let { id -> state.loaded.clips[id]?.let { id to it } }
        if (current != null) {
            val elapsed = (now - state.quirkStartNanos).coerceAtLeast(0L) / 1_000_000_000.0
            val duration = if (current.second.length > 0.0) current.second.length else 0.5
            if (current.second.loop || elapsed <= duration) {
                return current.second to elapsed
            }
            state.quirkClip = null
        }
        if (state.nextQuirkNanos == 0L) {
            state.nextQuirkNanos = now + QUIRK_FIRST_DELAY_NANOS
            return null
        }
        if (now < state.nextQuirkNanos) return null
        val clipId = quirkClips[state.quirkIndex % quirkClips.size]
        state.quirkIndex = (state.quirkIndex + 1) % quirkClips.size
        val clip = state.loaded.clips[clipId] ?: run {
            state.nextQuirkNanos = now + QUIRK_INTERVAL_NANOS
            return null
        }
        state.quirkClip = clipId
        state.quirkStartNanos = now
        state.nextQuirkNanos = now + QUIRK_INTERVAL_NANOS + (state.quirkIndex * 137_000_000L)
        return clip to 0.0
    }

    private fun currentPoseState(state: ActiveRig, now: Long): PoseState {
        state.activeState?.let { if (now < state.activeUntilNanos) return it }
        val pokemon = state.pokemon
        if (pokemon.isFainted) return PoseState.FAINT
        val status = pokemon.status?.lowercase() ?: ""
        if (status.contains("slp") || status.contains("sleep")) return PoseState.SLEEP
        if (state.standId == null && now < state.movingUntilNanos) {
            return PoseState.WALK
        }
        return PoseState.IDLE
    }

    /**
     * Computes the original single-bone look rotation for the closest player.
     * The returned pair is (pitch degrees, yaw degrees) added to the look bone.
     */
    private fun lookRotation(
        state: ActiveRig,
        poseState: PoseState,
        lookBones: List<String>,
    ): DoubleArray? {
        if (lookBones.isEmpty()) return null
        if (poseState != PoseState.IDLE && poseState != PoseState.WALK) return null
        val world = state.location.world ?: return null
        val nearest = try {
            world.getNearbyEntities(state.location, 24.0, 16.0, 24.0)
                .filterIsInstance<Player>()
                .minByOrNull { it.location.distanceSquared(state.location) }
        } catch (_: RuntimeException) {
            null
        } ?: return null
        val dx = nearest.location.x - state.location.x
        val dy = (nearest.location.y + 1.4) - (state.location.y + 0.5)
        val dz = nearest.location.z - state.location.z
        val horizontal = sqrt(dx * dx + dz * dz)
        if (horizontal < 0.05) return null
        var yaw = Math.toDegrees(atan2(dx, dz)) - state.location.yaw.toDouble()
        while (yaw > 180.0) yaw -= 360.0
        while (yaw < -180.0) yaw += 360.0
        yaw = yaw.coerceIn(-80.0, 80.0)
        val pitch = Math.toDegrees(atan2(dy, horizontal)).coerceIn(-60.0, 60.0)
        return doubleArrayOf(pitch, yaw)
    }

    private fun averageScale(scale: DoubleArray): Float {
        val sx = scale.getOrElse(0) { 1.0 }
        val sy = scale.getOrElse(1) { 1.0 }
        val sz = scale.getOrElse(2) { 1.0 }
        val value = ((sx + sy + sz) / 3.0)
        if (!value.isFinite()) return 1F
        return value.coerceIn(0.01, 4.0).toFloat()
    }

    private fun itemFor(definitionKey: String): ItemStack {
        val item = ItemStack(Material.PAPER)
        val meta = item.itemMeta ?: return item
        meta.setItemModel(NamespacedKey(PokemonModels.NAMESPACE, definitionKey))
        item.itemMeta = meta
        return item
    }

    private val DEFAULT_POSE = BonePose()
    private const val QUIRK_FIRST_DELAY_NANOS = 3_000_000_000L
    private const val QUIRK_INTERVAL_NANOS = 7_000_000_000L
}
