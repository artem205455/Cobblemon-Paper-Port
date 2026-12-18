package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.resource.PokemonModels
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.ItemDisplay
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import java.util.UUID

/**
 * Visual Pokémon display entities, rendered by vanilla clients from the
 * converted original Cobblemon models in the resource pack. The existing marker
 * ArmorStand stays as the invisible hitbox and payload holder while an
 * ItemDisplay entity shows the Pokémon model at the same location.
 */
object PokemonDisplay {
    private const val DISPLAY_OWNER_KEY = "pokemon_display_owner"
    private const val STAND_DISPLAY_KEY = "pokemon_display_entity"

    private fun ownerKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, DISPLAY_OWNER_KEY)

    private fun standDisplayKey(plugin: CobblemonPaperPlugin): NamespacedKey =
        NamespacedKey(plugin, STAND_DISPLAY_KEY)

    /** Creates or updates the visual model attached to a Pokémon marker stand. */
    fun attach(plugin: CobblemonPaperPlugin, stand: ArmorStand, pokemon: Pokemon) {
        if (!stand.isValid) return
        val model = PokemonModels.modelFor(pokemon.species.id.path, pokemon.gender, pokemon.shiny)
        val existingId = stand.persistentDataContainer
            .get(standDisplayKey(plugin), PersistentDataType.STRING)
        val existing = existingId?.let { id ->
            try {
                Bukkit.getEntity(UUID.fromString(id)) as? ItemDisplay
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        if (model == null) {
            existing?.takeIf { it.isValid }?.remove()
            stand.persistentDataContainer.remove(standDisplayKey(plugin))
            return
        }
        var display = existing?.takeIf { it.isValid }
        if (display == null) {
            display = stand.world.spawn(stand.location, ItemDisplay::class.java)
            display.addScoreboardTag(PokemonModels.DISPLAY_TAG)
            display.isPersistent = stand.isPersistent
            display.isInvulnerable = true
            display.persistentDataContainer.set(
                ownerKey(plugin), PersistentDataType.STRING, stand.uniqueId.toString(),
            )
            stand.persistentDataContainer.set(
                standDisplayKey(plugin), PersistentDataType.STRING, display.uniqueId.toString(),
            )
        }
        display.teleport(stand.location)
        display.setRotation(stand.location.yaw, 0f)
        display.setItemStack(itemFor(plugin, model))
        display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE)
        val targetHeight = (pokemon.form.height.coerceAtLeast(0.1F) / 10.0)
        val scale = (targetHeight / (model.height.coerceAtLeast(1.0) / 16.0))
            .toFloat()
            .coerceIn(0.02F, 4.0F)
        display.transformation = Transformation(
            Vector3f(0f, 0f, 0f),
            AxisAngle4f(0f, 0f, 1f, 0f),
            Vector3f(scale, scale, scale),
            AxisAngle4f(0f, 0f, 1f, 0f),
        )
    }

    private fun itemFor(
        plugin: CobblemonPaperPlugin,
        model: PokemonModels.Model,
    ): ItemStack {
        val item = ItemStack(Material.PAPER)
        val meta = item.itemMeta ?: return item
        meta.setItemModel(NamespacedKey(PokemonModels.NAMESPACE, model.definitionKey))
        item.itemMeta = meta
        return item
    }

    /** Returns the marker stand that owns a visual display entity. */
    fun owner(plugin: CobblemonPaperPlugin, entity: org.bukkit.entity.Entity): ArmorStand? {
        if (entity !is ItemDisplay) return null
        val id = entity.persistentDataContainer
            .get(ownerKey(plugin), PersistentDataType.STRING) ?: return null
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
        if (id != null) {
            try {
                Bukkit.getEntity(UUID.fromString(id))?.remove()
            } catch (_: IllegalArgumentException) {
                // Ignore malformed legacy entity ids.
            }
        }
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
}
