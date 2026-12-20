package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.resource.GeneratedResourcePack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

/**
 * Creature spawn eggs for the creative menu. Each egg uses the generated
 * minimalist Cobblemon spawn-egg texture and stores the species id in PDC;
 * right-clicking spawns that species as a wild Pokémon.
 */
object SpawnEggItems {
    const val SPAWN_LEVEL = 5
    private const val PREFIX = "spawn_egg_"

    private fun speciesKey(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "spawn_egg_species")

    fun modelId(species: Species): String = PREFIX + GeneratedResourcePack.safeId(species.id.path)

    fun create(plugin: CobblemonPaperPlugin, species: Species, amount: Int = 1): ItemStack {
        val id = modelId(species)
        val item = ItemStack(Material.EGG, amount.coerceIn(1, 64))
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text("${species.name} Spawn Egg", NamedTextColor.YELLOW))
        meta.lore(
            listOf(
                Component.text("Cobblemon spawn egg", NamedTextColor.GRAY),
                Component.text("Use on a block to spawn a wild ${species.name}.", NamedTextColor.DARK_GRAY),
            ),
        )
        val pdc = meta.persistentDataContainer
        pdc.set(speciesKey(plugin), PersistentDataType.STRING, species.id.path)
        meta.setItemModel(GeneratedResourcePack.modelKey(id))
        meta.setCustomModelData(GeneratedResourcePack.modelDataId(id))
        item.itemMeta = meta
        return item
    }

    /** Species id stored on a spawn egg, or null for a normal/bred egg. */
    fun speciesId(plugin: CobblemonPaperPlugin, stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        val meta = stack.itemMeta ?: return null
        return meta.persistentDataContainer.get(speciesKey(plugin), PersistentDataType.STRING)
    }

    fun speciesOf(plugin: CobblemonPaperPlugin, stack: ItemStack?): Species? {
        val id = speciesId(plugin, stack) ?: return null
        return plugin.species?.get(id)
    }

    fun isSpawnEgg(plugin: CobblemonPaperPlugin, stack: ItemStack?): Boolean =
        speciesId(plugin, stack) != null

    /** All implemented species in Pokédex order, used by the creative egg menu. */
    fun allEggSpecies(plugin: CobblemonPaperPlugin): List<Species> =
        plugin.species?.all()
            ?.asSequence()
            ?.filter { it.implemented && it.nationalPokedexNumber > 0 }
            ?.sortedBy { it.nationalPokedexNumber }
            ?.toList()
            ?: emptyList()

    /** Spawns the egg's species at [location]; returns false when the egg is invalid. */
    fun use(
        plugin: CobblemonPaperPlugin,
        player: Player,
        stack: ItemStack,
        location: Location,
    ): Boolean {
        val species = speciesOf(plugin, stack) ?: return false
        val game = plugin.games ?: return false
        if (!game.spawnWildAt(species, SPAWN_LEVEL, location)) return false
        player.sendMessage(
            Component.text(
                "Spawned a wild ${species.name} Lv.$SPAWN_LEVEL.",
                NamedTextColor.GREEN,
            )
        )
        return true
    }
}
