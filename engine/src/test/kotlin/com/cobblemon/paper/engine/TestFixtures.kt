package com.cobblemon.paper.engine

import com.cobblemon.paper.engine.core.Identifier
import com.cobblemon.paper.engine.evolution.Evolution
import com.cobblemon.paper.engine.experience.ExperienceGroup
import com.cobblemon.paper.engine.items.DropTable
import com.cobblemon.paper.engine.moves.MoveRegistry
import com.cobblemon.paper.engine.pokemon.FormData
import com.cobblemon.paper.engine.pokemon.Gender
import com.cobblemon.paper.engine.pokemon.Hitbox
import com.cobblemon.paper.engine.pokemon.Learnset
import com.cobblemon.paper.engine.pokemon.Pokemon
import com.cobblemon.paper.engine.pokemon.Species
import com.cobblemon.paper.engine.stats.EVs
import com.cobblemon.paper.engine.stats.IVs
import com.cobblemon.paper.engine.stats.Nature
import com.cobblemon.paper.engine.stats.Natures
import com.cobblemon.paper.engine.stats.Stat
import com.cobblemon.paper.engine.stats.Stats
import java.util.UUID

/** Synthetic species/Pokémon fixtures for engine tests that need no Paper runtime. */
object TestFixtures {
    fun species(
        id: String,
        types: List<String> = listOf("normal"),
        baseStats: Map<Stat, Int> = Stats.PERMANENT.associateWith { 50 },
        abilities: List<String> = listOf("runaway"),
        moves: List<String> = emptyList(),
        evolutions: List<Evolution> = emptyList(),
        catchRate: Int = 45,
        baseExperienceYield: Int = 64,
        labels: Set<String> = emptySet(),
        drops: DropTable = DropTable.EMPTY,
        features: Set<String> = emptySet(),
    ): Species = Species(
        id = Identifier.cobblemon(id),
        name = id,
        nationalPokedexNumber = 1,
        implemented = true,
        primaryType = Identifier.cobblemon(types.first()),
        secondaryType = types.getOrNull(1)?.let { Identifier.cobblemon(it) },
        maleRatio = 0.5F,
        baseStats = baseStats,
        evYield = emptyMap(),
        baseExperienceYield = baseExperienceYield,
        experienceGroup = ExperienceGroup.MEDIUM_FAST,
        catchRate = catchRate,
        eggCycles = 20,
        baseFriendship = 70,
        baseScale = 1F,
        height = 1F,
        weight = 1F,
        hitbox = Hitbox(),
        abilities = abilities,
        moves = Learnset(moves),
        eggGroups = emptySet(),
        labels = labels,
        pokedex = emptyList(),
        aspects = emptySet(),
        evolutions = evolutions,
        drops = drops,
        features = features,
    )

    fun addForm(species: Species, name: String, aspects: Set<String>): FormData {
        val form = FormData(name, species, FormData.Overrides(aspects = aspects))
        species.addForm(form)
        return form
    }

    fun pokemon(
        species: Species,
        level: Int = 50,
        moves: List<String> = emptyList(),
        nature: Nature = Natures.HARDY,
        health: Int? = null,
        status: String? = null,
        ability: String? = null,
        heldItem: String? = null,
        friendship: Int = 200,
        gender: Gender = Gender.GENDERLESS,
    ): Pokemon {
        val pokemon = Pokemon(
            uuid = UUID.randomUUID(),
            species = species,
            form = species.standardForm,
            level = level,
            gender = gender,
            nature = nature,
            ivs = IVs().apply { Stats.PERMANENT.forEach { this[it] = 31 } },
            evs = EVs(),
            friendship = friendship,
            health = 0,
            status = status,
            ability = ability?.let { Identifier.cobblemon(it) }
                ?: species.abilityPool.defaultAbility()?.id,
            heldItem = heldItem?.let { Identifier.cobblemon(it) },
        )
        val moveRegistry = MoveRegistry.builtin()
        for (move in moves) {
            val id = Identifier.cobblemon(move)
            pokemon.learnMove(id, moveRegistry.maxPp(id))
        }
        pokemon.heal()
        if (health != null) {
            pokemon.currentHealth = health
        }
        return pokemon
    }
}
