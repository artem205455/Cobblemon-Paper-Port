package com.cobblemon.paper.engine.visual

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

/**
 * Small Molang expression evaluator for the original Cobblemon bedrock
 * animations, posers and Snowstorm particle effects. It supports arithmetic,
 * boolean logic, comparisons, ternary expressions, math.* functions and
 * query variables.
 */
object Molang {
    fun eval(
        expression: String,
        variables: Map<String, Double> = emptyMap(),
        random: Random? = null,
    ): Double {
        if (expression.isBlank()) return 0.0
        val parser = Parser(expression, variables, random)
        val value = parser.parseExpression()
        parser.expectEnd()
        return if (value.isNaN()) 0.0 else value
    }

    fun tryEval(
        expression: String?,
        variables: Map<String, Double> = emptyMap(),
        random: Random? = null,
    ): Double = try {
        if (expression.isNullOrBlank()) 0.0 else eval(expression, variables, random)
    } catch (_: RuntimeException) {
        0.0
    }

    fun boolean(
        expression: String,
        variables: Map<String, Double> = emptyMap(),
        random: Random? = null,
    ): Boolean = eval(expression, variables, random) > 0.5

    /**
     * Executes the semicolon separated assignment statements used by original
     * Cobblemon particle initialization, update and render expressions.
     */
    fun execute(
        statements: String?,
        variables: MutableMap<String, Double>,
        random: Random? = null,
    ) {
        if (statements.isNullOrBlank()) return
        for (raw in statements.split(';')) {
            val statement = raw.trim()
            if (statement.isEmpty()) continue
            val match = ASSIGNMENT.matchEntire(statement) ?: continue
            val name = match.groupValues[1]
            val operator = match.groupValues[2]
            val right = tryEval(match.groupValues[3], variables, random)
            val value = when (operator) {
                "=" -> right
                "+=" -> tryEval(name, variables, random) + right
                "-=" -> tryEval(name, variables, random) - right
                "*=" -> tryEval(name, variables, random) * right
                "/=" -> {
                    val left = tryEval(name, variables, random)
                    if (abs(right) < 1e-12) 0.0 else left / right
                }
                else -> right
            }
            variables[name] = if (value.isNaN()) 0.0 else value
        }
    }

    private val ASSIGNMENT = Regex(
        """^([A-Za-z_][A-Za-z0-9_.]*)\s*(\+=|-=|\*=|/=|=)\s*(.+)$""",
    )

    private enum class Kind {
        NUMBER, STRING, IDENT, OP, END,
    }

    private data class Token(val kind: Kind, val text: String, val number: Double = 0.0)

