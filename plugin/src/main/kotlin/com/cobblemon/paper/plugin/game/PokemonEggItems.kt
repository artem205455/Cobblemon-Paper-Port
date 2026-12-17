package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.breeding.PokemonEgg
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.google.gson.JsonParser
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

/**
 * Paper item representation of a bred Pokémon egg. The encoded child Pokémon
 * and the remaining hatch steps live in the item's persistent data container;
 * [com.cobblemon.paper.plugin.listener.PokemonEggListener] advances the steps
 * while the player walks and hatches the Pokémon when they reach zero.
 */
object PokemonEggItems {
    private fun pokemonKey(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "egg_pokemon")
    private fun stepsKey(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "egg_steps")
    private fun nameKey(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "egg_species_name")

    fun create(plugin: CobblemonPaperPlugin, egg: PokemonEgg): ItemStack? {
        val codec = plugin.codec ?: return null
        val item = ItemStack(Material.EGG)
        val meta = item.itemMeta ?: return item
        val speciesName = egg.pokemon.species.name
        val steps = egg.steps.coerceAtLeast(0)
        val pdc = meta.persistentDataContainer
        pdc.set(pokemonKey(plugin), PersistentDataType.STRING, codec.encode(egg.pokemon).toString())
        pdc.set(stepsKey(plugin), PersistentDataType.INTEGER, steps)
        pdc.set(nameKey(plugin), PersistentDataType.STRING, speciesName)
        meta.displayName(Component.text("Pokémon Egg", NamedTextColor.LIGHT_PURPLE))
        meta.lore(eggLore(speciesName, steps))
        item.itemMeta = meta
        return item
    }

    fun isEgg(plugin: CobblemonPaperPlugin, stack: ItemStack?): Boolean {
        if (stack == null || stack.type.isAir) return false
        val meta = stack.itemMeta ?: return false
        return meta.persistentDataContainer.has(pokemonKey(plugin), PersistentDataType.STRING)
    }

    fun steps(plugin: CobblemonPaperPlugin, stack: ItemStack): Int? {
        val meta = stack.itemMeta ?: return null
        return meta.persistentDataContainer.get(stepsKey(plugin), PersistentDataType.INTEGER)
    }

    fun setSteps(plugin: CobblemonPaperPlugin, stack: ItemStack, steps: Int): Boolean {
        val meta = stack.itemMeta ?: return false
        val pdc = meta.persistentDataContainer
        if (!pdc.has(pokemonKey(plugin), PersistentDataType.STRING)) return false
        val remaining = steps.coerceAtLeast(0)
        val speciesName = pdc.get(nameKey(plugin), PersistentDataType.STRING) ?: "Pokémon"
        pdc.set(stepsKey(plugin), PersistentDataType.INTEGER, remaining)
        meta.lore(eggLore(speciesName, remaining))
        stack.itemMeta = meta
        return true
    }

    fun hatch(plugin: CobblemonPaperPlugin, stack: ItemStack): Pokemon? {
        if (!isEgg(plugin, stack)) return null
        val meta = stack.itemMeta ?: return null
        val json = meta.persistentDataContainer.get(pokemonKey(plugin), PersistentDataType.STRING) ?: return null
        return try {
            plugin.codec?.decode(JsonParser.parseString(json).asJsonObject)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun eggLore(speciesName: String, steps: Int): List<Component> = listOf(
        Component.text("$speciesName Egg", NamedTextColor.GRAY),
        Component.text("Steps remaining: $steps", NamedTextColor.DARK_GRAY),
        Component.text("Carry it while walking to hatch.", NamedTextColor.DARK_GRAY),
    )
}
