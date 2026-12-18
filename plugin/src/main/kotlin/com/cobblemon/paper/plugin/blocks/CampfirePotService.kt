package com.cobblemon.paper.plugin.blocks

import com.cobblemon.paper.engine.cooking.CookedResult
import com.cobblemon.paper.engine.cooking.Flavour
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.riding.RidingStat
import com.cobblemon.paper.plugin.CobblemonPaperPlugin
import com.cobblemon.paper.plugin.game.GameItemStacks
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Block
import org.bukkit.block.Campfire
import org.bukkit.block.TileState
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import java.util.Locale

/**
 * Campfire Pot gameplay on top of the engine's cooking recipes and seasonings.
 * Right-clicking with ingredients or seasonings stores them in the block's
 * TileState; right-clicking with an empty hand (or sneaking) cooks the stored
 * ingredients with the stored seasonings and drops the result item.
 */
object CampfirePotService {
    const val COOKED_KEY = "cooked_result"
    const val POT_CAPACITY = 9
    const val SEASONING_CAPACITY = 9

    private fun key(plugin: CobblemonPaperPlugin, name: String): NamespacedKey =
        NamespacedKey(plugin, name)

    private fun isLit(block: Block): Boolean =
        (block.blockData as? org.bukkit.block.data.type.Campfire)?.isLit() == true

    fun interact(
        plugin: CobblemonPaperPlugin,
        player: Player,
        block: Block,
        stack: ItemStack,
        hand: EquipmentSlot,
        sneaking: Boolean,
    ) {
        val game = plugin.games ?: run {
            player.sendMessage(Component.text("Cobblemon engine is not ready yet.", NamedTextColor.RED))
            return
        }
        if (!isLit(block)) {
            player.sendMessage(Component.text(
                "The Campfire Pot is not lit. Light it with flint and steel or place it again.",
                NamedTextColor.YELLOW,
            ))
            return
        }
        val state = block.state as? TileState ?: return
        if (sneaking || stack.type.isAir) {
            cook(plugin, player, block, state)
            return
        }
        val rawId = GameItemStacks.identify(plugin, stack)
            ?: stack.type.key.toString().lowercase(Locale.ROOT)
        val itemId = canonicalItemId(rawId)
        val cooking = game.cooking
        val seasoning = cooking.seasoningFor(itemId)
        when {
            seasoning != null -> {
                val seasonings = WorldBlockService.readJsonList(
                    plugin, state, WorldBlockService.POT_SEASONINGS_KEY,
                )
                if (seasonings.size >= SEASONING_CAPACITY) {
                    player.sendMessage(Component.text(
                        "The Campfire Pot is full of seasonings ($SEASONING_CAPACITY items).",
                        NamedTextColor.RED,
                    ))
                    return
                }
                seasonings.add(itemId)
                WorldBlockService.writeJsonList(
                    plugin, state, WorldBlockService.POT_SEASONINGS_KEY, seasonings,
                )
                consume(player, hand, stack)
                com.cobblemon.paper.plugin.audio.CobblemonSounds.playAt(
                    player, "block.campfire_pot.set", block.location, 0.5F,
                )
                player.sendMessage(Component.text(
                    "Added seasoning ${GameItemStacks.displayName(GameItemStacks.normalize(rawId))} " +
                        "to the Campfire Pot (${seasonings.size}/$SEASONING_CAPACITY seasonings). " +
                        "Right-click with an empty hand or sneak to cook.",
                    NamedTextColor.GREEN,
                ))
            }
            isIngredient(cooking, itemId) -> {
                val ingredients = WorldBlockService.readJsonList(
                    plugin, state, WorldBlockService.POT_INGREDIENTS_KEY,
                )
                if (ingredients.size >= POT_CAPACITY) {
                    player.sendMessage(Component.text(
                        "The Campfire Pot is full ($POT_CAPACITY ingredients).",
                        NamedTextColor.RED,
                    ))
                    return
                }
                ingredients.add(itemId)
                WorldBlockService.writeJsonList(
                    plugin, state, WorldBlockService.POT_INGREDIENTS_KEY, ingredients,
                )
                consume(player, hand, stack)
                com.cobblemon.paper.plugin.audio.CobblemonSounds.playAt(
                    player, "block.campfire_pot.set", block.location, 0.5F,
                )
                player.sendMessage(Component.text(
                    "Added $itemId to the Campfire Pot (${ingredients.size}/$POT_CAPACITY). " +
                        "Right-click with an empty hand or sneak to cook.",
                    NamedTextColor.GREEN,
                ))
            }
            else -> {
                player.sendMessage(Component.text(
                    "That item is not an ingredient or seasoning for Campfire Pot recipes.",
                    NamedTextColor.RED,
                ))
            }
        }
    }

