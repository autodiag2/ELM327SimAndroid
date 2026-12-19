package com.github.autodiag2.elm327emu.sim.script.block.logic

import com.github.autodiag2.elm327emu.sim.script.engine.ScriptExpressionEngine
import java.util.Random
import org.json.JSONArray
import org.json.JSONObject

enum class VariableDriveType { CURVE, RANDOM, CYCLE, EXPRESSION }

data class VariableCurvePoint(val x: Double, val y: Double)

data class VariableDrivePreview(
    val value: String? = null,
    val unit: String? = null,
    val example: String? = null
)

internal fun evaluateVariableDrivePreviews(
    drives: List<VariableDrive>,
    input: Double,
    initialVariables: Map<String, Any?>,
    eolProvider: () -> String
): Map<String, VariableDrivePreview> {
    val engine = ScriptExpressionEngine(initialVariables.toMutableMap(), eolProvider)
    engine.setVariable("input", input)
    val previews = linkedMapOf<String, VariableDrivePreview>()

    for (drive in drives) {
        val result = runCatching {
            drive.copyDrive().evaluate(input, engine)
        }
        val value = result.getOrNull()
        if (result.isSuccess &&
            !ScriptExpressionEngine.isManagedSpecialVariable(drive.targetVariable)
        ) {
            engine.setVariable(drive.targetVariable, value)
        }
        val unit = (drive as? CurveVariableDrive)?.yUnit?.let {
            evaluatePreviewDisplayExpression(it, engine)
        }
        previews[drive.targetVariable] = if (result.isSuccess) {
            VariableDrivePreview(
                value = engine.toText(value),
                unit = unit
            )
        } else {
            VariableDrivePreview(
                unit = unit,
                example = when (drive) {
                    is CurveVariableDrive -> "${drive.minimum}–${drive.maximum}"
                    is RandomVariableDrive -> "${drive.minimum}–${drive.maximum}"
                    is CyclicVariableDrive -> drive.legacyValues?.firstOrNull()
                        ?: "${drive.minimum}–${drive.maximum}"
                    is ExpressionVariableDrive -> drive.expression
                }
            )
        }
    }

    return previews
}

private fun evaluatePreviewDisplayExpression(
    expression: String,
    engine: ScriptExpressionEngine
): String? {
    if (expression.isBlank()) return null
    val evaluated = runCatching {
        engine.toText(engine.evaluate(expression))
    }.getOrNull()
    return (evaluated ?: runCatching {
        engine.interpolate(expression)
    }.getOrDefault(expression)).takeIf { it.isNotBlank() }
}

sealed class VariableDrive(open var targetVariable: String) {
    abstract val type: VariableDriveType
    internal abstract fun evaluate(input: Double, engine: ScriptExpressionEngine): Any?
    abstract fun copyDrive(): VariableDrive
    abstract fun toJson(): JSONObject

    companion object {
        fun fromJson(json: JSONObject): VariableDrive? {
            val target = json.optString("target", "")
            if (!target.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) || ScriptExpressionEngine.isManagedSpecialVariable(target)) return null
            return when (runCatching { VariableDriveType.valueOf(json.optString("type")) }.getOrNull()) {
                VariableDriveType.CURVE -> {
                    val points = mutableListOf<VariableCurvePoint>()
                    json.optJSONArray("points")?.let { values ->
                        for (index in 0 until values.length()) {
                            val point = values.optJSONObject(index) ?: continue
                            val x = point.optDouble("x")
                            val y = point.optDouble("y")
                            if (x.isFinite() && y.isFinite()) {
                                points.add(VariableCurvePoint(x, y))
                            }
                        }
                    }
                    val normalizedOutput = json.optBoolean(
                        "normalizedOutput",
                        json.optBoolean("relativeY", false)
                    )
                    val minimum = json.optDouble("minimum", 0.0)
                    val maximum = json.optDouble("maximum", 100.0)
                    val outputMinimum = if (normalizedOutput) {
                        minimum
                    } else {
                        points.minOfOrNull { it.y } ?: minimum
                    }
                    val outputMaximum = if (normalizedOutput) {
                        maximum
                    } else {
                        points.maxOfOrNull { it.y } ?: maximum
                    }
                    val normalizedPoints = if (normalizedOutput) {
                        points
                    } else {
                        val outputRange = outputMaximum - outputMinimum
                        points.map { point ->
                            VariableCurvePoint(
                                point.x,
                                if (outputRange == 0.0) 0.0 else (point.y - outputMinimum) / outputRange
                            )
                        }
                    }
                    CurveVariableDrive(
                        targetVariable = target,
                        points = normalizedPoints.toMutableList(),
                        minimum = outputMinimum,
                        maximum = outputMaximum,
                        minimumExpression = json.optString("minimumExpression")
                            .takeIf { normalizedOutput && it.isNotBlank() },
                        maximumExpression = json.optString("maximumExpression")
                            .takeIf { normalizedOutput && it.isNotBlank() },
                        xUnit = json.optString("xUnit"),
                        yUnit = json.optString("yUnit"),
                        advancedMode = json.optBoolean("advancedMode", false)
                    )
                }
                VariableDriveType.RANDOM -> RandomVariableDrive(
                    target,
                    json.optDouble("minimum", 0.0),
                    json.optDouble("maximum", 100.0),
                    json.optLong("seed", 0L)
                )
                VariableDriveType.CYCLE -> {
                    val values = mutableListOf<String>()
                    json.optJSONArray("values")?.let { array ->
                        for (index in 0 until array.length()) values.add(array.optString(index))
                    }
                    CyclicVariableDrive(
                        targetVariable = target,
                        minimum = json.optDouble("minimum", 0.0),
                        maximum = json.optDouble("maximum", 100.0),
                        gearCount = json.optInt("gearCount", values.size.takeIf { it > 0 } ?: 4),
                        index = json.optInt("index", 0),
                        minimumExpression = json.optString("minimumExpression").takeIf { it.isNotBlank() },
                        maximumExpression = json.optString("maximumExpression").takeIf { it.isNotBlank() },
                        legacyValues = values.takeIf { json.has("values") },
                        reverse = json.optBoolean("reverse", true)
                    )
                }
                VariableDriveType.EXPRESSION -> ExpressionVariableDrive(target, json.optString("expression", "\$input"))
                null -> null
            }
        }
    }
}

