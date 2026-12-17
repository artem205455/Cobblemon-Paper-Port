package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.item.HeldItems
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

/** Paper items representing Cobblemon drop-table items. */
object DropItems {
    private fun key(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "drop_item")

    fun create(plugin: CobblemonPaperPlugin, itemId: String, amount: Int = 1): ItemStack? {
        val id = itemId.trim().lowercase().substringAfter(':')
        if (id.isBlank()) return null
        val count = amount.coerceIn(1, 64)
        PokeballItems.normalize(id)?.let { ball ->
            return PokeballItems.create(plugin, ball, count)
        }
        if (HeldItems.get(id) != null) {
            val stack = PokeballItems.createHeldItem(plugin, id) ?: return null
            stack.amount = count
            return stack
        }
        val material = Material.matchMaterial(id) ?: Material.PAPER
        val stack = ItemStack(material, count)
        val meta = stack.itemMeta ?: return stack
        val display = id.split('_').joinToString(" ") { part ->
            part.replaceFirstChar { it.uppercase() }
        }
        meta.displayName(Component.text(display, NamedTextColor.AQUA))
        meta.persistentDataContainer.set(key(plugin), PersistentDataType.STRING, id)
        stack.itemMeta = meta
        return stack
    }

    fun identify(plugin: CobblemonPaperPlugin, stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        val meta = stack.itemMeta ?: return null
        return meta.persistentDataContainer.get(key(plugin), PersistentDataType.STRING)
    }
}
