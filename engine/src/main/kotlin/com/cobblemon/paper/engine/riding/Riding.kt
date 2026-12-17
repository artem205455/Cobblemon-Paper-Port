/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Riding settings, species riding behaviours and the ride stat formulas
 * from the original Cobblemon riding data:
 * - `ride_settings` JSON files hold the controller expressions
 * - species/forms hold `riding.behaviours` with a key and stat ranges
 * - `q.get_ride_stats('STAT', 'STYLE', max, min)` interpolates the stat
 *   between max and min using the species stat range plus ride boosts.
 */
package com.cobblemon.paper.engine.riding

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import kotlin.math.max

enum class RidingStyle {
    LAND,
    LIQUID,
    AIR;

    companion object {
        fun byName(name: String?): RidingStyle? =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }

        fun byKey(key: String?): RidingStyle? {
            val raw = key?.trim()?.lowercase(Locale.ROOT) ?: return null
            return when {
                raw.startsWith("land/") || raw == "land" -> LAND
                raw.startsWith("liquid/") || raw == "liquid" -> LIQUID
                raw.startsWith("air/") || raw == "air" -> AIR
                isJetLike(raw) -> AIR
                raw.contains("boat") || raw.contains("dolphin") || raw.contains("submarine") ||
                    raw.contains("burst") -> LIQUID
                raw.contains("horse") || raw.contains("vehicle") || raw.contains("minekart") -> LAND
                else -> null
            }
        }

        private fun isJetLike(raw: String): Boolean =
            raw.contains("jet") || raw.contains("bird") || raw.contains("hover") ||
                raw.contains("rocket") || raw.contains("helicopter") || raw.contains("glider")
    }
}

enum class RidingStat(val flavour: String) {
    ACCELERATION("SPICY"),
    SKILL("DRY"),
    SPEED("SWEET"),
    STAMINA("SOUR"),
    JUMP("BITTER");

    companion object {
        fun getByName(name: String?): RidingStat? =
            entries.firstOrNull { it.name.equals(name?.trim(), ignoreCase = true) }

        fun getByFlavour(flavour: String?): RidingStat? =
            entries.firstOrNull { it.flavour.equals(flavour?.trim(), ignoreCase = true) }
    }
}

/**
 * One riding behaviour on a species/form, e.g. `LAND` with key
 * `cobblemon:land/horse` and stats `SPEED: 35-60`. Non-stat options
 * (`canJump`, `canSprint`, ...) are kept as strings.
 */
data class RidingBehaviourSettings(
    val key: Identifier,
    val stats: Map<RidingStat, IntRange> = emptyMap(),
    val options: Map<String, String> = emptyMap(),
) {
    fun option(name: String): String? = options[name.lowercase(Locale.ROOT)]

    fun boolOption(name: String, default: Boolean): Boolean =
        option(name)?.trim()?.lowercase(Locale.ROOT)?.let {
            when (it) {
                "true", "1" -> true
                "false", "0" -> false
                else -> null
            }
        } ?: default

    /** Original RidingBehaviourSettings.calculate(stat, boostAmount). */
    fun calculate(stat: RidingStat, boostAmount: Float): Float {
        val range = stats[stat] ?: return 0F
        return (range.first + boostAmount).coerceAtMost(range.last.toFloat())
    }
}

data class RideProperties(
    val behaviours: Map<RidingStyle, RidingBehaviourSettings> = emptyMap(),
    val seats: List<String> = emptyList(),
) {
    fun behaviour(style: RidingStyle): RidingBehaviourSettings? = behaviours[style]

    val isEmpty: Boolean get() = behaviours.isEmpty()

    companion object {
        val EMPTY = RideProperties()
    }
}

/**
 * Raw contents of one `ride_settings/<name>.json` file (all values are
 * strings in the original data, e.g. `"speedExpr": "q.get_ride_stats(...)"`).
 */
data class RideSettingsData(val name: String, val values: Map<String, String>) {
    fun get(key: String): String? = values[key.lowercase(Locale.ROOT)]

