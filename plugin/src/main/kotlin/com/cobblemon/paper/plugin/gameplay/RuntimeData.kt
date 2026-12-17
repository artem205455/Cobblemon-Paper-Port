package com.cobblemon.paper.plugin.gameplay

import com.cobblemon.paper.engine.abilities.AbilityRegistry
import com.cobblemon.paper.engine.battle.BattleEngine
import com.cobblemon.paper.engine.capture.CaptureCalculator
import com.cobblemon.paper.engine.capture.CobblemonCaptureCalculator
import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.evolution.EvolutionService
import com.cobblemon.paper.engine.items.ItemRegistry
import com.cobblemon.paper.engine.items.PokeBallRegistry
import com.cobblemon.paper.engine.moves.MoveRegistry
import com.cobblemon.paper.engine.pokedex.PokedexRegistry
import com.cobblemon.paper.engine.pokedex.PokedexService
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.spawning.SpawnSelector

/**
 * Immutable set of loaded gameplay registries. Built on the data executor and
 * published to the main thread through a volatile field once loading succeeds.
 */
data class RuntimeData(
    val species: SpeciesRegistry,
    val moves: MoveRegistry,
    val abilities: AbilityRegistry,
    val items: ItemRegistry,
    val evolutions: EvolutionService,
    val pokedex: PokedexRegistry,
    val pokedexService: PokedexService,
    val spawns: SpawnRegistry,
    val spawnSelector: SpawnSelector,
    val pokeBalls: PokeBallRegistry = PokeBallRegistry.builtin(),
    val captureCalculator: CaptureCalculator = CobblemonCaptureCalculator,
    val battleEngine: BattleEngine = BattleEngine(moves),
)
