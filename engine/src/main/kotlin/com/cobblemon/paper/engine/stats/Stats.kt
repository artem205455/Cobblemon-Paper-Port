/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Ported from api/pokemon/stats/Stats.kt.
 */
package com.cobblemon.paper.engine.stats

import com.cobblemon.paper.engine.core.Identifier
import java.util.EnumSet
import java.util.Locale

enum class Stats(
    override val identifier: Identifier,
    override val type: Stat.Type,
    override val showdownId: String,
) : Stat {
    HP(Identifier.cobblemon("hp"), Stat.Type.PERMANENT, "hp"),
    ATTACK(Identifier.cobblemon("attack"), Stat.Type.PERMANENT, "atk"),
    DEFENCE(Identifier.cobblemon("defence"), Stat.Type.PERMANENT, "def"),
    SPECIAL_ATTACK(Identifier.cobblemon("special_attack"), Stat.Type.PERMANENT, "spa"),
    SPECIAL_DEFENCE(Identifier.cobblemon("special_defence"), Stat.Type.PERMANENT, "spd"),
    SPEED(Identifier.cobblemon("speed"), Stat.Type.PERMANENT, "spe"),
    EVASION(Identifier.cobblemon("evasion"), Stat.Type.BATTLE_ONLY, "evasion"),
    ACCURACY(Identifier.cobblemon("accuracy"), Stat.Type.BATTLE_ONLY, "accuracy");

    companion object {
        val ALL: Set<Stat> = EnumSet.allOf(Stats::class.java)
        val PERMANENT: Set<Stat> = EnumSet.of(HP, ATTACK, DEFENCE, SPECIAL_ATTACK, SPECIAL_DEFENCE, SPEED)
        val BATTLE_ONLY: Set<Stat> = EnumSet.of(EVASION, ACCURACY)

        private val byIdentifier = entries.associateBy { it.identifier }
        private val byKey = buildMap {
            // Showdown IDs: hp, atk, def, spa, spd, spe.
            Stats.entries.forEach { put(it.showdownId.lowercase(Locale.ROOT), it) }
            // Identifier paths used by the species JSON and our canonical payloads:
            // hp, attack, defence, special_attack, special_defence, speed.
            Stats.entries.forEach { put(it.identifier.path.lowercase(Locale.ROOT), it) }
            put("special_defense", SPECIAL_DEFENCE)
            put("defense", DEFENCE)
        }

        fun fromIdentifier(identifier: Identifier): Stat? = byIdentifier[identifier]

        /**
         * Resolves a stat from an identifier path ("defence"), a Showdown ID
         * ("def"), a namespaced identifier ("cobblemon:defence") or the
         * American spelling used by some imported data.
         */
        fun fromKey(key: String): Stat? {
            val normalized = key.trim().lowercase(Locale.ROOT)
            byKey[normalized]?.let { return it }
            val withoutNamespace = normalized.substringAfter(':')
            if (withoutNamespace != normalized) {
                byKey[withoutNamespace]?.let { return it }
            }
            return Identifier.tryParse(normalized)?.let { byIdentifier[it] }
        }

        fun getStat(statKey: String): Stat = fromKey(statKey) ?: ACCURACY

        fun getSeverity(stages: Int): String = when (stages) {
            0 -> "cap.single"
            1 -> "slight"
            2 -> "sharp"
            else -> "severe"
        }
    }
}
