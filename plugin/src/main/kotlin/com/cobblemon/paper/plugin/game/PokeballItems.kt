package com.cobblemon.paper.plugin.game

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.item.HeldItemProvider
import com.cobblemon.paper.engine.item.HeldItems
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.stats.Stats
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.resource.GeneratedResourcePack
import com.google.gson.JsonParser
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import kotlin.math.min

data class BallBonus(val bonus: Float, val guaranteed: Boolean = false)

data class BallContext(
    val turn: Int = 1,
    val inWater: Boolean = false,
    val isNight: Boolean = false,
    val lightLevel: Int = 15,
    val isFishing: Boolean = false,
    val alreadyCaught: Boolean = false,
    val highestPartyLevel: Int = 100,
    val sameSpeciesOppositeGender: Boolean = false,
    val evolvesWithMoonStone: Boolean = false,
    val ultraBeast: Boolean = false,
)

object PokeballItems {
    val BALLS: Map<String, String> = linkedMapOf(
        "poke_ball" to "Poké Ball",
        "great_ball" to "Great Ball",
        "ultra_ball" to "Ultra Ball",
        "master_ball" to "Master Ball",
        "safari_ball" to "Safari Ball",
        "sport_ball" to "Sport Ball",
        "park_ball" to "Park Ball",
        "premier_ball" to "Premier Ball",
        "luxury_ball" to "Luxury Ball",
        "heal_ball" to "Heal Ball",
        "net_ball" to "Net Ball",
        "nest_ball" to "Nest Ball",
        "repeat_ball" to "Repeat Ball",
        "timer_ball" to "Timer Ball",
        "dive_ball" to "Dive Ball",
        "dusk_ball" to "Dusk Ball",
        "quick_ball" to "Quick Ball",
        "fast_ball" to "Fast Ball",
        "friend_ball" to "Friend Ball",
        "heavy_ball" to "Heavy Ball",
        "level_ball" to "Level Ball",
        "love_ball" to "Love Ball",
        "lure_ball" to "Lure Ball",
        "moon_ball" to "Moon Ball",
        "beast_ball" to "Beast Ball",
        "dream_ball" to "Dream Ball",
        "cherish_ball" to "Cherish Ball",
        "slate_ball" to "Slate Ball",
        "azure_ball" to "Azure Ball",
        "verdant_ball" to "Verdant Ball",
        "roseate_ball" to "Roseate Ball",
        "citrine_ball" to "Citrine Ball",
        "ancient_poke_ball" to "Ancient Poké Ball",
        "ancient_great_ball" to "Ancient Great Ball",
        "ancient_ultra_ball" to "Ancient Ultra Ball",
        "ancient_heavy_ball" to "Ancient Heavy Ball",
        "ancient_leaden_ball" to "Ancient Leaden Ball",
        "ancient_gigaton_ball" to "Ancient Gigaton Ball",
        "ancient_feather_ball" to "Ancient Feather Ball",
        "ancient_wing_ball" to "Ancient Wing Ball",
        "ancient_jet_ball" to "Ancient Jet Ball",
        "ancient_origin_ball" to "Ancient Origin Ball",
        "ancient_slate_ball" to "Ancient Slate Ball",
        "ancient_azure_ball" to "Ancient Azure Ball",
        "ancient_verdant_ball" to "Ancient Verdant Ball",
        "ancient_roseate_ball" to "Ancient Roseate Ball",
        "ancient_citrine_ball" to "Ancient Citrine Ball",
        "ancient_ivory_ball" to "Ancient Ivory Ball",
    )

    private fun ballKey(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "ball")
    private fun storedKey(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "stored_pokemon")