    private class Parser(
        private val source: String,
        private val variables: Map<String, Double>,
        private val random: Random?,
    ) {
        private val tokens = tokenize(source)
        private var index = 0

        fun parseExpression(): Double = ternary()

        fun expectEnd() {
            if (peek().kind != Kind.END) {
                error("Unexpected token '${peek().text}'")
            }
        }

        private fun ternary(): Double {
            val condition = or()
            if (match("?")) {
                val whenTrue = ternary()
                expect(":")
                val whenFalse = ternary()
                return if (condition > 0.5) whenTrue else whenFalse
            }
            return condition
        }

        private fun or(): Double {
            var value = and()
            while (match("||")) {
                val right = and()
                value = if (value > 0.5 || right > 0.5) 1.0 else 0.0
            }
            return value
        }

        private fun and(): Double {
            var value = equality()
            while (match("&&")) {
                val right = equality()
                value = if (value > 0.5 && right > 0.5) 1.0 else 0.0
            }
            return value
        }

        private fun equality(): Double {
            var value = comparison()
            while (true) {
                if (match("==")) {
                    value = if (value == comparison()) 1.0 else 0.0
                } else if (match("!=")) {
                    value = if (value != comparison()) 1.0 else 0.0
                } else {
                    return value
                }
            }
        }

        private fun comparison(): Double {
            var value = additive()
            while (true) {
                when {
                    match("<=") -> value = if (value <= additive()) 1.0 else 0.0
                    match(">=") -> value = if (value >= additive()) 1.0 else 0.0
                    match("<") -> value = if (value < additive()) 1.0 else 0.0
                    match(">") -> value = if (value > additive()) 1.0 else 0.0
                    else -> return value
                }
            }
        }

        private fun additive(): Double {
            var value = multiplicative()
            while (true) {
                when {
                    match("+") -> value += multiplicative()
                    match("-") -> value -= multiplicative()
                    else -> return value
                }
            }
        }

        private fun multiplicative(): Double {
            var value = unary()
            while (true) {
                when {
                    match("*") -> value *= unary()
                    match("/") -> {
                        val divisor = unary()
                        value = if (abs(divisor) < 1e-12) 0.0 else value / divisor
                    }
                    match("%") -> {
                        val divisor = unary()
                        value = if (abs(divisor) < 1e-12) 0.0 else value % divisor
                    }
                    else -> return value
                }
            }
        }

        private fun unary(): Double {
            if (match("!")) {
                return if (unary() > 0.5) 0.0 else 1.0
            }
            if (match("-")) {
                return -unary()
            }
            if (match("+")) {
                return unary()
            }
            return primary()
        }

        private fun primary(): Double {
            val token = advance()
            when (token.kind) {
                Kind.NUMBER -> return token.number
                Kind.STRING -> return 0.0
                Kind.OP -> {
                    if (token.text == "(") {
                        val value = ternary()
                        expect(")")
                        return value
                    }
                    error("Unexpected operator '${token.text}'")
                }
                Kind.IDENT -> {
                    val name = token.text
                    if (match("(")) {
                        val args = mutableListOf<Double>()
                        if (!match(")")) {
                            do {
                                args.add(ternary())
                            } while (match(","))
                            expect(")")
                        }
                        return call(name, args)
                    }
                    return variable(name)
                }
                Kind.END -> error("Unexpected end of expression")
            }
        }

        private fun variable(name: String): Double {
            constants[name]?.let { return it }
            variables[name]?.let { return it }
            val aliases = buildList {
                if (name.startsWith("query.")) add("q." + name.removePrefix("query."))
                if (name.startsWith("q.")) add("query." + name.removePrefix("q."))
                if (name.startsWith("variable.")) {
                    add("v." + name.removePrefix("variable."))
                    add(name.removePrefix("variable."))
                }
                if (name.startsWith("v.")) {
                    add("variable." + name.removePrefix("v."))
                    add(name.removePrefix("v."))
                }
            }
            for (alias in aliases) {
                variables[alias]?.let { return it }
            }
            return 0.0
        }

        private fun call(rawName: String, args: List<Double>): Double {
            val name = rawName.substringAfterLast('.').lowercase()
            fun arg(index: Int): Double = args.getOrElse(index) { 0.0 }
            return when (name) {
                "sin" -> sin(Math.toRadians(arg(0)))
                "cos" -> cos(Math.toRadians(arg(0)))
                "tan" -> tan(Math.toRadians(arg(0)))
                "asin" -> Math.toDegrees(asin(arg(0).coerceIn(-1.0, 1.0)))
                "acos" -> Math.toDegrees(acos(arg(0).coerceIn(-1.0, 1.0)))
                "atan" -> Math.toDegrees(atan(arg(0)))
                "atan2" -> Math.toDegrees(atan2(arg(0), arg(1)))
                "abs" -> abs(arg(0))
                "floor" -> floor(arg(0))
                "ceil" -> ceil(arg(0))
                "round" -> round(arg(0))
                "sqrt" -> sqrt(max(0.0, arg(0)))
                "pow" -> arg(0).pow(arg(1))
                "exp" -> exp(arg(0))
                "ln" -> ln(max(1e-12, arg(0)))
                "log" -> if (args.size >= 2) log(arg(0), arg(1)) else kotlin.math.log10(max(1e-12, arg(0)))
                "min" -> args.minOrNull() ?: 0.0
                "max" -> args.maxOrNull() ?: 0.0
                "length" -> arg(0)
                "clamp" -> min(max(arg(0), arg(1)), arg(2))
                "lerp" -> arg(0) + (arg(1) - arg(0)) * arg(2)
                "mod" -> if (abs(arg(1)) < 1e-12) 0.0 else arg(0) % arg(1)
                "random" -> {
                    val source = random
                    if (source == null) {
                        if (args.size >= 2) min(arg(0), arg(1)) else 0.0
                    } else if (args.size >= 2) {
                        val low = min(arg(0), arg(1))
                        val high = max(arg(0), arg(1))
                        low + source.nextDouble() * (high - low)
                    } else if (args.size == 1) {
                        source.nextDouble() * arg(0)
                    } else {
                        source.nextDouble()
                    }
                }
                "random_integer" -> {
                    val source = random
                    val low = floor(min(arg(0), arg(1))).toInt()
                    val high = floor(max(arg(0), arg(1))).toInt()
                    if (source == null) low.toDouble()
                    else if (high <= low) low.toDouble()
                    else (low + source.nextInt(high - low + 1)).toDouble()
                }
                "hermite_blend" -> arg(0)
                "sign" -> when {
                    arg(0) > 0 -> 1.0
                    arg(0) < 0 -> -1.0
                    else -> 0.0
                }
                // q.has_aspect / q.look / unknown helper queries are conditions
                // evaluated by the poser selector, not numeric animations.
                else -> variable(rawName)
            }
        }

        private fun peek(): Token = tokens[index]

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

        private fun expect(text: String) {
            if (!match(text)) error("Expected '$text', found '${peek().text}'")
        }
    }

    private val constants = mapOf(
        "math.pi" to Math.PI,
        "math.e" to Math.E,
        "pi" to Math.PI,
        "true" to 1.0,
        "false" to 0.0,
    )

    private fun tokenize(text: String): List<Token> {
        val result = mutableListOf<Token>()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch.isWhitespace()) {
                i++
                continue
            }
            if (ch.isDigit() || (ch == '.' && i + 1 < text.length && text[i + 1].isDigit())) {
                val start = i
                i++
                while (i < text.length && (text[i].isDigit() || text[i] == '.')) i++
                val number = text.substring(start, i).toDoubleOrNull() ?: 0.0
                result.add(Token(Kind.NUMBER, text.substring(start, i), number))
                continue
            }
            if (ch.isLetter() || ch == '_') {
                val start = i
                i++
                while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_' || text[i] == '.')) i++
                result.add(Token(Kind.IDENT, text.substring(start, i)))
                continue
            }
            if (ch == '\'' || ch == '"') {
                val quote = ch
                i++
                val start = i
                while (i < text.length && text[i] != quote) i++
                val value = text.substring(start, i)
                if (i < text.length) i++
                result.add(Token(Kind.STRING, value))
                continue
            }
            val two = if (i + 1 < text.length) text.substring(i, i + 2) else ""
            if (two in setOf("&&", "||", "==", "!=", "<=", ">=")) {
                result.add(Token(Kind.OP, two))
                i += 2
                continue
            }
            if (ch in "+-*/%()<>,?:!") {
                result.add(Token(Kind.OP, ch.toString()))
                i++
                continue
            }
            error("Unexpected character '$ch' in Molang expression")
        }
        result.add(Token(Kind.END, "<end>"))
        return result
    }
}
