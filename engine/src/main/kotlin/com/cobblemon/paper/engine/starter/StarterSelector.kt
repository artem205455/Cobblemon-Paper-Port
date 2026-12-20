package com.cobblemon.paper.engine.starter

import com.cobblemon.paper.engine.data.SpeciesRegistry
import com.cobblemon.paper.engine.pokemon.Species
import java.util.Locale
import kotlin.random.Random

/**
 * Selects the first-join starter from the original species data. Only common,
 * implemented species are eligible: legendary, mythical, restricted/paradox and
 * Ultra Beast labels, undiscovered egg groups, rare low catch rates and
 * high base-stat-total species are excluded.
 */
object StarterSelector {
    const val STARTER_LEVEL = 5
    const val STARTER_BALL = "poke_ball"

    private val EXCLUDED_LABELS = setOf(
        "legendary", "mythical", "restricted", "paradox", "ultra_beast", "ultrabeast",
    )

    fun isCommon(species: Species): Boolean {
        if (!species.implemented) return false
        if (species.nationalPokedexNumber <= 0) return false
        if (species.name.isBlank()) return false
        if (species.labels.any { normalize(it) in EXCLUDED_LABELS }) return false
        if (species.eggGroups.any { normalize(it) == "undiscovered" }) return false
        if (species.catchRate < 120) return false
        val statTotal = species.baseStats.values.sum()
        if (statTotal <= 0 || statTotal > 600) return false
        return true
    }

    fun candidates(registry: SpeciesRegistry): List<Species> =
        registry.all()
            .asSequence()
            .filter(::isCommon)
            .sortedBy { it.nationalPokedexNumber }
            .toList()

    fun choose(registry: SpeciesRegistry, random: Random = Random.Default): Species? {
        val candidates = candidates(registry)
        if (candidates.isEmpty()) return null
        return candidates[random.nextInt(candidates.size)]
    }

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace('-', '_').replace(' ', '_')
}
