/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Reader for old binary NBT (.dat/.nbt) Cobblemon stores. The decoded
 * compound is returned as the same JSON tree the SNBT/JSON importers use.
 */
package com.cobblemon.paper.engine.data

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

object LegacyBinaryNbt {
    private const val TAG_END = 0
    private const val TAG_BYTE = 1
    private const val TAG_SHORT = 2
    private const val TAG_INT = 3
    private const val TAG_LONG = 4
    private const val TAG_FLOAT = 5
    private const val TAG_DOUBLE = 6
    private const val TAG_BYTE_ARRAY = 7
    private const val TAG_STRING = 8
    private const val TAG_LIST = 9
    private const val TAG_COMPOUND = 10
    private const val TAG_INT_ARRAY = 11
    private const val TAG_LONG_ARRAY = 12

    /** Reads gzip-compressed or raw binary NBT into a JSON object. */
    fun readObject(bytes: ByteArray): JsonObject {
        require(bytes.isNotEmpty()) { "empty binary NBT" }
        val gzip = bytes.size >= 2 &&
            bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        val stream = if (gzip) {
            GZIPInputStream(ByteArrayInputStream(bytes))
        } else {
            ByteArrayInputStream(bytes)
        }
        stream.use { raw ->
            val input = DataInputStream(raw)
            val type = input.readUnsignedByte()
            if (type != TAG_COMPOUND) {
                throw IllegalArgumentException("binary NBT root is not a compound (tag $type)")
            }
            val name = readString(input)
            val value = readPayload(input, type)
            return value as? JsonObject
                ?: throw IllegalArgumentException("binary NBT root '$name' is not a compound")
        }
    }

    private fun readPayload(input: DataInputStream, type: Int): JsonElement = when (type) {
        TAG_END -> JsonNull.INSTANCE
        TAG_BYTE -> JsonPrimitive(input.readByte().toInt())
        TAG_SHORT -> JsonPrimitive(input.readShort().toInt())
        TAG_INT -> JsonPrimitive(input.readInt())
        TAG_LONG -> JsonPrimitive(input.readLong())
        TAG_FLOAT -> JsonPrimitive(input.readFloat())
        TAG_DOUBLE -> JsonPrimitive(input.readDouble())
        TAG_BYTE_ARRAY -> {
            val length = input.readInt()
            require(length in 0..MAX_ARRAY) { "binary NBT byte array length $length is invalid" }
            JsonArray().apply {
                repeat(length) { add(input.readByte().toInt()) }
            }
        }
        TAG_STRING -> JsonPrimitive(readString(input))
        TAG_LIST -> {
            val elementType = input.readUnsignedByte()
            val length = input.readInt()
            require(length in 0..MAX_LIST) { "binary NBT list length $length is invalid" }
            JsonArray().apply {
                repeat(length) { add(readPayload(input, elementType)) }
            }
        }
        TAG_COMPOUND -> {
            val obj = JsonObject()
            while (true) {
                val childType = input.readUnsignedByte()
                if (childType == TAG_END) break
                val childName = readString(input)
                obj.add(childName, readPayload(input, childType))
            }
            obj
        }
        TAG_INT_ARRAY -> {
            val length = input.readInt()
            require(length in 0..MAX_ARRAY) { "binary NBT int array length $length is invalid" }
            JsonArray().apply {
                repeat(length) { add(input.readInt()) }
            }
        }
        TAG_LONG_ARRAY -> {
            val length = input.readInt()
            require(length in 0..MAX_ARRAY) { "binary NBT long array length $length is invalid" }
            JsonArray().apply {
                repeat(length) { add(input.readLong()) }
            }
        }
        else -> throw IllegalArgumentException("unknown binary NBT tag $type")
    }

    private fun readString(input: DataInputStream): String {
        val length = input.readUnsignedShort()
        require(length <= MAX_STRING) { "binary NBT string length $length is invalid" }
        val bytes = ByteArray(length)
        input.readFully(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    private const val MAX_ARRAY = 1_000_000
    private const val MAX_LIST = 1_000_000
    private const val MAX_STRING = 65535
}
