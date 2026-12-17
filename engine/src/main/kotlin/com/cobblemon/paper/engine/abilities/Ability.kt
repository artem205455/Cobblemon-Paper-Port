/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.abilities

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import java.util.Locale

/** Server-side ability definition. Ability IDs match Cobblemon/Showdown exactly. */
data class AbilityTemplate(
    val id: Identifier,
    val name: String,
    val hidden: Boolean = false,
)

/**
 * Split of a species/form ability list into normal and hidden abilities. The
 * original JSON marks hidden abilities with the "h:" prefix.
 */
data class AbilityPool(
    val normal: List<AbilityTemplate>,
    val hidden: List<AbilityTemplate>,
) {
    val all: List<AbilityTemplate> = normal + hidden

    val isEmpty: Boolean get() = normal.isEmpty() && hidden.isEmpty()

    /** The ability a freshly created Pokémon starts with: the first normal one. */
    fun defaultAbility(): AbilityTemplate? = normal.firstOrNull() ?: hidden.firstOrNull()

    fun contains(ability: Identifier): Boolean = all.any { it.id == ability }

    fun find(name: String): AbilityTemplate? {
        val normalized = name.trim().lowercase(Locale.ROOT).substringAfter(':')
        return all.firstOrNull { it.id.path == normalized || it.name.equals(name.trim(), ignoreCase = true) }
    }

    companion object {
        val EMPTY = AbilityPool(emptyList(), emptyList())

        fun parse(abilities: List<String>): AbilityPool {
            val normal = mutableListOf<AbilityTemplate>()
            val hidden = mutableListOf<AbilityTemplate>()
            for (raw in abilities) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) continue
                val isHidden = trimmed.startsWith("h:", ignoreCase = true)
                val path = (if (isHidden) trimmed.substring(2) else trimmed)
                    .trim()
                    .lowercase(Locale.ROOT)
                    .substringAfter(':')
                val id = Identifier.tryParse(path) ?: continue
                val template = AbilityTemplate(id, humanize(path), isHidden)
                if (isHidden) {
                    if (hidden.none { it.id == id }) hidden += template
                } else {
                    if (normal.none { it.id == id }) normal += template
                }
            }
            return AbilityPool(normal, hidden)
        }

        private fun humanize(path: String): String =
            path.split('_', '-').filter { it.isNotEmpty() }
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase(Locale.ROOT) } }
    }
}

/**
 * Registry of every ability referenced by the loaded species data. Curated
 * abilities carry their real display names; unknown future abilities get a
 * deterministic humanized definition so no loaded species has a missing entry.
 */
