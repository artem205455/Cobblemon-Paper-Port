/*
 * Copyright (C) 2023 Cobblemon Contributors
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */
package com.cobblemon.paper.engine.visual

import com.cobblemon.paper.engine.behaviour.MolangScripts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.truncate

/**
 * Full Kotlin MoLang runtime for the original Cobblemon Bedrock scripts,
 * animations, posers and Snowstorm particle effects.
 *
 * The legacy flat `Map<String, Double>` API used by animations and Snowstorm
 * is preserved and bridged into the same interpreter. New behaviour and
 * script code can pass a [MolangScope] with a query object (`q`/`query`),
 * context (`c`/`context`), variables (`v`/`variable`) and temporaries
 * (`t`/`temp`) to execute the original `.molang` files without translation.
 */
object Molang {
    const val MAX_PARSE_DEPTH = 128
    private const val EPSILON = 1e-12

    // ---------------------------------------------------------------------
    // Public API
    // ---------------------------------------------------------------------

    /** Evaluates a single MoLang expression with a rich runtime scope. */
    fun evaluate(expression: String, scope: MolangScope): MoValue {
        if (expression.isBlank()) return MoNumber(0.0)
        scope.resetLimits()
        return evaluateSource(expression, scope)
    }

    /** Executes a MoLang script (statements, loops, returns) with a rich scope. */
    fun executeScript(script: String?, scope: MolangScope): MoValue {
        if (script.isNullOrBlank()) return MoNumber(0.0)
        scope.resetLimits()
        return evaluateSource(script, scope)
    }

    /**
     * Executes a nested script (for example from `run_script` or `run_molang`)
     * without resetting the caller's operation and recursion limits.
     */
    fun executeNested(script: String?, scope: MolangScope): MoValue {
        if (script.isNullOrBlank()) return MoNumber(0.0)
        return evaluateSource(script, scope)
    }

    /** Compatibility entry point for the original numeric evaluator. */
    fun eval(expression: String, scope: MolangScope): Double =
        evaluate(expression, scope).asNumber()

    fun eval(
        expression: String,
        variables: Map<String, Double> = emptyMap(),
        random: Random? = null,
    ): Double = eval(expression, MolangScope.legacy(variables, random))

    fun tryEval(expression: String?, scope: MolangScope): Double = try {
        if (expression.isNullOrBlank()) 0.0 else eval(expression, scope)
    } catch (_: RuntimeException) {
        0.0
    }

    fun tryEval(
        expression: String?,
        variables: Map<String, Double> = emptyMap(),
        random: Random? = null,
    ): Double = tryEval(expression, MolangScope.legacy(variables, random))

    fun boolean(expression: String, scope: MolangScope): Boolean =
        eval(expression, scope) > 0.5

    fun boolean(
        expression: String,
        variables: Map<String, Double> = emptyMap(),
        random: Random? = null,
    ): Boolean = boolean(expression, MolangScope.legacy(variables, random))

    fun execute(script: String?, scope: MolangScope): MoValue =
        executeScript(script, scope)

    fun execute(
        statements: String?,
        variables: MutableMap<String, Double>,
        random: Random? = null,
    ) {
        if (statements.isNullOrBlank()) return
        executeScript(statements, MolangScope.legacyMutable(variables, random))
    }

    // ---------------------------------------------------------------------
    // Execution
    // ---------------------------------------------------------------------

    private fun evaluateSource(source: String, scope: MolangScope): MoValue {
        val program = Parser(tokenize(source)).parseProgram()
        val result = try {
            program.eval(scope)
        } catch (signal: ReturnSignal) {
            signal.value
        } catch (_: BreakSignal) {
            MoNumber(0.0)
        } catch (_: ContinueSignal) {
            MoNumber(0.0)
        }
        return normalize(result)
    }

    private fun normalize(value: MoValue): MoValue {
        if (value !is MoNumber) return value
        val number = value.value
        return if (number.isNaN()) MoNumber(0.0) else if (number == 0.0) MoNumber(0.0) else MoNumber(number)
    }

    private fun evaluateBinary(
        operator: String,
        left: Expr,
        right: Expr,
        scope: MolangScope,
    ): MoValue = when (operator) {
        "&&" -> {
            if (!left.eval(scope).asBoolean()) {
                MoNumber(0.0)
            } else {
                MoNumber(if (right.eval(scope).asBoolean()) 1.0 else 0.0)
            }
        }
        "||" -> {
            if (left.eval(scope).asBoolean()) {
                MoNumber(1.0)
            } else {
                MoNumber(if (right.eval(scope).asBoolean()) 1.0 else 0.0)
            }
        }
        else -> {
            val a = left.eval(scope)
            val b = right.eval(scope)
            when (operator) {
                "+" -> addValues(a, b)
                "-" -> MoNumber(a.asNumber() - b.asNumber())
                "*" -> MoNumber(a.asNumber() * b.asNumber())
                "/" -> {
                    val divisor = b.asNumber()
                    MoNumber(if (abs(divisor) < EPSILON) 0.0 else a.asNumber() / divisor)
                }
                "%" -> {
                    val divisor = b.asNumber()
                    MoNumber(if (abs(divisor) < EPSILON) 0.0 else a.asNumber() % divisor)
                }
                "==" -> MoNumber(if (valuesEqual(a, b)) 1.0 else 0.0)
                "!=" -> MoNumber(if (!valuesEqual(a, b)) 1.0 else 0.0)
                "<" -> MoNumber(if (compareValues(a, b) < 0) 1.0 else 0.0)
                "<=" -> MoNumber(if (compareValues(a, b) <= 0) 1.0 else 0.0)
                ">" -> MoNumber(if (compareValues(a, b) > 0) 1.0 else 0.0)
                ">=" -> MoNumber(if (compareValues(a, b) >= 0) 1.0 else 0.0)
                else -> MoNumber(0.0)
            }
        }
    }

    private fun addValues(a: MoValue, b: MoValue): MoValue =
        if (a is MoString || b is MoString) MoString(a.asString() + b.asString()) else MoNumber(a.asNumber() + b.asNumber())

