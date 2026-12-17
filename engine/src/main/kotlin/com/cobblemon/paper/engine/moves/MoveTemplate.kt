/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.moves

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats

enum class DamageCategory { PHYSICAL, SPECIAL, STATUS }

data class StatStageChange(
    val stat: Stat,
    val stages: Int,
    val self: Boolean = false,
    val chance: Float = 1F,
)

/**
 * Server-side move definition. Data mirrors the fields needed by the Paper
 * battle engine; move IDs and names are identical to Cobblemon/Showdown.
 */
data class MoveTemplate(
    val id: Identifier,
    val name: String,
    val type: Identifier,
    val category: DamageCategory,
    val power: Int = 0,
    val accuracy: Int = 100,
    val maxPp: Int = 15,
    val priority: Int = 0,
    val contact: Boolean = false,
    val sound: Boolean = false,
    val bullet: Boolean = false,
    val punch: Boolean = false,
    val slicing: Boolean = false,
    val status: String? = null,
    val statusChance: Float = 1F,
    val statusSelf: Boolean = false,
    val statChanges: List<StatStageChange> = emptyList(),
    val statChance: Float = 1F,
    val healingFraction: Float? = null,
    val drainFraction: Float? = null,
    val recoilFraction: Float? = null,
    val flinchChance: Float = 0F,
    val protect: Boolean = true,
    val highCriticalHitRatio: Boolean = false,
    val alwaysCriticalHit: Boolean = false,
    val twoTurn: Boolean = false,
) {
    init {
        require(power >= 0) { "Move $id power must not be negative" }
        require(accuracy in 0..100) { "Move $id accuracy outside 0..100" }
        require(maxPp > 0) { "Move $id maxPp must be positive" }
        require(statusChance in 0F..1F) { "Move $id status chance outside 0..1" }
        require(statChance in 0F..1F) { "Move $id stat chance outside 0..1" }
        require(flinchChance in 0F..1F) { "Move $id flinch chance outside 0..1" }
        require(category != DamageCategory.STATUS || power == 0) {
            "Status move $id must not have base power"
        }
    }
}

/**
 * Registry of every move referenced by the original species data. Curated
 * definitions provide full battle data for common moves; every other move name
 * gets a deterministic, valid fallback definition so no loaded species can
 * contain an unregistered move.
 */