class AbilityRegistry private constructor(
    private val abilities: Map<Identifier, AbilityTemplate>,
) {
    val size: Int get() = abilities.size

    fun get(id: Identifier): AbilityTemplate? = abilities[id]

    fun get(name: String): AbilityTemplate? {
        val normalized = name.trim().lowercase(Locale.ROOT)
        Identifier.tryParse(normalized)?.let { id -> abilities[id]?.let { return it } }
        return abilities.values.firstOrNull { it.id.path == normalized.substringAfter(':') }
    }

    fun require(id: Identifier): AbilityTemplate =
        get(id) ?: error("Unknown ability $id")

    fun require(name: String): AbilityTemplate =
        get(name) ?: error("Unknown ability $name")

    fun contains(id: Identifier): Boolean = id in abilities

    fun all(): Collection<AbilityTemplate> = abilities.values

    fun pool(abilities: List<String>): AbilityPool = AbilityPool.parse(abilities)

    companion object {
        private val CURATED_NAMES: Map<String, String> = mapOf(
            "static" to "Static",
            "lightningrod" to "Lightning Rod",
            "blaze" to "Blaze",
            "solarpower" to "Solar Power",
            "torrent" to "Torrent",
            "overgrow" to "Overgrow",
            "swarm" to "Swarm",
            "runaway" to "Run Away",
            "adaptability" to "Adaptability",
            "anticipation" to "Anticipation",
            "intimidate" to "Intimidate",
            "levitate" to "Levitate",
            "sturdy" to "Sturdy",
            "chlorophyll" to "Chlorophyll",
            "synchronize" to "Synchronize",
            "naturalcure" to "Natural Cure",
            "serenegrace" to "Serene Grace",
            "waterabsorb" to "Water Absorb",
            "voltabsorb" to "Volt Absorb",
            "flashfire" to "Flash Fire",
            "immunity" to "Immunity",
            "limber" to "Limber",
            "insomnia" to "Insomnia",
            "vitalspirit" to "Vital Spirit",
            "thickfat" to "Thick Fat",
            "drought" to "Drought",
            "drizzle" to "Drizzle",
            "sandstream" to "Sand Stream",
            "snowwarning" to "Snow Warning",
            "pressure" to "Pressure",
            "magicguard" to "Magic Guard",
            "multiscale" to "Multiscale",
            "regenerator" to "Regenerator",
            "protean" to "Protean",
            "guts" to "Guts",
            "technician" to "Technician",
            "sheerforce" to "Sheer Force",
            "toughclaws" to "Tough Claws",
            "moldbreaker" to "Mold Breaker",
            "speedboost" to "Speed Boost",
            "infiltrator" to "Infiltrator",
            "poisonpoint" to "Poison Point",
            "flamebody" to "Flame Body",
            "cutecharm" to "Cute Charm",
            "effectspore" to "Effect Spore",
            "rockhead" to "Rock Head",
            "swiftswim" to "Swift Swim",
            "sandrush" to "Sand Rush",
            "slushrush" to "Slush Rush",
            "frisk" to "Frisk",
            "keeneye" to "Keen Eye",
            "tintedlens" to "Tinted Lens",
            "sniper" to "Sniper",
            "superluck" to "Super Luck",
            "unaware" to "Unaware",
            "simple" to "Simple",
            "contrary" to "Contrary",
            "moxie" to "Moxie",
            "defiant" to "Defiant",
            "competitive" to "Competitive",
            "innerfocus" to "Inner Focus",
            "shielddust" to "Shield Dust",
            "owntempo" to "Own Tempo",
            "oblivious" to "Oblivious",
            "steadfast" to "Steadfast",
            "weakarmor" to "Weak Armor",
            "justified" to "Justified",
            "rattled" to "Rattled",
            "stamina" to "Stamina",
            "watercompaction" to "Water Compaction",
            "berserk" to "Berserk",
            "emergencyexit" to "Emergency Exit",
            "wimpout" to "Wimp Out",
            "schooling" to "Schooling",
            "comatose" to "Comatose",
            "disguise" to "Disguise",
            "battlearmor" to "Battle Armor",
            "shellarmor" to "Shell Armor",
            "hypercutter" to "Hyper Cutter",
            "sandveil" to "Sand Veil",
            "snowcloak" to "Snow Cloak",
            "tangledfeet" to "Tangled Feet",
            "honeygather" to "Honey Gather",
            "pickup" to "Pickup",
            "pickpocket" to "Pickpocket",
            "klutz" to "Klutz",
            "unburden" to "Unburden",
            "gluttony" to "Gluttony",
            "harvest" to "Harvest",
            "cheekpouch" to "Cheek Pouch",
            "ripen" to "Ripen",
            "damp" to "Damp",
            "waterveil" to "Water Veil",
            "leafguard" to "Leaf Guard",
            "hydration" to "Hydration",
            "healer" to "Healer",
            "aromaveil" to "Aroma Veil",
            "sweetveil" to "Sweet Veil",
            "pastelveil" to "Pastel Veil",
            "flowerveil" to "Flower Veil",
            "fairyaura" to "Fairy Aura",
            "darkaura" to "Dark Aura",
            "aurabreak" to "Aura Break",
            "telepathy" to "Telepathy",
            "plus" to "Plus",
            "minus" to "Minus",
            "magnetpull" to "Magnet Pull",
            "arenatrap" to "Arena Trap",
            "shadowtag" to "Shadow Tag",
            "clearbody" to "Clear Body",
            "whitesmoke" to "White Smoke",
            "bigpecks" to "Big Pecks",
            "illuminate" to "Illuminate",
            "hustle" to "Hustle",
            "noguard" to "No Guard",
            "compoundeyes" to "Compound Eyes",
            "rivalry" to "Rivalry",
            "unnerve" to "Unnerve",
            "forewarn" to "Forewarn",
            "download" to "Download",
            "trace" to "Trace",
            "receiver" to "Receiver",
            "scrappy" to "Scrappy",
            "mindseye" to "Mind's Eye",
            "corrosion" to "Corrosion",
            "poisontouch" to "Poison Touch",
            "longreach" to "Long Reach",
            "liquidvoice" to "Liquid Voice",
            "normalize" to "Normalize",
            "pixilate" to "Pixilate",
            "aerilate" to "Aerilate",
            "refrigerate" to "Refrigerate",
            "galvanize" to "Galvanize",
            "merciless" to "Merciless",
            "stakeout" to "Stakeout",
            "ironfist" to "Iron Fist",
            "strongjaw" to "Strong Jaw",
            "megalauncher" to "Mega Launcher",
            "sharpness" to "Sharpness",
            "punkrock" to "Punk Rock",
            "analytic" to "Analytic",
            "brutality" to "Brutality",
            "opportunist" to "Opportunist",
            "supremeoverlord" to "Supreme Overlord",
            "electromorphosis" to "Electromorphosis",
            "windpower" to "Wind Power",
            "windrider" to "Wind Rider",
            "goodasgold" to "Good as Gold",
            "purifyingsalt" to "Purifying Salt",
            "wellbakedbody" to "Well-Baked Body",
            "eartheater" to "Earth Eater",
            "thermalexchange" to "Thermal Exchange",
            "angerpoint" to "Anger Point",
        )

        fun builtin(): AbilityRegistry = fromStrings(emptyList())

        fun fromStrings(rawAbilities: Collection<String>): AbilityRegistry {
            val map = LinkedHashMap<Identifier, AbilityTemplate>()
            for (raw in rawAbilities) {
                val pool = AbilityPool.parse(listOf(raw))
                pool.all.forEach { template -> map.putIfAbsent(template.id, template) }
            }
            return AbilityRegistry(map.toMap())
        }

        fun fromSpecies(speciesRegistry: SpeciesRegistry): AbilityRegistry {
            val map = LinkedHashMap<Identifier, AbilityTemplate>()
            fun add(raw: String) {
                AbilityPool.parse(listOf(raw)).all.forEach { template ->
                    val curatedName = CURATED_NAMES[template.id.path]
                    val resolved = if (curatedName != null) template.copy(name = curatedName) else template
                    map.putIfAbsent(template.id, resolved)
                }
            }
            speciesRegistry.all().forEach { species ->
                species.abilities.forEach(::add)
                species.forms.forEach { form -> form.abilities.forEach(::add) }
            }
            return AbilityRegistry(map.toMap())
        }

        fun emptyName(path: String): String = AbilityPool.parse(listOf(path)).all.firstOrNull()?.name ?: path
    }
}
