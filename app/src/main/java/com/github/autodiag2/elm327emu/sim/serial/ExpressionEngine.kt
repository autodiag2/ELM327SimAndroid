package com.github.autodiag2.elm327emu.sim.serial

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import kotlin.math.pow

internal class SerialExpressionEngine(
    private val variables: MutableMap<String, Any?>,
    private val eolProvider: () -> String
) {
    companion object {
        private val MANAGED_SPECIAL_VARIABLES = setOf("eol", "proto", "spaces", "headers", "protostr", "input")

        fun isManagedSpecialVariable(name: String): Boolean {
            return name.trim().removePrefix("\$").lowercase() in MANAGED_SPECIAL_VARIABLES
        }

        fun normalizeVariableName(name: String): String {
            val normalized = name.trim().removePrefix("\$").let {
                if (it.lowercase() in MANAGED_SPECIAL_VARIABLES) it.lowercase() else it
            }
            require(normalized.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
                "Invalid variable name: " + name
            }
            return normalized
        }
    }

    private val scriptManagedVariables = mutableSetOf<String>()

    fun setVariable(name: String, value: Any?) {
        val normalized = normalizeVariableName(name)
        synchronized(variables) {
            variables[normalized] = value
            if (isManagedSpecialVariable(normalized)) {
                scriptManagedVariables.add(normalized)
            }
        }
    }

    fun setManagedVariable(name: String, value: Any?) {
        val normalized = normalizeVariableName(name)
        synchronized(variables) {
            if (normalized !in scriptManagedVariables) {
                variables[normalized] = value
            }
        }
    }

    fun getEol(): String = toText(resolveVariable("eol"))

    fun clearVariables() {
        synchronized(variables) {
            variables.clear()
            scriptManagedVariables.clear()
        }
    }

    fun evaluateDoubleWithInput(expression: String, input: Double): Double {
        val previous = synchronized(variables) {
            val existed = variables.containsKey("input")
            val value = variables["input"]
            variables["input"] = input
            existed to value
        }
        try {
            val result = evaluate(expression)
            return when (result) {
                is Number -> result.toDouble()
                is String -> result.trim().toDoubleOrNull()
                else -> null
            }?.takeIf { it.isFinite() }
                ?: throw IllegalArgumentException("Signal value expression must return a finite number")
        } finally {
            synchronized(variables) {
                if (previous.first) {
                    variables["input"] = previous.second
                } else {
                    variables.remove("input")
                }
            }
        }
    }

    fun invertInput(expression: String, output: Double): Double? {
        val references = expressionVariableReferences(expression)
        if (references.isEmpty() || references.any { it != "input" }) return null
        return invertMonotonicInput(output) { input ->
            runCatching { evaluateDoubleWithInput(expression, input) }.getOrNull()
        }
    }

    fun evaluate(expression: String): Any? {
        val source = expression.trim()
        if (source.isEmpty()) return ""
        if (source.startsWith("$$")) return interpolate(source)
        return try {
            Parser(source).parse()
        } catch (e: ExpressionSyntaxException) {
            if (source.none { it in "+-*/%<>=!&|^()'\"" }) interpolate(source) else throw e
        }
    }

    fun interpolate(template: String): String {
        val result = StringBuilder()
        var index = 0
        while (index < template.length) {
            if (template[index] != '$') {
                result.append(template[index++])
                continue
            }
            if (index + 1 < template.length && template[index + 1] == '$') {
                result.append('$')
                index += 2
                continue
            }
            if (index + 1 < template.length && template[index + 1] == '{') {
                val end = findBraceEnd(template, index + 2)
                if (end >= 0) {
                    result.append(toText(evaluate(template.substring(index + 2, end))))
                    index = end + 1
                    continue
                }
            }
            if (index + 1 < template.length && isIdentifierStart(template[index + 1])) {
                var end = index + 2
                while (end < template.length && isIdentifierPart(template[end])) end++
                result.append(toText(resolveVariable(template.substring(index + 1, end))))
                index = end
                continue
            }
            result.append('$')
            index++
        }
        return result.toString()
    }

    fun toText(value: Any?): String = when (value) {
        null -> "null"
        is String -> value
        is Char -> value.toString()
        is ByteArray -> String(value, Charsets.ISO_8859_1)
        is BigDecimal -> decimalText(value)
        is BigInteger -> value.toString()
        is Iterable<*> -> value.joinToString(",") { toText(it) }
        is Array<*> -> value.joinToString(",") { toText(it) }
        else -> asNumber(value)?.let { decimalText(it) } ?: value.toString()
    }

    private fun resolveVariable(name: String): Any? {
        val normalized = normalizeVariableName(name)
        synchronized(variables) {
            if (variables.containsKey(normalized)) return variables[normalized]
        }
        if (normalized == "eol") return eolProvider()
        throw IllegalArgumentException("Unknown variable: " + name)
    }

    private fun findBraceEnd(source: String, start: Int): Int {
        var depth = 1
        var quote: Char? = null
        var escaped = false
        var index = start
        while (index < source.length) {
            val c = source[index]
            if (quote != null) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == quote) quote = null
            } else if (c == '"' || c == '\'') {
                quote = c
            } else if (c == '{') {
                depth++
            } else if (c == '}') {
                depth--
                if (depth == 0) return index
            }
            index++
        }
        return -1
    }

    private fun isIdentifierStart(c: Char) = c == '_' || c.isLetter()
    private fun isIdentifierPart(c: Char) = c == '_' || c.isLetterOrDigit()

    private fun asNumber(value: Any?): BigDecimal? = when (value) {
        is BigDecimal -> value
        is BigInteger -> value.toBigDecimal()
        is Number -> value.toString().toBigDecimalOrNull()
        is String -> value.trim().toBigDecimalOrNull()
        else -> null
    }

    private fun asInteger(value: Any?) =
        (asNumber(value) ?: throw IllegalArgumentException("Expected numeric operands")).toBigIntegerExact()

    private fun asBoolean(value: Any?): Boolean = when (value) {
        null -> false
        is Boolean -> value
        is Number -> value.toString().toBigDecimalOrNull()?.compareTo(BigDecimal.ZERO) != 0
        is String -> value.trim().lowercase() !in listOf("", "false", "0", "no", "off", "null")
        is Collection<*> -> value.isNotEmpty()
        else -> true
    }

    private fun decimalText(value: BigDecimal): String {
        val text = value.stripTrailingZeros().toPlainString()
        return if (text == "-0") "0" else text
    }

    private fun numbers(left: Any?, right: Any?, operator: String, action: (BigDecimal, BigDecimal) -> Any): Any {
        val a = asNumber(left) ?: throw IllegalArgumentException("Operator " + operator + " requires numeric operands")
        val b = asNumber(right) ?: throw IllegalArgumentException("Operator " + operator + " requires numeric operands")
        return action(a, b)
    }

    private fun equal(left: Any?, right: Any?): Boolean {
        val a = asNumber(left)
        val b = asNumber(right)
        return if (a != null && b != null) a.compareTo(b) == 0 else left == right
    }

    private fun compare(left: Any?, right: Any?): Int {
        val a = asNumber(left)
        val b = asNumber(right)
        return if (a != null && b != null) a.compareTo(b) else toText(left).compareTo(toText(right))
    }

    private fun apply(operator: String, left: Any?, right: Any?): Any? = when (operator) {
        "+" -> {
            val a = asNumber(left)
            val b = asNumber(right)
            if (a != null && b != null) a.add(b) else toText(left) + toText(right)
        }
        "-" -> numbers(left, right, operator) { a, b -> a.subtract(b) }
        "*" -> numbers(left, right, operator) { a, b -> a.multiply(b) }
        "/" -> numbers(left, right, operator) { a, b -> a.divide(b, MathContext.DECIMAL128) }
        "%" -> numbers(left, right, operator) { a, b -> a.remainder(b) }
        "**" -> {
            val a = asNumber(left) ?: throw IllegalArgumentException("Operator ** requires numeric operands")
            val b = asNumber(right) ?: throw IllegalArgumentException("Operator ** requires numeric operands")
            val exponent = b.toInt()
            if (exponent >= 0 && b.compareTo(BigDecimal(exponent)) == 0) a.pow(exponent)
            else BigDecimal(a.toDouble().pow(b.toDouble()).toString())
        }
        "==" -> equal(left, right)
        "!=" -> !equal(left, right)
        "<" -> compare(left, right) < 0
        "<=" -> compare(left, right) <= 0
        ">" -> compare(left, right) > 0
        ">=" -> compare(left, right) >= 0
        "&&" -> asBoolean(left) && asBoolean(right)
        "||" -> asBoolean(left) || asBoolean(right)
        "&" -> if (left is Boolean && right is Boolean) left && right else asInteger(left).and(asInteger(right))
        "|" -> if (left is Boolean && right is Boolean) left || right else asInteger(left).or(asInteger(right))
        "^" -> if (left is Boolean && right is Boolean) left.xor(right) else asInteger(left).xor(asInteger(right))
        else -> throw IllegalArgumentException("Unsupported operator: " + operator)
    }

    private class ExpressionSyntaxException(message: String) : IllegalArgumentException(message)
    private enum class Kind { NUMBER, STRING, IDENTIFIER, VARIABLE, BRACED, OPERATOR, LEFT, RIGHT, END }
    private data class Token(val kind: Kind, val value: String)

    private inner class Parser(private val source: String) {
        private var index = 0
        private var token = readToken()

        fun parse(): Any? {
            val result = parseExpression(0)
            if (token.kind != Kind.END) throw ExpressionSyntaxException("Unexpected token: " + token.value)
            return result
        }

        private fun parseExpression(minimum: Int): Any? {
            var left = parseUnary()
            while (token.kind == Kind.OPERATOR) {
                val op = token.value
                val priority = precedence(op)
                if (priority < minimum) break
                advance()
                left = apply(op, left, parseExpression(if (op == "**") priority else priority + 1))
            }
            return left
        }

        private fun parseUnary(): Any? {
            if (token.kind == Kind.OPERATOR && token.value in listOf("!", "+", "-")) {
                val op = token.value
                advance()
                val value = parseUnary()
                return when (op) {
                    "!" -> !asBoolean(value)
                    "+" -> asNumber(value) ?: throw IllegalArgumentException("Unary + requires a number")
                    "-" -> (asNumber(value) ?: throw IllegalArgumentException("Unary - requires a number")).negate()
                    else -> value
                }
            }
            return parsePrimary()
        }

        private fun parsePrimary(): Any? {
            val current = token
            when (current.kind) {
                Kind.NUMBER -> {
                    advance()
                    return current.value.toBigDecimal()
                }
                Kind.STRING -> {
                    advance()
                    return interpolate(current.value)
                }
                Kind.VARIABLE -> {
                    advance()
                    return resolveVariable(current.value)
                }
                Kind.BRACED -> {
                    advance()
                    return evaluate(current.value)
                }
                Kind.IDENTIFIER -> {
                    advance()
                    return when (current.value.lowercase()) {
                        "true" -> true
                        "false" -> false
                        "null" -> null
                        "eol" -> eolProvider()
                        else -> synchronized(variables) {
                            if (variables.containsKey(current.value)) variables[current.value] else current.value
                        }
                    }
                }
                Kind.LEFT -> {
                    advance()
                    val value = parseExpression(0)
                    if (token.kind != Kind.RIGHT) throw ExpressionSyntaxException("Expected ')'")
                    advance()
                    return value
                }
                else -> throw ExpressionSyntaxException("Expected a value")
            }
        }

        private fun precedence(op: String) = when (op) {
            "||" -> 1
            "&&" -> 2
            "|" -> 3
            "^" -> 4
            "&" -> 5
            "==", "!=" -> 6
            "<", "<=", ">", ">=" -> 7
            "+", "-" -> 8
            "*", "/", "%" -> 9
            "**" -> 10
            else -> -1
        }

        private fun advance() {
            token = readToken()
        }

        private fun readToken(): Token {
            while (index < source.length && source[index].isWhitespace()) index++
            if (index >= source.length) return Token(Kind.END, "")
            val c = source[index]
            if (c == '(') {
                index++
                return Token(Kind.LEFT, "(")
            }
            if (c == ')') {
                index++
                return Token(Kind.RIGHT, ")")
            }
            if (c == '"' || c == '\'') return readString()
            if (c.isDigit() || (c == '.' && index + 1 < source.length && source[index + 1].isDigit())) return readNumber()
            if (isIdentifierStart(c)) {
                val start = index++
                while (index < source.length && isIdentifierPart(source[index])) index++
                return Token(Kind.IDENTIFIER, source.substring(start, index))
            }
            if (c == '$') {
                if (index + 1 < source.length && source[index + 1] == '$') {
                    index += 2
                    return Token(Kind.STRING, "\$")
                }
                if (index + 1 < source.length && source[index + 1] == '{') return readBraced()
                if (index + 1 < source.length && isIdentifierStart(source[index + 1])) {
                    val start = index + 1
                    index = start + 1
                    while (index < source.length && isIdentifierPart(source[index])) index++
                    return Token(Kind.VARIABLE, source.substring(start, index))
                }
                throw ExpressionSyntaxException("Invalid variable reference")
            }
            for (op in listOf("&&", "||", "==", "!=", ">=", "<=", "**")) {
                if (source.startsWith(op, index)) {
                    index += op.length
                    return Token(Kind.OPERATOR, op)
                }
            }
            if (c in listOf('+', '-', '*', '/', '%', '<', '>', '!', '&', '|', '^')) {
                index++
                return Token(Kind.OPERATOR, c.toString())
            }
            throw ExpressionSyntaxException("Unexpected character: " + c)
        }

        private fun readNumber(): Token {
            val start = index
            while (index < source.length && source[index].isDigit()) index++
            if (index < source.length && source[index] == '.') {
                index++
                while (index < source.length && source[index].isDigit()) index++
            }
            if (index < source.length && source[index] in listOf('e', 'E')) {
                index++
                if (index < source.length && source[index] in listOf('+', '-')) index++
                val expStart = index
                while (index < source.length && source[index].isDigit()) index++
                if (expStart == index) throw ExpressionSyntaxException("Invalid numeric exponent")
            }
            val value = source.substring(start, index)
            if (value.toBigDecimalOrNull() == null) throw ExpressionSyntaxException("Invalid number: " + value)
            return Token(Kind.NUMBER, value)
        }

        private fun readString(): Token {
            val quote = source[index++]
            val value = StringBuilder()
            while (index < source.length) {
                val c = source[index++]
                if (c == quote) return Token(Kind.STRING, value.toString())
                if (c != '\\') {
                    value.append(c)
                    continue
                }
                if (index >= source.length) throw ExpressionSyntaxException("Unterminated escape sequence")
                when (val escaped = source[index++]) {
                    'n' -> value.append('\n')
                    'r' -> value.append('\r')
                    't' -> value.append('\t')
                    '\\' -> value.append('\\')
                    '\'' -> value.append('\'')
                    '"' -> value.append('"')
                    'x' -> {
                        if (index + 1 >= source.length) throw ExpressionSyntaxException("Incomplete hexadecimal escape")
                        val decoded = source.substring(index, index + 2).toIntOrNull(16)
                            ?: throw ExpressionSyntaxException("Invalid hexadecimal escape")
                        value.append(decoded.toChar())
                        index += 2
                    }
                    else -> value.append(escaped)
                }
            }
            throw ExpressionSyntaxException("Unterminated string literal")
        }

        private fun readBraced(): Token {
            index += 2
            val start = index
            var depth = 1
            var quote: Char? = null
            var escaped = false
            while (index < source.length) {
                val c = source[index]
                if (quote != null) {
                    if (escaped) escaped = false
                    else if (c == '\\') escaped = true
                    else if (c == quote) quote = null
                    index++
                    continue
                }
                if (c == '"' || c == '\'') quote = c
                else if (c == '{') depth++
                else if (c == '}') {
                    depth--
                    if (depth == 0) {
                        val value = source.substring(start, index)
                        index++
                        return Token(Kind.BRACED, value)
                    }
                }
                index++
            }
            throw ExpressionSyntaxException("Unterminated braced expression")
        }
    }
}


