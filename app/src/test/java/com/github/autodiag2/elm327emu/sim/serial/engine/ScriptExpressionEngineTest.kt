package com.github.autodiag2.elm327emu.sim.serial.engine

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptExpressionEngineTest {

    @Test
    fun evaluatesTypedArithmeticAndComparisons() {
        val engine = ScriptExpressionEngine(mutableMapOf("count" to 4), { "\r\n" })

        assertEquals(BigDecimal("14"), engine.evaluate("\$count * 3 + 2"))
        assertEquals(true, engine.evaluate("\$count >= 4 && true"))
        assertEquals(BigDecimal("16"), engine.evaluate("(2 + 2) ** 2"))
    }

    @Test
    fun concatenatesStringsAndConvertsNumericStringsWhenPossible() {
        val engine = ScriptExpressionEngine(
            mutableMapOf("number" to "12", "label" to "RPM"),
            { "\r\n" }
        )

        assertEquals(BigDecimal("13"), engine.evaluate("\$number + 1"))
        assertEquals("RPM=12", engine.evaluate("\$label + '=' + \$number"))
    }

    @Test
    fun interpolatesEolVariablesAndEscapedDollar() {
        val engine = ScriptExpressionEngine(mutableMapOf("answer" to 42), { "\r" })

        assertEquals("42\r", engine.interpolate("\$answer\$eol"))
        assertEquals("\r", engine.interpolate("\${eol}"))
        assertEquals("\$answer", engine.interpolate("\$\$answer"))
        assertEquals("value=43", engine.interpolate("value=\${\$answer + 1}"))
        assertEquals("\$answer", engine.evaluate("\$\$answer"))
        assertEquals("answer=42", engine.evaluate("\"answer=\$answer\""))
    }

    @Test
    fun evaluatesInputOverridesWithoutChangingExistingInputVariable() {
        val engine = ScriptExpressionEngine(mutableMapOf("input" to 17, "count" to 2), { "\r\n" })

        assertEquals(8.0, engine.evaluateDoubleWithInput("\$input * \$count", 4.0), 0.0)
        assertEquals(17, engine.evaluate("\$input"))
    }

    @Test
    fun invertsAffineSignalExpressions() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })

        assertEquals(0.0, engine.invertInput("\$input * 256", 0.0)!!, 1e-8)
        assertEquals(255.99609375, engine.invertInput("\$input * 256", 65535.0)!!, 1e-8)
        assertEquals(10.0, engine.invertInput("\$input - 10", 0.0)!!, 1e-8)
        assertEquals(65545.0, engine.invertInput("\$input - 10", 65535.0)!!, 1e-8)
        assertEquals(32767.5, engine.invertInput("\$input * 2", 65535.0)!!, 1e-8)
    }

    @Test
    fun invertsDecreasingExpression() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })

        assertEquals(255.0, engine.invertInput("255 - \$input", 0.0)!!, 1e-8)
        assertEquals(0.0, engine.invertInput("255 - \$input", 255.0)!!, 1e-8)
    }

    @Test
    fun rejectsNonMonotonicExpressionInversion() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })

        assertEquals(null, engine.invertInput("\$input * \$input", 16.0))
    }

    @Test
    fun findsReferencedExpressionVariables() {
        assertEquals(
            setOf("input", "offset"),
            expressionVariableReferences("\$input * 256 + \$offset")
        )
        assertEquals(
            setOf("input"),
            expressionVariableReferences("\${input} * 256")
        )
    }

    @Test
    fun rejectsInversionWhenExpressionUsesOtherVariables() {
        val engine = ScriptExpressionEngine(mutableMapOf("offset" to 4), { "\r\n" })

        assertEquals(null, engine.invertInput("\$input * 256 + \$offset", 128.0))
        assertEquals(0.5, engine.invertInput("\${input} * 256", 128.0)!!, 1e-8)
    }

    @Test
    fun evaluatesPlainTextAsString() {
        val engine = ScriptExpressionEngine(mutableMapOf("name" to "ELM"), { "\r\n" })

        assertEquals("Start ELM", engine.evaluate("Start \$name"))
        assertTrue(engine.evaluate("true") as Boolean)
    }
}