    private fun valuesEqual(a: MoValue, b: MoValue): Boolean = when {
        a is MoString && b is MoString -> a.value == b.value
        a is MoString || b is MoString -> a.asString() == b.asString()
        a is MoNumber && b is MoNumber -> a.asNumber() == b.asNumber()
        a is MoArray && b is MoArray -> a === b
        a is MoObject && b is MoObject -> a === b
        (a is MoNull || a is MoNumber) && (b is MoNull || b is MoNumber) -> a.asNumber() == b.asNumber()
        else -> a === b
    }

    private fun compareValues(a: MoValue, b: MoValue): Int =
        if (a is MoString && b is MoString) {
            a.value.compareTo(b.value)
        } else {
            a.asNumber().compareTo(b.asNumber())
        }

    // ---------------------------------------------------------------------
    // Identifier / member / call resolution
    // ---------------------------------------------------------------------

    private fun prefixOf(name: String): Pair<Prefix, String>? {
        val lower = name.lowercase(Locale.ROOT)
        val prefixes = arrayOf(
            Triple("query.", Prefix.QUERY, 6),
            Triple("q.", Prefix.QUERY, 2),
            Triple("variable.", Prefix.VARIABLES, 9),
            Triple("v.", Prefix.VARIABLES, 2),
            Triple("temp.", Prefix.TEMP, 5),
            Triple("t.", Prefix.TEMP, 2),
            Triple("context.", Prefix.CONTEXT, 8),
            Triple("c.", Prefix.CONTEXT, 2),
        )
        for ((prefix, kind, length) in prefixes) {
            if (lower.startsWith(prefix)) {
                return kind to name.substring(length)
            }
        }
        return null
    }

    private enum class Prefix {
        QUERY, VARIABLES, TEMP, CONTEXT,
    }

    private fun aliasNames(name: String): List<String> {
        val result = mutableListOf<String>()
        val lower = name.lowercase(Locale.ROOT)
        val groups = listOf(
            "q." to "query.",
            "query." to "q.",
            "v." to "variable.",
            "variable." to "v.",
            "t." to "temp.",
            "temp." to "t.",
            "c." to "context.",
            "context." to "c.",
        )
        for ((prefix, alternative) in groups) {
            if (lower.startsWith(prefix)) {
                val rest = name.substring(prefix.length)
                result.add(alternative + rest)
                if (rest.isNotEmpty()) result.add(rest)
                break
            }
        }
        return result
    }

    private fun legacyLookup(legacy: MutableMap<String, Double>, name: String): Double? {
        legacy[name]?.let { return it }
        for (alias in aliasNames(name)) {
            legacy[alias]?.let { return it }
        }
        return null
    }

    private fun resolveIdentifier(rawName: String, scope: MolangScope): MoValue {
        val name = rawName.trim()
        if (name.isEmpty()) return MoNumber(0.0)
        val lower = name.lowercase(Locale.ROOT)
        when (lower) {
            "true" -> return MoNumber(1.0)
            "false" -> return MoNumber(0.0)
            "null" -> return MoNull
            "math.pi", "pi" -> return MoNumber(Math.PI)
            "math.e" -> return MoNumber(Math.E)
        }
        scope.legacyVariables?.let { legacy ->
            legacyLookup(legacy, name)?.let { return MoNumber(it) }
        }
        val prefix = prefixOf(name)
        if (prefix != null) {
            val kind = prefix.first
            val rest = prefix.second
            return when (kind) {
                Prefix.QUERY -> resolvePath(scope.query, rest, scope, allowMethodCall = true) ?: MoNumber(0.0)
                Prefix.VARIABLES -> resolveFromStore(scope.variables, rest, scope)
                Prefix.TEMP -> resolveFromStore(scope.temp, rest, scope)
                Prefix.CONTEXT -> resolvePath(scope.context, rest, scope, allowMethodCall = true) ?: MoNumber(0.0)
            }
        }
        scope.variables[name]?.let { return it }
        scope.temp[name]?.let { return it }
        resolvePath(scope.query, name, scope, allowMethodCall = true)?.let { return it }
        return MoNumber(0.0)
    }

    private fun resolveFromStore(
        store: MutableMap<String, MoValue>,
        rest: String,
        scope: MolangScope,
    ): MoValue {
        if (rest.indexOf('.') < 0) return store[rest] ?: MoNumber(0.0)
        return resolveStorePath(store, rest, scope) ?: MoNumber(0.0)
    }

    private fun resolveStorePath(
        store: MutableMap<String, MoValue>,
        path: String,
        scope: MolangScope,
    ): MoValue? {
        val dot = path.indexOf('.')
        if (dot < 0) return store[path]
        val head = store[path.substring(0, dot)] ?: return null
        return resolvePath(head, path.substring(dot + 1), scope, allowMethodCall = true)
    }

    private fun resolvePath(
        root: MoValue,
        path: String,
        scope: MolangScope,
        allowMethodCall: Boolean,
    ): MoValue? {
        if (path.isEmpty()) return root
        var current: MoValue = root
        for (part in path.split('.')) {
            if (part.isEmpty()) continue
            current = when (current) {
                is MoObject -> getObjectMember(current, part, scope, allowMethodCall) ?: return null
                is MoArray -> current.getByKey(part)
                else -> return null
            }
        }
        return current
    }

    private fun getObjectMember(
        obj: MoObject,
        name: String,
        scope: MolangScope,
        allowMethodCall: Boolean,
    ): MoValue? {
        obj.members[name]?.let { return it }
        if (!allowMethodCall) return null
        val method = obj.methods[name] ?: return null
        return method(emptyList(), scope)
    }

    private fun writeStorePath(
        store: MutableMap<String, MoValue>,
        path: String,
        value: MoValue,
        scope: MolangScope,
    ) {
        val dot = path.indexOf('.')
        if (dot < 0) {
            store[path] = value
            return
        }
        val head = store[path.substring(0, dot)] ?: return
        val tail = path.substring(dot + 1)
        val lastDot = tail.lastIndexOf('.')
        if (lastDot < 0) {
            if (head is MoObject) head.members[tail] = value
        } else {
            val parent = resolvePath(head, tail.substring(0, lastDot), scope, allowMethodCall = true)
            if (parent is MoObject) parent.members[tail.substring(lastDot + 1)] = value
        }
    }

