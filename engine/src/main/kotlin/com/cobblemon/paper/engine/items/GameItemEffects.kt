/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Out-of-battle item effects registered from original Cobblemon source data:
 * Technical Machines, berries, medicines, mints, vitamins, feathers, candies
 * and fossil revival.
 */
package com.cobblemon.paper.engine.items

import com.cobblemon.paper.engine.battles.ShowdownNaming
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.moves.Moves
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.pokemon.MoveSlot
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.PokemonFactory
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.random.Random

data class ItemUseOutcome(
    val applied: Boolean,
    val consumed: Boolean,
    val replacement: Identifier? = null,
    val message: String,
    val learnedMove: Identifier? = null,
    val mintedNature: Identifier? = null,
) {
    companion object {
        fun fail(message: String): ItemUseOutcome = ItemUseOutcome(false, false, message = message)

        fun ok(
            message: String,
            replacement: Identifier? = null,
            learnedMove: Identifier? = null,
            mintedNature: Identifier? = null,
        ): ItemUseOutcome = ItemUseOutcome(
            applied = true,
            consumed = true,
            replacement = replacement,
            message = message,
            learnedMove = learnedMove,
            mintedNature = mintedNature,
        )
    }
}

data class FossilRevival(val fossil: FossilDefinition, val pokemon: Pokemon)

object GameItems {
    val tms: TmRegistry by lazy { TmRegistry.loadFromClasspath() }
    val berries: BerryRegistry by lazy { BerryRegistry.loadFromClasspath() }
    val fossils: FossilRegistry by lazy { FossilRegistry.loadFromClasspath() }
    val pokeRods: PokeRodRegistry by lazy { PokeRodRegistry.loadFromClasspath() }

    /** Forces all original item data registries to load off the main thread. */
    fun preload() {
        tms
        berries
        fossils
        pokeRods
    }

    private val GLASS_BOTTLE = Identifier.cobblemon("glass_bottle")

    private val PERSISTENT_STATUSES = setOf("psn", "tox", "par", "slp", "brn", "frz")

    private val BERRY_STATUS_CURES = mapOf(
        "cheriberry" to setOf("par"),
        "chestoberry" to setOf("slp"),
        "pechaberry" to setOf("psn", "tox"),
        "rawstberry" to setOf("brn"),
        "aspearberry" to setOf("frz"),
        "persimberry" to setOf("confusion"),
        "lumberry" to PERSISTENT_STATUSES,
        "eggantberry" to setOf("attraction"),
    )

    private val PORTION_HEAL_BERRIES = setOf(
        "figyberry", "wikiberry", "magoberry", "aguavberry", "iapapaberry",
    )

    private val PP_BERRIES = setOf("leppaberry", "hopoberry")

    private val BERRY_EV_STATS: Map<String, Stat> = mapOf(
        "pomegberry" to Stats.HP,
        "kelpsyberry" to Stats.ATTACK,
        "qualotberry" to Stats.DEFENCE,
        "hondewberry" to Stats.SPECIAL_ATTACK,
        "grepaberry" to Stats.SPECIAL_DEFENCE,
        "tamatoberry" to Stats.SPEED,
    )

    private val POTION_HEALS: Map<String, Int> = mapOf(
        "potion" to 20,
        "superpotion" to 60,
        "hyperpotion" to 120,
    )

    private val STATUS_CURES: Map<String, Set<String>> = mapOf(
        "antidote" to setOf("psn", "tox"),
        "awakening" to setOf("slp"),
        "burnheal" to setOf("brn"),
        "iceheal" to setOf("frz"),
        "paralyzeheal" to setOf("par"),
        "fullheal" to PERSISTENT_STATUSES,
    )

    private val REMEDY_HEALS: Map<String, Int> = mapOf(
        "remedy" to 20,
        "fineremedy" to 60,
        "superbremedy" to 120,
    )

    private val VITAMIN_STATS: Map<String, Stat> = mapOf(
        "hpup" to Stats.HP,
        "protein" to Stats.ATTACK,
        "iron" to Stats.DEFENCE,
        "calcium" to Stats.SPECIAL_ATTACK,
        "zinc" to Stats.SPECIAL_DEFENCE,
        "carbos" to Stats.SPEED,
    )

