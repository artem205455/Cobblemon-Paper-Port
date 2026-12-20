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
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.sin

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
        val model = modelFor(pokemon)
        val existing = existingDisplay(plugin, stand, standDisplayKey(plugin))
        if (model == null) {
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
        visual.setRotation(stand.location.yaw, stand.location.pitch)
        visual.setItemStack(itemFor(model.definitionKey))
        visual.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
        val targetHeight = (pokemon.form.height.coerceAtLeast(0.1F) / 10.0)
        val scale = (targetHeight / (model.height.coerceAtLeast(1.0) / 16.0))
            .toFloat()
            .coerceIn(0.02F, 4.0F)
        visual.transformation = transformation(scale)
        visual.persistentDataContainer.set(scaleKey(plugin), PersistentDataType.DOUBLE, scale.toDouble())
    }

    /** Spawns a standalone visual model (e.g. for a riding mount) and returns its UUID. */
    fun spawnVisual(
        plugin: CobblemonPaperPlugin,
        location: Location,
        pokemon: Pokemon,
        persistent: Boolean = false,
    ): UUID? {
        val world = location.world ?: return null
        val model = modelFor(pokemon) ?: return null
        val display = world.spawn(location, ItemDisplay::class.java)
        display.addScoreboardTag(PokemonModels.DISPLAY_TAG)
        display.isPersistent = persistent
        display.isInvulnerable = true
        display.setItemStack(itemFor(model.definitionKey))
        display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
        display.setRotation(location.yaw, location.pitch)
        val targetHeight = (pokemon.form.height.coerceAtLeast(0.1F) / 10.0)
        val scale = (targetHeight / (model.height.coerceAtLeast(1.0) / 16.0))
            .toFloat()
            .coerceIn(0.02F, 4.0F)
        display.transformation = transformation(scale)
        display.persistentDataContainer.set(scaleKey(plugin), PersistentDataType.DOUBLE, scale.toDouble())
        return display.uniqueId
    }

    /**
     * Lightweight world animation: every visible Pokémon display breathes
     * (small vertical bob) and wild Pokémon turn towards the nearest player.
     * Called periodically on the server thread by the plugin.
     */
    fun animate(plugin: CobblemonPaperPlugin) {
        val now = System.currentTimeMillis() / 50.0
        val bob = (sin(now * 0.18) * 0.035).toFloat()
        for (world in plugin.server.worlds) {
            for (entity in world.entities) {
                if (entity !is ItemDisplay) continue
                if (!entity.isValid || !entity.scoreboardTags.contains(PokemonModels.DISPLAY_TAG)) continue
                val scale = entity.persistentDataContainer.get(scaleKey(plugin), PersistentDataType.DOUBLE)
                    ?.toFloat() ?: continue
                val stand = owner(plugin, entity) ?: continue
                if (!stand.isValid) continue
                val wild = plugin.games?.readWildPokemon(stand)
                if (wild != null) {
                    val nearest = stand.world.getNearbyEntities(stand.location, 24.0, 16.0, 24.0)
                        .filterIsInstance<org.bukkit.entity.Player>()
                        .minByOrNull { it.location.distanceSquared(stand.location) }
                    if (nearest != null) {
                        val dx = nearest.location.x - stand.location.x
                        val dz = nearest.location.z - stand.location.z
                        if (dx * dx + dz * dz > 0.01) {
                            val yaw = Math.toDegrees(atan2(dz, dx)).toFloat() - 90F
                            entity.setRotation(yaw, 0F)
                        }
                    }
                }
                entity.transformation = Transformation(
                    Vector3f(0f, bob, 0f),
                    AxisAngle4f(0f, 0f, 1f, 0f),
                    Vector3f(scale, scale, scale),
                    AxisAngle4f(0f, 0f, 1f, 0f),
                )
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
        try {
            Bukkit.getEntity(displayId)?.remove()
        } catch (_: RuntimeException) {
            // The display was already removed with its chunk or mount.
        }
    }

    /** Creates or updates the original trainer model attached to an NPC stand. */
    fun attachNpc(plugin: CobblemonPaperPlugin, stand: ArmorStand, npcId: String) {
        if (!stand.isValid) return
        val definitionKey = PokemonModels.npcDefinitionKey(npcId)
        val existing = existingNpcDisplay(plugin, stand)
        if (definitionKey == null) {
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
        visual.setRotation(stand.location.yaw, stand.location.pitch)
        visual.setItemStack(itemFor(definitionKey))
        visual.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
        visual.transformation = transformation(0.9F)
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

    private fun transformation(scale: Float): Transformation = Transformation(
        Vector3f(0f, 0f, 0f),
        AxisAngle4f(0f, 0f, 1f, 0f),
        Vector3f(scale, scale, scale),
        AxisAngle4f(0f, 0f, 1f, 0f),
    )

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