class MoveRegistry private constructor(
    private val moves: Map<Identifier, MoveTemplate>,
    private val curatedIds: Set<Identifier>,
) {
    val size: Int get() = moves.size
    val curatedCount: Int get() = curatedIds.size

    fun get(id: Identifier): MoveTemplate? = moves[id]

    fun get(name: String): MoveTemplate? =
        Identifier.tryParse(name)?.let { moves[it] }

    fun require(id: Identifier): MoveTemplate =
        moves[id] ?: error("Unknown move $id")

    fun require(name: String): MoveTemplate =
        Identifier.tryParse(name)?.let { require(it) } ?: error("Invalid move identifier '$name'")

    fun contains(id: Identifier): Boolean = id in moves

    fun maxPp(id: Identifier): Int = moves[id]?.maxPp ?: DEFAULT_PP

    fun all(): Collection<MoveTemplate> = moves.values

    fun isCurated(id: Identifier): Boolean = id in curatedIds

    companion object {
        private const val DEFAULT_PP = 15

        fun builtin(): MoveRegistry = create(emptySet())

        /** Creates a registry containing the curated moves and fallbacks for [extraIds]. */
        fun create(extraIds: Set<Identifier>): MoveRegistry {
            val map = LinkedHashMap<Identifier, MoveTemplate>()
            for ((path, template) in curated()) {
                map[Identifier.cobblemon(path)] = template
            }
            for (id in extraIds) {
                map.getOrPut(id) { fallback(id) }
            }
            return MoveRegistry(map.toMap(), curated().keys.map { Identifier.cobblemon(it) }.toSet())
        }

        /** Loads a registry for all moves referenced by the loaded species. */
        fun loadFromSpecies(speciesRegistry: SpeciesRegistry): MoveRegistry {
            val ids = LinkedHashSet<Identifier>()
            speciesRegistry.all().forEach { species ->
                species.moves.entries.forEach { entry ->
                    val separator = entry.indexOf(':')
                    if (separator <= 0) return@forEach
                    Identifier.tryParse(entry.substring(separator + 1))?.let { ids += it }
                }
                species.forms.forEach { form ->
                    form.moves.entries.forEach { entry ->
                        val separator = entry.indexOf(':')
                        if (separator <= 0) return@forEach
                        Identifier.tryParse(entry.substring(separator + 1))?.let { ids += it }
                    }
                }
            }
            return create(ids)
        }

        /** Loads optional JSON overrides from [json] in addition to the curated data. */
        fun fromJsonOverrides(
            overrides: Map<String, MoveJson>,
            extraIds: Set<Identifier> = emptySet(),
        ): MoveRegistry {
            val map = LinkedHashMap<Identifier, MoveTemplate>()
            curated().forEach { (path, template) -> map[Identifier.cobblemon(path)] = template }
            for ((id, json) in overrides) {
                val identifier = Identifier.tryParse(id) ?: continue
                val base = map[identifier] ?: fallback(identifier)
                map[identifier] = base.copy(
                    name = json.name ?: base.name,
                    type = json.type?.let { Identifier.cobblemon(it.lowercase()) } ?: base.type,
                    category = json.category?.let { runCatching { DamageCategory.valueOf(it.uppercase()) }.getOrNull() } ?: base.category,
                    power = json.power ?: base.power,
                    accuracy = json.accuracy ?: base.accuracy,
                    maxPp = json.pp ?: base.maxPp,
                    priority = json.priority ?: base.priority,
                )
            }
            for (id in extraIds) map.getOrPut(id) { fallback(id) }
            return MoveRegistry(map.toMap(), curated().keys.map { Identifier.cobblemon(it) }.toSet())
        }

        data class MoveJson(
            val name: String? = null,
            val type: String? = null,
            val category: String? = null,
            val power: Int? = null,
            val accuracy: Int? = null,
            val pp: Int? = null,
            val priority: Int? = null,
        )

        private fun fallback(id: Identifier): MoveTemplate = MoveTemplate(
            id = id,
            name = humanize(id.path),
            type = Identifier.cobblemon("normal"),
            category = DamageCategory.PHYSICAL,
            power = 40,
            accuracy = 100,
            maxPp = DEFAULT_PP,
        )

        private fun humanize(path: String): String =
            path.split('_', '-').filter { it.isNotEmpty() }
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }

        private var curatedCache: Map<String, MoveTemplate>? = null

        private fun curated(): Map<String, MoveTemplate> =
            curatedCache ?: buildCurated().also { curatedCache = it }

        private fun buildCurated(): Map<String, MoveTemplate> {
            val map = LinkedHashMap<String, MoveTemplate>()
            fun add(
                id: String,
                type: String,
                category: DamageCategory,
                power: Int = 0,
                accuracy: Int = 100,
                pp: Int = 15,
                priority: Int = 0,
                contact: Boolean = false,
                sound: Boolean = false,
                bullet: Boolean = false,
                punch: Boolean = false,
                slicing: Boolean = false,
                status: String? = null,
                statusChance: Float = 1F,
                statusSelf: Boolean = false,
                statChanges: List<StatStageChange> = emptyList(),
                statChance: Float = 1F,
                healingFraction: Float? = null,
                drainFraction: Float? = null,
                recoilFraction: Float? = null,
                flinchChance: Float = 0F,
                protect: Boolean = true,
                highCrit: Boolean = false,
                twoTurn: Boolean = false,
            ) {
                val identifier = Identifier.cobblemon(id)
                map[id] = MoveTemplate(
                    id = identifier,
                    name = humanize(id),
                    type = Identifier.cobblemon(type),
                    category = category,
                    power = power,
                    accuracy = accuracy,
                    maxPp = pp,
                    priority = priority,
                    contact = contact,
                    sound = sound,
                    bullet = bullet,
                    punch = punch,
                    slicing = slicing,
                    status = status,
                    statusChance = statusChance,
                    statusSelf = statusSelf,
                    statChanges = statChanges,
                    statChance = statChance,
                    healingFraction = healingFraction,
                    drainFraction = drainFraction,
                    recoilFraction = recoilFraction,
                    flinchChance = flinchChance,
                    protect = protect,
                    highCriticalHitRatio = highCrit,
                    twoTurn = twoTurn,
                )
            }

            add("tackle", "normal", DamageCategory.PHYSICAL, 40, 100, 35, contact = true)
            add("struggle", "normal", DamageCategory.PHYSICAL, 50, 0, 1, contact = true, recoilFraction = 0.25F)
            add("scratch", "normal", DamageCategory.PHYSICAL, 40, 100, 35, contact = true)
            add("pound", "normal", DamageCategory.PHYSICAL, 40, 100, 35, contact = true)
            add("quickattack", "normal", DamageCategory.PHYSICAL, 40, 100, 30, priority = 1, contact = true)
            add("bodyslam", "normal", DamageCategory.PHYSICAL, 85, 100, 15, contact = true)
            add("takedown", "normal", DamageCategory.PHYSICAL, 90, 85, 20, contact = true, recoilFraction = 0.25F)
            add("doubleedge", "normal", DamageCategory.PHYSICAL, 120, 100, 15, contact = true, recoilFraction = 1F / 3F)
            add("hyperbeam", "normal", DamageCategory.SPECIAL, 150, 90, 5)
            add("gigaimpact", "normal", DamageCategory.PHYSICAL, 150, 90, 5, contact = true)
            add("swift", "normal", DamageCategory.SPECIAL, 60, 0, 20)
            add("facade", "normal", DamageCategory.PHYSICAL, 70, 100, 20, contact = true)
            add("return", "normal", DamageCategory.PHYSICAL, 102, 100, 20, contact = true)
            add("frustration", "normal", DamageCategory.PHYSICAL, 102, 100, 20, contact = true)
            add("hiddenpower", "normal", DamageCategory.SPECIAL, 60, 100, 15)
            add("growl", "normal", DamageCategory.STATUS, accuracy = 100, pp = 40,
                statChanges = listOf(StatStageChange(Stats.ATTACK, -1)))
            add("leer", "normal", DamageCategory.STATUS, accuracy = 100, pp = 30,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, -1)))
            add("tailwhip", "normal", DamageCategory.STATUS, accuracy = 100, pp = 30,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, -1)))
            add("harden", "normal", DamageCategory.STATUS, pp = 30,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, 1, self = true)))
            add("defensecurl", "normal", DamageCategory.STATUS, pp = 40,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, 1, self = true)))
            add("swordsdance", "normal", DamageCategory.STATUS, pp = 20,
                statChanges = listOf(StatStageChange(Stats.ATTACK, 2, self = true)))
            add("doubleteam", "normal", DamageCategory.STATUS, pp = 15,
                statChanges = listOf(StatStageChange(Stats.EVASION, 1, self = true)))
            add("agility", "psychic", DamageCategory.STATUS, pp = 30,
                statChanges = listOf(StatStageChange(Stats.SPEED, 2, self = true)))
            add("rest", "psychic", DamageCategory.STATUS, pp = 5, healingFraction = 1F, statusSelf = true, status = "sleep")
            add("recover", "normal", DamageCategory.STATUS, pp = 5, healingFraction = 0.5F)
            add("roost", "flying", DamageCategory.STATUS, pp = 5, healingFraction = 0.5F)
            add("synthesis", "grass", DamageCategory.STATUS, pp = 5, healingFraction = 0.5F)
            add("protect", "normal", DamageCategory.STATUS, pp = 10, priority = 4)
            add("endure", "normal", DamageCategory.STATUS, pp = 10, priority = 4)
            add("substitute", "normal", DamageCategory.STATUS, pp = 10)
            add("toxic", "poison", DamageCategory.STATUS, accuracy = 90, pp = 10, status = "bad_poison")
            add("sleeppowder", "grass", DamageCategory.STATUS, accuracy = 75, pp = 15, status = "sleep")
            add("poisonpowder", "poison", DamageCategory.STATUS, accuracy = 75, pp = 35, status = "poison")
            add("stunspore", "grass", DamageCategory.STATUS, accuracy = 75, pp = 30, status = "paralysis")
            add("thunderwave", "electric", DamageCategory.STATUS, accuracy = 90, pp = 20, status = "paralysis")
            add("willowisp", "fire", DamageCategory.STATUS, accuracy = 85, pp = 15, status = "burn")
            add("spore", "grass", DamageCategory.STATUS, accuracy = 100, pp = 15, status = "sleep")
            add("hypnosis", "psychic", DamageCategory.STATUS, accuracy = 60, pp = 20, status = "sleep")
            add("sing", "normal", DamageCategory.STATUS, accuracy = 55, pp = 15, status = "sleep")
            add("leechseed", "grass", DamageCategory.STATUS, accuracy = 90, pp = 10)
            add("growth", "normal", DamageCategory.STATUS, pp = 20,
                statChanges = listOf(StatStageChange(Stats.ATTACK, 1, self = true), StatStageChange(Stats.SPECIAL_ATTACK, 1, self = true)))
            add("calmmind", "psychic", DamageCategory.STATUS, pp = 20,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, 1, self = true), StatStageChange(Stats.SPECIAL_DEFENCE, 1, self = true)))
            add("bulkup", "fighting", DamageCategory.STATUS, pp = 20,
                statChanges = listOf(StatStageChange(Stats.ATTACK, 1, self = true), StatStageChange(Stats.DEFENCE, 1, self = true)))
            add("nastyplot", "dark", DamageCategory.STATUS, pp = 20,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, 2, self = true)))
            add("irondefense", "steel", DamageCategory.STATUS, pp = 15,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, 2, self = true)))
            add("amnesia", "psychic", DamageCategory.STATUS, pp = 20,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_DEFENCE, 2, self = true)))
            add("charm", "fairy", DamageCategory.STATUS, accuracy = 100, pp = 20,
                statChanges = listOf(StatStageChange(Stats.ATTACK, -2)))
            add("scaryface", "normal", DamageCategory.STATUS, accuracy = 100, pp = 10,
                statChanges = listOf(StatStageChange(Stats.SPEED, -2)))
            add("screech", "normal", DamageCategory.STATUS, accuracy = 85, pp = 40,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, -2)))
            add("sandattack", "ground", DamageCategory.STATUS, accuracy = 100, pp = 15,
                statChanges = listOf(StatStageChange(Stats.ACCURACY, -1)))

            add("ember", "fire", DamageCategory.SPECIAL, 40, 100, 25, status = "burn", statusChance = 0.1F)
            add("flamethrower", "fire", DamageCategory.SPECIAL, 90, 100, 15, status = "burn", statusChance = 0.1F)
            add("fireblast", "fire", DamageCategory.SPECIAL, 110, 85, 5, status = "burn", statusChance = 0.1F)
            add("firepunch", "fire", DamageCategory.PHYSICAL, 75, 100, 15, contact = true, status = "burn", statusChance = 0.1F)
            add("firefang", "fire", DamageCategory.PHYSICAL, 65, 95, 15, contact = true, status = "burn", statusChance = 0.1F, flinchChance = 0.1F)
            add("flareblitz", "fire", DamageCategory.PHYSICAL, 120, 100, 15, contact = true, recoilFraction = 1F / 3F, status = "burn", statusChance = 0.1F)
            add("heatwave", "fire", DamageCategory.SPECIAL, 95, 90, 10, status = "burn", statusChance = 0.1F)
            add("overheat", "fire", DamageCategory.SPECIAL, 130, 90, 5,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, -2, self = true)))
            add("firespin", "fire", DamageCategory.SPECIAL, 35, 85, 15)
            add("flamecharge", "fire", DamageCategory.PHYSICAL, 50, 100, 20, contact = true,
                statChanges = listOf(StatStageChange(Stats.SPEED, 1, self = true)))

            add("watergun", "water", DamageCategory.SPECIAL, 40, 100, 25)
            add("bubblebeam", "water", DamageCategory.SPECIAL, 65, 100, 20,
                statChanges = listOf(StatStageChange(Stats.SPEED, -1)))
            add("surf", "water", DamageCategory.SPECIAL, 90, 100, 15)
            add("hydropump", "water", DamageCategory.SPECIAL, 110, 80, 5)
            add("waterfall", "water", DamageCategory.PHYSICAL, 80, 100, 15, contact = true, flinchChance = 0.2F)
            add("aquatail", "water", DamageCategory.PHYSICAL, 90, 90, 10, contact = true)
            add("waterpulse", "water", DamageCategory.SPECIAL, 60, 100, 20)
            add("aquajet", "water", DamageCategory.PHYSICAL, 40, 100, 20, priority = 1, contact = true)
            add("scald", "water", DamageCategory.SPECIAL, 80, 100, 15, status = "burn", statusChance = 0.3F)

            add("vinewhip", "grass", DamageCategory.PHYSICAL, 45, 100, 25, contact = true)
            add("razorleaf", "grass", DamageCategory.PHYSICAL, 55, 95, 25, contact = true, highCrit = true)
            add("solarbeam", "grass", DamageCategory.SPECIAL, 120, 100, 10, twoTurn = true)
            add("absorb", "grass", DamageCategory.SPECIAL, 20, 100, 25, drainFraction = 0.5F)
            add("megadrain", "grass", DamageCategory.SPECIAL, 40, 100, 15, drainFraction = 0.5F)
            add("gigadrain", "grass", DamageCategory.SPECIAL, 75, 100, 10, drainFraction = 0.5F)
            add("leafstorm", "grass", DamageCategory.SPECIAL, 130, 90, 5,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, -2, self = true)))
            add("leafblade", "grass", DamageCategory.PHYSICAL, 90, 100, 15, contact = true, highCrit = true)
            add("seedbomb", "grass", DamageCategory.PHYSICAL, 80, 100, 15, bullet = true)
            add("powerwhip", "grass", DamageCategory.PHYSICAL, 120, 85, 10, contact = true)
            add("grassyglide", "grass", DamageCategory.PHYSICAL, 55, 100, 20, contact = true)
            add("trailblaze", "grass", DamageCategory.PHYSICAL, 50, 100, 20, contact = true,
                statChanges = listOf(StatStageChange(Stats.SPEED, 1, self = true)))

            add("thundershock", "electric", DamageCategory.SPECIAL, 40, 100, 30, status = "paralysis", statusChance = 0.1F)
            add("thunderbolt", "electric", DamageCategory.SPECIAL, 90, 100, 15, status = "paralysis", statusChance = 0.1F)
            add("thunder", "electric", DamageCategory.SPECIAL, 110, 70, 10, status = "paralysis", statusChance = 0.3F)
            add("thunderpunch", "electric", DamageCategory.PHYSICAL, 75, 100, 15, contact = true, status = "paralysis", statusChance = 0.1F)
            add("thunderfang", "electric", DamageCategory.PHYSICAL, 65, 95, 15, contact = true, status = "paralysis", statusChance = 0.1F, flinchChance = 0.1F)
            add("spark", "electric", DamageCategory.PHYSICAL, 65, 100, 20, contact = true, status = "paralysis", statusChance = 0.3F)
            add("wildcharge", "electric", DamageCategory.PHYSICAL, 90, 100, 15, contact = true, recoilFraction = 0.25F)
            add("voltackle", "electric", DamageCategory.PHYSICAL, 100, 100, 15, contact = true, recoilFraction = 0.25F)
            add("discharge", "electric", DamageCategory.SPECIAL, 80, 100, 15, status = "paralysis", statusChance = 0.3F)

            add("icebeam", "ice", DamageCategory.SPECIAL, 90, 100, 10, status = "freeze", statusChance = 0.1F)
            add("blizzard", "ice", DamageCategory.SPECIAL, 110, 70, 5, status = "freeze", statusChance = 0.1F)
            add("icepunch", "ice", DamageCategory.PHYSICAL, 75, 100, 15, contact = true, status = "freeze", statusChance = 0.1F)
            add("icefang", "ice", DamageCategory.PHYSICAL, 65, 95, 15, contact = true, status = "freeze", statusChance = 0.1F, flinchChance = 0.1F)
            add("iceshard", "ice", DamageCategory.PHYSICAL, 40, 100, 30, priority = 1)
            add("iciclespear", "ice", DamageCategory.PHYSICAL, 25, 100, 30)
            add("powdersnow", "ice", DamageCategory.SPECIAL, 40, 100, 25, status = "freeze", statusChance = 0.1F)

            add("karatechop", "fighting", DamageCategory.PHYSICAL, 50, 100, 25, contact = true, highCrit = true)
            add("brickbreak", "fighting", DamageCategory.PHYSICAL, 75, 100, 15, contact = true)
            add("closecombat", "fighting", DamageCategory.PHYSICAL, 120, 100, 5, contact = true,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, -1, self = true), StatStageChange(Stats.SPECIAL_DEFENCE, -1, self = true)))
            add("machpunch", "fighting", DamageCategory.PHYSICAL, 40, 100, 30, priority = 1, contact = true)
            add("dynamicpunch", "fighting", DamageCategory.PHYSICAL, 100, 50, 5, contact = true)
            add("seismictoss", "fighting", DamageCategory.PHYSICAL, 1, 100, 20)
            add("focusblast", "fighting", DamageCategory.SPECIAL, 120, 70, 5)
            add("aurasphere", "fighting", DamageCategory.SPECIAL, 80, 0, 20)
            add("drainpunch", "fighting", DamageCategory.PHYSICAL, 75, 100, 10, contact = true, drainFraction = 0.5F)

            add("sludge", "poison", DamageCategory.SPECIAL, 65, 100, 20, status = "poison", statusChance = 0.3F)
            add("sludgebomb", "poison", DamageCategory.SPECIAL, 90, 100, 10, status = "poison", statusChance = 0.3F)
            add("poisonjab", "poison", DamageCategory.PHYSICAL, 80, 100, 20, contact = true, status = "poison", statusChance = 0.3F)
            add("gunkshot", "poison", DamageCategory.PHYSICAL, 120, 80, 5, status = "poison", statusChance = 0.3F)
            add("acid", "poison", DamageCategory.SPECIAL, 40, 100, 30,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_DEFENCE, -1)))

            add("mudslap", "ground", DamageCategory.SPECIAL, 20, 100, 10,
                statChanges = listOf(StatStageChange(Stats.ACCURACY, -1)))
            add("bulldoze", "ground", DamageCategory.PHYSICAL, 60, 100, 20,
                statChanges = listOf(StatStageChange(Stats.SPEED, -1)))
            add("earthquake", "ground", DamageCategory.PHYSICAL, 100, 100, 10)
            add("earthpower", "ground", DamageCategory.SPECIAL, 90, 100, 10,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_DEFENCE, -1)))
            add("dig", "ground", DamageCategory.PHYSICAL, 80, 100, 10, contact = true, twoTurn = true)
            add("bonemerang", "ground", DamageCategory.PHYSICAL, 50, 90, 10)

            add("gust", "flying", DamageCategory.SPECIAL, 40, 100, 35)
            add("wingattack", "flying", DamageCategory.PHYSICAL, 60, 100, 35, contact = true)
            add("aerialace", "flying", DamageCategory.PHYSICAL, 60, 0, 20, contact = true)
            add("airslash", "flying", DamageCategory.SPECIAL, 75, 95, 15, flinchChance = 0.3F, slicing = true)
            add("hurricane", "flying", DamageCategory.SPECIAL, 110, 70, 10, flinchChance = 0.3F)
            add("bravebird", "flying", DamageCategory.PHYSICAL, 120, 100, 15, contact = true, recoilFraction = 1F / 3F)
            add("acrobatics", "flying", DamageCategory.PHYSICAL, 55, 100, 15, contact = true)

            add("confusion", "psychic", DamageCategory.SPECIAL, 50, 100, 25)
            add("psybeam", "psychic", DamageCategory.SPECIAL, 65, 100, 20)
            add("psychic", "psychic", DamageCategory.SPECIAL, 90, 100, 10, statusChance = 0.1F, status = "confusion")
            add("psyshock", "psychic", DamageCategory.SPECIAL, 80, 100, 10)
            add("psyblade", "psychic", DamageCategory.PHYSICAL, 80, 100, 15, contact = true)
            add("zenheadbutt", "psychic", DamageCategory.PHYSICAL, 80, 90, 15, contact = true, flinchChance = 0.2F)
            add("futuresight", "psychic", DamageCategory.SPECIAL, 120, 100, 10)
            add("psychicfangs", "psychic", DamageCategory.PHYSICAL, 85, 100, 10, contact = true)

            add("bugbite", "bug", DamageCategory.PHYSICAL, 60, 100, 20, contact = true)
            add("xscissor", "bug", DamageCategory.PHYSICAL, 80, 100, 15, contact = true, slicing = true)
            add("bugbuzz", "bug", DamageCategory.SPECIAL, 90, 100, 10, sound = true)
            add("megahorn", "bug", DamageCategory.PHYSICAL, 120, 85, 10, contact = true)
            add("strugglebug", "bug", DamageCategory.SPECIAL, 50, 100, 20,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, -1)))

            add("rockthrow", "rock", DamageCategory.PHYSICAL, 50, 90, 15)
            add("rocktomb", "rock", DamageCategory.PHYSICAL, 60, 95, 15,
                statChanges = listOf(StatStageChange(Stats.SPEED, -1)))
            add("rockslide", "rock", DamageCategory.PHYSICAL, 75, 90, 10, flinchChance = 0.3F)
            add("stoneedge", "rock", DamageCategory.PHYSICAL, 100, 80, 5, highCrit = true)
            add("powergem", "rock", DamageCategory.SPECIAL, 80, 100, 20)
            add("rockblast", "rock", DamageCategory.PHYSICAL, 25, 90, 10, bullet = true)

            add("lick", "ghost", DamageCategory.PHYSICAL, 30, 100, 30, contact = true, status = "paralysis", statusChance = 0.3F)
            add("shadowball", "ghost", DamageCategory.SPECIAL, 80, 100, 15, bullet = true,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_DEFENCE, -1)), statChance = 0.2F)
            add("shadowclaw", "ghost", DamageCategory.PHYSICAL, 70, 100, 15, contact = true, highCrit = true)
            add("shadowsneak", "ghost", DamageCategory.PHYSICAL, 40, 100, 30, priority = 1, contact = true)
            add("hex", "ghost", DamageCategory.SPECIAL, 65, 100, 10)
            add("nightshade", "ghost", DamageCategory.SPECIAL, 1, 100, 15)
            add("phantomforce", "ghost", DamageCategory.PHYSICAL, 90, 100, 10, contact = true, twoTurn = true)
            add("astonish", "ghost", DamageCategory.PHYSICAL, 30, 100, 15, contact = true, flinchChance = 0.3F)

            add("dragonclaw", "dragon", DamageCategory.PHYSICAL, 80, 100, 15, contact = true)
            add("dragonbreath", "dragon", DamageCategory.SPECIAL, 60, 100, 20, status = "paralysis", statusChance = 0.3F)
            add("dragonrage", "dragon", DamageCategory.SPECIAL, 1, 100, 10)
            add("dragonpulse", "dragon", DamageCategory.SPECIAL, 85, 100, 10)
            add("dragonrush", "dragon", DamageCategory.PHYSICAL, 100, 75, 10, contact = true, flinchChance = 0.2F)
            add("dragontail", "dragon", DamageCategory.PHYSICAL, 60, 90, 10, contact = true)
            add("outrage", "dragon", DamageCategory.PHYSICAL, 120, 100, 10, contact = true)
            add("dracometeor", "dragon", DamageCategory.SPECIAL, 130, 90, 5,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, -2, self = true)))
            add("dragondance", "dragon", DamageCategory.STATUS, pp = 20,
                statChanges = listOf(StatStageChange(Stats.ATTACK, 1, self = true), StatStageChange(Stats.SPEED, 1, self = true)))
            add("dragondarts", "dragon", DamageCategory.PHYSICAL, 50, 100, 10)
            add("dragoncheer", "dragon", DamageCategory.STATUS, pp = 15)

            add("bite", "dark", DamageCategory.PHYSICAL, 60, 100, 25, contact = true, flinchChance = 0.3F)
            add("crunch", "dark", DamageCategory.PHYSICAL, 80, 100, 15, contact = true, flinchChance = 0.2F,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, -1)), statChance = 0.2F)
            add("darkpulse", "dark", DamageCategory.SPECIAL, 80, 100, 15, flinchChance = 0.2F)
            add("nightslash", "dark", DamageCategory.PHYSICAL, 70, 100, 15, contact = true, highCrit = true, slicing = true)
            add("suckerpunch", "dark", DamageCategory.PHYSICAL, 70, 100, 5, priority = 1, contact = true)
            add("knockoff", "dark", DamageCategory.PHYSICAL, 65, 100, 20, contact = true)
            add("foulplay", "dark", DamageCategory.PHYSICAL, 95, 100, 15, contact = true)
            add("snarl", "dark", DamageCategory.SPECIAL, 55, 95, 15, sound = true,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, -1)))

            add("bulletpunch", "steel", DamageCategory.PHYSICAL, 40, 100, 30, priority = 1, contact = true, punch = true)
            add("metalclaw", "steel", DamageCategory.PHYSICAL, 50, 95, 35, contact = true,
                statChanges = listOf(StatStageChange(Stats.ATTACK, 1, self = true)), statChance = 0.2F)
            add("irontail", "steel", DamageCategory.PHYSICAL, 100, 75, 15, contact = true)
            add("flashcannon", "steel", DamageCategory.SPECIAL, 80, 100, 10,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, -1)), statChance = 0.1F)
            add("ironhead", "steel", DamageCategory.PHYSICAL, 80, 100, 15, contact = true, flinchChance = 0.3F)
            add("steelwing", "steel", DamageCategory.PHYSICAL, 70, 90, 25, contact = true,
                statChanges = listOf(StatStageChange(Stats.DEFENCE, 1, self = true)), statChance = 0.1F)
            add("meteormash", "steel", DamageCategory.PHYSICAL, 90, 90, 10, contact = true, punch = true,
                statChanges = listOf(StatStageChange(Stats.ATTACK, 1, self = true)), statChance = 0.2F)
            add("smartstrike", "steel", DamageCategory.PHYSICAL, 70, 0, 10, contact = true)

            add("fairywind", "fairy", DamageCategory.SPECIAL, 40, 100, 30)
            add("dazzlinggleam", "fairy", DamageCategory.SPECIAL, 80, 100, 10)
            add("moonblast", "fairy", DamageCategory.SPECIAL, 95, 100, 15,
                statChanges = listOf(StatStageChange(Stats.SPECIAL_ATTACK, -1)), statChance = 0.3F)
            add("drainingkiss", "fairy", DamageCategory.SPECIAL, 50, 100, 10, contact = true, drainFraction = 0.75F)
            add("playrough", "fairy", DamageCategory.PHYSICAL, 90, 90, 10, contact = true,
                statChanges = listOf(StatStageChange(Stats.ATTACK, -1)), statChance = 0.1F)
            add("moonlight", "fairy", DamageCategory.STATUS, pp = 5, healingFraction = 0.5F)

            return map
        }
    }
}
