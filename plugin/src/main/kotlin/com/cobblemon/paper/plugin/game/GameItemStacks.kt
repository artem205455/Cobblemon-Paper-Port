package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.resource.GeneratedResourcePack
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.Locale

/** Paper items backed by engine item ids (TMs, berries, medicines, fossils, mints). */
object GameItemStacks {
    private fun key(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "game_item")

    fun normalize(rawId: String): String {
        val trimmed = rawId.trim()
        if (trimmed.startsWith("tm:", ignoreCase = true)) {
            return "tm:" + toShowdownId(trimmed.substringAfter(':'))
        }
        return toShowdownId(trimmed)
    }

    fun create(plugin: CobblemonPaperPlugin, rawId: String, count: Int = 1): ItemStack? {
        val normalized = normalize(rawId)
        if (normalized.isEmpty() || normalized == "tm:") return null
        val item = ItemStack(Material.PAPER, count.coerceIn(1, 64))
        val meta = item.itemMeta ?: return item
        val display = when {
            normalized.startsWith("tm:") -> "TM: ${prettify(normalized.substringAfter(':'))}"
            else -> prettify(normalized)
        }
        meta.displayName(Component.text(display, NamedTextColor.AQUA))
        meta.lore(listOf(Component.text("Cobblemon item", NamedTextColor.GRAY)))
        meta.persistentDataContainer.set(key(plugin), PersistentDataType.STRING, normalized)
        // Bind the generated model to Paper's item model definition and keep
        // the numeric custom_model_data value for legacy resource packs.
        meta.setItemModel(GeneratedResourcePack.modelKey(normalized))
        meta.setCustomModelData(GeneratedResourcePack.modelDataId(normalized))
        item.itemMeta = meta
        return item
    }

    fun identify(plugin: CobblemonPaperPlugin, stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        val meta = stack.itemMeta ?: return null
        return meta.persistentDataContainer.get(key(plugin), PersistentDataType.STRING)
    }

    fun displayName(normalized: String): String = when {
        normalized.startsWith("tm:") -> "TM: ${prettify(normalized.substringAfter(':'))}"
        else -> prettify(normalized)
    }

    private fun prettify(normalized: String): String =
        normalized.replace(Regex("(?<=[a-z])(?=[A-Z])"), " ")
            .lowercase(Locale.ROOT)
            .replace('_', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part -> part.replaceFirstChar { it.titlecase(Locale.ROOT) } }
            .ifBlank { normalized }
}