    private val FEATHER_STATS: Map<String, Stat> = mapOf(
        "healthfeather" to Stats.HP,
        "musclefeather" to Stats.ATTACK,
        "resistfeather" to Stats.DEFENCE,
        "geniusfeather" to Stats.SPECIAL_ATTACK,
        "cleverfeather" to Stats.SPECIAL_DEFENCE,
        "swiftfeather" to Stats.SPEED,
    )

    private val MOCHI_STATS: Map<String, Stat> = mapOf(
        "healthmochi" to Stats.HP,
        "musclemochi" to Stats.ATTACK,
        "resistmochi" to Stats.DEFENCE,
        "geniusmochi" to Stats.SPECIAL_ATTACK,
        "clevermochi" to Stats.SPECIAL_DEFENCE,
        "swiftmochi" to Stats.SPEED,
    )

    private val EXP_CANDY_YIELDS: Map<String, Int> = mapOf(
        "expcandyxs" to 100,
        "expcandys" to 800,
        "expcandym" to 3000,
        "expcandyl" to 10000,
        "expcandyxl" to 30000,
    )

    /** Teaches the TM's move when the Pokémon's original TM learnset allows it. */
    fun useTechnicalMachine(pokemon: Pokemon, moveOrTm: String): ItemUseOutcome {
        val tm = tms.forMove(moveOrTm) ?: tms.get(moveOrTm)
            ?: return ItemUseOutcome.fail("Unknown Technical Machine '$moveOrTm'.")
        val move = Identifier.cobblemon(tm.movePath)
        val known = pokemon.moves.any { toShowdownId(it.move.path) == tm.movePath } ||
            pokemon.benchedMoves.any { toShowdownId(it.path) == tm.movePath }
        if (known) {
            return ItemUseOutcome.fail("${pokemon.species.name} already knows ${tm.moveName.path}.")
        }
        val learnable = pokemon.form.moves.tmMoves.any { toShowdownId(it.path) == tm.movePath }
        if (!learnable) {
            return ItemUseOutcome.fail("${pokemon.species.name} cannot learn ${tm.moveName.path}.")
        }
        val pp = Moves.getByName(tm.movePath)?.pp ?: 10
        pokemon.learnMove(MoveSlot(move, pp, pp))
        return ItemUseOutcome.ok(
            message = "Taught ${tm.moveName.path} to ${pokemon.species.name}.",
            learnedMove = move,
        )
    }

    /** Applies an out-of-battle berry effect from the original berry items. */
    fun useBerry(pokemon: Pokemon, berryId: String): ItemUseOutcome {
        val berry = berries.get(berryId)
            ?: return ItemUseOutcome.fail("Unknown berry '$berryId'.")
        val id = toShowdownId(berry.id.path)
        val cures = BERRY_STATUS_CURES[id]
        if (cures != null) {
            if (pokemon.currentHealth <= 0) {
                return ItemUseOutcome.fail("${pokemon.species.name} has fainted.")
            }
            val status = ShowdownNaming.statusCode(pokemon.status)
            if (status == null || status !in cures) {
                return ItemUseOutcome.fail("${berry.name} cannot cure ${pokemon.species.name}.")
            }
            pokemon.status = null
            return ItemUseOutcome.ok("Cured ${pokemon.species.name}'s status with ${berry.name}.")
        }
        if (PORTION_HEAL_BERRIES.contains(id)) {
            return healBerry(pokemon, berry, floor(pokemon.maxHealth * 0.33).toInt())
        }
        if (id == "sitrusberry") {
            return healBerry(pokemon, berry, floor(pokemon.maxHealth * 0.33).toInt())
        }
        if (id == "oranberry") {
            return healBerry(pokemon, berry, 10)
        }
        if (PP_BERRIES.contains(id)) {
            val slot = pokemon.moves.firstOrNull { it.pp < it.maxPp }
                ?: return ItemUseOutcome.fail("${pokemon.species.name} has no depleted moves.")
            slot.pp = min(slot.maxPp, slot.pp + 10)
            return ItemUseOutcome.ok("Restored 10 PP with ${berry.name}.")
        }
        val evStat = BERRY_EV_STATS[id]
        if (evStat != null) {
            val currentEv = pokemon.evs.getOrDefault(evStat)
            if (currentEv <= 0 && pokemon.friendship >= MAX_FRIENDSHIP) {
                return ItemUseOutcome.fail("${berry.name} would have no effect.")
            }
            if (currentEv > 0) {
                pokemon.evs.add(evStat, -10)
            }
            val friendshipGain = when {
                pokemon.friendship < 100 -> 10
                pokemon.friendship < 200 -> 5
                else -> 1
            }
            pokemon.increaseFriendship(friendshipGain)
            return ItemUseOutcome.ok("${berry.name} lowered EVs and raised friendship.")
        }
        return ItemUseOutcome.fail("${berry.name} has no out-of-battle effect.")
    }