    private fun requiredItems(
        recipe: com.cobblemon.paper.engine.cooking.CookingRecipe,
    ): List<com.cobblemon.paper.engine.cooking.IngredientSpec> = if (recipe.shaped) {
        recipe.pattern.flatMap { row ->
            row.mapNotNull { symbol ->
                if (symbol == ' ') null else recipe.key[symbol]
            }
        }
    } else {
        recipe.ingredients
    }

    private fun isIngredient(
        cooking: com.cobblemon.paper.engine.cooking.CookingRegistry,
        itemId: String,
    ): Boolean = cooking.recipes.any { recipe ->
        recipe.count > 0 && requiredItems(recipe).any { it.matches(itemId) }
    }

    private fun canonicalItemId(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.contains(':')) return trimmed.lowercase(Locale.ROOT)
        if (trimmed.startsWith("tm:")) return trimmed
        return "cobblemon:${trimmed.lowercase(Locale.ROOT)}"
    }

    /**
     * Finds an assignment of stored items to the recipe's ingredient slots
     * (shaped pattern cells or shapeless ingredients). The remaining stored
     * items are returned as seasonings; null means the recipe cannot be made.
     */
    private fun matchStoredItems(
        recipe: com.cobblemon.paper.engine.cooking.CookingRecipe,
        stored: List<String>,
    ): List<String>? {
        val required = requiredItems(recipe)
        if (required.isEmpty() || required.size > stored.size) return null
        val used = BooleanArray(stored.size)
        val leftovers = mutableListOf<String>()
        fun assign(index: Int): Boolean {
            if (index == required.size) {
                leftovers.clear()
                for (i in stored.indices) if (!used[i]) leftovers.add(stored[i])
                return true
            }
            val spec = required[index]
            var lastTried: String? = null
            for (i in stored.indices) {
                if (used[i]) continue
                val item = stored[i]
                if (item == lastTried) continue
                if (!spec.matches(item)) continue
                lastTried = item
                used[i] = true
                if (assign(index + 1)) return true
                used[i] = false
            }
            return false
        }
        return if (assign(0)) leftovers.toList() else null
    }

    private fun consume(player: Player, hand: EquipmentSlot, stack: ItemStack) {
        if (player.gameMode == org.bukkit.GameMode.CREATIVE) return
        val inventory = player.inventory
        val current = if (hand == EquipmentSlot.OFF_HAND) {
            inventory.itemInOffHand
        } else {
            inventory.itemInMainHand
        }
        if (current.type.isAir) return
        if (current.amount <= 1) {
            if (hand == EquipmentSlot.OFF_HAND) {
                inventory.setItemInOffHand(ItemStack(Material.AIR))
            } else {
                inventory.setItemInMainHand(ItemStack(Material.AIR))
            }
        } else {
            current.amount = current.amount - 1
            if (hand == EquipmentSlot.OFF_HAND) {
                inventory.setItemInOffHand(current)
            } else {
                inventory.setItemInMainHand(current)
            }
        }
    }

    private fun cook(plugin: CobblemonPaperPlugin, player: Player, block: Block, state: TileState) {
        val game = plugin.games ?: return
        val cooking = game.cooking
        val ingredients = WorldBlockService.readJsonList(plugin, state, WorldBlockService.POT_INGREDIENTS_KEY)
        if (ingredients.isEmpty()) {
            player.sendMessage(Component.text(
                "Put ingredients in the Campfire Pot first (right-click the pot with them).",
                NamedTextColor.YELLOW,
            ))
            return
        }
        val storedSeasonings = WorldBlockService.readJsonList(plugin, state, WorldBlockService.POT_SEASONINGS_KEY)
        var matchedRecipe: com.cobblemon.paper.engine.cooking.CookingRecipe? = null
        var leftoverSeasonings: List<String> = emptyList()
        for (recipe in cooking.recipes) {
            if (recipe.count <= 0) continue
            val leftovers = matchStoredItems(recipe, ingredients) ?: continue
            if (leftovers.any { cooking.seasoningFor(it) == null }) continue
            matchedRecipe = recipe
            leftoverSeasonings = leftovers
            break
        }
        val recipe = matchedRecipe
        if (recipe == null) {
            player.sendMessage(Component.text(
                "No campfire pot recipe matches those ingredients.",
                NamedTextColor.RED,
            ))
            return
        }
        val cooked = cooking.cook(recipe, (leftoverSeasonings + storedSeasonings).distinct())
        WorldBlockService.writeJsonList(plugin, state, WorldBlockService.POT_INGREDIENTS_KEY, emptyList())
        WorldBlockService.writeJsonList(plugin, state, WorldBlockService.POT_SEASONINGS_KEY, emptyList())
        val item = createCookedItem(plugin, cooked)
        if (item == null) {
            player.sendMessage(Component.text("The cooked item could not be created.", NamedTextColor.RED))
            return
        }
        WorldBlockService.dropOrGive(player, item)
        com.cobblemon.paper.plugin.audio.CobblemonSounds.playAt(
            player, "block.campfire_pot.cook", block.location, 0.3F,
        )
        player.sendMessage(Component.text(cookedMessage(plugin, cooked), NamedTextColor.GREEN))
    }

    fun createCookedItem(plugin: CobblemonPaperPlugin, cooked: CookedResult): ItemStack? {
        val item: ItemStack = if (cooked.result.namespace == Identifier.MINECRAFT_NAMESPACE) {
            val material = Material.matchMaterial(cooked.result.path) ?: Material.matchMaterial(
                cooked.result.path.uppercase(Locale.ROOT),
            )
            if (material != null && material.isItem) {
                ItemStack(material, cooked.count.coerceIn(1, 64))
            } else {
                GameItemStacks.create(plugin, cooked.result.toString(), cooked.count) ?: return null
            }
        } else {
            GameItemStacks.create(plugin, cooked.result.toString(), cooked.count) ?: return null
        }
        val meta = item.itemMeta ?: return item
        meta.persistentDataContainer.set(
            key(plugin, COOKED_KEY), PersistentDataType.STRING, cooked.toJson().toString(),
        )
        val lore = mutableListOf<Component>()
        lore.add(Component.text("Cooked with a Campfire Pot", NamedTextColor.GRAY))
        lore.add(Component.text("Quality: ${plugin.games?.cooking?.quality(cooked) ?: "LOW"}", NamedTextColor.GRAY))
        if (cooked.flavours.isNotEmpty()) {
            lore.add(Component.text(
                "Flavours: " + cooked.flavours.entries.joinToString(", ") { (flavour, value) ->
                    "${flavour.name.lowercase()} $value"
                },
                NamedTextColor.GRAY,
            ))
        }
        cooked.food?.let {
            lore.add(Component.text("Food: hunger ${it.hunger}, saturation ${it.saturation}", NamedTextColor.GRAY))
        }
        if (cooked.rideBoosts.isNotEmpty()) {
            lore.add(Component.text(
                "Riding boosts: " + cooked.rideBoosts.entries.joinToString(", ") { (stat, value) ->
                    "${stat.lowercase()} ${if (value > 0) "+$value" else "$value"}"
                },
                NamedTextColor.AQUA,
            ))
        }
        if (cooked.mobEffects.isNotEmpty()) {
            lore.add(Component.text(
                "Effects: " + cooked.mobEffects.joinToString(", ") { it.effect.path },
                NamedTextColor.GRAY,
            ))
        }
        meta.lore(lore)
        item.itemMeta = meta
        applyFood(item, cooked.food)
        return item
    }

    /** Makes the cooked item edible with its original hunger, saturation and effects. */
    private fun applyFood(item: ItemStack, food: com.cobblemon.paper.engine.cooking.FoodData?) {
        if (food == null) return
        val nutrition = food.hunger.coerceAtLeast(0)
        val saturation = food.saturation.coerceAtLeast(0F)
        if (nutrition == 0 && saturation == 0F) return
        item.setData(
            io.papermc.paper.datacomponent.DataComponentTypes.FOOD,
            io.papermc.paper.datacomponent.item.FoodProperties.food()
                .nutrition(nutrition)
                .saturation(saturation)
                .canAlwaysEat(true)
                .build(),
        )
        item.setData(
            io.papermc.paper.datacomponent.DataComponentTypes.CONSUMABLE,
            io.papermc.paper.datacomponent.item.Consumable.consumable()
                .consumeSeconds(1.6F)
                .build(),
        )
    }

    fun cookedMessage(plugin: CobblemonPaperPlugin, cooked: CookedResult): String {
        val quality = plugin.games?.cooking?.quality(cooked) ?: "LOW"
        val extras = buildList {
            if (cooked.flavours.isNotEmpty()) {
                add("flavours " + cooked.flavours.entries.joinToString(", ") { "${it.key.name.lowercase()} ${it.value}" })
            }
            if (cooked.rideBoosts.isNotEmpty()) {
                add("riding boosts " + cooked.rideBoosts.entries.joinToString(", ") { "${it.key.lowercase()} ${it.value}" })
            }
        }
        return "Cooked ${cooked.result.path} x${cooked.count} (quality $quality" +
            (if (extras.isEmpty()) ")" else "; ${extras.joinToString("; ")})")
    }

    fun readCooked(plugin: CobblemonPaperPlugin, stack: ItemStack?): CookedResult? {
        if (stack == null || stack.type.isAir) return null
        val raw = stack.itemMeta?.persistentDataContainer
            ?.get(key(plugin, COOKED_KEY), PersistentDataType.STRING) ?: return null
        return try {
            CookedResult.fromJson(com.google.gson.JsonParser.parseString(raw).asJsonObject)
        } catch (_: RuntimeException) {
            null
        }
    }

    /** Applies cooked riding boosts from the held item to a party Pokémon. */
    fun applyCooked(plugin: CobblemonPaperPlugin, player: Player, slot: Int): Boolean {
        val session = plugin.sessions?.session(player.uniqueId) ?: run {
            player.sendMessage(Component.text("Your Pokémon data is not loaded yet.", NamedTextColor.YELLOW))
            return false
        }
        val stack = player.inventory.itemInMainHand
        val cooked = readCooked(plugin, stack) ?: run {
            player.sendMessage(Component.text("Hold a cooked item in your main hand.", NamedTextColor.RED))
            return false
        }
        if (cooked.rideBoosts.isEmpty()) {
            player.sendMessage(Component.text("That cooked item has no riding boosts.", NamedTextColor.YELLOW))
            return false
        }
        val pokemon = session.stores?.party?.get(slot) ?: run {
            player.sendMessage(Component.text("That party slot is empty.", NamedTextColor.RED))
            return false
        }
        for ((name, value) in cooked.rideBoosts) {
            val stat = RidingStat.getByName(name) ?: continue
            pokemon.addRideBoost(stat, value)
        }
        if (player.gameMode != org.bukkit.GameMode.CREATIVE) {
            if (stack.amount <= 1) {
                player.inventory.setItemInMainHand(ItemStack(Material.AIR))
            } else {
                stack.amount = stack.amount - 1
                player.inventory.setItemInMainHand(stack)
            }
        }
        session.markDirty()
        plugin.sessions?.saveNow(session)
        com.cobblemon.paper.plugin.audio.CobblemonSounds.play(player, "block.campfire_pot.take_item", 0.3F)
        player.sendMessage(Component.text(
            "Applied riding boosts to ${pokemon.describe()}: " +
                cooked.rideBoosts.entries.joinToString(", ") { "${it.key.lowercase()} ${it.value}" },
            NamedTextColor.GREEN,
        ))
        return true
    }
}
