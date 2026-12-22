package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.behaviour.WoolVisibility
import com.cobblemon.paper.engine.visual.AnimationClip
import com.cobblemon.paper.engine.visual.BedrockAnimation
import com.cobblemon.paper.engine.visual.BonePose
import com.cobblemon.paper.engine.visual.PoseSelection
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
        val scale: Vector3f,
    )

    private class ActiveRig(
        val rootId: UUID,
        val rig: PokemonModels.Rig,
        val loaded: PokemonAnimations.Loaded,
        val standId: UUID?,
        val ownerId: UUID,
        val displays: MutableMap<String, ItemDisplay>,
        val cubeDisplays: MutableMap<String, ItemDisplay>,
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
        var namedClip: String? = null,
        var namedStartNanos: Long = 0L,
        var namedUntilNanos: Long = 0L,
        var movementPose: PoseState? = null,
        var movementUntilNanos: Long = 0L,
        var inBattle: Boolean = false,
        var lastSelection: PoseSelection? = null,
        var lastWorld: Map<String, WorldBone>? = null,
        var lastBlockScale: Float = 0F,
        var lastRenderNanos: Long = 0L,
        var hiddenBones: Set<String> = emptySet(),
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
            (existing.displays.isNotEmpty() || existing.cubeDisplays.isNotEmpty()) &&
            existing.displays.values.all { it.isValid } &&
            existing.cubeDisplays.values.all { it.isValid }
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
        val cubeDisplays = linkedMapOf<String, ItemDisplay>()
        for (bone in rig.bones) {
            val itemKey = bone.itemKey
            if (itemKey != null) {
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
            for (extra in bone.extraCubes) {
                val display = world.spawn(location, ItemDisplay::class.java)
                display.addScoreboardTag(TAG)
                display.isPersistent = false
                display.isInvulnerable = true
                display.setItemStack(itemFor(extra.itemKey))
                display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
                display.setRotation(location.yaw + 180F, 0F)
                display.persistentDataContainer.set(rigKey(plugin), PersistentDataType.STRING, rig.keyBase)
                display.persistentDataContainer.set(boneKey(plugin), PersistentDataType.STRING, bone.name)
                cubeDisplays[cubeKey(bone.name, extra.index)] = display
            }
        }
        if (displays.isEmpty() && cubeDisplays.isEmpty()) return null
        val root = displays.values.firstOrNull() ?: cubeDisplays.values.first()
        val owner = fixedOwner ?: root.uniqueId
        for (display in displays.values) {
            display.persistentDataContainer.set(ownerKey(plugin), PersistentDataType.STRING, owner.toString())
        }
        for (display in cubeDisplays.values) {
            display.persistentDataContainer.set(ownerKey(plugin), PersistentDataType.STRING, owner.toString())
        }
        val state = ActiveRig(
            rootId = root.uniqueId,
            rig = rig,
            loaded = loaded,
            standId = standId,
            ownerId = owner,
            displays = displays,
            cubeDisplays = cubeDisplays,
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

    /**
     * Sets the movement pose (walk/run/swim/fly/hover) for a marker stand's
     * rig. The pose is refreshed every tick by the follower controller so it
     * expires automatically when the Pokémon stops moving.
     */
    fun setStandMovement(
        plugin: CobblemonPaperPlugin,
        standId: UUID,
        pose: PoseState?,
        seconds: Double = 0.3,
    ) {
        val rig = rigs.values.firstOrNull { it.standId == standId } ?: return
        val now = System.nanoTime()
        rig.movementPose = pose
        rig.movementUntilNanos = if (pose == null || pose == PoseState.IDLE) {
            0L
        } else {
            now + (seconds.coerceIn(0.05, 5.0) * 1_000_000_000.0).toLong()
        }
    }

    /** Marks a wild marker stand's rig as battling so original `isBattle` poses apply. */
    fun setStandBattle(plugin: CobblemonPaperPlugin, standId: UUID, battle: Boolean) {
        val rig = rigs.values.firstOrNull { it.standId == standId } ?: return
        if (rig.inBattle == battle) return
        rig.inBattle = battle
        rig.lastRenderNanos = 0L
    }

    /**
     * Returns the world-space offset from the stand position to an original
     * geometry locator, using the last rendered bone matrices. Returns null
     * when the rig has no such locator so callers can keep the height-based
     * fallback.
     */
    fun locatorOffset(
        plugin: CobblemonPaperPlugin,
        standId: UUID,
        locator: String,
        fallbackHeight: Double,
    ): org.bukkit.util.Vector? {
        val state = rigs.values.firstOrNull { it.standId == standId } ?: return null
        val world = state.lastWorld ?: return null
        val scale = state.lastBlockScale
        if (scale <= 0F) return null
        val wanted = locator.trim().lowercase(java.util.Locale.ROOT)
        if (wanted.isEmpty()) return null
        val rigLocator = state.rig.locators.firstOrNull { it.name.equals(wanted, ignoreCase = true) }
            ?: state.rig.locators.firstOrNull {
                it.name.lowercase(java.util.Locale.ROOT).startsWith(wanted)
            }
            ?: return null
        val bone = world[rigLocator.bone] ?: return null
        val rotated = org.joml.Vector3f(
            (rigLocator.position[0] * scale * bone.scale.x).toFloat(),
            (rigLocator.position[1] * scale * bone.scale.y).toFloat(),
            (rigLocator.position[2] * scale * bone.scale.z).toFloat(),
        )
        bone.rotation.transform(rotated)
        val modelX = bone.position.x * scale + rotated.x
        val modelY = bone.position.y * scale + rotated.y
        val modelZ = bone.position.z * scale + rotated.z
        val displayYaw = Math.toRadians((state.location.yaw + 180F).toDouble())
        val cos = kotlin.math.cos(displayYaw)
        val sin = kotlin.math.sin(displayYaw)
        val worldX = modelX * cos - modelZ * sin
        val worldZ = modelX * sin + modelZ * cos
        // Keep the parameter in the signature for callers that use it for
        // logging/fallbacks; exact locator positions do not need it.
        if (fallbackHeight.isNaN()) return null
        return org.bukkit.util.Vector(worldX.toDouble(), modelY.toDouble(), worldZ.toDouble())
    }

    /**
     * Plays the first resolvable original named animation (for example the move
     * animation `ember`, then the fallback `physical`/`special` clip) on a
     * marker stand's rig for [seconds]. This mirrors the original
     * `PosableState.addFirstAnimation` lookup order.
     */
    fun playNamedAnimation(
        plugin: CobblemonPaperPlugin,
        standId: UUID,
        names: List<String>,
        seconds: Double,
    ): Boolean {
        val rig = rigs.values.firstOrNull { it.standId == standId } ?: return false
        val namedMaps = listOfNotNull(
            rig.lastSelection?.namedAnimations,
            rig.loaded.poser.topAnimations,
        )
        val clip = resolveNamedClip(rig.loaded.clips, names, namedMaps) ?: return false
        val clipData = rig.loaded.clips[clip]
        val now = System.nanoTime()
        rig.namedClip = clip
        rig.namedStartNanos = now
        val duration = if (clipData != null && !clipData.loop && clipData.length > 0.0) {
            clipData.length
        } else {
            maxOf(seconds, clipData?.length ?: 0.0, 1.0)
        }
        rig.namedUntilNanos = now + (duration.coerceIn(0.2, 30.0) * 1_000_000_000.0).toLong()
        rig.lastRenderNanos = 0L
        render(plugin, rig, now)
        return true
    }

    private fun resolveNamedClip(
        clips: Map<String, AnimationClip>,
        names: List<String>,
        namedMaps: List<Map<String, List<String>>> = emptyList(),
    ): String? {
        for (map in namedMaps) {
            for (raw in names) {
                val key = raw.trim()
                if (key.isEmpty()) continue
                val entry = map.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
                    ?: continue
                val mapped = entry.value.firstOrNull { it in clips } ?: continue
                return mapped
            }
        }
        for (raw in names) {
            val name = raw.trim().lowercase()
            if (name.isEmpty()) continue
            val direct = clips.keys.firstOrNull { it.lowercase() == name } ?: continue
            return direct
        }
        for (raw in names) {
            val name = raw.trim().lowercase()
            if (name.isEmpty()) continue
            val match = clips.keys.firstOrNull { key ->
                val id = key.lowercase()
                val tail = id.substringAfterLast('.')
                id == "animation.$name" ||
                    tail == name ||
                    tail.startsWith("${name}_") ||
                    id.contains(".$name.") ||
                    id.endsWith(".$name")
            }
            if (match != null) return match
        }
        return null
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

    private fun applyBoneVisibility(state: ActiveRig, hidden: Set<String>) {
        val rig = state.rig
        for (bone in rig.bones) {
            val isHidden = bone.name in hidden
            if (bone.itemKey != null) {
                val display = state.displays[bone.name] ?: continue
                if (!display.isValid) continue
                setDisplayItem(display, if (isHidden) null else bone.itemKey)
            }
            for (extra in bone.extraCubes) {
                val display = state.cubeDisplays[cubeKey(bone.name, extra.index)] ?: continue
                if (!display.isValid) continue
                setDisplayItem(display, if (isHidden) null else extra.itemKey)
            }
        }
    }

    private fun setDisplayItem(display: ItemDisplay, itemKey: String?) {
        val current = display.itemStack
        if (itemKey == null) {
            if (current.type != Material.AIR) {
                try {
                    display.setItemStack(ItemStack(Material.AIR))
                } catch (_: RuntimeException) {
                    // The display may have been removed between validation and update.
                }
            }
        } else if (current.type == Material.AIR) {
            try {
                display.setItemStack(itemFor(itemKey))
            } catch (_: RuntimeException) {
                // The display may have been removed between validation and update.
            }
        }
    }

    private fun cleanup(state: ActiveRig) {
        rigs.remove(state.rootId)
        for (display in state.displays.values) {
            if (display.isValid) display.remove()
        }
        state.displays.clear()
        for (display in state.cubeDisplays.values) {
            if (display.isValid) display.remove()
        }
        state.cubeDisplays.clear()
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
        fun sync(map: Map<String, ItemDisplay>) {
            for (display in map.values) {
                if (!display.isValid) continue
                if (moved) display.teleport(location)
                if (rotated) display.setRotation(yaw, 0F)
            }
        }
        sync(state.displays)
        sync(state.cubeDisplays)
        state.syncedLocation = location.clone()
        state.syncedYaw = yaw
    }

    private fun cubeKey(boneName: String, index: Int): String = "$boneName#cube$index"

    private fun render(plugin: CobblemonPaperPlugin, state: ActiveRig, now: Long) {
        val rig = state.rig
        val hidden = WoolVisibility.hiddenBones(
            state.pokemon.species.id.path,
            state.pokemon.hasFlagFeature("sheared"),
        )
        if (hidden != state.hiddenBones) {
            state.hiddenBones = hidden
            applyBoneVisibility(state, hidden)
        }
        val loaded = state.loaded
        var poseState = currentPoseState(state, now)
        if (state.activeState != null && now >= state.activeUntilNanos) {
            state.activeState = null
            state.stateStartNanos = now
            poseState = currentPoseState(state, now)
        }
        val variables = environmentVariables(state, poseState)
        var selection = loaded.poser.selectionFor(poseState, variables)
        val keepFallbackPose = poseState == PoseState.SLEEP || poseState == PoseState.FAINT
        if (selection.clips.isEmpty() && poseState != PoseState.IDLE && !keepFallbackPose) {
            selection = loaded.poser.selectionFor(PoseState.IDLE, variables)
            poseState = PoseState.IDLE
        } else if (selection.clips.isEmpty() && poseState != PoseState.IDLE && keepFallbackPose) {
            // Dubwool's original sleep and faint clips are named animations
            // rather than part of a poser selection. Try the fallback below.
        }
        state.lastSelection = selection
        val namedActive = state.namedClip != null && now < state.namedUntilNanos
        if (state.namedClip != null && !namedActive) {
            state.namedClip = null
            state.lastRenderNanos = 0L
        }
        val poseClips = selection.clips.mapNotNull { loaded.clips[it] }
        val fallbackNames = if (poseClips.isEmpty() && !namedActive && keepFallbackPose) {
            WoolVisibility.poseClips(state.pokemon.species.id.path, poseState.name)
        } else {
            emptyList()
        }
        val fallbackRoot = if (fallbackNames.isNotEmpty()) {
            resolveNamedClip(
                loaded.clips,
                fallbackNames,
                listOfNotNull(state.lastSelection?.namedAnimations, loaded.poser.topAnimations),
            )
        } else {
            null
        }
        val fallbackClip = fallbackRoot?.let { loaded.clips[it] }
        if (selection.clips.isEmpty() && !namedActive && fallbackClip == null) return
        val seconds = ((now - state.stateStartNanos).coerceAtLeast(0L)) / 1_000_000_000.0
        if (poseClips.isEmpty() && !namedActive && fallbackClip == null) return
        val timeline = poseClips.map { it to seconds }.toMutableList()
        if (fallbackClip != null) {
            timeline.add(fallbackClip to seconds)
        }
        if (namedActive) {
            val namedClip = state.namedClip
            val clip = if (namedClip != null) loaded.clips[namedClip] else null
            if (clip != null) {
                val namedSeconds = ((now - state.namedStartNanos).coerceAtLeast(0L)) / 1_000_000_000.0
                timeline.add(clip to namedSeconds)
            }
        }
        if (!namedActive) {
            updateQuirk(state, selection.quirkClips, now)?.let { (clip, quirkSeconds) ->
                timeline.add(clip to quirkSeconds)
            }
        }
        if (timeline.isEmpty()) return
        val sampled = BedrockAnimation.sampleEach(timeline)
        val look = lookRotation(state, poseState, selection.lookBones)
        val boneMap = rig.bones.associateBy { it.name }
        val world = linkedMapOf<String, WorldBone>()
        val lookBones = selection.lookBones.toSet()
        fun resolveBone(bone: PokemonModels.RigBone, visiting: Set<String>): WorldBone {
            world[bone.name]?.let { return it }
            val pose = sampled[bone.name] ?: DEFAULT_POSE
            val lookPitch = if (bone.name in lookBones && look != null) look[0] else 0.0
            val lookYaw = if (bone.name in lookBones && look != null) look[1] else 0.0
            val rxJava = bone.rotation[0] + pose.rotation.getOrElse(0) { 0.0 } + lookPitch
            val ryJava = bone.rotation[1] + pose.rotation.getOrElse(1) { 0.0 } + lookYaw
            val rzJava = bone.rotation[2] + pose.rotation.getOrElse(2) { 0.0 }
            val local = dRotation(rxJava, ryJava, rzJava)
            val localScale = Vector3f(
                pose.scale.getOrElse(0) { 1.0 }.toFloat().coerceIn(0.0001F, 4.0F),
                pose.scale.getOrElse(1) { 1.0 }.toFloat().coerceIn(0.0001F, 4.0F),
                pose.scale.getOrElse(2) { 1.0 }.toFloat().coerceIn(0.0001F, 4.0F),
            )
            // The original animation negates Y positions for Java's Y-down model space;
            // after converting to D world space the position delta is (-x, +y, +z).
            val delta = Vector3f(
                (-pose.position.getOrElse(0) { 0.0 } * rig.fit).toFloat(),
                (pose.position.getOrElse(1) { 0.0 } * rig.fit).toFloat(),
                (pose.position.getOrElse(2) { 0.0 } * rig.fit).toFloat(),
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
                )
                offset.set(
                    offset.x * parent.scale.x,
                    offset.y * parent.scale.y,
                    offset.z * parent.scale.z,
                )
                parent.rotation.transform(offset)
                offset.add(parent.position)
                val quat = Quaternionf(parent.rotation).mul(local)
                val scale = Vector3f(
                    parent.scale.x * localScale.x,
                    parent.scale.y * localScale.y,
                    parent.scale.z * localScale.z,
                )
                WorldBone(offset, quat, scale)
            } else {
                WorldBone(delta, local, localScale)
            }
            world[bone.name] = result
            return result
        }
        for (bone in rig.bones) {
            resolveBone(bone, emptySet())
        }
        val targetHeight = (state.pokemon.form.height.coerceAtLeast(0.1F) / 10.0).toDouble()
        val height = rig.height.coerceAtLeast(1e-6)
        val blockScale = (targetHeight / height).toFloat()
        state.lastWorld = world
        state.lastBlockScale = blockScale
        for (bone in rig.bones) {
            val transformed = world[bone.name] ?: continue
            if (bone.itemKey == null) continue
            val display = state.displays[bone.name] ?: continue
            if (!display.isValid) continue
            val matrix = displayMatrix(
                anchorPosition = Vector3f(
                    transformed.position.x * blockScale,
                    transformed.position.y * blockScale,
                    transformed.position.z * blockScale,
                ),
                anchorRotation = transformed.rotation,
                anchorScale = transformed.scale,
                modelCenter = bone.center,
                blockScale = blockScale,
                preTranslation = null,
                preRotation = null,
            )
            try {
                display.setTransformationMatrix(matrix)
            } catch (_: RuntimeException) {
                // An entity removed between validation and update.
            }
        }
        for (bone in rig.bones) {
            if (bone.extraCubes.isEmpty()) continue
            val transformed = world[bone.name] ?: continue
            val anchorPosition = Vector3f(
                transformed.position.x * blockScale,
                transformed.position.y * blockScale,
                transformed.position.z * blockScale,
            )
            for (extra in bone.extraCubes) {
                val display = state.cubeDisplays[cubeKey(bone.name, extra.index)] ?: continue
                if (!display.isValid) continue
                val cubeRotation = dRotation(extra.rotation[0], extra.rotation[1], extra.rotation[2])
                val matrix = displayMatrix(
                    anchorPosition = anchorPosition,
                    anchorRotation = transformed.rotation,
                    anchorScale = transformed.scale,
                    modelCenter = extra.center,
                    blockScale = blockScale,
                    preTranslation = extra.pivot,
                    preRotation = cubeRotation,
                )
                try {
                    display.setTransformationMatrix(matrix)
                } catch (_: RuntimeException) {
                    // An entity removed between validation and update.
                }
            }
        }
    }

    /**
     * Full display matrix for one generated item model. The vanilla item
     * display pipeline renders an item model with an internal 0.5 scale and
     * -0.5 block center translation, so item model units map as
     * `model / 32 - 0.25`. Generated models are centered on (8, 8, 8), and
     * the local center translation compensates for that centering.
     */
    private fun displayMatrix(
        anchorPosition: Vector3f,
        anchorRotation: Quaternionf,
        anchorScale: Vector3f,
        modelCenter: DoubleArray,
        blockScale: Float,
        preTranslation: DoubleArray?,
        preRotation: Quaternionf?,
    ): Matrix4f {
        val matrix = Matrix4f()
            .translate(anchorPosition)
            .rotate(anchorRotation)
            .scale(anchorScale.x, anchorScale.y, anchorScale.z)
        if (preTranslation != null && preRotation != null) {
            matrix.translate(
                (preTranslation[0] * blockScale).toFloat(),
                (preTranslation[1] * blockScale).toFloat(),
                (preTranslation[2] * blockScale).toFloat(),
            )
            matrix.rotate(preRotation)
        }
        matrix
            .translate(
                (modelCenter[0] * blockScale).toFloat(),
                (modelCenter[1] * blockScale).toFloat(),
                (modelCenter[2] * blockScale).toFloat(),
            )
            .scale(32.0F * blockScale)
        return matrix
    }

    /** Java ModelPart (X then Y then Z as Rz*Ry*Rx) angles converted to D space. */
    private fun dRotation(rxJavaDegrees: Double, ryJavaDegrees: Double, rzJavaDegrees: Double): Quaternionf {
        val rx = Math.toRadians(-rxJavaDegrees).toFloat()
        val ry = Math.toRadians(-ryJavaDegrees).toFloat()
        val rz = Math.toRadians(rzJavaDegrees).toFloat()
        return Quaternionf()
            .rotationZ(rz)
            .mul(Quaternionf().rotationY(ry))
            .mul(Quaternionf().rotationX(rx))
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
        if (state.movementPose != null && now < state.movementUntilNanos) {
            return state.movementPose!!
        }
        if (state.standId == null && now < state.movingUntilNanos) {
            return PoseState.WALK
        }
        return PoseState.IDLE
    }

    /**
     * Computes the original poser query variables from the world around a
     * rig: water/rain state, sand floor, dusk and battle flag. These feed the
     * `isTouchingWater`, `isBattle`, sand and Molang pose conditions.
     */
    private fun environmentVariables(state: ActiveRig, poseState: PoseState): Map<String, Double> {
        val values = linkedMapOf<String, Double>()
        fun put(name: String, value: Double) {
            values["q.$name"] = value
            values["query.$name"] = value
        }
        val location = state.location
        val world = location.world
        var touchingWater = poseState == PoseState.SWIM || poseState == PoseState.FLOAT
        var underWater = false
        var sand = false
        var redSand = false
        if (world != null) {
            try {
                val feet = world.getBlockAt(location.blockX, location.blockY, location.blockZ).type
                val eye = world.getBlockAt(location.blockX, location.blockY + 1, location.blockZ).type
                val below = world.getBlockAt(location.blockX, location.blockY - 1, location.blockZ).type
                touchingWater = touchingWater || feet == Material.WATER || eye == Material.WATER
                underWater = feet == Material.WATER && eye == Material.WATER
                sand = below == Material.SAND
                redSand = below == Material.RED_SAND
                val time = (world.time % 24000L).toInt()
                put("is_dusk", if (time in 12000..13000) 1.0 else 0.0)
                put("is_in_rain", if (world.hasStorm()) 1.0 else 0.0)
                put(
                    "is_in_water_or_rain",
                    if (touchingWater || world.hasStorm()) 1.0 else 0.0,
                )
            } catch (_: RuntimeException) {
                // The world may be shutting down.
            }
        }
        put("is_touching_water", if (touchingWater) 1.0 else 0.0)
        put("is_in_water", if (touchingWater) 1.0 else 0.0)
        put("is_underwater", if (underWater) 1.0 else 0.0)
        put("is_standing_on_sand", if (sand) 1.0 else 0.0)
        put("is_standing_on_red_sand", if (redSand) 1.0 else 0.0)
        put("is_standing_on_sand_or_red_sand", if (sand || redSand) 1.0 else 0.0)
        put("is_battle", if (state.inBattle) 1.0 else 0.0)
        put("is_ridden", if (state.standId == null) 1.0 else 0.0)
        put("has_aspect", if (state.pokemon.hasFlagFeature("sheared")) 1.0 else 0.0)
        put("has_nectar", if (state.pokemon.hasFlagFeature("has_nectar")) 1.0 else 0.0)
        put("is_alpha", if (state.pokemon.isAlpha) 1.0 else 0.0)
        put("is_shiny", if (state.pokemon.shiny) 1.0 else 0.0)
        return values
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
        if (poseState == PoseState.ATTACK || poseState == PoseState.FAINT || poseState == PoseState.SLEEP) {
            return null
        }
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
        val playerYaw = Math.toDegrees(atan2(-dx, dz))
        var yaw = playerYaw - state.location.yaw.toDouble()
        while (yaw > 180.0) yaw -= 360.0
        while (yaw < -180.0) yaw += 360.0
        yaw = yaw.coerceIn(-80.0, 80.0)
        val pitch = (-Math.toDegrees(atan2(dy, horizontal))).coerceIn(-60.0, 60.0)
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
