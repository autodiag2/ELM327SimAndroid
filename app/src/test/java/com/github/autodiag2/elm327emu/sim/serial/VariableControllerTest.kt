package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.sim.serial.block.logic.CurveVariableDrive
import com.github.autodiag2.elm327emu.sim.serial.block.logic.CyclicVariableDrive
import com.github.autodiag2.elm327emu.sim.serial.block.logic.ExpressionVariableDrive
import com.github.autodiag2.elm327emu.sim.serial.block.logic.RandomVariableDrive
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableCurvePoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VariableControllerTest {

    private fun engine() = SerialExpressionEngine(mutableMapOf(), { "\r\n" })

    @Test
    fun curveInterpolatesBetweenPointsAndClampsAtEnds() {
        val drive = CurveVariableDrive(
            "speed",
            mutableListOf(
                VariableCurvePoint(0.0, 0.0),
                VariableCurvePoint(50.0, 20.0),
                VariableCurvePoint(100.0, 100.0)
            ),
            relativeY = false
        )

        assertEquals(0.0, drive.evaluate(-10.0, engine()) as Double, 0.000001)
        assertEquals(60.0, drive.evaluate(75.0, engine()) as Double, 0.000001)
        assertEquals(100.0, drive.evaluate(120.0, engine()) as Double, 0.000001)
    }

    @Test
    fun relativeCurveMapsNormalizedYIntoConfiguredRange() {
        val drive = CurveVariableDrive(
            "speed",
            mutableListOf(
                VariableCurvePoint(0.0, 0.0),
                VariableCurvePoint(100.0, 1.0)
            ),
            minimum = 10.0,
            maximum = 110.0
        )

        assertEquals(60.0, drive.evaluate(50.0, engine()) as Double, 0.000001)
    }

    @Test
    fun relativeCurveEvaluatesDynamicYBounds() {
        val engine = engine()
        engine.setVariable("low", 20.0)
        engine.setVariable("high", 60.0)
        val drive = CurveVariableDrive(
            "speed",
            mutableListOf(
                VariableCurvePoint(0.0, 0.0),
                VariableCurvePoint(100.0, 1.0)
            ),
            minimumExpression = "\$low",
            maximumExpression = "\$high"
        )

        assertEquals(30.0, drive.evaluate(25.0, engine) as Double, 0.000001)
    }

    @Test
    fun gearedCycleInterpolatesFromMinimumToMaximum() {
        val drive = CyclicVariableDrive("gear", 10.0, 40.0, 4)
        val engine = engine()

        assertEquals(10.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(20.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(30.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(40.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(10.0, drive.evaluate(0.0, engine) as Double, 0.000001)
    }

    @Test
    fun gearedCycleEvaluatesDynamicRangeExpressions() {
        val engine = engine()
        engine.setVariable("low", 5.0)
        engine.setVariable("high", 11.0)
        val drive = CyclicVariableDrive(
            targetVariable = "gear",
            gearCount = 4,
            minimumExpression = "\$low",
            maximumExpression = "\$high"
        )

        assertEquals(5.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(7.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(9.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(11.0, drive.evaluate(0.0, engine) as Double, 0.000001)
    }

    @Test
    fun expressionUsesInputAndOtherVariablesAndAcceptsAssignmentSyntax() {
        val engine = engine()
        engine.setVariable("rpm", 100.0)
        engine.setVariable("input", 20.0)
        val drive = ExpressionVariableDrive("speed", "\$speed = \$input * 2 + \$rpm")

        assertEquals(140.0, (drive.evaluate(20.0, engine) as Number).toDouble(), 0.000001)
    }

    @Test
    fun cyclicDriveRepeatsValues() {
        val drive = CyclicVariableDrive("gear", mutableListOf("1", "2", "3"))
        val engine = engine()

        assertEquals("1", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("2", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("3", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("1", engine.toText(drive.evaluate(0.0, engine)))
    }

    @Test
    fun randomDriveIsReproducibleFromItsSeed() {
        val first = RandomVariableDrive("value", 0.0, 1.0, 42L)
        val second = RandomVariableDrive("value", 0.0, 1.0, 42L)
        val engine = engine()

        repeat(5) {
            assertEquals(
                first.evaluate(0.0, engine) as Double,
                second.evaluate(0.0, engine) as Double,
                0.000001
            )
        }
        assertTrue((first.evaluate(0.0, engine) as Double) in 0.0..1.0)
    }
}