class CurveVariableDrive(
    override var targetVariable: String,
    val points: MutableList<VariableCurvePoint> = mutableListOf(
        VariableCurvePoint(0.0, 0.0),
        VariableCurvePoint(100.0, 1.0)
    ),
    var minimum: Double = 0.0,
    var maximum: Double = 100.0,
    var minimumExpression: String? = null,
    var maximumExpression: String? = null,
    var xUnit: String = "",
    var yUnit: String = "",
    var advancedMode: Boolean = false
) : VariableDrive(targetVariable) {
    override val type = VariableDriveType.CURVE

    internal override fun evaluate(input: Double, engine: ScriptExpressionEngine): Any? {
        val sorted = points.sortedBy { it.x }
        if (sorted.isEmpty()) return 0.0
        val relativeValue = if (input <= sorted.first().x) {
            sorted.first().y
        } else if (input >= sorted.last().x) {
            sorted.last().y
        } else {
            val upper = sorted.indexOfFirst { it.x >= input }
            val left = sorted[upper - 1]
            val right = sorted[upper]
            if (right.x == left.x) {
                right.y
            } else {
                val fraction = (input - left.x) / (right.x - left.x)
                left.y + (right.y - left.y) * fraction
            }
        }
        val (resolvedMinimum, resolvedMaximum) = resolveDriveRange(
            minimum, maximum, minimumExpression, maximumExpression, engine
        )
        return resolvedMinimum + (resolvedMaximum - resolvedMinimum) * relativeValue
    }

    override fun copyDrive() = CurveVariableDrive(
        targetVariable,
        points.toMutableList(),
        minimum,
        maximum,
        minimumExpression,
        maximumExpression,
        xUnit,
        yUnit,
        advancedMode
    )

    override fun toJson() = JSONObject().apply {
        put("type", type.name)
        put("target", targetVariable)
        put("points", JSONArray().apply {
            points.forEach { put(JSONObject().put("x", it.x).put("y", it.y)) }
        })
        put("minimum", minimum)
        put("maximum", maximum)
        put("normalizedOutput", true)
        put("minimumExpression", minimumExpression.orEmpty())
        put("maximumExpression", maximumExpression.orEmpty())
        put("xUnit", xUnit)
        put("yUnit", yUnit)
        put("advancedMode", advancedMode)
    }
}

internal fun filterCurvePointsToRange(
    points: List<VariableCurvePoint>,
    minimum: Double,
    maximum: Double
): List<VariableCurvePoint> {
    val lowerBound = minOf(minimum, maximum)
    val upperBound = maxOf(minimum, maximum)
    return points.filter { it.x >= lowerBound && it.x <= upperBound }.sortedBy { it.x }
}

private fun resolveDriveRange(
    minimum: Double,
    maximum: Double,
    minimumExpression: String?,
    maximumExpression: String?,
    engine: ScriptExpressionEngine
): Pair<Double, Double> {
    val resolvedMinimum = evaluateDriveRangeValue(minimumExpression, minimum, engine)
    val resolvedMaximum = evaluateDriveRangeValue(maximumExpression, maximum, engine)
    return if (resolvedMinimum.isFinite() && resolvedMaximum.isFinite() && resolvedMinimum <= resolvedMaximum) {
        resolvedMinimum to resolvedMaximum
    } else {
        minimum to maximum
    }
}