    private fun writeIdentifier(rawName: String, value: MoValue, scope: MolangScope) {
        val name = rawName.trim()
        if (name.isEmpty()) return
        val prefix = prefixOf(name)
        if (prefix != null) {
            val kind = prefix.first
            val rest = prefix.second
            when (kind) {
                Prefix.QUERY -> {
                    scope.legacyVariables?.set(name, value.asNumber())
                    val dot = rest.lastIndexOf('.')
                    if (dot > 0) {
                        val parent = resolvePath(scope.query, rest.substring(0, dot), scope, allowMethodCall = true)
                        if (parent is MoObject) parent.members[rest.substring(dot + 1)] = value
                    } else if (scope.query is MoObject) {
                        (scope.query as MoObject).members[rest] = value
                    }
                }
                Prefix.VARIABLES -> {
                    val legacy = scope.legacyVariables
                    if (legacy != null) legacy[name] = value.asNumber() else writeStorePath(scope.variables, rest, value, scope)
                }
                Prefix.TEMP -> {
                    val legacy = scope.legacyVariables
                    if (legacy != null) legacy[name] = value.asNumber() else writeStorePath(scope.temp, rest, value, scope)
                }
                Prefix.CONTEXT -> {
                    val legacy = scope.legacyVariables
                    if (legacy != null) {
                        legacy[name] = value.asNumber()
                    } else if (scope.context is MoObject) {
                        val context = scope.context as MoObject
                        val dot = rest.lastIndexOf('.')
                        if (dot > 0) {
                            val parent = resolvePath(context, rest.substring(0, dot), scope, allowMethodCall = true)
                            if (parent is MoObject) parent.members[rest.substring(dot + 1)] = value
                        } else {
                            context.members[rest] = value
                        }
                    }
                }
            }
            return
        }
        val legacy = scope.legacyVariables
        if (legacy != null) legacy[name] = value.asNumber() else scope.variables[name] = value
    }

    private fun callIdentifier(rawName: String, args: List<MoValue>, scope: MolangScope): MoValue {
        val name = rawName.trim()
        if (name.isEmpty()) return MoNumber(0.0)
        val lower = name.lowercase(Locale.ROOT)
        scope.functions[name]?.let { return it(args, scope) }
        scope.functions[lower]?.let { return it(args, scope) }
        val short = lower.substringAfterLast('.')
        if (short != lower) scope.functions[short]?.let { return it(args, scope) }

        val prefix = prefixOf(name)
        if (prefix != null) {
            val kind = prefix.first
            val rest = prefix.second
            when (kind) {
                Prefix.QUERY -> {
                    val dot = rest.lastIndexOf('.')
                    if (dot > 0) {
                        val target = resolvePath(scope.query, rest.substring(0, dot), scope, allowMethodCall = true)
                        if (target is MoObject) {
                            target.methods[rest.substring(dot + 1)]?.let { return it(args, scope) }
                        }
                    }
                    val root = scope.query
                    if (root is MoObject) {
                        root.methods[rest]?.let { return it(args, scope) }
                    }
                    scope.legacyVariables?.let { legacy ->
                        legacyLookup(legacy, name)?.let { return MoNumber(it) }
                    }
                }
                Prefix.TEMP -> {
                    callStoreMethod(scope.temp, rest, args, scope)?.let { return it }
                    scope.legacyVariables?.let { legacy ->
                        legacyLookup(legacy, name)?.let { return MoNumber(it) }
                    }
                }
                Prefix.VARIABLES -> {
                    callStoreMethod(scope.variables, rest, args, scope)?.let { return it }
                    scope.legacyVariables?.let { legacy ->
                        legacyLookup(legacy, name)?.let { return MoNumber(it) }
                    }
                }
                Prefix.CONTEXT -> {
                    val dot = rest.lastIndexOf('.')
                    if (dot > 0) {
                        val target = resolvePath(scope.context, rest.substring(0, dot), scope, allowMethodCall = true)
                        if (target is MoObject) {
                            target.methods[rest.substring(dot + 1)]?.let { return it(args, scope) }
                        }
                    } else if (scope.context is MoObject) {
                        (scope.context as MoObject).methods[rest]?.let { return it(args, scope) }
                    }
                    scope.legacyVariables?.let { legacy ->
                        legacyLookup(legacy, name)?.let { return MoNumber(it) }
                    }
                }
            }
        } else {
            scope.legacyVariables?.let { legacy ->
                legacyLookup(legacy, name)?.let { return MoNumber(it) }
            }
        }
        builtinCall(name, args, scope)?.let { return it }
        return MoNumber(0.0)
    }

    private fun callStoreMethod(
        store: MutableMap<String, MoValue>,
        rest: String,
        args: List<MoValue>,
        scope: MolangScope,
    ): MoValue? {
        val dot = rest.lastIndexOf('.')
        if (dot < 0) {
            val value = store[rest] ?: return null
            if (value is MoObject) return value.methods[rest]?.invoke(args, scope)
            return null
        }
        val target = resolveStorePath(store, rest.substring(0, dot), scope) ?: return null
        if (target is MoObject) return target.methods[rest.substring(dot + 1)]?.invoke(args, scope)
        return null
    }

    private fun writeTarget(target: Expr, value: MoValue, scope: MolangScope) {
        when (target) {
            is IdentifierExpr -> writeIdentifier(target.name, value, scope)
            is MemberExpr -> {
                val parent = target.target.eval(scope)
                if (parent is MoObject) parent.members[target.name] = value
            }
            is IndexExpr -> {
                val parent = target.target.eval(scope)
                val key = target.index.eval(scope)
                when (parent) {
                    is MoArray -> parent.setByKey(key.asString(), value)
                    is MoObject -> parent.members[key.asString()] = value
                    else -> {}
                }
            }
            else -> {}
        }
    }

    // ---------------------------------------------------------------------
    // Standard library
    // ---------------------------------------------------------------------