    /**
     * Applies original medicine, mint, vitamin, feather or candy effects.
     * [move] selects the move for Ether and Max Ether.
     */
    fun useItem(itemId: String, pokemon: Pokemon, move: String? = null): ItemUseOutcome {
        val id = toShowdownId(itemId)
        if (id.isEmpty()) return ItemUseOutcome.fail("Unknown item '$itemId'.")

        POTION_HEALS[id]?.let { amount ->
            if (pokemon.currentHealth <= 0) return ItemUseOutcome.fail("${pokemon.species.name} has fainted.")
            if (pokemon.currentHealth >= pokemon.maxHealth) {
                return ItemUseOutcome.fail("${pokemon.species.name} is already at full health.")
            }
            heal(pokemon, amount)
            return ItemUseOutcome.ok(
                "Restored $amount HP to ${pokemon.species.name}.",
                replacement = GLASS_BOTTLE,
            )
        }
        if (id == "maxpotion" || id == "fullrestore") {
            if (pokemon.currentHealth <= 0) return ItemUseOutcome.fail("${pokemon.species.name} has fainted.")
            if (pokemon.currentHealth >= pokemon.maxHealth && (id != "fullrestore" || pokemon.status == null)) {
                return ItemUseOutcome.fail("${pokemon.species.name} has nothing to restore.")
            }
            pokemon.currentHealth = pokemon.maxHealth
            if (id == "fullrestore") pokemon.status = null
            return ItemUseOutcome.ok(
                "Fully restored ${pokemon.species.name}.",
                replacement = GLASS_BOTTLE,
            )
        }
        STATUS_CURES[id]?.let { cures ->
            if (pokemon.currentHealth <= 0) return ItemUseOutcome.fail("${pokemon.species.name} has fainted.")
            val status = ShowdownNaming.statusCode(pokemon.status)
            if (status == null || status !in cures) {
                return ItemUseOutcome.fail("That medicine cannot cure ${pokemon.species.name}.")
            }
            pokemon.status = null
            return ItemUseOutcome.ok(
                "Cured ${pokemon.species.name}'s status.",
                replacement = GLASS_BOTTLE,
            )
        }
        if (id == "healpowder") {
            if (pokemon.currentHealth <= 0) return ItemUseOutcome.fail("${pokemon.species.name} has fainted.")
            if (ShowdownNaming.statusCode(pokemon.status) == null) {
                return ItemUseOutcome.fail("${pokemon.species.name} has no status to cure.")
            }
            pokemon.status = null
            pokemon.friendship = (pokemon.friendship - 5).coerceAtLeast(0)
            return ItemUseOutcome.ok("Heal Powder cured ${pokemon.species.name}.")
        }
        if (id == "revive" || id == "maxrevive" || id == "revivalherb") {
            if (pokemon.currentHealth > 0) {
                return ItemUseOutcome.fail("${pokemon.species.name} has not fainted.")
            }
            val amount = when (id) {
                "maxrevive" -> pokemon.maxHealth
                "revivalherb" -> ceil(pokemon.maxHealth / 4F).toInt()
                else -> ceil(pokemon.maxHealth / 2F).toInt()
            }
            pokemon.currentHealth = amount
            if (id == "revivalherb") {
                pokemon.friendship = (pokemon.friendship - 15).coerceAtLeast(0)
            }
            return ItemUseOutcome.ok("Revived ${pokemon.species.name}.")
        }
        if (id == "energyroot" || REMEDY_HEALS.containsKey(id)) {
            if (pokemon.currentHealth <= 0 || pokemon.currentHealth >= pokemon.maxHealth) {
                return ItemUseOutcome.fail("${pokemon.species.name} cannot use that remedy.")
            }
            val amount = REMEDY_HEALS[id] ?: 80
            heal(pokemon, amount)
            val drop = if (id == "energyroot") 10 else 5
            pokemon.friendship = (pokemon.friendship - drop).coerceAtLeast(0)
            return ItemUseOutcome.ok("Restored ${pokemon.species.name}'s HP.")
        }
        if (id == "ether" || id == "maxether" || id == "elixir" || id == "maxelixir") {
            val all = id == "elixir" || id == "maxelixir"
            val maximize = id == "maxether" || id == "maxelixir"
            val changed = restorePp(pokemon, if (all) null else move, if (maximize) -1 else 10, all)
            if (!changed) {
                return ItemUseOutcome.fail("${pokemon.species.name} has no depleted moves.")
            }
            return ItemUseOutcome.ok(
                "Restored PP for ${pokemon.species.name}.",
                replacement = GLASS_BOTTLE,
            )
        }
        VITAMIN_STATS[id]?.let { stat ->
            if (pokemon.evs.getOrDefault(stat) >= EVs.MAX_STAT_VALUE) {
                return ItemUseOutcome.fail("${pokemon.species.name}'s ${stat.identifier.path} EVs are full.")
            }
            if (pokemon.evs.add(stat, 10) <= 0) {
                return ItemUseOutcome.fail("${pokemon.species.name} cannot gain more EVs.")
            }
            return ItemUseOutcome.ok(
                "Raised ${pokemon.species.name}'s ${stat.identifier.path} EVs by 10.",
                replacement = GLASS_BOTTLE,
            )
        }
        FEATHER_STATS[id]?.let { stat ->
            if (pokemon.evs.add(stat, 1) <= 0) {
                return ItemUseOutcome.fail("${pokemon.species.name} cannot gain more EVs.")
            }
            return ItemUseOutcome.ok("Raised ${pokemon.species.name}'s ${stat.identifier.path} EVs by 1.")
        }
        MOCHI_STATS[id]?.let { stat ->
            if (pokemon.evs.add(stat, 4) <= 0) {
                return ItemUseOutcome.fail("${pokemon.species.name} cannot gain more EVs.")
            }
            return ItemUseOutcome.ok("Raised ${pokemon.species.name}'s ${stat.identifier.path} EVs by 4.")
        }
        if (id.endsWith("mint")) {
            val natureName = id.removeSuffix("mint")
            val nature = Natures.getNature(natureName)
            if (nature != null) {
                if (pokemon.effectiveNature == nature) {
                    return ItemUseOutcome.fail("${pokemon.species.name} already has that nature.")
                }
                pokemon.mintedNature = nature
                return ItemUseOutcome.ok(
                    "Changed ${pokemon.species.name}'s nature to ${nature.identifier.path}.",
                    mintedNature = nature.identifier,
                )
            }
        }
        if (id == "rarecandy") {
            if (pokemon.level >= pokemon.maxLevel) {
                return ItemUseOutcome.fail("${pokemon.species.name} is already at the maximum level.")
            }
            pokemon.setLevel(pokemon.level + 1)
            return ItemUseOutcome.ok("${pokemon.species.name} grew to level ${pokemon.level}.")
        }
        EXP_CANDY_YIELDS[id]?.let { amount ->
            if (pokemon.level >= pokemon.maxLevel) {
                return ItemUseOutcome.fail("${pokemon.species.name} is already at the maximum level.")
            }
            val before = pokemon.level
            pokemon.addExperience(amount)
            return ItemUseOutcome.ok("${pokemon.species.name} gained $amount experience (Lv.$before -> Lv.${pokemon.level}).")
        }
        return ItemUseOutcome.fail("Unknown item '$itemId'.")
    }