    fun raw(key: String): String? = get(key)?.trim()?.takeIf { it.isNotEmpty() }

    fun boolean(key: String, default: Boolean = false): Boolean {
        val raw = raw(key)?.lowercase(Locale.ROOT) ?: return default
        return when (raw) {
            "true", "1" -> true
            "false", "0" -> false
            else -> false
        }
    }

    fun expression(key: String): RideStatCall? = raw(key)?.let(RideStatCall::parse)

    fun value(
        key: String,
        behaviours: Map<RidingStyle, RidingBehaviourSettings>,
        boosts: Map<RidingStat, Float> = emptyMap(),
    ): Double? {
        val raw = raw(key) ?: return null
        val call = RideStatCall.parse(raw)
        if (call != null) {
            return call.evaluate(behaviours) { stat -> boosts[stat] ?: 0F }
        }
        return raw.toDoubleOrNull()
    }

    fun booleanValue(
        key: String,
        behaviours: Map<RidingStyle, RidingBehaviourSettings>,
        boosts: Map<RidingStat, Float> = emptyMap(),
        default: Boolean = false,
    ): Boolean {
        val raw = raw(key) ?: return default
        return when (raw.lowercase(Locale.ROOT)) {
            "true" -> true
            "false" -> false
            else -> (value(key, behaviours, boosts) ?: 0.0) > 0.0
        }
    }
}

class RideSettingsRegistry(private val byName: Map<String, RideSettingsData>) {
    val size: Int get() = byName.size

    fun get(name: String): RideSettingsData? = byName[name.trim().lowercase(Locale.ROOT)]

    fun forKey(key: Identifier): RideSettingsData? {
        val path = key.path.lowercase(Locale.ROOT)
        return byName[path.substringAfterLast('/')]
    }

    fun forBehaviour(behaviour: RidingBehaviourSettings?): RideSettingsData? =
        behaviour?.let { forKey(it.key) }

    fun all(): Collection<RideSettingsData> = byName.values

    companion object {
        private const val INDEX_PATH = "META-INF/cobblemon/paper/ride-settings-files.txt"
        private const val RESOURCE_ROOT = "data/cobblemon/ride_settings/"

        fun loadFromClasspath(): RideSettingsRegistry {
            val loader = RideSettingsRegistry::class.java.classLoader
            val index = loader.getResourceAsStream(INDEX_PATH)
                ?: error("Missing generated ride settings index $INDEX_PATH. Run the Gradle build first.")
            val paths = index.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.filter { it.isNotBlank() }.toList()
            }
            val map = linkedMapOf<String, RideSettingsData>()
            for (path in paths) {
                val resource = loader.getResourceAsStream(RESOURCE_ROOT + path)
                    ?: error("Missing ride settings resource $RESOURCE_ROOT$path")
                resource.bufferedReader(Charsets.UTF_8).use { reader ->
                    val json = JsonParser.parseReader(reader).asJsonObject
                    val name = path.substringAfterLast('/').removeSuffix(".json").lowercase(Locale.ROOT)
                    val values = linkedMapOf<String, String>()
                    json.entrySet().forEach { (key, element) ->
                        primitiveString(element)?.let { values[key.lowercase(Locale.ROOT)] = it }
                    }
                    map[name] = RideSettingsData(name, values)
                }
            }
            return RideSettingsRegistry(map)
        }

        private fun primitiveString(element: JsonElement): String? = when {
            !element.isJsonPrimitive -> null
            element.asJsonPrimitive.isString -> element.asString
            element.asJsonPrimitive.isBoolean -> element.asBoolean.toString()
            element.asJsonPrimitive.isNumber -> element.asString
            else -> null
        }
    }
}

/**
 * `q.get_ride_stats('SPEED', 'LAND', 1.2, 0.1)`, optionally multiplied by
 * a trailing arithmetic expression (the rocket controller uses `* 0.5`).
 */
