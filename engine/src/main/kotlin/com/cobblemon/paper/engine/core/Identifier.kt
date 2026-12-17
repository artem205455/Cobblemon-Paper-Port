/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Ported from Cobblemon's ResourceLocation-based identifiers.
 */
package com.cobblemon.paper.engine.core

data class Identifier(val namespace: String, val path: String) : Comparable<Identifier> {
    init {
        require(NAMESPACE.matches(namespace)) { "Invalid identifier namespace: $namespace" }
        require(PATH.matches(path)) { "Invalid identifier path: $path" }
    }

    override fun toString(): String = "$namespace:$path"

    override fun compareTo(other: Identifier): Int = toString().compareTo(other.toString())

    companion object {
        const val COBBLEMON_NAMESPACE = "cobblemon"
        const val MINECRAFT_NAMESPACE = "minecraft"

        private val NAMESPACE = Regex("[a-z0-9_.-]+")
        private val PATH = Regex("[a-z0-9/._-]+")

        fun parse(value: String, defaultNamespace: String = COBBLEMON_NAMESPACE): Identifier {
            val trimmed = value.trim()
            val split = trimmed.indexOf(':')
            return when {
                split < 0 -> Identifier(defaultNamespace, trimmed)
                split == 0 -> Identifier(defaultNamespace, trimmed.substring(1))
                else -> Identifier(trimmed.substring(0, split), trimmed.substring(split + 1))
            }
        }

        fun tryParse(value: String, defaultNamespace: String = COBBLEMON_NAMESPACE): Identifier? =
            try {
                parse(value, defaultNamespace)
            } catch (_: IllegalArgumentException) {
                null
            }

        fun cobblemon(path: String) = Identifier(COBBLEMON_NAMESPACE, path)
    }
}
