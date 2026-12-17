/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Campfire Pot cooking from the original `seasonings/`, `recipe/campfire_pot/`
 * and `mechanics/aprijuices.json` data: seasonings contribute flavours,
 * food, mob effects, colours, bait effects and ride boosts to the recipe
 * result using the original processors.
 */
package com.cobblemon.paper.engine.cooking

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.items.BerryDefinition
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.riding.RidingStat
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.round

enum class Flavour {
    SPICY,
    DRY,
    SWEET,
    BITTER,
    SOUR,
    MILD;

    companion object {
        fun byName(name: String?): Flavour? =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }
    }
}

data class FoodData(val hunger: Int = 0, val saturation: Float = 0f)

data class MobEffectData(
    val effect: Identifier,
    val duration: Int,
    val amplifier: Int = 0,
    val ambient: Boolean = false,
    val visible: Boolean = true,
    val showIcon: Boolean = true,
)

data class SeasoningDefinition(
    val id: Identifier,
    val ingredient: String,
    val flavours: Map<Flavour, Int> = emptyMap(),
    val colour: String = "white",
    val food: FoodData? = null,
    val mobEffects: List<MobEffectData> = emptyList(),
    val baitEffects: List<String> = emptyList(),
) {
    fun matches(itemId: String): Boolean =
        toShowdownId(itemId) == toShowdownId(ingredient)
}

data class CookingRecipe(
    val id: String,
    val shaped: Boolean,
    val pattern: List<String> = emptyList(),
    val key: Map<Char, IngredientSpec> = emptyMap(),
    val ingredients: List<IngredientSpec> = emptyList(),
    val result: Identifier,
    val count: Int = 1,
    val group: String = "",
    val category: String = "misc",
    val seasoningTag: String = "",
    val processors: List<String> = emptyList(),
) {
    val ingredientCount: Int
        get() = if (shaped) pattern.sumOf { row -> row.count { it != ' ' } } else ingredients.size

    /**
     * Matches a 3x3 crafting grid (9 cells, row-major, null for empty).
     * Shaped recipes may sit anywhere in the grid; empty pattern cells and
     * cells outside the pattern must be empty.
     */
    fun matchesGrid(grid: List<String?>): Boolean {
        if (!shaped) {
            val items = grid.mapNotNull { it?.takeIf(String::isNotBlank) }
            return matchesShapeless(items)
        }
        if (grid.size != 9 || pattern.isEmpty()) return false
        val height = pattern.size
        val width = pattern.maxOf { it.length }
        if (height > 3 || width > 3) return false
        for (rowOffset in 0..(3 - height)) {
            for (colOffset in 0..(3 - width)) {
                if (matchesAt(grid, rowOffset, colOffset)) return true
            }
        }
        return false
    }

    private fun matchesAt(grid: List<String?>, rowOffset: Int, colOffset: Int): Boolean {
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                val actual = grid[row * 3 + col]?.takeIf { it.isNotBlank() }
                val patternRow = row - rowOffset
                val patternCol = col - colOffset
                val cell = if (patternRow in pattern.indices && patternCol in pattern[patternRow].indices) {
                    pattern[patternRow][patternCol]
                } else {
                    ' '
                }
                if (cell == ' ') {
                    if (actual != null) return false
                } else {
                    val spec = key[cell] ?: return false
                    if (actual == null || !spec.matches(actual)) return false
                }
            }
        }
        return true
    }

    fun matchesShapeless(items: List<String>): Boolean {
        if (items.isEmpty()) return false
        val remaining = ingredients.toMutableList()
        for (item in items) {
            val index = remaining.indexOfFirst { it.matches(item) }
            if (index < 0) return false
            remaining.removeAt(index)
        }
        return remaining.isEmpty()
    }

    /** The ingredient spec expected in each 3x3 cell of [pattern], row-major. */
    fun patternSlots(): List<IngredientSpec?> = pattern.flatMap { row ->
        row.map { c -> if (c == ' ') null else key[c] }
    }
}

sealed interface IngredientSpec {
    fun matches(itemId: String): Boolean

    data class Item(val id: Identifier) : IngredientSpec {
        override fun matches(itemId: String): Boolean =
            toShowdownId(itemId) == toShowdownId(id.toString()) ||
                toShowdownId(itemId.substringAfter(':')) == toShowdownId(id.path)
    }

