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

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.stats.CobblemonStatProvider
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Nature
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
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
    var ability: Identifier? = null,
    var teraType: Identifier? = null,
    var dmaxLevel: Int = 0,
    var gmaxFactor: Boolean = false,
    var tradeable: Boolean = true,
    val marks: MutableSet<String> = mutableSetOf(),
    val aspects: MutableSet<String> = mutableSetOf(),
    var cosmeticItem: Identifier? = null,
    var heldItemVisible: Boolean = true,
    var statusTimer: Int = 0,
) {
    var level: Int = level.coerceIn(1, maxLevel)
        private set

    init {
        require(maxLevel in 1..1000) { "maxLevel must be in 1..1000" }
        require(dmaxLevel in 0..10) { "dmaxLevel must be in 0..10" }
        require(statusTimer >= 0) { "statusTimer must not be negative" }
        if (this.experience == 0 && this.level > 1) {
            this.experience = this.experienceGroup.getExperience(this.level)
        }
        if (this.friendship == 0) {
            this.friendship = this.form.baseFriendship
        }
        this.scaleModifier = scaleModifier.coerceAtLeast(0.05F)
    }

    val effectiveNature: Nature get() = mintedNature ?: nature

    val maxHealth: Int get() = getStat(Stats.HP)
    val attack: Int get() = getStat(Stats.ATTACK)
    val defence: Int get() = getStat(Stats.DEFENCE)
    val specialAttack: Int get() = getStat(Stats.SPECIAL_ATTACK)
    val specialDefence: Int get() = getStat(Stats.SPECIAL_DEFENCE)
    val speed: Int get() = getStat(Stats.SPEED)

    var currentHealth: Int = health.coerceIn(0, maxHealth)
        set(value) {
            field = value.coerceIn(0, maxHealth)
        }

    val isFainted: Boolean get() = currentHealth <= 0
    val experienceGroup get() = form.experienceGroup

    fun getStat(stat: Stat): Int = CobblemonStatProvider.getStatForPokemon(this, stat)

    fun heal() {
        currentHealth = maxHealth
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
        friendship = (friendship + amount).coerceIn(0, 255)
    }

    fun hasMove(move: Identifier): Boolean = moves.any { it.move == move }

    /**
     * Adds a move when the Pokémon knows fewer than four moves. Duplicate moves
     * and a full move set return false, mirroring the original MoveSet rule.
     */
    fun learnMove(move: Identifier, maxPp: Int, pp: Int = maxPp): Boolean {
        if (moves.size >= MAX_MOVES) return false
        if (hasMove(move)) return false
        if (maxPp < 0) return false
        moves.add(MoveSlot(move, pp.coerceIn(0, maxPp), maxPp))
        return true
    }

    fun forgetMove(move: Identifier): Boolean = moves.removeAll { it.move == move }

    fun restorePp() {
        moves.forEach { it.restore() }
    }

    /**
     * Changes the species and form during evolution. Current health keeps its
     * accumulated damage (the maximum-health difference is added, never
     * reviving a fainted Pokémon), and an ability that the new form no longer
     * offers is replaced by its default ability.
     */
    fun evolveTo(newSpecies: Species, newForm: FormData) {
        require(newForm.species.id == newSpecies.id) {
            "Form ${newForm.name} does not belong to species ${newSpecies.id}"
        }
        val previousMaxHealth = maxHealth
        val wasFainted = currentHealth <= 0
        species = newSpecies
        form = newForm
        val newMaxHealth = maxHealth
        currentHealth = if (wasFainted) {
            0
        } else {
            (currentHealth + (newMaxHealth - previousMaxHealth)).coerceIn(0, newMaxHealth)
        }
        val pool = newForm.abilityPool
        val currentAbility = ability
        if (currentAbility == null || !pool.contains(currentAbility)) {
            ability = pool.defaultAbility()?.id
        }
    }

    fun validate() {
        require(level in 1..maxLevel) { "Level $level outside 1..$maxLevel" }
        require(friendship in 0..255) { "Friendship $friendship outside 0..255" }
        require(ivs.asMap().values.all { it in 0..IVs.MAX_VALUE }) { "Invalid IV value" }
        require(evs.asMap().values.all { it in 0..EVs.MAX_STAT_VALUE }) { "Invalid EV value" }
        require(evs.total() <= EVs.MAX_TOTAL_VALUE) { "EV total exceeds ${EVs.MAX_TOTAL_VALUE}" }
        require(scaleModifier >= 0.05F) { "Scale modifier must be at least 0.05" }
        require(currentHealth in 0..maxHealth) { "Current health outside 0..$maxHealth" }
        require(dmaxLevel in 0..10) { "dmaxLevel $dmaxLevel outside 0..10" }
        require(statusTimer >= 0) { "statusTimer $statusTimer is negative" }
        require(moves.size <= MAX_MOVES) { "Pokémon knows more than $MAX_MOVES moves" }
    }

    fun describe(): String = buildString {
        append(species.name)
        if (form.name != "Normal") append(" (").append(form.name).append(')')
        append(" Lv.").append(level).append(' ')
        append("HP ").append(currentHealth).append('/').append(maxHealth)
    }

    companion object {
        const val MAX_MOVES = 4
    }
}
