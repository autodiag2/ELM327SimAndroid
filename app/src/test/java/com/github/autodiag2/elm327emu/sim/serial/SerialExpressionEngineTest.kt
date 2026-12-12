package com.github.autodiag2.elm327emu.sim.serial

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SerialExpressionEngineTest {

    @Test
    fun evaluatesTypedArithmeticAndComparisons() {
        val engine = SerialExpressionEngine(mutableMapOf("count" to 4), { "\r\n" })

        assertEquals(BigDecimal("14"), engine.evaluate("\$count * 3 + 2"))
        assertEquals(true, engine.evaluate("\$count >= 4 && true"))
        assertEquals(BigDecimal("16"), engine.evaluate("(2 + 2) ** 2"))
    }

    @Test
    fun concatenatesStringsAndConvertsNumericStringsWhenPossible() {
        val engine = SerialExpressionEngine(
            mutableMapOf("number" to "12", "label" to "RPM"),
            { "\r\n" }
        )

        assertEquals(BigDecimal("13"), engine.evaluate("\$number + 1"))
        assertEquals("RPM=12", engine.evaluate("\$label + '=' + \$number"))
    }

    @Test
    fun interpolatesEolVariablesAndEscapedDollar() {
        val engine = SerialExpressionEngine(mutableMapOf("answer" to 42), { "\r" })

        assertEquals("42\r", engine.interpolate("\$answer\$eol"))
        assertEquals("\r", engine.interpolate("\${eol}"))
        assertEquals("\$answer", engine.interpolate("\$\$answer"))
        assertEquals("value=43", engine.interpolate("value=\${\$answer + 1}"))
        assertEquals("\$answer", engine.evaluate("\$\$answer"))
        assertEquals("answer=42", engine.evaluate("\"answer=\$answer\""))
    }

    @Test
    fun evaluatesInputOverridesWithoutChangingExistingInputVariable() {
        val engine = SerialExpressionEngine(mutableMapOf("input" to 17, "count" to 2), { "\r\n" })

        assertEquals(8.0, engine.evaluateDoubleWithInput("\$input * \$count", 4.0), 0.0)
        assertEquals(BigDecimal("17"), engine.evaluate("\$input"))
    }

    @Test
    fun evaluatesPlainTextAsString() {
        val engine = SerialExpressionEngine(mutableMapOf("name" to "ELM"), { "\r\n" })

        assertEquals("Start ELM", engine.evaluate("Start \$name"))
        assertTrue(engine.evaluate("true") as Boolean)
    }
}