    private fun builtinCall(rawName: String, args: List<MoValue>, scope: MolangScope): MoValue? {
        val lower = rawName.trim().lowercase(Locale.ROOT)
        val name = lower.substringAfterLast('.')
        fun arg(index: Int): Double = args.getOrElse(index) { MoNumber(0.0) }.asNumber()
        fun str(index: Int): String = args.getOrElse(index) { MoString("") }.asString()

        return when (name) {
            // math
            "sin" -> MoNumber(sin(Math.toRadians(arg(0))))
            "cos" -> MoNumber(cos(Math.toRadians(arg(0))))
            "tan" -> MoNumber(tan(Math.toRadians(arg(0))))
            "asin" -> MoNumber(Math.toDegrees(asin(arg(0).coerceIn(-1.0, 1.0))))
            "acos" -> MoNumber(Math.toDegrees(acos(arg(0).coerceIn(-1.0, 1.0))))
            "atan" -> MoNumber(Math.toDegrees(atan(arg(0))))
            "atan2" -> MoNumber(Math.toDegrees(atan2(arg(0), arg(1))))
            "abs" -> MoNumber(abs(arg(0)))
            "floor" -> MoNumber(floor(arg(0)))
            "ceil" -> MoNumber(ceil(arg(0)))
            "round" -> MoNumber(round(arg(0)))
            "trunc" -> MoNumber(truncate(arg(0)))
            "sqrt" -> MoNumber(sqrt(max(0.0, arg(0))))
            "pow" -> MoNumber(arg(0).pow(arg(1)))
            "exp" -> MoNumber(exp(arg(0)))
            "ln" -> MoNumber(ln(max(EPSILON, arg(0))))
            "log" -> if (args.size >= 2) MoNumber(log(arg(0), arg(1))) else MoNumber(kotlin.math.log10(max(EPSILON, arg(0))))
            "min" -> MoNumber(args.minOfOrNull { it.asNumber() } ?: 0.0)
            "max" -> MoNumber(args.maxOfOrNull { it.asNumber() } ?: 0.0)
            "clamp" -> MoNumber(min(max(arg(0), arg(1)), arg(2)))
            "lerp" -> MoNumber(arg(0) + (arg(1) - arg(0)) * arg(2))
            "mod" -> MoNumber(if (abs(arg(1)) < EPSILON) 0.0 else arg(0) % arg(1))
            "lerprotate" -> {
                val t = arg(2)
                val delta = ((arg(1) - arg(0) + 540.0) % 360.0) - 180.0
                MoNumber(arg(0) + delta * t)
            }
            "hermite_blend" -> {
                val t = arg(0).coerceIn(0.0, 1.0)
                MoNumber(t * t * (3.0 - 2.0 * t))
            }
            "sign" -> MoNumber(
                when {
                    arg(0) > 0 -> 1.0
                    arg(0) < 0 -> -1.0
                    else -> 0.0
                },
            )
            "random" -> randomValue(args, scope.random)
            "random_integer" -> {
                val first = arg(0)
                val second = if (args.size >= 2) arg(1) else first
                val low = floor(min(first, second)).toInt()
                val high = floor(max(first, second)).toInt()
                val source = scope.random
                MoNumber(
                    if (source == null || high <= low) low.toDouble()
                    else (low + source.nextInt(high - low + 1)).toDouble(),
                )
            }
            "die_roll" -> MoNumber(floor(arg(0)).coerceAtLeast(0.0))
            "die_roll_integer" -> MoNumber(floor(arg(0)).coerceAtLeast(0.0))

            // arrays
            "array" -> {
                val array = MoArray()
                args.forEachIndexed { index, value -> array.set(index, value) }
                array
            }
            "append" -> {
                val array = args.getOrNull(0) as? MoArray ?: return args.getOrNull(0)
                args.getOrNull(1)?.let { array.append(it) }
                array
            }
            "insert" -> {
                val array = args.getOrNull(0) as? MoArray ?: return args.getOrNull(0)
                val index = floor(arg(1)).toInt()
                val value = args.getOrNull(2) ?: MoNumber(0.0)
                array.insert(index.coerceAtLeast(0), value)
                array
            }
            "delete" -> {
                val array = args.getOrNull(0) as? MoArray ?: return args.getOrNull(0)
                array.delete(floor(arg(1)).toInt())
                array
            }
            "length" -> MoNumber(
                when (val value = args.getOrNull(0)) {
                    is MoArray -> value.size().toDouble()
                    is MoString -> value.value.length.toDouble()
                    is MoObject -> value.members.size.toDouble()
                    is MoNumber -> value.asNumber()
                    else -> 0.0
                },
            )

            // strings
            "replace" -> MoString(str(0).replace(str(1), str(2)))
            "is_included" -> MoNumber(if (str(0).contains(str(1))) 1.0 else 0.0)
            "to_lower" -> MoString(str(0).lowercase(Locale.ROOT))
            "to_upper" -> MoString(str(0).uppercase(Locale.ROOT))
            "string_length" -> MoNumber(str(0).length.toDouble())
            "split_string" -> {
                val parts = str(0).split(str(1))
                val array = MoArray()
                parts.forEachIndexed { index, part -> array.set(index, MoString(part)) }
                array
            }
            "is_blank" -> {
                val value = args.getOrNull(0) ?: MoNumber(0.0)
                val blank = when (value) {
                    is MoString -> value.value.isBlank() || value.value.toDoubleOrNull() == 0.0
                    is MoNumber -> value.asNumber() == 0.0
                    else -> false
                }
                MoNumber(if (blank) 1.0 else 0.0)
            }
            "is_int" -> MoNumber(if (args.firstOrNull()?.asString()?.toIntOrNull() != null) 1.0 else 0.0)
            "is_number" -> MoNumber(if (args.firstOrNull()?.asString()?.toDoubleOrNull() != null) 1.0 else 0.0)
            "to_number" -> MoNumber(str(0).toDoubleOrNull() ?: 0.0)
            "to_int" -> MoNumber((str(0).toIntOrNull() ?: 0).toDouble())
            "to_string" -> MoString(args.getOrNull(0)?.asString() ?: "")

            // variables / objects
            "print" -> {
                val message = args.firstOrNull()?.asString() ?: ""
                scope.logger?.invoke(message)
                MoNumber(0.0)
            }
            "get_variable" -> {
                val structure = args.getOrNull(0) as? MoObject ?: return MoNumber(0.0)
                structure.members[str(1)] ?: MoNumber(0.0)
            }
            "set_variable" -> {
                val structure = args.getOrNull(0) as? MoObject ?: return MoNumber(0.0)
                val value = args.getOrNull(2) ?: MoNumber(0.0)
                structure.members[str(1)] = value
                value
            }
            "delete_variable" -> {
                (args.getOrNull(0) as? MoObject)?.members?.remove(str(1))
                MoNumber(1.0)
            }
            "delete_variables" -> {
                (args.getOrNull(0) as? MoObject)?.members?.clear()
                MoNumber(1.0)
            }
            "set_query" -> {
                val queryName = str(0)
                val value = args.getOrNull(1) ?: MoNumber(0.0)
                val query = scope.query
                if (query is MoObject) query.members[queryName] = value
                value
            }

            // scripts / timing / dates
            "run_script" -> runScript(str(0), args.drop(1), scope)
            "run_molang" -> runMoLang(str(0), scope)
            "system_time_millis" -> MoNumber(System.currentTimeMillis().toDouble())
            "date_local_time" -> MoString(formatDate(System.currentTimeMillis()))
            "date_of" -> MoString(formatDate(arg(0).toLong()))
            "date_is_after" -> {
                val format = SimpleDateFormat("dd/MM/yyyy", Locale.ROOT)
                val a = try {
                    format.parse(str(0)) ?: throw MolangException("Cannot parse date ${str(0)}")
                } catch (_: Exception) {
                    throw MolangException("Cannot parse date ${str(0)}")
                }
                val b = try {
                    format.parse(str(1)) ?: throw MolangException("Cannot parse date ${str(1)}")
                } catch (_: Exception) {
                    throw MolangException("Cannot parse date ${str(1)}")
                }
                MoNumber(if (a.after(b)) 1.0 else 0.0)
            }

            // Cobblemon query helpers
            "sound" -> {
                val path = str(0)
                val volume = if (args.size >= 2) arg(1) else 1.0
                val pitch = if (args.size >= 3) arg(2) else 1.0
                val player = scope.soundPlayer
                if (player != null) {
                    player(path, volume, pitch)
                    MoNumber(1.0)
                } else {
                    MoNumber(0.0)
                }
            }
            "curve" -> MoObject().property("name", MoString(str(0)))
            "create_pickup_item" -> createPickupItem(args)
            "create_itemstack" -> MoObject()
                .property("item", MoString(str(0)))
                .property("count", MoNumber(if (args.size >= 2) arg(1) else 1.0))
            "create_simple_party_provider" -> MoObject()
            "file" -> MoObject()
            "get_move_from_id" -> MoNumber(0.0)
            else -> null
        }
    }