internal fun expressionVariableReferences(expression: String): Set<String> =
    Regex("""(?<!\$)\$(?:\{([A-Za-z_][A-Za-z0-9_]*)\}|([A-Za-z_][A-Za-z0-9_]*))""")
        .findAll(expression)
        .map { it.groupValues[1].ifBlank { it.groupValues[2] }.lowercase() }
        .toSet()

internal fun invertMonotonicInput(
    output: Double,
    evaluate: (Double) -> Double?
): Double? {
    if (!output.isFinite()) return null

    val below = evaluate(-1.0) ?: return null
    val atZero = evaluate(0.0) ?: return null
    val above = evaluate(1.0) ?: return null
    val direction = when {
        below < atZero && atZero < above -> 1
        below > atZero && atZero > above -> -1
        else -> return null
    }

    var radius = 1.0
    var lower = -radius
    var upper = radius
    var lowerValue = evaluate(lower) ?: return null
    var upperValue = evaluate(upper) ?: return null

    while (
        if (direction > 0) lowerValue > output || upperValue < output
        else lowerValue < output || upperValue > output
    ) {
        radius *= 2.0
        if (!radius.isFinite() || radius > 1.0e15) return null
        lower = -radius
        upper = radius
        lowerValue = evaluate(lower) ?: return null
        upperValue = evaluate(upper) ?: return null
    }

    repeat(128) {
        val middle = lower + (upper - lower) / 2.0
        if (middle == lower || middle == upper) return@repeat
        val middleValue = evaluate(middle) ?: return null
        if (middleValue == output) return middle
        if (if (direction > 0) middleValue < output else middleValue > output) {
            lower = middle
        } else {
            upper = middle
        }
    }

    val result = lower + (upper - lower) / 2.0
    val resolved = evaluate(result) ?: return null
    val tolerance = maxOf(1.0e-7, kotlin.math.abs(output) * 1.0e-10)
    if (kotlin.math.abs(resolved - output) > tolerance) return null
    return result.takeIf { it.isFinite() }
}