private fun evaluateDriveRangeValue(
    expression: String?,
    fallback: Double,
    engine: ScriptExpressionEngine
): Double {
    if (expression.isNullOrBlank()) return fallback
    val value = runCatching { engine.evaluate(expression) }.getOrNull()
    val number = when (value) {
        is Number -> value.toDouble()
        is String -> value.trim().toDoubleOrNull()
        else -> null
    }
    return number?.takeIf { it.isFinite() } ?: fallback
}

class RandomVariableDrive(
    override var targetVariable: String,
    var minimum: Double = 0.0,
    var maximum: Double = 100.0,
    seed: Long = 0L
) : VariableDrive(targetVariable) {
    override val type = VariableDriveType.RANDOM
    var seed: Long = seed
        set(value) {
            field = value
            random = Random(value)
        }
    private var random = Random(seed)

    internal override fun evaluate(input: Double, engine: ScriptExpressionEngine): Any? =
        minimum + random.nextDouble() * (maximum - minimum)

    override fun copyDrive() = RandomVariableDrive(targetVariable, minimum, maximum, seed)

    override fun toJson() = JSONObject().apply {
        put("type", type.name)
        put("target", targetVariable)
        put("minimum", minimum)
        put("maximum", maximum)
        put("seed", seed)
    }
}

class CyclicVariableDrive(
    override var targetVariable: String,
    var minimum: Double = 0.0,
    var maximum: Double = 100.0,
    var gearCount: Int = 4,
    var index: Int = 0,
    var minimumExpression: String? = null,
    var maximumExpression: String? = null,
    var legacyValues: MutableList<String>? = null,
    var reverse: Boolean = true
) : VariableDrive(targetVariable) {
    override val type = VariableDriveType.CYCLE

    constructor(targetVariable: String, values: MutableList<String>, index: Int = 0) :
        this(targetVariable, index = index, legacyValues = values)

    internal override fun evaluate(input: Double, engine: ScriptExpressionEngine): Any? {
        val oldValues = legacyValues
        if (!oldValues.isNullOrEmpty()) {
            val count = oldValues.size
            val cycleLength = if (reverse && count > 1) (count - 1) * 2 else count
            val currentIndex = index.mod(cycleLength)
            index = (index + 1).mod(cycleLength)
            val valueIndex = if (reverse && currentIndex >= count) cycleLength - currentIndex else currentIndex
            return engine.evaluate(oldValues[valueIndex])
        }
        val count = gearCount.coerceAtLeast(1)
        val cycleLength = if (reverse && count > 1) (count - 1) * 2 else count
        val currentIndex = index.mod(cycleLength)
        index = (index + 1).mod(cycleLength)
        val valueIndex = if (reverse && currentIndex >= count) cycleLength - currentIndex else currentIndex
        val (resolvedMinimum, resolvedMaximum) = resolveDriveRange(
            minimum, maximum, minimumExpression, maximumExpression, engine
        )
        if (count == 1) return resolvedMinimum
        return resolvedMinimum +
            (resolvedMaximum - resolvedMinimum) * valueIndex.toDouble() / (count - 1).toDouble()
    }

    override fun copyDrive() = CyclicVariableDrive(
        targetVariable,
        minimum,
        maximum,
        gearCount,
        index,
        minimumExpression,
        maximumExpression,
        legacyValues?.toMutableList(),
        reverse
    )

    override fun toJson() = JSONObject().apply {
        put("type", type.name)
        put("target", targetVariable)
        put("minimum", minimum)
        put("maximum", maximum)
        put("gearCount", gearCount)
        put("index", index)
        put("minimumExpression", minimumExpression.orEmpty())
        put("maximumExpression", maximumExpression.orEmpty())
        put("reverse", reverse)
        legacyValues?.let { put("values", JSONArray(it)) }
    }
}

class ExpressionVariableDrive(
    override var targetVariable: String,
    var expression: String = "\$input"
) : VariableDrive(targetVariable) {
    override val type = VariableDriveType.EXPRESSION

    internal override fun evaluate(input: Double, engine: ScriptExpressionEngine): Any? {
        val assignment = Regex("^\\s*\\$" + Regex.escape(targetVariable) + "\\s*=\\s*")
        return engine.evaluate(assignment.replaceFirst(expression.trim(), ""))
    }

    override fun copyDrive() = ExpressionVariableDrive(targetVariable, expression)

    override fun toJson() = JSONObject().apply {
        put("type", type.name)
        put("target", targetVariable)
        put("expression", expression)
    }
}