    private fun randomValue(args: List<MoValue>, random: Random?): MoValue {
        if (args.size >= 2) {
            val low = min(args[0].asNumber(), args[1].asNumber())
            val high = max(args[0].asNumber(), args[1].asNumber())
            if (random == null) return MoNumber(low)
            return MoNumber(low + random.nextDouble() * (high - low))
        }
        if (args.size == 1) {
            val bound = args[0].asNumber()
            return if (random == null) MoNumber(0.0) else MoNumber(random.nextDouble() * bound)
        }
        return if (random == null) MoNumber(0.0) else MoNumber(random.nextDouble())
    }

    private fun createPickupItem(args: List<MoValue>): MoValue {
        val selector = args.getOrNull(0)?.asString() ?: ""
        val priority = args.getOrNull(1)?.asNumber()?.toInt() ?: 0
        val pickup = MoObject()
        when {
            selector.isBlank() -> pickup.property("condition", MoString("true"))
            selector.startsWith("#") -> pickup.property("tag", MoString(selector.removePrefix("#")))
            selector.contains(":") -> pickup.property("item", MoString(selector))
            else -> pickup.property("condition", MoString(selector))
        }
        pickup
            .property("pickup_priority", MoNumber(priority.toDouble()))
            .property("fullness_value", MoNumber(0.0))
            .method("set_item") { callArgs, _ ->
                pickup.members["item"] = MoString(callArgs.getOrNull(0)?.asString() ?: "")
                pickup.members.remove("tag")
                pickup.members.remove("condition")
                pickup
            }
            .method("set_tag") { callArgs, _ ->
                pickup.members["tag"] = MoString(callArgs.getOrNull(0)?.asString() ?: "")
                pickup.members.remove("item")
                pickup.members.remove("condition")
                pickup
            }
            .method("set_condition") { callArgs, _ ->
                pickup.members["condition"] = MoString(callArgs.getOrNull(0)?.asString() ?: "")
                pickup.members.remove("item")
                pickup.members.remove("tag")
                pickup
            }
            .method("set_pickup_priority") { callArgs, _ ->
                pickup.members["pickup_priority"] = MoNumber((callArgs.getOrNull(0)?.asNumber() ?: 0.0))
                pickup
            }
            .method("set_fullness_value") { callArgs, _ ->
                pickup.members["fullness_value"] = MoNumber((callArgs.getOrNull(0)?.asNumber() ?: 0.0))
                pickup
            }
            .method("set_return_item") { callArgs, _ ->
                pickup.members["return_item"] = MoString(callArgs.getOrNull(0)?.asString() ?: "")
                pickup
            }
            .method("set_on_use_effect") { callArgs, _ ->
                pickup.members["on_use_effect"] = MoString(callArgs.getOrNull(0)?.asString() ?: "")
                pickup
            }
        return pickup
    }

    private fun runScript(path: String, args: List<MoValue>, scope: MolangScope): MoValue {
        if (path.isBlank()) return MoNumber(0.0)
        scope.recursion++
        if (scope.recursion > scope.maxRecursion) {
            scope.recursion--
            throw MolangException("MoLang script recursion limit exceeded")
        }
        return try {
            val result = scope.scriptRunner?.invoke(path, args, scope)
                ?: MolangScripts.execute(path, args, scope)
            result ?: MoNumber(0.0)
        } finally {
            scope.recursion--
        }
    }

