package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokedex.PokedexRegistry
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.tags.TagRegistry

/**
 * Immutable set of loaded gameplay registries. Moves, abilities and held items
 * live in their engine-wide registries populated from Showdown by
 * `GameDataLoader`; this bundle carries the remaining loaded data.
 */
data class RuntimeData(
    val species: SpeciesRegistry,
    val pokedex: PokedexRegistry,
    val spawns: SpawnRegistry,
    val tags: TagRegistry,
)
