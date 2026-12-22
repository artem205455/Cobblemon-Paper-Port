package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.resource.PokemonModels
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.joml.Matrix4f
import org.joml.Vector3f
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Visual models rendered by vanilla clients from the converted original
 * Cobblemon models in the resource pack: Pokémon (wild, pasture and riding
 * mounts), NPC trainers and machine block overlays. Marker ArmorStands remain
 * the invisible hitboxes and payload holders; ItemDisplay entities show the
 * original models, textures, forms and shiny variants.
 */
object PokemonDisplay {
    private const val DISPLAY_OWNER_KEY = "pokemon_display_owner"
    private const val STAND_DISPLAY_KEY = "pokemon_display_entity"
    private const val NPC_DISPLAY_OWNER_KEY = "npc_display_owner"
    private const val NPC_STAND_DISPLAY_KEY = "npc_display_entity"
    private const val DISPLAY_SCALE_KEY = "pokemon_display_scale"

    private fun ownerKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, DISPLAY_OWNER_KEY)

    private fun standDisplayKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, STAND_DISPLAY_KEY)

    private fun npcOwnerKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, NPC_DISPLAY_OWNER_KEY)

    private fun npcStandDisplayKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, NPC_STAND_DISPLAY_KEY)

    private fun scaleKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, DISPLAY_SCALE_KEY)

    /**
     * Static fallback displays (species without an original poser/animation rig)
     * owned by a moving marker stand. They are synchronized to their stand each
     * tick so wild, pasture and follower markers do not leave their model behind.
     */
    private val staticDisplays = ConcurrentHashMap<UUID, UUID>()

    private fun modelFor(pokemon: Pokemon): PokemonModels.Model? = PokemonModels.modelFor(
        speciesId = pokemon.species.id.path,
        formName = pokemon.form.name,
        aspects = pokemon.form.aspects,
        gender = pokemon.gender,
        shiny = pokemon.shiny,
    )

    /** Creates or updates the visual model attached to a Pokémon marker stand. */
    fun attach(plugin: CobblemonPaperPlugin, stand: ArmorStand, pokemon: Pokemon) {
        if (!stand.isValid) return
        if (PokemonRigRuntime.attach(plugin, stand, pokemon)) {
            staticDisplays.remove(stand.uniqueId)
            return
        }
        PokemonRigRuntime.removeStand(plugin, stand)
        val model = modelFor(pokemon)
        val existing = existingDisplay(plugin, stand, standDisplayKey(plugin))
        if (model == null) {
            staticDisplays.remove(stand.uniqueId)
            existing?.takeIf { it.isValid }?.remove()
            stand.persistentDataContainer.remove(standDisplayKey(plugin))
            return
        }
        val visual = existing?.takeIf { it.isValid } ?: run {
            val created = stand.world.spawn(stand.location, ItemDisplay::class.java)
            created.addScoreboardTag(PokemonModels.DISPLAY_TAG)
            created.isPersistent = stand.isPersistent
            created.isInvulnerable = true
            created.persistentDataContainer.set(
                ownerKey(plugin), PersistentDataType.STRING, stand.uniqueId.toString(),
            )
            stand.persistentDataContainer.set(
                standDisplayKey(plugin), PersistentDataType.STRING, created.uniqueId.toString(),
            )
            created
        }
        visual.teleport(stand.location)
        visual.setRotation(stand.location.yaw + 180F, 0F)
        visual.setItemStack(itemFor(model.definitionKey))
        visual.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
        val targetHeight = (pokemon.form.height.coerceAtLeast(0.1F) / 10.0)
        val matrix = staticMatrix(model.height, targetHeight)
        visual.setTransformationMatrix(matrix)
        val scale = matrix.getScale(Vector3f()).x
        visual.persistentDataContainer.set(scaleKey(plugin), PersistentDataType.DOUBLE, scale.toDouble())
        staticDisplays[stand.uniqueId] = visual.uniqueId
    }

    /** Spawns a standalone visual model (e.g. for a riding mount) and returns its UUID. */
    fun spawnVisual(
        plugin: CobblemonPaperPlugin,
        location: Location,
        pokemon: Pokemon,
        persistent: Boolean = false,
    ): UUID? {
        val rigId = if (location.world != null) {
            PokemonRigRuntime.spawn(plugin, location, pokemon, persistent)
        } else {
            null
        }
        if (rigId != null) return rigId
        val world = location.world ?: return null
        val model = modelFor(pokemon) ?: return null
        val display = world.spawn(location, ItemDisplay::class.java)
        display.addScoreboardTag(PokemonModels.DISPLAY_TAG)
        display.isPersistent = persistent
        display.isInvulnerable = true
        display.setItemStack(itemFor(model.definitionKey))
        display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
        display.setRotation(location.yaw + 180F, 0F)
        val targetHeight = (pokemon.form.height.coerceAtLeast(0.1F) / 10.0)
        val matrix = staticMatrix(model.height, targetHeight)
        display.setTransformationMatrix(matrix)
        val scale = matrix.getScale(Vector3f()).x
        display.persistentDataContainer.set(scaleKey(plugin), PersistentDataType.DOUBLE, scale.toDouble())
        return display.uniqueId
    }

    /**
     * World animation: all visible Pokémon rigs evaluate their original poser
     * and Bedrock animation clips each server tick. Static fallback models stay
     * as converted and are no longer bobbed procedurally.
     */
    fun animate(plugin: CobblemonPaperPlugin) {
        PokemonRigRuntime.animate(plugin)
        syncStaticDisplays()
    }

    /**
     * Keeps static fallback displays attached to their moving marker stand each
     * server tick (wild, pasture and follower markers without an original rig).
     */
    private fun syncStaticDisplays() {
        if (staticDisplays.isEmpty()) return
        for ((standId, displayId) in staticDisplays.entries.toList()) {
            val stand = try {
                Bukkit.getEntity(standId) as? ArmorStand
            } catch (_: RuntimeException) {
                null
            }
            val display = try {
                Bukkit.getEntity(displayId) as? ItemDisplay
            } catch (_: RuntimeException) {
                null
            }
            if (stand == null || !stand.isValid) {
                staticDisplays.remove(standId, displayId)
                if (display != null && display.isValid) display.remove()
                continue
            }
            if (display == null || !display.isValid) {
                staticDisplays.remove(standId, displayId)
                continue
            }
            val location = stand.location
            val yaw = location.yaw + 180F
            if (display.world !== location.world ||
                display.location.distanceSquared(location) > 1e-6
            ) {
                display.teleport(location)
            }
            if (abs(display.location.yaw - yaw) > 0.01F) {
                display.setRotation(yaw, 0F)
            }
        }
    }

    /** Keeps a riding mount's visual model at the mount position, respawning it if needed. */
    fun syncVisual(
        plugin: CobblemonPaperPlugin,
        displayId: UUID?,
        location: Location,
        pokemon: Pokemon,
    ): UUID? {
        val rigId = PokemonRigRuntime.sync(plugin, displayId, location, pokemon)
        if (rigId != null) {
            if (displayId != null && displayId != rigId) {
                val old = try { Bukkit.getEntity(displayId) } catch (_: RuntimeException) { null }
                if (old != null && old.isValid) old.remove()
            }
            return rigId
        }
        val existing = displayId?.let { id -> Bukkit.getEntity(id) as? ItemDisplay }
        if (existing != null && existing.isValid) {
            if (existing.world != location.world ||
                existing.location.distanceSquared(location) > 1e-6 ||
                existing.location.yaw != location.yaw ||
                existing.location.pitch != location.pitch
            ) {
                existing.teleport(location)
                existing.setRotation(location.yaw, location.pitch)
            }
            return existing.uniqueId
        }
        return spawnVisual(plugin, location, pokemon, persistent = false)
    }

    fun removeById(displayId: UUID?) {
        if (displayId == null) return
        PokemonRigRuntime.removeById(displayId)
    }

    /** Plays an original one-shot animation state on a wild marker stand's rig. */
    fun playStandState(plugin: CobblemonPaperPlugin, standId: UUID, state: com.cobblemon.paper.engine.visual.PoseState, seconds: Double) {
        PokemonRigRuntime.playStandState(plugin, standId, state, seconds)
    }

    /** Plays the first resolvable original named animation on a marker stand's rig. */
    fun playNamedAnimation(plugin: CobblemonPaperPlugin, standId: UUID, names: List<String>, seconds: Double): Boolean {
        return PokemonRigRuntime.playNamedAnimation(plugin, standId, names, seconds)
    }

    /** Sets the follower movement pose on a marker stand's rig. */
    fun setStandMovement(
        plugin: CobblemonPaperPlugin,
        standId: UUID,
        pose: com.cobblemon.paper.engine.visual.PoseState?,
        seconds: Double = 0.3,
    ) {
        PokemonRigRuntime.setStandMovement(plugin, standId, pose, seconds)
    }

    /** Marks a wild marker stand's rig as battling so `isBattle` poses apply. */
    fun setStandBattle(plugin: CobblemonPaperPlugin, standId: UUID, battle: Boolean) {
        PokemonRigRuntime.setStandBattle(plugin, standId, battle)
    }

    /** Returns the world-space offset to an original geometry locator, if present. */
    fun locatorOffset(
        plugin: CobblemonPaperPlugin,
        standId: UUID?,
        locator: String,
        fallbackHeight: Double,
    ): org.bukkit.util.Vector? {
        if (standId == null) return null
        return PokemonRigRuntime.locatorOffset(plugin, standId, locator, fallbackHeight)
    }

    /** Creates or updates the original trainer model attached to an NPC stand. */
    fun attachNpc(plugin: CobblemonPaperPlugin, stand: ArmorStand, npcId: String) {
        if (!stand.isValid) return
        val model = PokemonModels.npcModel(npcId)
        val existing = existingNpcDisplay(plugin, stand)
        if (model == null) {
            existing?.takeIf { it.isValid }?.remove()
            stand.persistentDataContainer.remove(npcStandDisplayKey(plugin))
            return
        }
        val visual = existing?.takeIf { it.isValid } ?: run {
            val created = stand.world.spawn(stand.location, ItemDisplay::class.java)
            created.addScoreboardTag(PokemonModels.NPC_DISPLAY_TAG)
            created.isPersistent = stand.isPersistent
            created.isInvulnerable = true
            created.persistentDataContainer.set(
                npcOwnerKey(plugin), PersistentDataType.STRING, stand.uniqueId.toString(),
            )
            stand.persistentDataContainer.set(
                npcStandDisplayKey(plugin), PersistentDataType.STRING, created.uniqueId.toString(),
            )
            created
        }
        visual.teleport(stand.location)
        visual.setRotation(stand.location.yaw + 180F, 0F)
        visual.setItemStack(itemFor(model.definitionKey))
        visual.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
        // Original NPC entity models use the entity model unit scale (1 unit = 1/16 block).
        val targetHeight = model.height / (16.0 * model.fit.coerceAtLeast(1e-6))
        visual.setTransformationMatrix(staticMatrix(model.height, targetHeight))
    }

    private fun existingDisplay(
        plugin: CobblemonPaperPlugin,
        stand: ArmorStand,
        key: NamespacedKey,
    ): ItemDisplay? {
        val id = stand.persistentDataContainer.get(key, PersistentDataType.STRING) ?: return null
        return try {
            Bukkit.getEntity(UUID.fromString(id)) as? ItemDisplay
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun existingNpcDisplay(plugin: CobblemonPaperPlugin, stand: ArmorStand): ItemDisplay? =
        existingDisplay(plugin, stand, npcStandDisplayKey(plugin))

    private fun itemFor(definitionKey: String): ItemStack {
        val item = ItemStack(Material.PAPER)
        val meta = item.itemMeta ?: return item
        meta.setItemModel(NamespacedKey(PokemonModels.NAMESPACE, definitionKey))
        item.itemMeta = meta
        return item
    }

    /**
     * Display transformation for a static single-item model. Generated static
     * models are centered on the vanilla item model center (8, 8, 8), and the
     * item display renderer applies a 0.5 scale and -0.5 block centering
     * translation, so one model unit is 1/32 block. The scale therefore uses
     * 32x and the translation places the model bounds center at the target
     * height/feet origin.
     */
    private fun staticMatrix(modelHeight: Double, targetHeight: Double): Matrix4f {
        val height = modelHeight.coerceAtLeast(1e-6)
        val blockScale = targetHeight / height
        val scale = (blockScale * 32.0).toFloat().coerceIn(0.02F, 128.0F)
        val center = Vector3f(0f, (targetHeight * 0.5).toFloat(), 0f)
        return Matrix4f().translate(center).scale(scale)
    }

    /** Returns the marker stand that owns a visual display entity. */
    fun owner(plugin: CobblemonPaperPlugin, entity: Entity): ArmorStand? {
        if (entity !is ItemDisplay) return null
        val id = entity.persistentDataContainer
            .get(ownerKey(plugin), PersistentDataType.STRING)
            ?: entity.persistentDataContainer
                .get(npcOwnerKey(plugin), PersistentDataType.STRING)
            ?: return null
        return try {
            Bukkit.getEntity(UUID.fromString(id)) as? ArmorStand
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** Removes the visual model owned by a marker stand before it is removed. */
    fun remove(plugin: CobblemonPaperPlugin, stand: ArmorStand) {
        staticDisplays.remove(stand.uniqueId)
        PokemonRigRuntime.removeStand(plugin, stand)
        PokemonRigRuntime.removeById(stand.persistentDataContainer
            .get(standDisplayKey(plugin), PersistentDataType.STRING)
            ?.let { raw -> try { UUID.fromString(raw) } catch (_: IllegalArgumentException) { null } })
        val displayKey = standDisplayKey(plugin)
        val id = stand.persistentDataContainer.get(displayKey, PersistentDataType.STRING)
        removeById(id?.let { raw ->
            try { UUID.fromString(raw) } catch (_: IllegalArgumentException) { null }
        })
        if (stand.isValid) {
            stand.world.getNearbyEntities(stand.location, 2.0, 4.0, 2.0)
                .filterIsInstance<ItemDisplay>()
                .filter {
                    it.persistentDataContainer.get(ownerKey(plugin), PersistentDataType.STRING) ==
                        stand.uniqueId.toString()
                }
                .forEach { it.remove() }
        }
        if (stand.isValid) stand.persistentDataContainer.remove(displayKey)
    }

    /** Removes the NPC model owned by an NPC marker stand. */
    fun removeNpc(plugin: CobblemonPaperPlugin, stand: ArmorStand) {
        val displayKey = npcStandDisplayKey(plugin)
        val raw = stand.persistentDataContainer.get(displayKey, PersistentDataType.STRING)
        removeById(raw?.let {
            try { UUID.fromString(it) } catch (_: IllegalArgumentException) { null }
        })
        if (stand.isValid) {
            stand.world.getNearbyEntities(stand.location, 2.0, 4.0, 2.0)
                .filterIsInstance<ItemDisplay>()
                .filter {
                    it.persistentDataContainer.get(npcOwnerKey(plugin), PersistentDataType.STRING) ==
                        stand.uniqueId.toString()
                }
                .forEach { it.remove() }
        }
        if (stand.isValid) stand.persistentDataContainer.remove(displayKey)
    }
}