    data class Tag(val tag: String) : IngredientSpec {
        override fun matches(itemId: String): Boolean = matchesTag(tag, itemId)
    }

    data class AnyOf(val options: List<IngredientSpec>) : IngredientSpec {
        override fun matches(itemId: String): Boolean = options.any { it.matches(itemId) }
    }
}

/** Built-in matching for the item tags used by the original cooking recipes. */
fun matchesTag(tag: String, itemId: String): Boolean {
    val name = tag.removePrefix("#").substringAfter(':').lowercase(Locale.ROOT)
    val path = itemId.lowercase(Locale.ROOT).substringAfter(':')
    return when (name) {
        "berries", "any_berry" -> path.endsWith("_berry") || path == "berry"
        "apricorns" -> path.endsWith("_apricorn")
        "candies" -> path.contains("candy")
        "mochi" -> path.endsWith("_mochi")
        "sweets" -> path.endsWith("_sweet")
        "mints" -> path.endsWith("_mint")
        "fossils" -> path.contains("fossil")
        "pokeballs", "poke_balls" -> path.endsWith("_ball") || path.endsWith("_ball_ancient")
        "pokerods", "poke_rods" -> path.contains("rod")
        else -> tag.removePrefix("#").lowercase(Locale.ROOT).equals(itemId.lowercase(Locale.ROOT), true)
    }
}

data class CookedResult(
    val recipeId: String,
    val result: Identifier,
    val count: Int = 1,
    val group: String = "",
    val category: String = "misc",
    val flavours: Map<Flavour, Int> = emptyMap(),
    val food: FoodData? = null,
    val mobEffects: List<MobEffectData> = emptyList(),
    val colours: List<String> = emptyList(),
    val baitEffects: List<String> = emptyList(),
    val ingredients: List<Identifier> = emptyList(),
    val rideBoosts: Map<String, Int> = emptyMap(),
) {
    fun toJson(): JsonObject = JsonObject().apply {
        addProperty("recipe", recipeId)
        addProperty("result", result.toString())
        addProperty("count", count)
        if (group.isNotBlank()) addProperty("group", group)
        addProperty("category", category)
        if (flavours.isNotEmpty()) {
            add("flavours", JsonObject().apply {
                flavours.toSortedMap().forEach { (flavour, value) -> addProperty(flavour.name, value) }
            })
        }
        food?.let {
            add("food", JsonObject().apply {
                addProperty("hunger", it.hunger)
                addProperty("saturation", it.saturation)
            })
        }
        if (mobEffects.isNotEmpty()) {
            add("mobEffects", JsonArray().apply {
                mobEffects.forEach { effect ->
                    add(JsonObject().apply {
                        addProperty("effect", effect.effect.toString())
                        addProperty("duration", effect.duration)
                        addProperty("amplifier", effect.amplifier)
                        addProperty("ambient", effect.ambient)
                        addProperty("visible", effect.visible)
                        addProperty("showIcon", effect.showIcon)
                    })
                }
            })
        }
        if (colours.isNotEmpty()) {
            add("colours", JsonArray().apply { colours.forEach { add(it) } })
        }
        if (baitEffects.isNotEmpty()) {
            add("baitEffects", JsonArray().apply { baitEffects.forEach { add(it) } })
        }
        if (ingredients.isNotEmpty()) {
            add("ingredients", JsonArray().apply { ingredients.forEach { add(it.toString()) } })
        }
        if (rideBoosts.isNotEmpty()) {
            add("rideBoosts", JsonObject().apply {
                rideBoosts.toSortedMap().forEach { (stat, value) -> addProperty(stat, value) }
            })
        }
    }

    companion object {
        fun fromJson(json: JsonObject): CookedResult {
            val result = json.string("result")?.let { Identifier.tryParse(it) }
                ?: Identifier.cobblemon("poke_snack")
            val flavours = linkedMapOf<Flavour, Int>()
            json.obj("flavours")?.entrySet()?.forEach { (name, value) ->
                val flavour = Flavour.byName(name) ?: return@forEach
                flavours[flavour] = value.asInt
            }
            val food = json.obj("food")?.let {
                FoodData(it.int("hunger") ?: 0, it.float("saturation") ?: 0F)
            }
            val mobEffects = json.array("mobEffects")?.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val effect = element.asJsonObject.string("effect")?.let { Identifier.tryParse(it) }
                    ?: return@mapNotNull null
                MobEffectData(
                    effect = effect,
                    duration = element.asJsonObject.int("duration") ?: 0,
                    amplifier = element.asJsonObject.int("amplifier") ?: 0,
                    ambient = element.asJsonObject.bool("ambient") ?: false,
                    visible = element.asJsonObject.bool("visible") ?: true,
                    showIcon = element.asJsonObject.bool("showIcon") ?: true,
                )
            } ?: emptyList()
            val colours = json.stringList("colours")
            val baitEffects = json.stringList("baitEffects")
            val ingredients = json.stringList("ingredients").mapNotNull { Identifier.tryParse(it) }
            val rideBoosts = linkedMapOf<String, Int>()
            json.obj("rideBoosts")?.entrySet()?.forEach { (name, value) ->
                if (value.isJsonPrimitive && value.asJsonPrimitive.isNumber) {
                    rideBoosts[name.uppercase(Locale.ROOT)] = value.asInt
                }
            }
            return CookedResult(
                recipeId = json.string("recipe") ?: "",
                result = result,
                count = json.int("count") ?: 1,
                group = json.string("group") ?: "",
                category = json.string("category") ?: "misc",
                flavours = flavours,
                food = food,
                mobEffects = mobEffects,
                colours = colours,
                baitEffects = baitEffects,
                ingredients = ingredients,
                rideBoosts = rideBoosts,
            )
        }
    }
}