    /** True when an item id is backed by an original Cobblemon item effect or recipe. */
    fun isKnownItem(itemId: String): Boolean {
        val trimmed = itemId.trim()
        if (trimmed.startsWith("tm:", ignoreCase = true)) {
            return tms.forMove(trimmed.substringAfter(':')) != null
        }
        val id = toShowdownId(trimmed)
        if (id.isEmpty()) return false
        if (id == "blanktm" || id == "medicinalbrew" || id == "medicinalleek") return true
        if (tms.isRecipeIngredient(trimmed)) return true
        if (berries.get(id) != null) return true
        if (pokeRods.get(id) != null) return true
        if (fossils.get(id) != null || fossils.forItem(id).isNotEmpty()) return true
        if (POTION_HEALS.containsKey(id) || STATUS_CURES.containsKey(id) || REMEDY_HEALS.containsKey(id)) return true
        if (id in setOf(
                "maxpotion", "fullrestore", "healpowder", "revive", "maxrevive", "revivalherb", "energyroot",
                "ether", "maxether", "elixir", "maxelixir", "rarecandy",
            )
        ) return true
        if (VITAMIN_STATS.containsKey(id) || FEATHER_STATS.containsKey(id) ||
            MOCHI_STATS.containsKey(id) || EXP_CANDY_YIELDS.containsKey(id)
        ) return true
        return id.endsWith("mint") && Natures.getNature(id.removeSuffix("mint")) != null
    }

