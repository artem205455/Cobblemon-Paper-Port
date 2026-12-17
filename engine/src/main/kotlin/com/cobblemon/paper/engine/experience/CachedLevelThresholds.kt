/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.experience

/**
 * Ported from api/CachedLevelThresholds.kt.
 * The level cap matches the original 1000-level inverse cache.
 */
class CachedLevelThresholds(
    private val levelLimit: Int = 1000,
    private val experienceToLevel: (Int) -> Int,
) {
    private val savedThresholds = mutableListOf<Int>()

    @Synchronized
    fun getLevel(experience: Int): Int {
        var level = 1
        while (level <= savedThresholds.size) {
            val threshold = savedThresholds[level - 1]
            if (experience < threshold) {
                return level - 1
            }
            level++
        }
        while (level < levelLimit) {
            val threshold = experienceToLevel(level)
            savedThresholds.add(threshold)
            if (experience < threshold) {
                return level - 1
            }
            level++
        }
        // Experience at or above the last cached threshold reaches the cap.
        return levelLimit.coerceAtLeast(1)
    }
}
