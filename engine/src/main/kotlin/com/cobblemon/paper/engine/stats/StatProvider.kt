/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.stats

import com.cobblemon.paper.engine.pokemon.Pokemon
import kotlin.random.Random

interface StatProvider {
    fun createEmptyEVs(): EVs
    fun createEmptyIVs(minPerfectIVs: Int, random: Random = Random.Default): IVs
    fun getStatForPokemon(pokemon: Pokemon, stat: Stat): Int
}