data class RideStatCall(
    val stat: RidingStat,
    val style: RidingStyle,
    val maxValue: Double,
    val minValue: Double,
    val multiplier: Double = 1.0,
) {
    fun evaluate(
        behaviours: Map<RidingStyle, RidingBehaviourSettings>,
        boost: (RidingStat) -> Float = { 0F },
    ): Double {
        val behaviour = behaviours[style] ?: return 0.0
        val statValue = behaviour.calculate(stat, boost(stat))
        val value = (((maxValue - minValue) / 100.0) * statValue) + minValue
        return max(value * multiplier, 1e-6)
    }

    companion object {
        private const val FUNCTION = "get_ride_stats("

        fun parse(raw: String): RideStatCall? {
            val start = raw.indexOf(FUNCTION)
            if (start < 0) return null
            val args = mutableListOf<String>()
            val current = StringBuilder()
            var depth = 0
            var i = start + FUNCTION.length
            var closed = false
            while (i < raw.length) {
                val c = raw[i]
                when {
                    c == '(' -> {
                        depth++
                        current.append(c)
                    }
                    c == ')' -> {
                        if (depth == 0) {
                            args.add(current.toString())
                            i++
                            closed = true
                            break
                        }
                        depth--
                        current.append(c)
                    }
                    c == ',' && depth == 0 -> {
                        args.add(current.toString())
                        current.clear()
                    }
                    else -> current.append(c)
                }
                i++
            }
            if (!closed || args.size < 4) return null
            val stat = RidingStat.getByName(args[0].unquote()) ?: return null
            val style = RidingStyle.byName(args[1].unquote()) ?: return null
            val maxValue = Arithmetic.parse(args[2]) ?: return null
            val minValue = Arithmetic.parse(args[3]) ?: return null
            val rest = raw.substring(i).trim()
            val multiplier = if (rest.startsWith("*")) {
                Arithmetic.parse(rest.substring(1).trim()) ?: return null
            } else {
                1.0
            }
            return RideStatCall(stat, style, maxValue, minValue, multiplier)
        }

        private fun String.unquote(): String = trim().trim('\'').trim('"').trim()
    }
}

/** Small arithmetic parser for the numeric arguments in ride stat expressions. */
object Arithmetic {
    fun parse(text: String): Double? = try {
        Parser(text).parse()
    } catch (_: RuntimeException) {
        null
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun parse(): Double {
            val value = expression()
            skip()
            if (index != text.length) error("Unexpected input at $index")
            return value
        }

        private fun expression(): Double {
            var value = term()
            while (true) {
                skip()
                when {
                    peek('+') -> {
                        index++
                        value += term()
                    }
                    peek('-') -> {
                        index++
                        value -= term()
                    }
                    else -> return value
                }
            }
        }

        private fun term(): Double {
            var value = factor()
            while (true) {
                skip()
                when {
                    peek('*') -> {
                        index++
                        value *= factor()
                    }
                    peek('/') -> {
                        index++
                        value /= factor()
                    }
                    else -> return value
                }
            }
        }

        private fun factor(): Double {
            skip()
            if (peek('(')) {
                index++
                val value = expression()
                skip()
                if (!peek(')')) error("Expected )")
                index++
                return value
            }
            if (peek('-')) {
                index++
                return -factor()
            }
            if (peek('+')) {
                index++
                return factor()
            }
            return number()
        }

        private fun number(): Double {
            skip()
            val start = index
            while (index < text.length) {
                val c = text[index]
                val exponentSign = (c == '+' || c == '-') && index > start &&
                    (text[index - 1] == 'e' || text[index - 1] == 'E')
                if (c.isDigit() || c == '.' || c == 'e' || c == 'E' || exponentSign) {
                    index++
                } else {
                    break
                }
            }
            if (start == index) error("Expected number at $index")
            return text.substring(start, index).toDouble()
        }

        private fun skip() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        private fun peek(c: Char): Boolean = index < text.length && text[index] == c
    }
}