    private fun runMoLang(source: String, scope: MolangScope): MoValue {
        if (source.isBlank()) return MoNumber(0.0)
        scope.recursion++
        if (scope.recursion > scope.maxRecursion) {
            scope.recursion--
            throw MolangException("MoLang recursion limit exceeded")
        }
        return try {
            scope.expressionRunner?.invoke(source, scope) ?: evaluateSource(source, scope)
        } catch (_: RuntimeException) {
            MoNumber(0.0)
        } finally {
            scope.recursion--
        }
    }

    private fun formatDate(millis: Long): String =
        SimpleDateFormat("dd/MM/yyyy", Locale.ROOT).format(Date(millis))

    // ---------------------------------------------------------------------
    // Lexer
    // ---------------------------------------------------------------------

    private enum class Kind {
        NUMBER, STRING, IDENT, OP, END,
    }

    private data class Token(val kind: Kind, val text: String, val number: Double = 0.0)

    private val TWO_CHARACTER_OPERATORS = setOf(
        "&&", "||", "==", "!=", "<=", ">=", "+=", "-=", "*=", "/=", "%=",
    )

    private fun tokenize(text: String): List<Token> {
        val result = mutableListOf<Token>()
        var index = 0
        var lineStart = true
        while (index < text.length) {
            val ch = text[index]
            if (ch == '\n' || ch == '\r') {
                index++
                lineStart = true
                continue
            }
            if (ch.isWhitespace()) {
                index++
                continue
            }
            if (ch == '/' && index + 1 < text.length && text[index + 1] == '/') {
                index += 2
                while (index < text.length && text[index] != '\n' && text[index] != '\r') index++
                continue
            }
            if (ch == '/' && index + 1 < text.length && text[index + 1] == '*') {
                index += 2
                while (index + 1 < text.length && !(text[index] == '*' && text[index + 1] == '/')) index++
                index = if (index + 1 < text.length) index + 2 else text.length
                continue
            }
            if (ch == '\'' && lineStart) {
                index++
                while (index < text.length && text[index] != '\n' && text[index] != '\r') index++
                continue
            }
            if (ch.isDigit() || (ch == '.' && index + 1 < text.length && text[index + 1].isDigit())) {
                val start = index
                index++
                while (index < text.length && (text[index].isDigit() || text[index] == '.')) index++
                if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
                    val exponentStart = index
                    index++
                    if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
                    var digits = 0
                    while (index < text.length && text[index].isDigit()) {
                        index++
                        digits++
                    }
                    if (digits == 0) index = exponentStart
                }
                val raw = text.substring(start, index)
                val number = raw.toDoubleOrNull() ?: throw MolangException("Invalid number '$raw'")
                result.add(Token(Kind.NUMBER, raw, number))
                lineStart = false
                continue
            }
            if (ch.isLetter() || ch == '_') {
                val start = index
                index++
                while (index < text.length &&
                    (text[index].isLetterOrDigit() || text[index] == '_' || text[index] == '.')
                ) {
                    index++
                }
                result.add(Token(Kind.IDENT, text.substring(start, index)))
                lineStart = false
                continue
            }
            if (ch == '\'' || ch == '"') {
                val quote = ch
                index++
                val builder = StringBuilder()
                while (index < text.length && text[index] != quote) {
                    if (text[index] == '\\' && index + 1 < text.length) {
                        val escaped = text[index + 1]
                        builder.append(
                            when (escaped) {
                                'n' -> '\n'
                                't' -> '\t'
                                'r' -> '\r'
                                '\\' -> '\\'
                                '\'' -> '\''
                                '"' -> '"'
                                else -> escaped
                            },
                        )
                        index += 2
                    } else {
                        builder.append(text[index])
                        index++
                    }
                }
                if (index >= text.length) throw MolangException("Unterminated string literal")
                index++
                result.add(Token(Kind.STRING, builder.toString()))
                lineStart = false
                continue
            }
            val two = if (index + 1 < text.length) text.substring(index, index + 2) else ""
            if (two in TWO_CHARACTER_OPERATORS) {
                result.add(Token(Kind.OP, two))
                index += 2
                lineStart = false
                continue
            }
            if (ch in "+-*/%()<>,?:!{}[]=.&|;") {
                result.add(Token(Kind.OP, ch.toString()))
                index++
                lineStart = false
                continue
            }
            throw MolangException("Unexpected character '$ch' in MoLang expression")
        }
        result.add(Token(Kind.END, "<end>"))
        return result
    }

    // ---------------------------------------------------------------------
    // Parser
    // ---------------------------------------------------------------------

    private class Parser(private val tokens: List<Token>) {
        private var index = 0
        private var nesting = 0

        fun parseProgram(): Program {
            val statements = mutableListOf<Expr>()
            while (true) {
                skipSemicolons()
                val token = peek()
                if (token.kind == Kind.END) break
                if (token.kind == Kind.OP && token.text == "}") {
                    advance()
                    continue
                }
                statements.add(statement())
            }
            return Program(statements)
        }

        private fun statement(): Expr {
            val token = peek()
            if (token.kind == Kind.IDENT && token.text.equals("loop", ignoreCase = true) && isOperator(peekAt(1), "(")) {
                return loopStatement()
            }
            if (token.kind == Kind.IDENT && token.text.equals("for_each", ignoreCase = true) && isOperator(peekAt(1), "(")) {
                return forEachStatement()
            }
            return assignment()
        }

        private fun loopStatement(): Expr {
            advance()
            expect("(")
            val count = assignment()
            expect(",")
            val body = assignment()
            expect(")")
            return LoopExpr(count, body)
        }

        private fun forEachStatement(): Expr {
            advance()
            expect("(")
            val variable = advance()
            if (variable.kind != Kind.IDENT) throw MolangException("for_each requires a variable name")
            expect(",")
            val array = assignment()
            expect(",")
            val body = assignment()
            expect(")")
            return ForEachExpr(variable.text, array, body)
        }

        private fun assignment(): Expr {
            val keyword = keywordExpression()
            if (keyword != null) return keyword
            val left = ternary()
            val token = peek()
            if (token.kind == Kind.OP && token.text in ASSIGNMENT_OPERATORS) {
                advance()
                val right = assignment()
                if (left !is IdentifierExpr && left !is MemberExpr && left !is IndexExpr) {
                    throw MolangException("Invalid MoLang assignment target")
                }
                return AssignExpr(left, token.text, right)
            }
            return left
        }

        private fun keywordExpression(): Expr? {
            val token = peek()
            if (token.kind != Kind.IDENT) return null
            when (token.text.lowercase(Locale.ROOT)) {
                "return" -> {
                    advance()
                    val next = peek()
                    if (next.kind == Kind.END || (next.kind == Kind.OP && next.text in STATEMENT_END_OPERATORS)) {
                        return ReturnExpr(null)
                    }
                    return ReturnExpr(assignment())
                }
                "break" -> {
                    advance()
                    return Molang.BreakExpr
                }
                "continue" -> {
                    advance()
                    return Molang.ContinueExpr
                }
            }
            return null
        }

        private fun ternary(): Expr {
            val condition = or()
            if (match("?")) {
                val whenTrue = assignment()
                if (match(":")) {
                    val whenFalse = assignment()
                    return TernaryExpr(condition, whenTrue, whenFalse)
                }
                return TernaryExpr(condition, whenTrue, LiteralExpr(MoNumber(0.0)))
            }
            return condition
        }

        private fun or(): Expr {
            var value = and()
            while (match("||")) {
                value = BinaryExpr("||", value, and())
            }
            return value
        }

        private fun and(): Expr {
            var value = equality()
            while (match("&&")) {
                value = BinaryExpr("&&", value, equality())
            }
            return value
        }

        private fun equality(): Expr {
            var value = comparison()
            while (true) {
                when {
                    match("==") -> value = BinaryExpr("==", value, comparison())
                    match("!=") -> value = BinaryExpr("!=", value, comparison())
                    else -> return value
                }
            }
        }

        private fun comparison(): Expr {
            var value = additive()
            while (true) {
                when {
                    match("<=") -> value = BinaryExpr("<=", value, additive())
                    match(">=") -> value = BinaryExpr(">=", value, additive())
                    match("<") -> value = BinaryExpr("<", value, additive())
                    match(">") -> value = BinaryExpr(">", value, additive())
                    else -> return value
                }
            }
        }

        private fun additive(): Expr {
            var value = multiplicative()
            while (true) {
                when {
                    match("+") -> value = BinaryExpr("+", value, multiplicative())
                    match("-") -> value = BinaryExpr("-", value, multiplicative())
                    else -> return value
                }
            }
        }

        private fun multiplicative(): Expr {
            var value = unary()
            while (true) {
                when {
                    match("*") -> value = BinaryExpr("*", value, unary())
                    match("/") -> value = BinaryExpr("/", value, unary())
                    match("%") -> value = BinaryExpr("%", value, unary())
                    else -> return value
                }
            }
        }

        private fun unary(): Expr {
            if (match("!")) return UnaryExpr("!", unary())
            if (match("-")) return UnaryExpr("-", unary())
            if (match("+")) return UnaryExpr("+", unary())
            return postfix()
        }

        private fun postfix(): Expr {
            var expression = primary()
            while (true) {
                when {
                    match("(") -> {
                        val args = mutableListOf<Expr>()
                        if (!match(")")) {
                            do {
                                args.add(assignment())
                            } while (match(","))
                            expect(")")
                        }
                        expression = CallExpr(expression, args)
                    }
                    match("[") -> {
                        val indexExpression = assignment()
                        expect("]")
                        expression = IndexExpr(expression, indexExpression)
                    }
                    match(".") -> {
                        val name = advance()
                        if (name.kind != Kind.IDENT) throw MolangException("Expected member name after '.'")
                        for (part in name.text.split('.')) {
                            if (part.isNotEmpty()) expression = MemberExpr(expression, part)
                        }
                    }
                    else -> return expression
                }
            }
        }

        private fun primary(): Expr {
            val token = advance()
            return when (token.kind) {
                Kind.NUMBER -> LiteralExpr(MoNumber(token.number))
                Kind.STRING -> LiteralExpr(MoString(token.text))
                Kind.IDENT -> when (token.text.lowercase(Locale.ROOT)) {
                    "true" -> LiteralExpr(MoNumber(1.0))
                    "false" -> LiteralExpr(MoNumber(0.0))
                    "null" -> LiteralExpr(MoNull)
                    else -> IdentifierExpr(token.text)
                }
                Kind.OP -> when (token.text) {
                    "(" -> {
                        val value = assignment()
                        expect(")")
                        value
                    }
                    "{" -> parseBlock()
                    "[" -> {
                        val items = mutableListOf<Expr>()
                        if (!match("]")) {
                            do {
                                items.add(assignment())
                            } while (match(","))
                            expect("]")
                        }
                        ArrayExpr(items)
                    }
                    else -> throw MolangException("Unexpected operator '${token.text}'")
                }
                Kind.END -> throw MolangException("Unexpected end of MoLang expression")
            }
        }

        private fun parseBlock(): BlockExpr {
            if (nesting >= Molang.MAX_PARSE_DEPTH) throw MolangException("MoLang block nesting too deep")
            nesting++
            val statements = mutableListOf<Expr>()
            try {
                while (true) {
                    skipSemicolons()
                    val token = peek()
                    if (token.kind == Kind.END) throw MolangException("Unterminated MoLang block")
                    if (token.kind == Kind.OP && token.text == "}") {
                        advance()
                        break
                    }
                    statements.add(statement())
                }
            } finally {
                nesting--
            }
            return BlockExpr(statements)
        }

        private fun skipSemicolons() {
            while (peek().kind == Kind.OP && peek().text == ";") advance()
        }

        private fun peek(): Token = tokens[index]

        private fun peekAt(offset: Int): Token = tokens[(index + offset).coerceAtMost(tokens.lastIndex)]

        private fun advance(): Token {
            val token = tokens[index]
            if (token.kind != Kind.END) index++
            return token
        }

        private fun match(text: String): Boolean {
            if (peek().kind == Kind.OP && peek().text == text) {
                index++
                return true
            }
            return false
        }

        private fun isOperator(token: Token, text: String): Boolean =
            token.kind == Kind.OP && token.text == text

        private fun expect(text: String) {
            if (!match(text)) throw MolangException("Expected '$text', found '${peek().text}'")
        }

        private companion object {
            val ASSIGNMENT_OPERATORS = setOf("=", "+=", "-=", "*=", "/=", "%=")
            val STATEMENT_END_OPERATORS = setOf(";", "}", ")", ",", "]", ":")
        }
    }

    // ---------------------------------------------------------------------
    // AST
    // ---------------------------------------------------------------------

    private class Program(private val statements: List<Expr>) {
        fun eval(scope: MolangScope): MoValue {
            var last: MoValue = MoNumber(0.0)
            for (statement in statements) last = statement.eval(scope)
            return last
        }
    }

    private sealed class Expr {
        abstract fun evaluate(scope: MolangScope): MoValue

        fun eval(scope: MolangScope): MoValue {
            scope.operations++
            if (scope.operations > scope.maxOperations) {
                throw MolangException("MoLang execution limit of ${scope.maxOperations} operations exceeded")
            }
            return evaluate(scope)
        }
    }

    private class LiteralExpr(private val value: MoValue) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue = value
    }

    private class IdentifierExpr(val name: String) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue = Molang.resolveIdentifier(name, scope)
    }

    private class UnaryExpr(private val operator: String, private val operand: Expr) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            val value = operand.eval(scope)
            return when (operator) {
                "!" -> MoNumber(if (value.asBoolean()) 0.0 else 1.0)
                "-" -> MoNumber(-value.asNumber())
                "+" -> MoNumber(value.asNumber())
                else -> MoNumber(value.asNumber())
            }
        }
    }

    private class BinaryExpr(
        private val operator: String,
        private val left: Expr,
        private val right: Expr,
    ) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue = Molang.evaluateBinary(operator, left, right, scope)
    }

    private class TernaryExpr(
        private val condition: Expr,
        private val whenTrue: Expr,
        private val whenFalse: Expr,
    ) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue =
            if (condition.eval(scope).asBoolean()) whenTrue.eval(scope) else whenFalse.eval(scope)
    }

    private class CallExpr(private val callee: Expr, private val args: List<Expr>) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            val values = args.map { it.eval(scope) }
            if (callee is IdentifierExpr) return Molang.callIdentifier(callee.name, values, scope)
            val target = callee.eval(scope)
            if (target is MoObject) return target.methods["call"]?.invoke(values, scope) ?: MoNumber(0.0)
            return MoNumber(0.0)
        }
    }

    private class MemberExpr(val target: Expr, val name: String) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            val value = target.eval(scope)
            if (value is MoObject) return Molang.getObjectMember(value, name, scope, allowMethodCall = true) ?: MoNumber(0.0)
            return MoNumber(0.0)
        }
    }

    private class IndexExpr(val target: Expr, val index: Expr) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            val value = target.eval(scope)
            val key = index.eval(scope)
            return when (value) {
                is MoArray -> value.getByKey(key.asString())
                is MoObject -> value.members[key.asString()] ?: MoNumber(0.0)
                else -> MoNumber(0.0)
            }
        }
    }

    private class ArrayExpr(private val items: List<Expr>) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            val array = MoArray()
            items.forEachIndexed { index, item -> array.set(index, item.eval(scope)) }
            return array
        }
    }

    private class BlockExpr(private val statements: List<Expr>) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            var last: MoValue = MoNumber(0.0)
            for (statement in statements) last = statement.eval(scope)
            return last
        }
    }

    private class AssignExpr(
        private val target: Expr,
        private val operator: String,
        private val value: Expr,
    ) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            val right = value.eval(scope)
            val result = when (operator) {
                "=" -> right
                "+=" -> addValues(target.eval(scope), right)
                "-=" -> MoNumber(target.eval(scope).asNumber() - right.asNumber())
                "*=" -> MoNumber(target.eval(scope).asNumber() * right.asNumber())
                "/=" -> {
                    val divisor = right.asNumber()
                    val left = target.eval(scope).asNumber()
                    MoNumber(if (abs(divisor) < EPSILON) 0.0 else left / divisor)
                }
                "%=" -> {
                    val divisor = right.asNumber()
                    val left = target.eval(scope).asNumber()
                    MoNumber(if (abs(divisor) < EPSILON) 0.0 else left % divisor)
                }
                else -> right
            }
            Molang.writeTarget(target, result, scope)
            return result
        }
    }

    private class ReturnExpr(private val value: Expr?) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            throw ReturnSignal(value?.eval(scope) ?: MoNumber(0.0))
        }
    }

    private object BreakExpr : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            throw BreakSignal()
        }
    }

    private object ContinueExpr : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            throw ContinueSignal()
        }
    }

    private class LoopExpr(private val count: Expr, private val body: Expr) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            val iterations = floor(count.eval(scope).asNumber()).toInt().coerceAtLeast(0)
            val limit = min(iterations, scope.maxLoopIterations.coerceAtLeast(0))
            var last: MoValue = MoNumber(0.0)
            var index = 0
            while (index < limit) {
                try {
                    last = body.eval(scope)
                } catch (_: ContinueSignal) {
                    // Continue to the next iteration.
                } catch (_: BreakSignal) {
                    break
                }
                index++
            }
            return last
        }
    }

    private class ForEachExpr(
        private val variable: String,
        private val array: Expr,
        private val body: Expr,
    ) : Expr() {
        override fun evaluate(scope: MolangScope): MoValue {
            val value = array.eval(scope)
            val items = (value as? MoArray)?.valuesInOrder() ?: emptyList()
            var last: MoValue = MoNumber(0.0)
            for (item in items) {
                Molang.writeIdentifier(variable, item, scope)
                try {
                    last = body.eval(scope)
                } catch (_: ContinueSignal) {
                    continue
                } catch (_: BreakSignal) {
                    break
                }
            }
            return last
        }
    }

}

private sealed class LoopSignal : RuntimeException()

private class ReturnSignal(val value: MoValue) : LoopSignal()
private class BreakSignal : LoopSignal()
private class ContinueSignal : LoopSignal()

class MolangException(message: String) : RuntimeException(message)
