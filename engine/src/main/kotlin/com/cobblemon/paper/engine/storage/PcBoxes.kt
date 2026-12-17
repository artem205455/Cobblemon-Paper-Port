/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.storage

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.Locale

data class PcBox(val name: String, val wallpaper: String)

/**
 * The 30 PC boxes of a player. Slot numbers in the PC store are
 * `boxIndex * 30 + slotInBox`; box names and wallpapers are persisted with
 * the player's stores.
 */
class PcBoxes private constructor(
    private val boxes: Map<Int, PcBox>,
) {
    /** Optimistic concurrency token of the persisted row; not part of the box content. */
    var revision: Long = 0L
        set(value) {
            require(value >= 0) { "PC boxes revision must not be negative, got $value" }
            field = value
        }

    private fun withMap(updated: Map<Int, PcBox>): PcBoxes =
        PcBoxes(updated).also { it.revision = revision }

    fun get(index: Int): PcBox =
        boxes[index] ?: error("PC box $index outside 0 until $BOX_COUNT")

    fun all(): Map<Int, PcBox> = boxes.toSortedMap()

    fun withName(index: Int, name: String): PcBoxes {
        require(index in 0 until BOX_COUNT) { "PC box $index outside 0 until $BOX_COUNT" }
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "PC box name must not be blank" }
        require(trimmed.length <= MAX_NAME_LENGTH) { "PC box name is longer than $MAX_NAME_LENGTH characters" }
        return withMap(boxes + (index to get(index).copy(name = trimmed)))
    }

    fun withWallpaper(index: Int, wallpaper: String): PcBoxes {
        require(index in 0 until BOX_COUNT) { "PC box $index outside 0 until $BOX_COUNT" }
        val normalized = wallpaper.trim().lowercase(Locale.ROOT)
        require(normalized in WALLPAPERS) {
            "Unknown PC box wallpaper '$wallpaper'; expected one of $WALLPAPERS"
        }
        return withMap(boxes + (index to get(index).copy(wallpaper = normalized)))
    }

    override fun equals(other: Any?): Boolean = other is PcBoxes && other.boxes == boxes

    override fun hashCode(): Int = boxes.hashCode()

    companion object {
        const val BOX_COUNT = 30
        const val MAX_NAME_LENGTH = 32

        val WALLPAPERS: Set<String> = setOf(
            "default", "forest", "desert", "jungle", "water", "cave", "mountain", "city",
            "night", "swamp", "snow", "volcano", "underwater", "sky", "beach", "ruins",
            "temple", "flower", "autumn", "winter", "spring", "summer", "stars", "moon",
            "sun", "party",
        )

        private val DEFAULT: PcBoxes = PcBoxes(
            (0 until BOX_COUNT).associateWith { index ->
                PcBox("Box ${index + 1}", "default")
            }
        )

        /** A fresh default instance: [revision] is mutable, so it must not be shared. */
        fun defaults(): PcBoxes = PcBoxes(DEFAULT.boxes)

        fun of(boxes: Map<Int, PcBox>): PcBoxes {
            require(boxes.keys.all { it in 0 until BOX_COUNT }) {
                "PC box indexes ${boxes.keys.filter { it !in 0 until BOX_COUNT }} outside 0 until $BOX_COUNT"
            }
            val merged = (0 until BOX_COUNT).associateWith { index -> boxes[index] ?: DEFAULT.get(index) }
            merged.values.forEach { box ->
                require(box.name.isNotBlank()) { "PC box name must not be blank" }
                require(box.wallpaper in WALLPAPERS) { "Unknown PC box wallpaper '${box.wallpaper}'" }
            }
            return PcBoxes(merged)
        }

        fun encode(boxes: PcBoxes): JsonObject {
            val changed = JsonArray()
            for ((index, box) in boxes.all()) {
                val default = DEFAULT.get(index)
                if (box == default) continue
                changed.add(JsonObject().apply {
                    addProperty("index", index)
                    addProperty("name", box.name)
                    addProperty("wallpaper", box.wallpaper)
                })
            }
            return JsonObject().apply { add("boxes", changed) }
        }

        fun decode(json: JsonObject): PcBoxes {
            val array = json.get("boxes")?.takeIf { it.isJsonArray }?.asJsonArray ?: return defaults()
            val boxes = mutableMapOf<Int, PcBox>()
            for (element in array) {
                require(element.isJsonObject) { "PC box entry must be an object" }
                val box = element.asJsonObject
                val index = box.get("index")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt
                    ?: throw IllegalArgumentException("PC box entry is missing 'index'")
                val name = box.get("name")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                    ?: throw IllegalArgumentException("PC box $index is missing 'name'")
                val wallpaper = box.get("wallpaper")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                    ?: "default"
                boxes[index] = PcBox(name, wallpaper.lowercase(Locale.ROOT))
            }
            return of(boxes)
        }
    }
}