class CookingRegistry(
    val seasonings: List<SeasoningDefinition>,
    val recipes: List<CookingRecipe>,
    val parseErrors: List<String>,
    val apricornStatEffects: Map<String, Map<String, Int>>,
    val statPointFlavourThresholds: Map<Int, Int>,
    val cookingQualityPointThresholds: Map<Int, String>,
) {
    private val seasoningsByItem: Map<String, SeasoningDefinition> = linkedMapOf<String, SeasoningDefinition>().apply {
        for (seasoning in seasonings) {
            putIfAbsent(toShowdownId(seasoning.ingredient), seasoning)
            putIfAbsent(toShowdownId(seasoning.ingredient.substringAfter(':')), seasoning)
        }
    }

    fun seasoningFor(itemId: String): SeasoningDefinition? {
        val normalized = toShowdownId(itemId)
        seasoningsByItem[normalized]?.let { return it }
        val path = toShowdownId(itemId.substringAfter(':'))
        if (path != normalized) seasoningsByItem[path]?.let { return it }
        return seasonings.firstOrNull { it.matches(itemId) }
    }

    fun recipe(id: String): CookingRecipe? =
        recipes.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: run {
            val normalized = toShowdownId(id)
            recipes.firstOrNull { toShowdownId(it.id) == normalized }
        }

    fun recipeFor(grid: List<String?>): CookingRecipe? =
        recipes.firstOrNull { it.matchesGrid(grid) }

    fun recipeForShapeless(items: List<String>): CookingRecipe? =
        recipes.firstOrNull { !it.shaped && it.matchesShapeless(items) }

    fun quality(result: CookedResult): String {
        val points = result.rideBoosts.values.sum()
        return cookingQualityPointThresholds.filterKeys { points >= it }
            .maxByOrNull { it.key }?.value ?: "LOW"
    }

    /**
     * Applies [recipe] and the seasoning items to produce the cooked result,
     * running the processors listed by the recipe in order.
     */
    fun cook(recipe: CookingRecipe, seasoningItems: List<String>): CookedResult {
        val definitions = seasoningItems.mapNotNull(::seasoningFor)
        var flavours: MutableMap<Flavour, Int> = linkedMapOf()
        var food: FoodData? = null
        var mobEffects: MutableList<MobEffectData> = mutableListOf()
        var colours: MutableList<String> = mutableListOf()
        var baitEffects: MutableList<String> = mutableListOf()
        var ingredients: MutableList<Identifier> = mutableListOf()
        var rideBoosts: MutableMap<String, Int> = linkedMapOf()

        val processors = recipe.processors
        for (processor in processors) {
            when (processor.lowercase(Locale.ROOT)) {
                "ingredient" -> {
                    ingredients = definitions
                        .filter { it.id.path.isNotBlank() }
                        .map { Identifier.parse(it.ingredient, Identifier.COBBLEMON_NAMESPACE) }
                        .toMutableList()
                }
                "food" -> {
                    val components = definitions.mapNotNull { it.food }
                    food = if (components.isNotEmpty()) {
                        mergeFood(components)
                    } else {
                        FoodData(0, 0F)
                    }
                }
                "flavour" -> {
                    val merged = linkedMapOf<Flavour, Int>()
                    definitions.forEach { definition ->
                        definition.flavours.forEach { (flavour, value) ->
                            merged[flavour] = (merged[flavour] ?: 0) + value
                        }
                    }
                    flavours = merged
                }
                "mob_effects" -> {
                    mobEffects = mergeMobEffects(definitions.flatMap { it.mobEffects }).toMutableList()
                }
                "food_colour" -> {
                    colours = definitions.map { it.colour }.toMutableList()
                }
                "spawn_bait" -> {
                    val merged = mutableListOf<String>()
                    for (definition in definitions) {
                        if (definition.baitEffects.isNotEmpty()) {
                            merged.add("seasonings:${definition.id.path}")
                        }
                        definition.baitEffects.forEach { effect ->
                            if (effect !in merged) merged.add(effect)
                        }
                    }
                    baitEffects = merged
                }
                "ride_boosts" -> {
                    val apricorn = apricornColour(recipe.result)
                    if (apricorn != null) {
                        val rideFlavours = linkedMapOf<Flavour, Int>()
                        definitions.forEach { definition ->
                            definition.flavours.forEach { (flavour, value) ->
                                rideFlavours[flavour] = (rideFlavours[flavour] ?: 0) + value
                            }
                        }
                        val merged = linkedMapOf<String, Int>()
                        rideFlavours.forEach { (flavour, value) ->
                            val stat = RidingStat.getByFlavour(flavour.name) ?: return@forEach
                            val points = statPointFlavourThresholds.filterKeys { value >= it }
                                .maxByOrNull { it.key }?.value ?: 0
                            merged[stat.name] = points
                        }
                        val apricornEffects = apricornStatEffects[apricorn.uppercase(Locale.ROOT)].orEmpty()
                        for (stat in RidingStat.entries) {
                            val points = apricornEffects[stat.name] ?: 0
                            if (points != 0) {
                                merged[stat.name] = (merged[stat.name] ?: 0) + points
                            }
                        }
                        rideBoosts = merged.filterValues { it != 0 }.toMutableMap()
                    }
                }
            }
        }
        return CookedResult(
            recipeId = recipe.id,
            result = recipe.result,
            count = recipe.count,
            group = recipe.group,
            category = recipe.category,
            flavours = flavours,
            food = food,
            mobEffects = mobEffects,
            colours = colours,
            baitEffects = baitEffects,
            ingredients = ingredients,
            rideBoosts = rideBoosts,
        )
    }

    private fun apricornColour(result: Identifier): String? {
        val path = result.path.lowercase(Locale.ROOT)
        if (!path.contains("aprijuice")) return null
        val token = if (path.startsWith("aprijuice_")) {
            path.removePrefix("aprijuice_")
        } else {
            path.substringBefore("_aprijuice")
        }
        return token.takeIf { it.isNotBlank() }
    }

    companion object {
        private const val SEASONING_INDEX = "META-INF/cobblemon/paper/seasoning-files.txt"
        private const val SEASONING_ROOT = "data/cobblemon/seasonings/"
        private const val RECIPE_INDEX = "META-INF/cobblemon/paper/cooking-recipe-files.txt"
        private const val RECIPE_ROOT = "data/cobblemon/recipe/campfire_pot/"
        private const val MECHANICS_INDEX = "META-INF/cobblemon/paper/mechanics-files.txt"
        private const val MECHANICS_ROOT = "data/cobblemon/mechanics/"
        private const val APRIJUICES = "data/cobblemon/mechanics/aprijuices.json"

        fun loadFromClasspath(berries: Collection<BerryDefinition> = emptyList()): CookingRegistry {
            val loader = CookingRegistry::class.java.classLoader
            val errors = mutableListOf<String>()
            val seasonings = linkedMapOf<String, SeasoningDefinition>()
            for (path in readIndex(loader, SEASONING_INDEX)) {
                val resource = loader.getResourceAsStream(SEASONING_ROOT + path)
                    ?: error("Missing seasoning resource $SEASONING_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val name = path.substringAfterLast('/').removeSuffix(".json").lowercase(Locale.ROOT)
                    try {
                        val definition = parseSeasoning(Identifier.cobblemon(name), json)
                        seasonings[toShowdownId(definition.ingredient)] = definition
                    } catch (e: RuntimeException) {
                        errors.add("$path: ${e.message}")
                    }
                }
            }
            // Berries are seasonings too (original Seasonings.reload sideloads Berries.all()).
            for (berry in berries) {
                val itemId = "cobblemon:${berry.id.path}"
                seasonings.putIfAbsent(
                    toShowdownId(itemId),
                    SeasoningDefinition(
                        id = berry.id,
                        ingredient = itemId,
                        flavours = berry.flavours.mapNotNull { (name, value) ->
                            Flavour.byName(name)?.let { it to value }
                        }.toMap(),
                        colour = "white",
                        food = FoodData(0, 0f),
                    ),
                )
            }

            val recipes = mutableListOf<CookingRecipe>()
            for (path in readIndex(loader, RECIPE_INDEX)) {
                val resource = loader.getResourceAsStream(RECIPE_ROOT + path)
                    ?: error("Missing cooking recipe resource $RECIPE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val name = path.substringAfterLast('/').removeSuffix(".json")
                    try {
                        recipes.add(parseRecipe(name, json))
                    } catch (e: RuntimeException) {
                        errors.add("$path: ${e.message}")
                    }
                }
            }

            var apricornEffects = emptyMap<String, Map<String, Int>>()
            var flavourThresholds = emptyMap<Int, Int>()
            var qualityThresholds = emptyMap<Int, String>()
            val apriStream = loader.getResourceAsStream(APRIJUICES)
            if (apriStream != null) {
                apriStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    apricornEffects = parseStatEffects(json.obj("apricornStatEffects"))
                    flavourThresholds = parseIntMap(json.obj("statPointFlavourThresholds"))
                    qualityThresholds = json.obj("cookingQualityPointThresholds")
                        ?.entrySet()?.mapNotNull { (key, value) ->
                            val points = key.toIntOrNull() ?: return@mapNotNull null
                            val quality = value.takeIf { it.isJsonPrimitive }?.asString
                                ?: return@mapNotNull null
                            points to quality.uppercase(Locale.ROOT)
                        }?.toMap() ?: emptyMap()
                }
            }
            return CookingRegistry(
                seasonings = seasonings.values.toList(),
                recipes = recipes,
                parseErrors = errors,
                apricornStatEffects = apricornEffects,
                statPointFlavourThresholds = flavourThresholds,
                cookingQualityPointThresholds = qualityThresholds,
            )
        }

        private fun readIndex(loader: ClassLoader, path: String): List<String> {
            val stream = loader.getResourceAsStream(path)
                ?: error("Missing generated index $path. Run the Gradle build first.")
            return stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
        }

        private fun parseSeasoning(id: Identifier, json: JsonObject): SeasoningDefinition {
            val ingredient = when (val element = json.get("ingredient")) {
                null -> error("seasoning $id is missing ingredient")
                else -> when {
                    element.isJsonPrimitive -> element.asString
                    element.isJsonObject -> element.asJsonObject.getString("item")
                        ?: element.asJsonObject.getString("tag")
                        ?: error("seasoning $id has invalid ingredient")
                    else -> error("seasoning $id has invalid ingredient")
                }
            }
            val flavours = linkedMapOf<Flavour, Int>()
            json.obj("flavours")?.entrySet()?.forEach { (name, value) ->
                val flavour = Flavour.byName(name) ?: return@forEach
                if (value.isJsonPrimitive && value.asJsonPrimitive.isNumber) {
                    flavours[flavour] = value.asInt
                }
            }
            val colour = json.string("colour") ?: json.string("color") ?: "white"
            val food = json.obj("food")?.let { FoodData(it.int("hunger") ?: 0, it.float("saturation") ?: 0F) }
            val mobEffects = json.array("mobEffects")?.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val effect = element.asJsonObject.string("effect")?.let { Identifier.tryParse(it) }
                    ?: return@mapNotNull null
                MobEffectData(
                    effect = effect,
                    duration = element.asJsonObject.int("duration") ?: 0,
                    amplifier = element.asJsonObject.int("amplifier") ?: 0,
                    ambient = element.asJsonObject.bool("ambient") ?: false,
                    visible = element.asJsonObject.bool("visible") ?: true,
                    showIcon = element.asJsonObject.bool("showIcon") ?: true,
                )
            } ?: emptyList()
            val baitEffects = json.array("baitEffects")?.mapNotNull { element ->
                when {
                    element.isJsonPrimitive -> element.asString
                    element.isJsonObject -> element.asJsonObject.string("bait")
                        ?: element.asJsonObject.string("effect")
                        ?: element.asJsonObject.string("item")
                        ?: element.toString()
                    else -> null
                }
            } ?: emptyList()
            return SeasoningDefinition(id, ingredient, flavours, colour, food, mobEffects, baitEffects)
        }

        private fun parseRecipe(id: String, json: JsonObject): CookingRecipe {
            val type = json.getString("type") ?: error("recipe $id is missing type")
            val shaped = when (type.lowercase(Locale.ROOT)) {
                "cobblemon:cooking_pot" -> true
                "cobblemon:cooking_pot_shapeless" -> false
                else -> error("recipe $id has unknown type $type")
            }
            val resultJson = json.get("result") ?: error("recipe $id is missing result")
            val resultId: String
            val count: Int
            when {
                resultJson.isJsonPrimitive -> {
                    resultId = resultJson.asString
                    count = 1
                }
                resultJson.isJsonObject -> {
                    resultId = resultJson.asJsonObject.getString("id")
                        ?: error("recipe $id result is missing id")
                    count = resultJson.asJsonObject.int("count") ?: 1
                }
                else -> error("recipe $id has invalid result")
            }
            val result = Identifier.tryParse(resultId)
                ?: error("recipe $id has invalid result identifier $resultId")
            val processors = json.array("seasoningProcessors")?.mapNotNull { element ->
                if (element.isJsonPrimitive) element.asString else null
            } ?: emptyList()
            val group = json.string("group") ?: ""
            val category = json.string("category") ?: "misc"
            val seasoningTag = json.string("seasoningTag") ?: ""
            if (shaped) {
                val pattern = json.array("pattern")?.mapNotNull { element ->
                    if (element.isJsonPrimitive) element.asString else null
                } ?: error("shaped recipe $id is missing pattern")
                if (pattern.isEmpty() || pattern.any { it.isEmpty() } || pattern.any { it.length > 3 } || pattern.size > 3) {
                    error("shaped recipe $id has an invalid pattern")
                }
                val width = pattern.maxOf { it.length }
                val key = linkedMapOf<Char, IngredientSpec>()
                json.obj("key")?.entrySet()?.forEach { (symbol, element) ->
                    if (symbol.length != 1) error("shaped recipe $id has invalid key '$symbol'")
                    key[symbol[0]] = parseIngredient(element, "$id key $symbol")
                }
                pattern.forEach { row ->
                    if (row.length != width) error("shaped recipe $id has ragged pattern rows")
                    row.forEach { c ->
                        if (c != ' ' && c !in key) error("shaped recipe $id uses '$c' without a key")
                    }
                }
                return CookingRecipe(
                    id = id, shaped = true, pattern = pattern, key = key,
                    result = result, count = count, group = group, category = category,
                    seasoningTag = seasoningTag, processors = processors,
                )
            }
            val ingredientsJson = json.array("ingredients")
                ?: error("shapeless recipe $id is missing ingredients")
            val ingredients = ingredientsJson.map { parseIngredient(it, "$id ingredients") }
            if (ingredients.isEmpty() || ingredients.size > 9) {
                error("shapeless recipe $id has ${ingredients.size} ingredients")
            }
            return CookingRecipe(
                id = id, shaped = false, ingredients = ingredients,
                result = result, count = count, group = group, category = category,
                seasoningTag = seasoningTag, processors = processors,
            )
        }

        private fun parseIngredient(element: JsonElement, context: String): IngredientSpec {
            if (element.isJsonPrimitive) {
                return parseConditionString(element.asString, context)
            }
            if (element.isJsonArray) {
                return IngredientSpec.AnyOf(element.asJsonArray.map { parseIngredient(it, context) })
            }
            if (!element.isJsonObject) error("Invalid ingredient in $context")
            val json = element.asJsonObject
            json.getString("item")?.let { return parseConditionString(it, context) }
            json.getString("tag")?.let { return IngredientSpec.Tag(it) }
            return error("Ingredient in $context has neither item nor tag")
        }

        private fun parseConditionString(value: String, context: String): IngredientSpec =
            if (value.startsWith("#")) IngredientSpec.Tag(value) else IngredientSpec.Item(
                Identifier.tryParse(value) ?: error("Invalid ingredient '$value' in $context")
            )

        private fun JsonObject.getString(key: String): String? =
            get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

        private fun parseStatEffects(json: JsonObject?): Map<String, Map<String, Int>> {
            if (json == null) return emptyMap()
            return json.entrySet().mapNotNull { (colour, element) ->
                if (!element.isJsonObject) return@mapNotNull null
                val effects = element.asJsonObject.entrySet().mapNotNull { (stat, value) ->
                    if (value.isJsonPrimitive && value.asJsonPrimitive.isNumber) stat.uppercase(Locale.ROOT) to value.asInt else null
                }.toMap()
                colour.uppercase(Locale.ROOT) to effects
            }.toMap()
        }

        private fun parseIntMap(json: JsonObject?): Map<Int, Int> {
            if (json == null) return emptyMap()
            return json.entrySet().mapNotNull { (key, value) ->
                val k = key.toIntOrNull() ?: return@mapNotNull null
                if (!value.isJsonPrimitive || !value.asJsonPrimitive.isNumber) return@mapNotNull null
                k to value.asInt
            }.toMap()
        }
    }
}

