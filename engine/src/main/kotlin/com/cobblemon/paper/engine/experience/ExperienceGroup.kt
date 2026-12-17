/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Curves and integer arithmetic preserved from
 * api/pokemon/experience/ExperienceGroups.kt.
 */
package com.cobblemon.paper.engine.experience

import kotlin.math.max
import kotlin.math.pow

enum class ExperienceGroup(val id: String) {
    ERRATIC("erratic") {
        override fun getExperience(level: Int): Int = when {
            level == 1 -> 0
            level < 50 -> level.pow(3) * (100 - level) / 50
            level < 68 -> level.pow(3) * (150 - level) / 100
            level < 98 -> level.pow(3) * (1911 - 10 * level) / 3 / 500
            else -> level.pow(3) * (160 - level) / 100
        }
    },
    FAST("fast") {
        override fun getExperience(level: Int): Int = if (level == 1) 0 else 4 * level.pow(3) / 5
    },
    MEDIUM_FAST("medium_fast") {
        override fun getExperience(level: Int): Int = if (level == 1) 0 else level.pow(3)
    },
    MEDIUM_SLOW("medium_slow") {
        override fun getExperience(level: Int): Int =
            max(0, level.pow(3) * 6 / 5 - 15 * level.pow(2) + 100 * level - 140)
    },
    SLOW("slow") {
        override fun getExperience(level: Int): Int = if (level == 1) 0 else 5 * level.pow(3) / 4
    },
    FLUCTUATING("fluctuating") {
        override fun getExperience(level: Int): Int = when {
            level == 1 -> 0
            level < 15 -> level.pow(3) * ((level + 1) / 3 + 24) / 50
            level < 36 -> level.pow(3) * (level + 14) / 50
            else -> level.pow(3) * (level / 2 + 32) / 50
        }
    };

    private val thresholds by lazy {
        CachedLevelThresholds(experienceToLevel = { level -> getExperience(level) })
    }

    abstract fun getExperience(level: Int): Int

    fun getLevel(experience: Int): Int = thresholds.getLevel(experience)

    companion object {
        private val byIdLookup = entries.associateBy { it.id }

        fun byId(id: String): ExperienceGroup? = byIdLookup[id.lowercase()]

        fun byIdOrThrow(id: String): ExperienceGroup =
            byId(id) ?: error("No experience group with id $id")
    }
}

private fun Int.pow(power: Int): Int = toDouble().pow(power.toDouble()).toInt()