/**
 * Resolves the ride controller settings and expressions for a Pokémon form.
 */
object RideService {
    fun compute(
        pokemon: Pokemon,
        registry: RideSettingsRegistry,
        style: RidingStyle,
        key: String,
    ): Double? {
        val behaviour = pokemon.form.riding.behaviour(style) ?: return null
        val settings = registry.forBehaviour(behaviour) ?: return null
        val boosts = pokemon.rideBoosts
        val raw = settings.raw(key) ?: return null
        val call = RideStatCall.parse(raw)
        if (call != null) {
            val callBehaviour = pokemon.form.riding.behaviour(call.style) ?: return 0.0
            val statValue = callBehaviour.calculate(call.stat, boosts[call.stat] ?: 0F)
            val value = (((call.maxValue - call.minValue) / 100.0) * statValue) + call.minValue
            return max(value * call.multiplier, 1e-6)
        }
        return raw.toDoubleOrNull()
    }

    fun boolean(
        pokemon: Pokemon,
        registry: RideSettingsRegistry,
        style: RidingStyle,
        key: String,
        default: Boolean,
    ): Boolean {
        val behaviour = pokemon.form.riding.behaviour(style)
        behaviour?.option(key)?.trim()?.lowercase(Locale.ROOT)?.let { option ->
            when (option) {
                "true", "1" -> return true
                "false", "0" -> return false
            }
        }
        val settings = registry.forBehaviour(behaviour) ?: return default
        return settings.booleanValue(key, pokemon.form.riding.behaviours, pokemon.rideBoosts, default)
    }

    fun bestStyle(pokemon: Pokemon, inWater: Boolean, flying: Boolean): RidingStyle? {
        val behaviours = pokemon.form.riding.behaviours
        return when {
            inWater && behaviours.containsKey(RidingStyle.LIQUID) -> RidingStyle.LIQUID
            flying && behaviours.containsKey(RidingStyle.AIR) -> RidingStyle.AIR
            behaviours.containsKey(RidingStyle.LAND) -> RidingStyle.LAND
            behaviours.containsKey(RidingStyle.LIQUID) -> RidingStyle.LIQUID
            behaviours.containsKey(RidingStyle.AIR) -> RidingStyle.AIR
            else -> null
        }
    }
}

fun parseRidingProperties(json: JsonObject?): RideProperties {
    if (json == null) return RideProperties.EMPTY
    val seats = json.get("seats")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { element ->
        when {
            element.isJsonPrimitive -> element.asString
            element.isJsonObject -> element.asJsonObject.string("locator")
            else -> null
        }
    } ?: emptyList()
    val behaviours = linkedMapOf<RidingStyle, RidingBehaviourSettings>()

    json.get("behaviours")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (styleName, value) ->
        val style = RidingStyle.byName(styleName) ?: return@forEach
        if (!value.isJsonObject) return@forEach
        behaviours[style] = parseBehaviour(style, value.asJsonObject)
    }

    if (behaviours.isEmpty()) {
        json.get("behaviour")?.takeIf { it.isJsonObject }?.asJsonObject?.let { behaviour ->
            val keyText = behaviour.string("key")
            val style = keyText?.let(RidingStyle::byKey) ?: RidingStyle.LAND
            val parsed = parseBehaviour(style, behaviour, defaultKey = keyText)
            val legacyStats = parseLegacyStats(json.get("stats"), style)
            val mergedStats = if (parsed.stats.isEmpty()) legacyStats[style] ?: emptyMap() else parsed.stats
            behaviours[style] = parsed.copy(stats = mergedStats)
        }
    }

    if (behaviours.isEmpty()) {
        parseLegacyStats(json.get("stats")).forEach { (style, stats) ->
            behaviours[style] = RidingBehaviourSettings(styleDefaultKey(style), stats)
        }
    }
    return RideProperties(behaviours, seats)
}

