/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.fishing

import com.cobblemon.paper.engine.spawning.SpawnContext
import com.cobblemon.paper.engine.spawning.SpawnPick
import com.cobblemon.paper.engine.spawning.SpawnRegistry
import com.cobblemon.paper.engine.spawning.SpawnSelector
import kotlin.random.Random

/** Fishing spawn selection using the original fishing spawn positions and lure levels. */
object Fishing {
    fun context(base: SpawnContext, lureLevel: Int): SpawnContext =
        base.copy(
            positionType = "fishing",
            isFishing = true,
            lureLevel = lureLevel.coerceIn(0, 5),
        )

    fun choose(
        registry: SpawnRegistry,
        base: SpawnContext,
        lureLevel: Int,
        random: Random = Random.Default,
    ): SpawnPick? = SpawnSelector.choose(registry, context(base, lureLevel), random)
}
