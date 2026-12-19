package com.github.autodiag2.elm327emu.sim.script.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BlockConfigurationExpressionTest {

    @Test
    fun interpolatesStringConfigurationValues() {
        val engine = ScriptExpressionEngine(
            mutableMapOf("signalName" to "Engine speed"),
            { "\r\n" }
        )

        val expression = BlockConfigurationExpression(
            expression = "Signal: \$signalName",
            type = ConfigurationExpressionType.STRING,
            fallback = "Signal"
        )

        assertEquals("Signal: Engine speed", expression.evaluate(engine))
    }

    @Test
    fun convertsStringVariablesToNumericConfigurationValues() {
        val engine = ScriptExpressionEngine(
            mutableMapOf(
                "rpm" to "42.5",
                "timeout" to "250"
            ),
            { "\r\n" }
        )

        val minimum = BlockConfigurationExpression(
            expression = "\$rpm",
            type = ConfigurationExpressionType.DOUBLE,
            fallback = "0.0"
        )
        val timeout = BlockConfigurationExpression(
            expression = "\$timeout",
            type = ConfigurationExpressionType.INTEGER,
            fallback = "100"
        )

        assertEquals(42.5, minimum.evaluate(engine) as Double, 0.000001)
        assertEquals(250, timeout.evaluate(engine))
    }

    @Test
    fun usesFallbackWhenVariableCannotBeParsedAsRequestedType() {
        val engine = ScriptExpressionEngine(
            mutableMapOf(
                "notNumber" to "engine",
                "notInteger" to "2.5",
                "notBoolean" to "unknown"
            ),
            { "\r\n" }
        )

        val doubleValue = BlockConfigurationExpression(
            expression = "\$notNumber",
            type = ConfigurationExpressionType.DOUBLE,
            fallback = "12.5"
        )
        val integerValue = BlockConfigurationExpression(
            expression = "\$notInteger",
            type = ConfigurationExpressionType.INTEGER,
            fallback = "10"
        )
        val booleanValue = BlockConfigurationExpression(
            expression = "\$notBoolean",
            type = ConfigurationExpressionType.BOOLEAN,
            fallback = "false"
        )

        assertEquals(12.5, doubleValue.evaluate(engine) as Double, 0.000001)
        assertEquals(10, integerValue.evaluate(engine))
        assertEquals(false, booleanValue.evaluate(engine))
    }

    @Test
    fun usesFallbackWhenVariableIsUnavailable() {
        val engine = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })
        val expression = BlockConfigurationExpression(
            expression = "\$missing",
            type = ConfigurationExpressionType.INTEGER,
            fallback = "75"
        )

        assertEquals(75, expression.evaluate(engine))
    }
}