    /**
     * Revives the first fossil recipe matching the exact fossil item set.
     * Matches the original machine's default shiny (1/100) and alpha (1/20)
     * rolls, creating a level 1 Pokémon from the fossil's result species.
     */
    fun reviveFossil(
        fossilItems: Collection<String>,
        speciesRegistry: SpeciesRegistry,
        random: Random = Random.Default,
    ): FossilRevival? {
        val fossil = fossils.revive(fossilItems) ?: return null
        val species = speciesRegistry.get(fossil.result) ?: return null
        val pokemon = PokemonFactory.create(species = species, level = 1, random = random)
        if (random.nextInt(100) == 0) pokemon.shiny = true
        if (random.nextInt(20) == 0) pokemon.isAlpha = true
        return FossilRevival(fossil, pokemon)
    }

    private fun healBerry(pokemon: Pokemon, berry: BerryDefinition, amount: Int): ItemUseOutcome {
        if (pokemon.currentHealth <= 0 || pokemon.currentHealth >= pokemon.maxHealth) {
            return ItemUseOutcome.fail("${pokemon.species.name} cannot eat ${berry.name}.")
        }
        val restored = heal(pokemon, amount)
        return ItemUseOutcome.ok("Restored $restored HP with ${berry.name}.")
    }

    private fun heal(pokemon: Pokemon, amount: Int): Int {
        val before = pokemon.currentHealth
        pokemon.currentHealth = (before + amount.coerceAtLeast(0)).coerceAtMost(pokemon.maxHealth)
        return pokemon.currentHealth - before
    }

    private fun restorePp(pokemon: Pokemon, move: String?, amount: Int, all: Boolean): Boolean {
        var changed = false
        if (all) {
            for (slot in pokemon.moves) {
                if (slot.pp >= slot.maxPp) continue
                slot.pp = if (amount < 0) slot.maxPp else min(slot.maxPp, slot.pp + amount)
                changed = true
            }
            return changed
        }
        val target = if (move != null) {
            val normalized = toShowdownId(move)
            pokemon.moves.firstOrNull { toShowdownId(it.move.path) == normalized }
        } else {
            pokemon.moves.firstOrNull { it.pp < it.maxPp }
        } ?: return false
        if (target.pp >= target.maxPp) return false
        target.pp = if (amount < 0) target.maxPp else min(target.maxPp, target.pp + amount)
        return true
    }

    private const val MAX_FRIENDSHIP = 255
}
