package com.github.autodiag2.elm327emu.sim.script.block.logic

import com.github.autodiag2.elm327emu.sim.script.engine.ScriptExpressionEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VariableControllerTest {

    private fun engine() = ScriptExpressionEngine(mutableMapOf(), { "\r\n" })

    @Test
    fun curveInterpolatesNormalizedPointsAndClampsAtConfiguredOutputRange() {
        val drive = CurveVariableDrive(
            "speed",
            mutableListOf(
                VariableCurvePoint(0.0, 0.0),
                VariableCurvePoint(50.0, 0.2),
                VariableCurvePoint(100.0, 1.0)
            ),
            minimum = 0.0,
            maximum = 100.0
        )

        assertEquals(0.0, drive.evaluate(-10.0, engine()) as Double, 0.000001)
        assertEquals(60.0, drive.evaluate(75.0, engine()) as Double, 0.000001)
        assertEquals(100.0, drive.evaluate(120.0, engine()) as Double, 0.000001)
    }

    @Test
    fun curveEvaluatesArithmeticOutputBoundExpressions() {
        val engine = engine()
        engine.setVariable("low", 10.0)
        engine.setVariable("span", 40.0)
        val drive = CurveVariableDrive(
            "speed",
            mutableListOf(
                VariableCurvePoint(0.0, 0.0),
                VariableCurvePoint(100.0, 1.0)
            ),
            minimumExpression = "\$low + 5",
            maximumExpression = "\$low + \$span * 2 + 5"
        )

        assertEquals(15.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(55.0, drive.evaluate(50.0, engine) as Double, 0.000001)
        assertEquals(95.0, drive.evaluate(100.0, engine) as Double, 0.000001)
    }

    @Test
    fun controllerPrunesCurvePointsOutsideItsInputRangeWhenEvaluatingDrives() {
        val curve = CurveVariableDrive(
            "speed",
            mutableListOf(
                VariableCurvePoint(-10.0, 0.0),
                VariableCurvePoint(20.0, 0.2),
                VariableCurvePoint(60.0, 0.6),
                VariableCurvePoint(120.0, 1.0)
            )
        )
        val controller = VariableControllerBlockController(
            inputValue = 50.0,
            inputMinimum = 10.0,
            inputMaximum = 80.0,
            drives = mutableListOf(curve)
        )

        controller.evaluateDrives(engine(), advanceDiscreteDrives = false)

        assertEquals(
            listOf(
                VariableCurvePoint(20.0, 0.2),
                VariableCurvePoint(60.0, 0.6)
            ),
            curve.points
        )
    }

    @Test
    fun driverPreviewTracksSliderInputAndDisplaysCurveUnit() {
        val drive = CurveVariableDrive(
            "speed",
            mutableListOf(
                VariableCurvePoint(0.0, 0.0),
                VariableCurvePoint(100.0, 1.0)
            ),
            minimum = 0.0,
            maximum = 200.0,
            yUnit = "km/h"
        )

        val preview = evaluateVariableDrivePreviews(
            drives = listOf(drive),
            input = 25.0,
            initialVariables = emptyMap(),
            eolProvider = { "\r\n" }
        ).getValue("speed")

        assertEquals("50", preview.value)
        assertEquals("km/h", preview.unit)
    }

    @Test
    fun driverPreviewEvaluatesEarlierDrivesWithoutChangingTheirState() {
        val cycle = CyclicVariableDrive(
            targetVariable = "gear",
            minimum = 0.0,
            maximum = 3.0,
            gearCount = 4,
            index = 1,
            reverse = false
        )
        val expression = ExpressionVariableDrive("twice", "\$input * 2")
        val curve = CurveVariableDrive(
            targetVariable = "speed",
            points = mutableListOf(
                VariableCurvePoint(0.0, 0.0),
                VariableCurvePoint(100.0, 1.0)
            ),
            minimumExpression = "\$twice",
            maximumExpression = "\$twice + 100",
            yUnit = "km/h"
        )

        val previews = evaluateVariableDrivePreviews(
            drives = listOf(cycle, expression, curve),
            input = 25.0,
            initialVariables = emptyMap(),
            eolProvider = { "\r\n" }
        )

        assertEquals("1", previews.getValue("gear").value)
        assertEquals("50", previews.getValue("twice").value)
        assertEquals("75", previews.getValue("speed").value)
        assertEquals(1, cycle.index)
        assertEquals("km/h", previews.getValue("speed").unit)
    }

    @Test
    fun curvePointsOutsideControllerInputRangeAreRemovedWithoutMovingRemainingPoints() {
        val points = listOf(
            VariableCurvePoint(-10.0, 0.0),
            VariableCurvePoint(20.0, 0.2),
            VariableCurvePoint(60.0, 0.6),
            VariableCurvePoint(120.0, 1.0)
        )

        assertEquals(
            listOf(
                VariableCurvePoint(20.0, 0.2),
                VariableCurvePoint(60.0, 0.6)
            ),
            filterCurvePointsToRange(points, 0.0, 100.0)
        )
        assertEquals(
            listOf(VariableCurvePoint(60.0, 0.6)),
            filterCurvePointsToRange(points, 30.0, 80.0)
        )
    }

    @Test
    fun curveMapsNormalizedYIntoConfiguredOutputRange() {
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
    fun curveEvaluatesDynamicOutputBounds() {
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
        val drive = CyclicVariableDrive("gear", 10.0, 40.0, 4, reverse = false)
        val engine = engine()

        assertEquals(10.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(20.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(30.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(40.0, drive.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(10.0, drive.evaluate(0.0, engine) as Double, 0.000001)
    }

    @Test
    fun gearedCycleReversesByDefaultAfterReachingMaximum() {
        val drive = CyclicVariableDrive("gear", 0.0, 100.0, 4)
        val expected = listOf(
            0.0,
            100.0 / 3.0,
            200.0 / 3.0,
            100.0,
            200.0 / 3.0,
            100.0 / 3.0,
            0.0,
            100.0 / 3.0
        )

        expected.forEach { value ->
            assertEquals(value, drive.evaluate(0.0, engine()) as Double, 0.000001)
        }
    }

    @Test
    fun cycleReverseSettingSurvivesCopyAndJsonRoundTrip() {
        val drive = CyclicVariableDrive("gear", 0.0, 100.0, 4, reverse = false)
        val copy = drive.copyDrive() as CyclicVariableDrive
        val restored = VariableDrive.fromJson(drive.toJson()) as CyclicVariableDrive

        assertEquals(false, copy.reverse)
        assertEquals(false, restored.reverse)
    }

    @Test
    fun variableControllerAdvancedModeSurvivesJsonRoundTrip() {
        val controller = VariableControllerBlockController(inputAdvancedMode = true)
        val restored = VariableControllerBlockBehavior.fromJson(
            VariableControllerBlockBehavior.toJsonContent(controller),
            1
        ) as VariableControllerBlockController

        assertEquals(true, restored.inputAdvancedMode)
    }

    @Test
    fun variableControllerUsesInheritedAdvancedModeState() {
        val controller = VariableControllerBlockController(inputAdvancedMode = true)

        assertTrue(controller.hasAdvancedSettings)
        assertTrue(controller.advancedModeEnabled)

        controller.advancedModeEnabled = false

        assertEquals(false, controller.inputAdvancedMode)
    }

    @Test
    fun legacyAbsoluteCurvePointsMigrateToNormalizedOutputRange() {
        val legacy = CurveVariableDrive(
            "speed",
            mutableListOf(
                VariableCurvePoint(0.0, 10.0),
                VariableCurvePoint(100.0, 110.0)
            )
        ).toJson().apply {
            put("relativeY", false)
            remove("normalizedOutput")
        }

        val restored = VariableDrive.fromJson(legacy) as CurveVariableDrive

        assertEquals(10.0, restored.minimum, 0.000001)
        assertEquals(110.0, restored.maximum, 0.000001)
        assertEquals(0.0, restored.points.first().y, 0.000001)
        assertEquals(1.0, restored.points.last().y, 0.000001)
        assertEquals(60.0, restored.evaluate(50.0, engine()) as Double, 0.000001)
        assertEquals(true, restored.toJson().optBoolean("normalizedOutput"))
        assertEquals(false, restored.toJson().has("relativeY"))
    }

    @Test
    fun curveAdvancedModeSurvivesCopyAndJsonRoundTrip() {
        val drive = CurveVariableDrive("speed", advancedMode = true)
        val copy = drive.copyDrive() as CurveVariableDrive
        val restored = VariableDrive.fromJson(drive.toJson()) as CurveVariableDrive
        val legacy = drive.toJson().apply { remove("advancedMode") }
        val restoredLegacy = VariableDrive.fromJson(legacy) as CurveVariableDrive

        assertEquals(true, copy.advancedMode)
        assertEquals(true, restored.advancedMode)
        assertEquals(false, restoredLegacy.advancedMode)
    }

    @Test
    fun curveAxisUnitsSurviveCopyAndJsonRoundTrip() {
        val drive = CurveVariableDrive(
            "speed",
            xUnit = "rpm",
            yUnit = "km/h"
        )
        val copy = drive.copyDrive() as CurveVariableDrive
        val restored = VariableDrive.fromJson(drive.toJson()) as CurveVariableDrive

        assertEquals("rpm", copy.xUnit)
        assertEquals("km/h", copy.yUnit)
        assertEquals("rpm", restored.xUnit)
        assertEquals("km/h", restored.yUnit)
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
    fun curveAndCycleUseConfiguredBoundsWhenExpressionsAreReversed() {
        val engine = engine()
        engine.setVariable("low", 80.0)
        engine.setVariable("high", 20.0)
        val curve = CurveVariableDrive(
            "speed", minimum = 10.0, maximum = 30.0,
            minimumExpression = "\$low", maximumExpression = "\$high"
        )
        val cycle = CyclicVariableDrive(
            "gear", minimum = 10.0, maximum = 30.0, gearCount = 2,
            minimumExpression = "\$low", maximumExpression = "\$high", reverse = false
        )

        assertEquals(20.0, curve.evaluate(50.0, engine) as Double, 0.000001)
        assertEquals(10.0, cycle.evaluate(0.0, engine) as Double, 0.000001)
        assertEquals(30.0, cycle.evaluate(0.0, engine) as Double, 0.000001)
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
        val drive = CyclicVariableDrive("gear", legacyValues = mutableListOf("1", "2", "3"), reverse = false)
        val engine = engine()

        assertEquals("1", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("2", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("3", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("1", engine.toText(drive.evaluate(0.0, engine)))
    }

    @Test
    fun legacyCyclicDriveReversesByDefault() {
        val drive = CyclicVariableDrive("gear", mutableListOf("1", "2", "3"))
        val engine = engine()

        assertEquals("1", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("2", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("3", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("2", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("1", engine.toText(drive.evaluate(0.0, engine)))
        assertEquals("2", engine.toText(drive.evaluate(0.0, engine)))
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
