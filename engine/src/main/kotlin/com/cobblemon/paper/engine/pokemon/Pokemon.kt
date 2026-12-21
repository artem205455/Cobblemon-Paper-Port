/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * The first server-side Pokémon model. Derived state is calculated by the
 * original formulas in CobblemonStatProvider.
 */
package com.cobblemon.paper.engine.pokemon

import com.cobblemon.paper.engine.abilities.AbilityPool
import com.cobblemon.paper.engine.abilities.AbilityTemplate
import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.PartyMemberSnapshot
import com.cobblemon.paper.engine.item.HeldItemEffects
import com.cobblemon.paper.engine.moves.toShowdownId
import com.cobblemon.paper.engine.riding.RidingStat
import com.cobblemon.paper.engine.riding.RidingStyle
import com.cobblemon.paper.engine.stats.CobblemonStatProvider
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Nature
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import java.util.Locale
import java.util.UUID
import kotlin.math.ceil

class Pokemon(
    val uuid: UUID = UUID.randomUUID(),
    var species: Species,
    var form: FormData = species.standardForm,
    level: Int = 1,
    var shiny: Boolean = false,
    var gender: Gender = Gender.GENDERLESS,
    var nature: Nature = Natures.HARDY,
    var mintedNature: Nature? = null,
    var experience: Int = 0,
    val ivs: IVs = IVs(),
    val evs: EVs = EVs(),
    var friendship: Int = 0,
    health: Int = 0,
    var status: String? = null,
    var nickname: String? = null,
    var heldItem: Identifier? = null,
    var caughtBall: Identifier? = Identifier.cobblemon("poke_ball"),
    var originalTrainer: String? = null,
    var originalTrainerName: String? = null,
    var isAlpha: Boolean = false,
    var scaleModifier: Float = 1F,
    val moves: MutableList<MoveSlot> = mutableListOf(),
    var maxLevel: Int = 100,
    /** Ability id used in battle; defaults to the first standard ability of the form. */
    var ability: Identifier? = null,
    /** Tera type; defaults to the form's primary type. */
    var teraType: Identifier? = null,
    var gmaxFactor: Boolean = false,
    var dmaxLevel: Int = 10,
    /** Moves learned while the four move slots were full. */
    val benchedMoves: MutableList<Identifier> = mutableListOf(),
    /** Persistent evolution requirement counters (used moves, damage taken, recoil, ...). */
    val evolutionProgress: MutableMap<String, Int> = mutableMapOf(),
    /** Defeated Pokémon signatures and counts, used by Defeat evolution requirements. */
    val defeatedPokemon: MutableMap<String, Int> = mutableMapOf(),
    /** Numeric species properties ("gimmighoul_coins", "blocks_traveled", ...). */
    val features: MutableMap<String, Int> = mutableMapOf(),
    /** String species properties (for example Wurmple's "cocoon_species"). */
    val stringProperties: MutableMap<String, String> = mutableMapOf(),
    /** Riding stat boosts from aprijuice, in stat points. */
    val rideBoosts: MutableMap<RidingStat, Float> = mutableMapOf(),
    /**
     * Values of original flag species features such as `sheared` and
     * `has_nectar`. Absent or false both mean disabled; only species/form
     * features may be enabled.
     */
    val flagFeatures: MutableMap<String, Boolean> = mutableMapOf(),
    /**
     * Aspect names forced by spawn influences (for example the original
     * `honey_drenched` aspect added by [com.cobblemon.paper.engine.behaviour.SaccharineLogRules]).
     * Forced aspects stay active independently of the form aspect list.
     */
    val forcedAspects: MutableSet<String> = mutableSetOf(),
) {
    var level: Int = level.coerceIn(1, maxLevel)
        private set

    /**
     * Original fullness meter (0..[getMaxFullness]). Eating food raises it and
     * metabolism lowers it while a Pokémon is in a party or tethered to a
     * Pasture block.
     */
    var currentFullness: Int = 0
        set(value) {
            field = value.coerceIn(0, getMaxFullness())
        }

    /** Ticks accumulated towards the next fullness loss. */
    var metabolismCycle: Int = 0

    /** Remaining ticks per interaction cooldown group (for example `cobblemon:feed`). */
    val interactionCooldowns: MutableMap<String, Int> = linkedMapOf()

    /**
     * Original `canDropHeldItem` backing flag. Just like the original, an
     * empty hand can always pick up items even when this is false.
     */
    private var aiCanDropHeldItem: Boolean = false

    var canDropHeldItem: Boolean
        get() = aiCanDropHeldItem || heldItem == null
        set(value) {
            aiCanDropHeldItem = value
        }

    /** Seconds until a fainted party Pokémon wakes up; -1 when not fainted. */
    var faintedTimer: Int = -1

    /** Seconds until the next passive party heal; -1 when unset. */
    var healTimer: Int = -1

    val effectiveNature: Nature get() = mintedNature ?: nature

    init {
        require(maxLevel in 1..1000) { "maxLevel must be in 1..1000" }
        if (this.experience == 0 && this.level > 1) {
            this.experience = this.experienceGroup.getExperience(this.level)
        }
        if (this.friendship == 0) {
            this.friendship = this.form.baseFriendship
        }
        this.scaleModifier = scaleModifier.coerceAtLeast(0.05F)
        this.ability = ability ?: defaultAbility(this.form)
        this.teraType = teraType ?: this.form.primaryType
        require(dmaxLevel in 0..10) { "dmaxLevel must be in 0..10, got $dmaxLevel" }
    }

    val abilityShowdownId: String
        get() = ability?.let { toShowdownId(it.path) }?.ifEmpty { null } ?: "noability"

    val abilityIsHidden: Boolean
        get() = ability?.let { form.abilityPool.isHidden(it.path) } ?: false

    val maxHealth: Int get() = getStat(Stats.HP)

    /** Original Pokemon.getRideStat(style, stat): species range plus ride boosts. */
    fun getRideStat(style: RidingStyle, stat: RidingStat): Float =
        form.riding.behaviour(style)?.calculate(stat, rideBoosts[stat] ?: 0F) ?: 0F

    /** Adds [amount] points to a ride stat boost; negative values lower it. */
    fun addRideBoost(stat: RidingStat, amount: Int): Boolean {
        val updated = (rideBoosts[stat] ?: 0F) + amount
        if (updated == 0F) rideBoosts.remove(stat) else rideBoosts[stat] = updated
        return true
    }

    fun setRideBoost(stat: RidingStat, amount: Int) {
        if (amount == 0) rideBoosts.remove(stat) else rideBoosts[stat] = amount.toFloat()
    }

    fun clearRideBoosts() {
        rideBoosts.clear()
    }
    val attack: Int get() = getStat(Stats.ATTACK)
    val defence: Int get() = getStat(Stats.DEFENCE)
    val specialAttack: Int get() = getStat(Stats.SPECIAL_ATTACK)
    val specialDefence: Int get() = getStat(Stats.SPECIAL_DEFENCE)
    val speed: Int get() = getStat(Stats.SPEED)

    var currentHealth: Int = health.coerceIn(0, maxHealth)
        set(value) {
            val clamped = value.coerceIn(0, maxHealth)
            if (field == clamped) return
            if (clamped <= 0) {
                status = null
            }
            field = clamped
            if (clamped <= 0) {
                friendship = (friendship - 1).coerceAtLeast(0)
                faintedTimer = DEFAULT_FAINT_TIMER
                // The original resets recoil and damage-taken evolution
                // progress when a Pokémon faints.
                evolutionProgress.remove("recoil")
                evolutionProgress.remove("damage_taken")
            }
            healTimer = HEAL_TIMER
        }

    val isFainted: Boolean get() = currentHealth <= 0
    val experienceGroup get() = form.experienceGroup

    fun hasFeature(name: String): Boolean = normalizeFeatureName(name) in form.features

    fun hasFlagFeature(name: String): Boolean {
        val key = normalizeFeatureName(name)
        return key in form.features && flagFeatures[key] == true
    }

    /**
     * Enables or disables a flag species feature on this Pokémon. Returns
     * false when the current species/form does not declare that feature, just
     * like the original FlagSpeciesFeature.apply.
     */
    fun setFlagFeature(name: String, enabled: Boolean): Boolean {
        val key = normalizeFeatureName(name)
        if (key !in form.features) return false
        if (enabled) flagFeatures[key] = true else flagFeatures.remove(key)
        return true
    }

    /**
     * Effective aspects used by Molang/visual queries. Form aspects, enabled
     * flag features and the original built-in alpha/shiny/gender aspects are
     * combined here; the form selector still uses [FormData.aspects] alone.
     */
    val activeAspects: Set<String>
        get() = buildSet {
            addAll(form.aspects)
            for ((key, enabled) in flagFeatures) {
                if (enabled && key in form.features) add(key)
            }
            for (aspect in forcedAspects) {
                val normalized = aspect.trim().lowercase(Locale.ROOT)
                if (normalized.isNotEmpty()) add(normalized)
            }
            if (isAlpha) add("alpha")
            if (shiny) add("shiny")
            add(
                when (gender) {
                    Gender.MALE -> "male"
                    Gender.FEMALE -> "female"
                    Gender.GENDERLESS -> "genderless"
                },
            )
        }

    private fun normalizeFeatureName(name: String): String =
        name.trim().lowercase(Locale.ROOT)

    fun getStat(stat: Stat): Int = CobblemonStatProvider.getStatForPokemon(this, stat)

    fun heal() {
        currentHealth = maxHealth
        for (slot in moves) {
            slot.restore()
        }
        status = null
        faintedTimer = -1
        healTimer = -1
    }

    fun isFullHealth(): Boolean = currentHealth == maxHealth

    /**
     * Original `canBeHealed`: missing health, a status condition or missing PP
     * all make a Pokémon healable.
     */
    fun canBeHealed(): Boolean =
        currentHealth != maxHealth || status != null || moves.any { it.pp != it.maxPp }

    /**
     * Original `didSleep`: sleeping in a bed restores half of max health, cures
     * the status condition and restores half of the max PP of every move.
     */
    fun didSleep() {
        currentHealth = minOf(currentHealth + (maxHealth / 2), maxHealth)
        status = null
        faintedTimer = -1
        healTimer = -1
        for (slot in moves) {
            slot.pp = minOf(slot.pp + (slot.maxPp / 2), slot.maxPp)
        }
    }

    /**
     * Original `swapHeldItem`: replaces the held item and records whether the
     * AI is allowed to drop it later. Returns the previous held item.
     */
    fun swapHeldItem(item: Identifier?, aiCanDrop: Boolean = true): Identifier? {
        val previous = heldItem
        heldItem = item
        canDropHeldItem = item == null || aiCanDrop
        return previous
    }

    /** Original `getMaxFullness`: derived from the species weight. */
    fun getMaxFullness(): Int = (getGrassKnotPower(species.weight.toDouble()) / 10 / 2) + 1

    /** Original `getGrassKnotPower`, with the weight in pounds. */
    fun getGrassKnotPower(weight: Double): Int = when {
        weight in 0.1..21.8 -> 20
        weight in 21.9..54.9 -> 40
        weight in 55.0..110.1 -> 60
        weight in 110.2..220.3 -> 80
        weight in 220.4..440.8 -> 100
        weight >= 440.9 -> 120
        else -> 0
    }

    fun isFull(): Boolean = currentFullness >= getMaxFullness()

    /**
     * Original `feedPokemon`: fills the fullness meter up to the species
     * maximum and resets the metabolism cycle when the first point is gained.
     */
    fun feedPokemon(feedCount: Int, playSound: Boolean = true) {
        if (isFull()) return
        currentFullness = (currentFullness + feedCount).coerceIn(0, getMaxFullness())
        if (currentFullness == 1) {
            resetMetabolismCycle()
        }
    }

    fun loseFullness(value: Int) {
        currentFullness = maxOf(0, currentFullness - value)
    }

    /**
     * Original `getMetabolismRate`: ticks between losing one fullness point,
     * based on the species Speed and base stat total.
     */
    fun getMetabolismRate(): Int {
        val speed = species.baseStats[Stats.SPEED] ?: 0
        val baseStatTotal = species.baseStats.values.sum()
        if (baseStatTotal <= 0) return 60 * 20
        val multiplier = 4
        val baseBerryCount = 20
        var metabolismRateInSeconds =
            ((baseBerryCount.toDouble() - ((speed.toDouble() / baseStatTotal.toDouble()) * baseBerryCount.toDouble()) *
                multiplier.toDouble()) * 60.0).toInt()
        if (metabolismRateInSeconds <= 0) {
            metabolismRateInSeconds = 60
        }
        return metabolismRateInSeconds * 20
    }

    fun resetMetabolismCycle() {
        metabolismCycle = 0
    }

    fun resetInteractionCooldown(group: String) {
        interactionCooldowns.remove(group.trim())
    }

    fun resetInteractionCooldown(group: Identifier) = resetInteractionCooldown(group.toString())

    fun tickInteractionCooldown(ticksPassed: Int) {
        val elapsed = ticksPassed.coerceAtLeast(1)
        val iterator = interactionCooldowns.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val remaining = entry.value - elapsed
            if (remaining <= 0) {
                iterator.remove()
            } else {
                entry.setValue(remaining)
            }
        }
    }

    fun isOnInteractionCooldown(group: String): Boolean =
        interactionCooldowns.getOrDefault(group.trim(), 0) > 0

    fun isOnInteractionCooldown(group: Identifier): Boolean =
        isOnInteractionCooldown(group.toString())

    /**
     * Original `tickMetabolism`: accumulates elapsed ticks and loses one
     * fullness point whenever the species metabolism rate is reached.
     */
    fun tickMetabolism(ticksPassed: Int) {
        metabolismCycle += ticksPassed.coerceAtLeast(1)
        if (metabolismCycle >= getMetabolismRate()) {
            if (currentFullness > 0) {
                loseFullness(1)
            }
            resetMetabolismCycle()
        }
    }

    fun setLevel(newLevel: Int, preserveHealthRatio: Boolean = true) {
        val clamped = newLevel.coerceIn(1, maxLevel)
        val ratio = if (preserveHealthRatio) currentHealth.toFloat() / maxHealth.coerceAtLeast(1) else 1F
        level = clamped
        experience = experienceGroup.getExperience(clamped)
        currentHealth = if (preserveHealthRatio) ceil(ratio * maxHealth).toInt() else maxHealth
    }

    fun updateExperience(newExperience: Int) {
        val clamped = newExperience.coerceAtLeast(0)
        val ratio = currentHealth.toFloat() / maxHealth.coerceAtLeast(1)
        experience = clamped
        level = experienceGroup.getLevel(clamped).coerceIn(1, maxLevel)
        currentHealth = ceil(ratio * maxHealth).toInt()
    }

    fun addExperience(amount: Int) = updateExperience(experience + amount)

    fun increaseFriendship(amount: Int) {
        val delta = if (amount > 0) {
            kotlin.math.floor(amount * HeldItemEffects.friendshipGainMultiplier(heldItem) + 1e-9).toInt()
        } else {
            amount
        }
        friendship = (friendship + delta).coerceIn(0, 255)
    }

    fun validate() {
        require(level in 1..maxLevel) { "Level $level outside 1..$maxLevel" }
        require(friendship in 0..255) { "Friendship $friendship outside 0..255" }
        require(ivs.asMap().values.all { it in 0..IVs.MAX_VALUE }) { "Invalid IV value" }
        require(evs.asMap().values.all { it in 0..EVs.MAX_STAT_VALUE }) { "Invalid EV value" }
        require(evs.total() <= EVs.MAX_TOTAL_VALUE) { "EV total exceeds ${EVs.MAX_TOTAL_VALUE}" }
        require(scaleModifier >= 0.05F) { "Scale modifier must be at least 0.05" }
        require(currentHealth in 0..maxHealth) { "Current health outside 0..$maxHealth" }
        require(dmaxLevel in 0..10) { "Dynamax level $dmaxLevel outside 0..10" }
        require(!abilityShowdownId.isBlank()) { "Ability must not be blank" }
    }

    /** Records [amount] progress for an evolution requirement counter. */
    fun addEvolutionProgress(key: String, amount: Int = 1) {
        if (amount <= 0) return
        evolutionProgress[key] = (evolutionProgress[key] ?: 0) + amount
    }

    fun evolutionProgress(key: String): Int = evolutionProgress[key] ?: 0

    /** Records one defeated opponent snapshot. */
    fun recordDefeated(snapshot: PartyMemberSnapshot) {
        val signature = snapshot.signature()
        defeatedPokemon[signature] = (defeatedPokemon[signature] ?: 0) + 1
    }

    fun defeatedSnapshots(): List<PartyMemberSnapshot> =
        defeatedPokemon.flatMap { (signature, count) ->
            val snapshot = PartyMemberSnapshot.fromSignature(signature) ?: return@flatMap emptyList()
            List(count) { snapshot }
        }

    /** Gives the Pokémon an ability id (Showdown id or ability name). */
    fun setAbility(name: String) {
        val normalized = toShowdownId(name)
        require(normalized.isNotBlank()) { "Ability name must not be blank" }
        ability = Identifier.cobblemon(normalized)
    }

    /**
     * Turns the Pokémon into [targetSpecies]'s [targetForm] while keeping its
     * level, moves, nature, IVs, EVs and shininess. The health ratio is
     * preserved across the max health change.
     */
    fun transformInto(targetSpecies: Species, targetForm: FormData) {
        val ratio = currentHealth.toFloat() / maxHealth.coerceAtLeast(1)
        species = targetSpecies
        form = targetForm
        teraType = targetForm.primaryType
        experience = form.experienceGroup.getExperience(level)
        currentHealth = if (ratio <= 0F) 0 else ceil(ratio * maxHealth.coerceAtLeast(1)).toInt()
        currentHealth = currentHealth.coerceIn(0, maxHealth)
    }

    /** Moves [move] into the first empty move slot, or benches it when the four slots are full. */
    fun learnMove(move: MoveSlot): Boolean {
        if (moves.size >= MAX_MOVE_SLOTS) {
            if (benchedMoves.none { it == move.move }) {
                benchedMoves.add(move.move)
            }
            return false
        }
        if (moves.any { it.move == move.move }) {
            return false
        }
        moves.add(move)
        return true
    }

    companion object {
        const val MAX_MOVE_SLOTS = 4
        const val DEFAULT_FAINT_TIMER = 300
        const val FAINT_AWAKEN_HEALTH_PERCENT = 0.2
        const val HEAL_TIMER = 60
        const val HEAL_PERCENT = 0.05

        private fun defaultAbility(form: FormData): Identifier {
            val template = form.abilityPool.standard.firstOrNull()
                ?: form.abilityPool.all.firstOrNull()
                ?: AbilityTemplate("noability")
            return Identifier.cobblemon(template.showdownId)
        }
    }

    fun describe(): String = buildString {
        append(species.name)
        if (form.name != "Normal") append(" (").append(form.name).append(')')
        append(" Lv.").append(level).append(' ')
        append("HP ").append(currentHealth).append('/').append(maxHealth)
    }
}