private fun parseBehaviour(
    style: RidingStyle,
    json: JsonObject,
    defaultKey: String? = null,
): RidingBehaviourSettings {
    val key = json.string("key")?.let { Identifier.tryParse(it) }
        ?: defaultKey?.let { Identifier.tryParse(it) }
        ?: styleDefaultKey(style)
    val stats = linkedMapOf<RidingStat, IntRange>()
    json.get("stats")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()?.forEach { (name, value) ->
        val stat = RidingStat.getByName(name) ?: return@forEach
        parseRange(value)?.let { stats[stat] = it }
    }
    val options = linkedMapOf<String, String>()
    json.entrySet().forEach { (name, element) ->
        val normalized = name.lowercase(Locale.ROOT)
        if (normalized in NON_OPTION_KEYS) return@forEach
        if (element.isJsonPrimitive) {
            options[normalized] = if (element.asJsonPrimitive.isString) {
                element.asString
            } else {
                element.asString
            }
        }
    }
    return RidingBehaviourSettings(key, stats, options)
}

private val NON_OPTION_KEYS = setOf(
    "key", "stats", "ridesounds", "seats", "behaviour", "behaviours",
)

private fun parseLegacyStats(
    element: JsonElement?,
    defaultStyle: RidingStyle = RidingStyle.LAND,
): Map<RidingStyle, Map<RidingStat, IntRange>> {
    if (element == null || !element.isJsonObject) return emptyMap()
    val byStyle = linkedMapOf<RidingStyle, MutableMap<RidingStat, IntRange>>()
    element.asJsonObject.entrySet().forEach { (statName, value) ->
        val stat = RidingStat.getByName(statName) ?: return@forEach
        val styleRanges = parseLegacyRanges(value, defaultStyle) ?: return@forEach
        styleRanges.forEach { (style, range) ->
            byStyle.getOrPut(style) { linkedMapOf() }[stat] = range
        }
    }
    return byStyle
}

private fun parseLegacyRanges(
    element: JsonElement,
    defaultStyle: RidingStyle,
): Map<RidingStyle, IntRange>? {
    if (element.isJsonPrimitive) {
        val range = parseRangeText(element.asString) ?: return null
        return mapOf(defaultStyle to range)
    }
    if (!element.isJsonObject) return null
    val ranges = element.asJsonObject.get("ranges") ?: return null
    if (ranges.isJsonPrimitive) {
        val range = parseRangeText(ranges.asString) ?: return null
        return mapOf(defaultStyle to range)
    }
    if (!ranges.isJsonObject) return null
    val result = linkedMapOf<RidingStyle, IntRange>()
    ranges.asJsonObject.entrySet().forEach { (styleName, value) ->
        val style = RidingStyle.byName(styleName) ?: return@forEach
        val range = parseRange(value) ?: return@forEach
        result[style] = range
    }
    return result
}

private fun parseRange(element: JsonElement): IntRange? {
    if (element.isJsonPrimitive) return parseRangeText(element.asString)
    if (!element.isJsonObject) return null
    val ranges = element.asJsonObject.get("ranges")
    if (ranges == null) {
        val min = element.asJsonObject.int("min") ?: return null
        val max = element.asJsonObject.int("max") ?: min
        return min..max
    }
    if (!ranges.isJsonPrimitive) return null
    return parseRangeText(ranges.asString)
}

private fun parseRangeText(text: String): IntRange? {
    val parts = text.trim().split('-')
    if (parts.size != 2) {
        val single = parts.firstOrNull()?.trim()?.toIntOrNull() ?: return null
        return single..single
    }
    val min = parts[0].trim().toIntOrNull() ?: return null
    val max = parts[1].trim().toIntOrNull() ?: return null
    return min..max
}

private fun styleDefaultKey(style: RidingStyle): Identifier = when (style) {
    RidingStyle.LAND -> Identifier.cobblemon("land/horse")
    RidingStyle.LIQUID -> Identifier.cobblemon("liquid/boat")
    RidingStyle.AIR -> Identifier.cobblemon("air/bird")
}

private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

private fun JsonObject.int(key: String): Int? =
    get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
