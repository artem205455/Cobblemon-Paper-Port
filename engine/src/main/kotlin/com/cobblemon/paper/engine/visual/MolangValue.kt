/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 *
 * Runtime values and execution scope for the Kotlin MoLang engine. The
 * original mod uses the bedrockk MoLang library; this model provides the
 * same core value kinds (numbers, strings, arrays, objects and null) and
 * query/variable/context containers used by the original Pokémon behaviour
 * scripts, animations, posers and Snowstorm effects.
 */
package com.cobblemon.paper.engine.visual

import java.util.Random
import java.util.TreeMap

/** A value produced or consumed by the MoLang runtime. */
sealed interface MoValue {
    fun asNumber(): Double
    fun asString(): String
    fun asBoolean(): Boolean = asNumber() > 0.5
}

data class MoNumber(val value: Double) : MoValue {
    override fun asNumber(): Double = if (value.isNaN()) 0.0 else value

    override fun asString(): String {
        val number = asNumber()
        if (number.isFinite() &&
            number == kotlin.math.floor(number) &&
            kotlin.math.abs(number) < 1.0E15
        ) {
            return number.toLong().toString()
        }
        return number.toString()
    }
}

data class MoString(val value: String) : MoValue {
    override fun asNumber(): Double = value.trim().toDoubleOrNull() ?: 0.0

    override fun asString(): String = value

    override fun asBoolean(): Boolean {
        val trimmed = value.trim()
        if (trimmed.equals("true", ignoreCase = true)) return true
        if (trimmed.equals("false", ignoreCase = true)) return false
        return (trimmed.toDoubleOrNull() ?: 0.0) > 0.5
    }
}

object MoNull : MoValue {
    override fun asNumber(): Double = 0.0
    override fun asString(): String = ""
    override fun asBoolean(): Boolean = false
}

/** Dense MoLang array; numeric keys are kept in ascending order. */
class MoArray(initial: Map<Int, MoValue> = emptyMap()) : MoValue {
    private val items = TreeMap<Int, MoValue>()
    private val initialValues = initial

    init {
        items.putAll(initialValues)
    }

    fun size(): Int = items.size

    fun get(index: Int): MoValue = items[index] ?: MoNumber(0.0)

    fun getByKey(key: String): MoValue {
        val index = key.trim().toIntOrNull() ?: return MoNumber(0.0)
        return get(index)
    }

    fun set(index: Int, value: MoValue) {
        items[index] = value
    }

    fun setByKey(key: String, value: MoValue) {
        val index = key.trim().toIntOrNull() ?: return
        set(index, value)
    }

    fun append(value: MoValue) {
        var index = if (items.isEmpty()) 0 else items.lastKey() + 1
        while (items.containsKey(index)) index++
        items[index] = value
    }

    /** Original `insert` shifts every element at or after [index] up by one. */
    fun insert(index: Int, value: MoValue) {
        val shifted = TreeMap<Int, MoValue>()
        for ((key, item) in items) {
            if (key >= index) shifted[key + 1] = item else shifted[key] = item
        }
        shifted[index] = value
        items.clear()
        items.putAll(shifted)
    }

    /** Original `delete` removes the entry and re-indexes the array densely. */
    fun delete(index: Int) {
        if (!items.containsKey(index)) return
        val remaining = items.entries.filter { it.key != index }.map { it.value }
        items.clear()
        remaining.forEachIndexed { newIndex, value -> items[newIndex] = value }
    }

    fun valuesInOrder(): List<MoValue> = items.values.toList()

    override fun asNumber(): Double = 0.0

    override fun asString(): String =
        items.values.joinToString(prefix = "[", postfix = "]", separator = ", ") { it.asString() }

    override fun asBoolean(): Boolean = items.isNotEmpty()
}

/** A MoObject value: `members` are readable/writable values, `methods` are host functions. */
class MoObject(initialMembers: Map<String, MoValue> = emptyMap()) : MoValue {
    val members: MutableMap<String, MoValue> = linkedMapOf<String, MoValue>().apply { putAll(initialMembers) }
    val methods: MutableMap<String, MolangFunction> = linkedMapOf()

    fun property(name: String, value: MoValue): MoObject {
        members[name] = value
        return this
    }

    fun method(name: String, function: MolangFunction): MoObject {
        methods[name] = function
        return this
    }

    override fun asNumber(): Double = 0.0
    override fun asString(): String = "MoObject"
    override fun asBoolean(): Boolean = members.isNotEmpty() || methods.isNotEmpty()
}

typealias MolangFunction = (args: List<MoValue>, scope: MolangScope) -> MoValue

/**
 * One MoLang execution scope. `query`/`q`, `context`/`c`, `variable`/`v` and
 * `temp`/`t` follow the original Bedrock MoLang separation:
 *  - `query`/`q` is the read-only host query object (Entity, Pokemon, ...)
 *  - `context`/`c` is the host context object (script arguments)
 *  - `variable`/`v` persists between evaluations in the same workflow
 *  - `temp`/`t` is cleared between scripts but used as scratch space in a script
 */
class MolangScope(
    var query: MoValue = MoObject(),
    var context: MoValue = MoObject(),
    val variables: MutableMap<String, MoValue> = linkedMapOf(),
    val temp: MutableMap<String, MoValue> = linkedMapOf(),
    var random: Random? = null,
    val functions: MutableMap<String, MolangFunction> = linkedMapOf(),
    var scriptRunner: ((String, List<MoValue>, MolangScope) -> MoValue?)? = null,
    var expressionRunner: ((String, MolangScope) -> MoValue?)? = null,
    var soundPlayer: ((String, Double, Double) -> Unit)? = null,
    var logger: ((String) -> Unit)? = null,
    /**
     * Compatibility bridge for the existing flat `Map<String, Double>` API
     * (animations, Snowstorm effects and previously ported behaviour code).
     */
    var legacyVariables: MutableMap<String, Double>? = null,
    var maxOperations: Int = 200_000,
    var maxLoopIterations: Int = 10_000,
    var maxRecursion: Int = 64,
) {
    internal var operations: Int = 0
    internal var recursion: Int = 0

    fun resetLimits() {
        operations = 0
        recursion = 0
    }

    /**
     * Creates a child scope with extra local variables while sharing the same
     * query, context, functions, random source and legacy compatibility map.
     */
    fun derive(extra: Map<String, MoValue> = emptyMap()): MolangScope {
        val legacy = legacyVariables?.let { current ->
            LinkedHashMap(current).apply {
                extra.forEach { (key, value) -> put(key, value.asNumber()) }
            }
        }
        return MolangScope(
            query = query,
            context = context,
            variables = LinkedHashMap(variables).apply { putAll(extra) },
            temp = LinkedHashMap(temp),
            random = random,
            functions = functions,
            scriptRunner = scriptRunner,
            expressionRunner = expressionRunner,
            soundPlayer = soundPlayer,
            logger = logger,
            legacyVariables = legacy,
            maxOperations = maxOperations,
            maxLoopIterations = maxLoopIterations,
            maxRecursion = maxRecursion,
        )
    }

    companion object {
        fun legacy(variables: Map<String, Double>, random: Random? = null): MolangScope =
            MolangScope(random = random, legacyVariables = LinkedHashMap(variables))

        fun legacyMutable(variables: MutableMap<String, Double>, random: Random? = null): MolangScope =
            MolangScope(random = random, legacyVariables = variables)
    }
}
