/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.items

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import java.util.Locale

enum class ItemCategory {
    BALL,
    HELD,
    BERRY,
    EVOLUTION,
    TM,
    BAG,
    OTHER,
}

/**
 * Server-side item definition. The original Cobblemon items carry their logic
 * in Showdown JS; this definition preserves ID, display name and category so
 * drops, captures, evolution requirements and held-item checks share one
 * registry without Minecraft item classes.
 */
data class ItemDefinition(
    val id: Identifier,
    val name: String,
    val category: ItemCategory,
    val consumable: Boolean = false,
)

class ItemRegistry private constructor(
    private val items: Map<Identifier, ItemDefinition>,
) {
    val size: Int get() = items.size

    fun get(id: Identifier): ItemDefinition? = items[id]

    fun get(name: String): ItemDefinition? {
        val normalized = name.trim().lowercase(Locale.ROOT)
        Identifier.tryParse(normalized)?.let { id -> items[id]?.let { return it } }
        return items.values.firstOrNull { it.id.path == normalized.substringAfter(':') }
    }

    fun require(id: Identifier): ItemDefinition = get(id) ?: error("Unknown item $id")

    fun require(name: String): ItemDefinition = get(name) ?: error("Unknown item $name")

    fun contains(id: Identifier): Boolean = id in items

    fun contains(name: String): Boolean = get(name) != null

    fun all(): Collection<ItemDefinition> = items.values

    fun balls(): List<ItemDefinition> = items.values.filter { it.category == ItemCategory.BALL }

    companion object {
        private val CURATED: Map<String, ItemCategory> = mapOf(
            "leftovers" to ItemCategory.HELD,
            "choice_band" to ItemCategory.HELD,
            "choice_specs" to ItemCategory.HELD,
            "choice_scarf" to ItemCategory.HELD,
            "life_orb" to ItemCategory.HELD,
            "focus_sash" to ItemCategory.HELD,
            "assault_vest" to ItemCategory.HELD,
            "rocky_helmet" to ItemCategory.HELD,
            "eviolite" to ItemCategory.HELD,
            "light_ball" to ItemCategory.HELD,
            "silk_scarf" to ItemCategory.HELD,
            "charcoal" to ItemCategory.HELD,
            "mystic_water" to ItemCategory.HELD,
            "miracle_seed" to ItemCategory.HELD,
            "magnet" to ItemCategory.HELD,
            "twisted_spoon" to ItemCategory.HELD,
            "black_belt" to ItemCategory.HELD,
            "blackglasses" to ItemCategory.HELD,
            "black_glasses" to ItemCategory.HELD,
            "sharp_beak" to ItemCategory.HELD,
            "poison_barb" to ItemCategory.HELD,
            "soft_sand" to ItemCategory.HELD,
            "hard_stone" to ItemCategory.HELD,
            "silver_powder" to ItemCategory.HELD,
            "spell_tag" to ItemCategory.HELD,
            "dragon_fang" to ItemCategory.HELD,
            "metal_coat" to ItemCategory.HELD,
            "never_melt_ice" to ItemCategory.HELD,
            "quick_claw" to ItemCategory.HELD,
            "kings_rock" to ItemCategory.HELD,
            "razor_claw" to ItemCategory.HELD,
            "scope_lens" to ItemCategory.HELD,
            "bright_powder" to ItemCategory.HELD,
            "wide_lens" to ItemCategory.HELD,
            "muscle_band" to ItemCategory.HELD,
            "wise_glasses" to ItemCategory.HELD,
            "expert_belt" to ItemCategory.HELD,
            "metronome" to ItemCategory.HELD,
            "weakness_policy" to ItemCategory.HELD,
            "air_balloon" to ItemCategory.HELD,
            "red_card" to ItemCategory.HELD,
            "eject_button" to ItemCategory.HELD,
            "safety_goggles" to ItemCategory.HELD,
            "protective_pads" to ItemCategory.HELD,
            "throat_spray" to ItemCategory.HELD,
            "adrenaline_orb" to ItemCategory.HELD,
            "terrain_extender" to ItemCategory.HELD,
            "seed" to ItemCategory.HELD,
            "heat_rock" to ItemCategory.HELD,
            "damp_rock" to ItemCategory.HELD,
            "smooth_rock" to ItemCategory.HELD,
            "icy_rock" to ItemCategory.HELD,
            "light_clay" to ItemCategory.HELD,
            "mental_herb" to ItemCategory.HELD,
            "white_herb" to ItemCategory.HELD,
            "power_herb" to ItemCategory.HELD,
            "mirror_herb" to ItemCategory.HELD,
            "berry_juice" to ItemCategory.BERRY,
            "oran_berry" to ItemCategory.BERRY,
            "sitrus_berry" to ItemCategory.BERRY,
            "lum_berry" to ItemCategory.BERRY,
            "chesto_berry" to ItemCategory.BERRY,
            "cheri_berry" to ItemCategory.BERRY,
            "pecha_berry" to ItemCategory.BERRY,
            "rawst_berry" to ItemCategory.BERRY,
            "aspear_berry" to ItemCategory.BERRY,
            "leppa_berry" to ItemCategory.BERRY,
            "persim_berry" to ItemCategory.BERRY,
            "figy_berry" to ItemCategory.BERRY,
            "wiki_berry" to ItemCategory.BERRY,
            "mago_berry" to ItemCategory.BERRY,
            "aguav_berry" to ItemCategory.BERRY,
            "iapapa_berry" to ItemCategory.BERRY,
            "lansat_berry" to ItemCategory.BERRY,
            "starf_berry" to ItemCategory.BERRY,
            "enigma_berry" to ItemCategory.BERRY,
            "custap_berry" to ItemCategory.BERRY,
            "jaboca_berry" to ItemCategory.BERRY,
            "rowap_berry" to ItemCategory.BERRY,
            "kee_berry" to ItemCategory.BERRY,
            "maranga_berry" to ItemCategory.BERRY,
            "salac_berry" to ItemCategory.BERRY,
            "petaya_berry" to ItemCategory.BERRY,
            "apicot_berry" to ItemCategory.BERRY,
            "ganlon_berry" to ItemCategory.BERRY,
            "liechi_berry" to ItemCategory.BERRY,
            "micle_berry" to ItemCategory.BERRY,
            "thunder_stone" to ItemCategory.EVOLUTION,
            "fire_stone" to ItemCategory.EVOLUTION,
            "water_stone" to ItemCategory.EVOLUTION,
            "leaf_stone" to ItemCategory.EVOLUTION,
            "ice_stone" to ItemCategory.EVOLUTION,
            "moon_stone" to ItemCategory.EVOLUTION,
            "sun_stone" to ItemCategory.EVOLUTION,
            "dawn_stone" to ItemCategory.EVOLUTION,
            "dusk_stone" to ItemCategory.EVOLUTION,
            "shiny_stone" to ItemCategory.EVOLUTION,
            "oval_stone" to ItemCategory.EVOLUTION,
            "dragon_scale" to ItemCategory.EVOLUTION,
            "kings_rock" to ItemCategory.EVOLUTION,
            "metal_coat" to ItemCategory.EVOLUTION,
            "upgrade" to ItemCategory.EVOLUTION,
            "dubious_disc" to ItemCategory.EVOLUTION,
            "protector" to ItemCategory.EVOLUTION,
            "electirizer" to ItemCategory.EVOLUTION,
            "magmarizer" to ItemCategory.EVOLUTION,
            "reaper_cloth" to ItemCategory.EVOLUTION,
            "razor_claw" to ItemCategory.EVOLUTION,
            "razor_fang" to ItemCategory.EVOLUTION,
            "prism_scale" to ItemCategory.EVOLUTION,
            "sachet" to ItemCategory.EVOLUTION,
            "whipped_dream" to ItemCategory.EVOLUTION,
            "sweet_apple" to ItemCategory.EVOLUTION,
            "tart_apple" to ItemCategory.EVOLUTION,
            "cracked_pot" to ItemCategory.EVOLUTION,
            "chipped_pot" to ItemCategory.EVOLUTION,
            "auspicious_armor" to ItemCategory.EVOLUTION,
            "malicious_armor" to ItemCategory.EVOLUTION,
            "linking_cord" to ItemCategory.EVOLUTION,
            "black_augurite" to ItemCategory.EVOLUTION,
            "peat_block" to ItemCategory.EVOLUTION,
            "metal_alloy" to ItemCategory.EVOLUTION,
            "strawberry_sweet" to ItemCategory.OTHER,
            "sweet_heart" to ItemCategory.OTHER,
            "rare_candy" to ItemCategory.OTHER,
            "exp_candy_xs" to ItemCategory.OTHER,
            "exp_candy_s" to ItemCategory.OTHER,
            "exp_candy_m" to ItemCategory.OTHER,
            "exp_candy_l" to ItemCategory.OTHER,
            "exp_candy_xl" to ItemCategory.OTHER,
            "ability_capsule" to ItemCategory.OTHER,
            "ability_patch" to ItemCategory.OTHER,
            "bottle_cap" to ItemCategory.OTHER,
            "gold_bottle_cap" to ItemCategory.OTHER,
            "pp_up" to ItemCategory.BAG,
            "pp_max" to ItemCategory.BAG,
            "hp_up" to ItemCategory.BAG,
            "protein" to ItemCategory.BAG,
            "iron" to ItemCategory.BAG,
            "calcium" to ItemCategory.BAG,
            "zinc" to ItemCategory.BAG,
            "carbos" to ItemCategory.BAG,
            "health_feather" to ItemCategory.BAG,
            "muscle_feather" to ItemCategory.BAG,
            "resist_feather" to ItemCategory.BAG,
            "genius_feather" to ItemCategory.BAG,
            "clever_feather" to ItemCategory.BAG,
            "swift_feather" to ItemCategory.BAG,
            "pretty_feather" to ItemCategory.BAG,
        )

        private fun inferCategory(path: String, referencedBy: ItemCategory? = null): ItemCategory {
            if (referencedBy != null) return referencedBy
            val lower = path.lowercase(Locale.ROOT)
            return when {
                lower.endsWith("_ball") -> ItemCategory.BALL
                lower.endsWith("_berry") -> ItemCategory.BERRY
                lower.endsWith("_stone") -> ItemCategory.EVOLUTION
                lower.startsWith("tm") -> ItemCategory.TM
                else -> ItemCategory.OTHER
            }
        }

        private fun humanize(path: String): String =
            path.split('_', '-').filter { it.isNotEmpty() }
                .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase(Locale.ROOT) } }

        fun builtin(): ItemRegistry {
            val map = LinkedHashMap<Identifier, ItemDefinition>()
            PokeBallRegistry.builtin().all().forEach { ball ->
                map[ball.id] = ItemDefinition(ball.id, ball.name, ItemCategory.BALL, consumable = false)
            }
            CURATED.forEach { (path, category) ->
                val id = Identifier.cobblemon(path)
                map.putIfAbsent(id, ItemDefinition(id, humanize(path), category))
            }
            return ItemRegistry(map.toMap())
        }

        fun fromSpecies(
            speciesRegistry: SpeciesRegistry,
            pokeBalls: PokeBallRegistry = PokeBallRegistry.builtin(),
        ): ItemRegistry {
            val map = LinkedHashMap<Identifier, ItemDefinition>()
            fun add(id: Identifier, category: ItemCategory) {
                map.putIfAbsent(id, ItemDefinition(id, humanize(id.path), category))
            }

            pokeBalls.all().forEach { ball ->
                map[ball.id] = ItemDefinition(ball.id, ball.name, ItemCategory.BALL)
            }
            CURATED.forEach { (path, category) -> add(Identifier.cobblemon(path), category) }

            speciesRegistry.all().forEach { species ->
                species.drops.entries.forEach { entry ->
                    add(entry.item, inferCategory(entry.item.path))
                }
                species.evolutions.forEach { evolution ->
                    evolution.requiredContext?.let { add(it, inferCategory(it.path, ItemCategory.EVOLUTION)) }
                    evolution.requirements.forEach { requirement ->
                        when (requirement) {
                            is com.cobblemon.paper.engine.evolution.EvolutionRequirement.Item ->
                                add(requirement.item, inferCategory(requirement.item.path, ItemCategory.EVOLUTION))
                            is com.cobblemon.paper.engine.evolution.EvolutionRequirement.HeldItem ->
                                add(requirement.item, inferCategory(requirement.item.path))
                            else -> Unit
                        }
                    }
                }
                species.forms.forEach { form ->
                    form.drops.entries.forEach { entry -> add(entry.item, inferCategory(entry.item.path)) }
                    form.evolutions.forEach { evolution ->
                        evolution.requiredContext?.let { add(it, inferCategory(it.path, ItemCategory.EVOLUTION)) }
                        evolution.requirements.forEach { requirement ->
                            when (requirement) {
                                is com.cobblemon.paper.engine.evolution.EvolutionRequirement.Item ->
                                    add(requirement.item, inferCategory(requirement.item.path, ItemCategory.EVOLUTION))
                                is com.cobblemon.paper.engine.evolution.EvolutionRequirement.HeldItem ->
                                    add(requirement.item, inferCategory(requirement.item.path))
                                else -> Unit
                            }
                        }
                    }
                }
            }
            return ItemRegistry(map.toMap())
        }
    }
}