/** Original FoodUtils.merge: summed nutrition with a count-based multiplier. */
fun mergeFood(components: List<FoodData>, extraHunger: Int = 0, extraSaturation: Float = 0F): FoodData {
    if (components.isEmpty()) return FoodData(0, 0F)
    val count = components.size
    val totalHunger = components.sumOf { it.hunger.toDouble() } + extraHunger
    val totalSaturation = components.sumOf { it.saturation.toDouble() } + extraSaturation
    val multiplier = when (count) {
        1 -> 1.0
        2 -> 0.8
        3 -> 0.6
        else -> 0.4
    }
    val adjustedHunger = ceil(totalHunger * multiplier)
    val adjustedSaturation = totalSaturation * multiplier
    return FoodData(
        hunger = adjustedHunger.toInt(),
        saturation = (round(adjustedSaturation * 100) / 100f).toFloat(),
    )
}

/** Original MobEffectUtils.mergeEffects: highest amplifier, weighted durations. */
fun mergeMobEffects(effects: List<MobEffectData>): List<MobEffectData> =
    effects.groupBy { it.effect }.map { (effect, group) ->
        val durations = group.map { it.duration }.sortedDescending()
        var total = 0.0
        durations.forEachIndexed { index, value ->
            val multiplier = when (index) {
                0 -> 1.0
                1 -> 0.75
                2 -> 0.5
                else -> 0.25
            }
            total += value * multiplier
        }
        val first = group.first()
        MobEffectData(
            effect = effect,
            duration = ceil(total).toInt(),
            amplifier = group.maxOf { it.amplifier },
            ambient = first.ambient,
            visible = first.visible,
            showIcon = first.showIcon,
        )
    }

private fun JsonObject.obj(key: String): JsonObject? =
    get(key)?.takeIf { it.isJsonObject }?.asJsonObject

private fun JsonObject.array(key: String): JsonArray? =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray

private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.int(key: String): Int? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt

private fun JsonObject.float(key: String): Float? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asFloat

private fun JsonObject.bool(key: String): Boolean? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean

private fun JsonObject.stringList(key: String): List<String> =
    array(key)?.mapNotNull { element ->
        element.takeIf { it.isJsonPrimitive }?.asString
    } ?: emptyList()