    fun create(plugin: CobblemonPaperPlugin, ballId: String, amount: Int = 1): ItemStack? {
        val id = normalize(ballId) ?: return null
        val item = ItemStack(Material.SNOWBALL, amount.coerceIn(1, 64))
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(BALLS.getValue(id), NamedTextColor.AQUA))
        meta.lore(
            listOf(
                Component.text("Cobblemon Poké Ball", NamedTextColor.GRAY),
                Component.text("Throw it at a wild Pokémon or use /battle catch.", NamedTextColor.DARK_GRAY),
            )
        )
        meta.persistentDataContainer.set(ballKey(plugin), PersistentDataType.STRING, id)
        meta.setItemModel(GeneratedResourcePack.modelKey(id))
        meta.setCustomModelData(GeneratedResourcePack.modelDataId(id))
        item.itemMeta = meta
        return item
    }

    /** Creates an occupied Poké Ball that holds [pokemon] until it is opened. */
    fun createHolding(plugin: CobblemonPaperPlugin, ballId: String, pokemon: Pokemon): ItemStack? {
        val codec = plugin.codec ?: return null
        val item = create(plugin, ballId) ?: return null
        val meta = item.itemMeta ?: return item
        meta.persistentDataContainer.set(
            storedKey(plugin),
            PersistentDataType.STRING,
            codec.encode(pokemon).toString(),
        )
        meta.displayName(
            Component.text("${BALLS.getValue(normalize(ballId) ?: "poke_ball")} (${pokemon.species.name})", NamedTextColor.GOLD)
        )
        meta.lore(
            listOf(
                Component.text("Contains ${pokemon.describe()}", NamedTextColor.GRAY),
                Component.text("Right-click to release it into your party or PC.", NamedTextColor.DARK_GRAY),
            )
        )
        item.itemMeta = meta
        return item
    }

    /** The Pokémon stored inside an occupied Poké Ball, or null for an empty ball. */
    fun storedPokemon(plugin: CobblemonPaperPlugin, stack: ItemStack?): Pokemon? {
        if (stack == null || stack.type.isAir) return null
        val meta = stack.itemMeta ?: return null
        val json = meta.persistentDataContainer.get(storedKey(plugin), PersistentDataType.STRING) ?: return null
        return try {
            plugin.codec?.decode(JsonParser.parseString(json).asJsonObject)
        } catch (_: RuntimeException) {
            null
        }
    }

    fun identify(plugin: CobblemonPaperPlugin, stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        val meta = stack.itemMeta ?: return null
        val id = meta.persistentDataContainer.get(ballKey(plugin), PersistentDataType.STRING) ?: return null
        return id.takeIf { it in BALLS }
    }

    fun normalize(value: String): String? {
        val id = value.trim().lowercase().replace(' ', '_').replace('-', '_')
        if (id in BALLS) return id
        val prefixed = if (id.endsWith("_ball")) id else "${id}_ball"
        if (prefixed in BALLS) return prefixed
        val byShowdown = BALLS.keys.firstOrNull { toShowdownId(it) == toShowdownId(id) }
        return byShowdown
    }

    fun caughtBallIdentifier(ballId: String): Identifier =
        Identifier.cobblemon(normalize(ballId) ?: "poke_ball")

    fun listNames(): List<String> = BALLS.keys.toList()

    /** Resolves the real ball multiplier for the target and world context. */
    fun catchBonus(ballId: String, pokemon: Pokemon, context: BallContext): BallBonus {
        val id = normalize(ballId) ?: return BallBonus(1F)
        if (id == "master_ball") return BallBonus(255F, guaranteed = true)
        val bonus = when (id) {
            "great_ball" -> 1.5F
            "ultra_ball" -> 2F
            "safari_ball", "sport_ball", "park_ball" -> 1.5F
            "net_ball" -> if (pokemon.form.types.any { it.path == "water" || it.path == "bug" }) 3.5F else 1F
            "dive_ball" -> if (context.inWater || context.isFishing) 3.5F else 1F
            "dusk_ball" -> if (context.isNight || context.lightLevel <= 8) 3.5F else 1F
            "quick_ball" -> if (context.turn <= 1) 5F else 1F
            "timer_ball" -> min(4F, 1F + context.turn * (1229F / 4096F))
            "repeat_ball" -> if (context.alreadyCaught) 3.5F else 1F
            "nest_ball" -> {
                val level = pokemon.level
                if (level < 30) ((40 - level) / 10F).coerceIn(1F, 4F) else 1F
            }
            "fast_ball" -> if ((pokemon.form.baseStats[Stats.SPEED] ?: 0) >= 100) 4F else 1F
            "level_ball" -> {
                val lead = context.highestPartyLevel.coerceAtLeast(1)
                when {
                    pokemon.level <= lead / 4 -> 8F
                    pokemon.level <= lead / 2 -> 4F
                    pokemon.level <= lead -> 2F
                    else -> 1F
                }
            }
            "lure_ball" -> if (context.isFishing) 5F else 1F
            "love_ball" -> if (context.sameSpeciesOppositeGender) 8F else 1F
            "moon_ball" -> if (context.evolvesWithMoonStone) 4F else 1F
            "heavy_ball" -> when {
                pokemon.form.weight >= 3000F -> 5F
                pokemon.form.weight >= 2000F -> 4F
                pokemon.form.weight >= 1000F -> 3F
                pokemon.form.weight >= 500F -> 2F
                else -> 1F
            }
            "beast_ball" -> if (context.ultraBeast) 5F else 1F
            "dream_ball" -> {
                val status = pokemon.status?.let(::toShowdownId)
                if (status == "slp") 4F else 1F
            }
            else -> 1F
        }
        return BallBonus(bonus)
    }

    private fun heldKey(plugin: CobblemonPaperPlugin) = NamespacedKey(plugin, "held_item")

    /** Creates a Paper item representing a held item; it can be given to players or used by commands. */
    fun createHeldItem(plugin: CobblemonPaperPlugin, showdownId: String): ItemStack? {
        val itemId = toShowdownId(showdownId)
        if (itemId.isBlank() || HeldItems.get(itemId) == null) return null
        val item = ItemStack(Material.PAPER)
        val meta = item.itemMeta ?: return item
        meta.displayName(Component.text(HeldItemProvider.displayName(itemId), NamedTextColor.LIGHT_PURPLE))
        meta.lore(
            listOf(
                Component.text("Cobblemon held item", NamedTextColor.GRAY),
                Component.text("Showdown id: $itemId", NamedTextColor.DARK_GRAY),
            )
        )
        meta.persistentDataContainer.set(heldKey(plugin), PersistentDataType.STRING, itemId)
        item.itemMeta = meta
        return item
    }

    fun identifyHeldItem(plugin: CobblemonPaperPlugin, stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        val meta = stack.itemMeta ?: return null
        return meta.persistentDataContainer.get(heldKey(plugin), PersistentDataType.STRING)
    }
}
