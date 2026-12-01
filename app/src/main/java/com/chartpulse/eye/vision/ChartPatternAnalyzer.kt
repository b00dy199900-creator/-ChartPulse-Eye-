package com.chartpulse.eye.vision

import kotlin.math.abs
import kotlin.math.max

enum class ChartPatternType {
    DOUBLE_TOP,
    DOUBLE_BOTTOM,
    HEAD_AND_SHOULDERS,
    INVERSE_HEAD_AND_SHOULDERS,
    ASCENDING_TRIANGLE,
    DESCENDING_TRIANGLE,
    SYMMETRICAL_TRIANGLE
}

enum class PatternDirection {
    BULLISH, BEARISH, NEUTRAL
}

data class ChartPatternCandidate(
    val type: ChartPatternType,
    val direction: PatternDirection,
    val startCandleIndex: Int,
    val endCandleIndex: Int,
    val confidence: Float,
    val description: String
)

data class ChartPatternAnalysis(
    val patterns: List<ChartPatternCandidate>,
    val primaryPattern: ChartPatternCandidate?,
    val analyzedSwingPoints: Int,
    val sourceStructureConfidence: Float,
    val breakoutConfirmed: Boolean = false
)

class ChartPatternAnalyzer {

    companion object {
        private const val MIN_SWINGS = 5
        private const val MIN_CONFIDENCE = 0.45f
        private const val MIN_STRUCTURE_CONFIDENCE = 0.25f
    }

    fun analyze(structure: ChartStructure): ChartPatternAnalysis {
        val swings = structure.swingPoints.sortedBy { it.candleIndex }

        if (swings.size < MIN_SWINGS ||
            structure.confidence < MIN_STRUCTURE_CONFIDENCE
        ) {
            return emptyResult(swings.size, structure.confidence)
        }

        val span = (swings.maxOf { it.y } - swings.minOf { it.y })
            .coerceAtLeast(1)
        val tolerance = max(3f, span * 0.08f)
        val found = mutableListOf<ChartPatternCandidate>()

        detectDoubleTop(swings, tolerance, structure.confidence)?.let {
            found.add(it)
        }
        detectDoubleBottom(swings, tolerance, structure.confidence)?.let {
            found.add(it)
        }
        detectHeadAndShoulders(swings, tolerance, structure.confidence)?.let {
            found.add(it)
        }
        detectInverseHeadAndShoulders(
            swings, tolerance, structure.confidence
        )?.let {
            found.add(it)
        }

        found.addAll(
            detectTriangles(swings, tolerance, structure.confidence)
        )

        val ranked = found
            .filter { it.confidence >= MIN_CONFIDENCE }
            .sortedByDescending { it.confidence }

        return ChartPatternAnalysis(
            patterns = ranked,
            primaryPattern = ranked.firstOrNull(),
            analyzedSwingPoints = swings.size,
            sourceStructureConfidence =
                structure.confidence.coerceIn(0f, 1f),
            breakoutConfirmed = false
        )
    }

    private fun detectDoubleTop(
        swings: List<SwingPoint>,
        tolerance: Float,
        confidence: Float
    ): ChartPatternCandidate? {
        val highs = swings.filter { it.type == SwingType.HIGH }
        if (highs.size < 2) return null

        val first = highs[highs.size - 2]
        val second = highs.last()

        val hasValley = swings.any {
            it.type == SwingType.LOW &&
                it.candleIndex > first.candleIndex &&
                it.candleIndex < second.candleIndex
        }

        if (!hasValley || abs(first.y - second.y) > tolerance) {
            return null
        }

        return candidate(
            ChartPatternType.DOUBLE_TOP,
            PatternDirection.BEARISH,
            first, second, confidence,
            "قمتان متقاربتان بصريًا؛ احتمال قمة مزدوجة"
        )
    }

    private fun detectDoubleBottom(
        swings: List<SwingPoint>,
        tolerance: Float,
        confidence: Float
    ): ChartPatternCandidate? {
        val lows = swings.filter { it.type == SwingType.LOW }
        if (lows.size < 2) return null

        val first = lows[lows.size - 2]
        val second = lows.last()

        val hasPeak = swings.any {
            it.type == SwingType.HIGH &&
                it.candleIndex > first.candleIndex &&
                it.candleIndex < second.candleIndex
        }

        if (!hasPeak || abs(first.y - second.y) > tolerance) {
            return null
        }

        return candidate(
            ChartPatternType.DOUBLE_BOTTOM,
            PatternDirection.BULLISH,
            first, second, confidence,
            "قاعان متقاربان بصريًا؛ احتمال قاع مزدوج"
        )
    }

    private fun detectHeadAndShoulders(
        swings: List<SwingPoint>,
        tolerance: Float,
        confidence: Float
    ): ChartPatternCandidate? {
        val p = swings.takeLast(5)

        if (p.map { it.type } != listOf(
                SwingType.HIGH, SwingType.LOW, SwingType.HIGH,
                SwingType.LOW, SwingType.HIGH
            )
        ) return null

        val left = p[0]
        val head = p[2]
        val right = p[4]

        if (abs(left.y - right.y) > tolerance ||
            head.y >= left.y - tolerance * 0.25f ||
            head.y >= right.y - tolerance * 0.25f
        ) return null

        return candidate(
            ChartPatternType.HEAD_AND_SHOULDERS,
            PatternDirection.BEARISH,
            left, right, confidence,
            "نمط يشبه الرأس والكتفين؛ خط الرقبة غير مؤكد"
        )
    }

    private fun detectInverseHeadAndShoulders(
        swings: List<SwingPoint>,
        tolerance: Float,
        confidence: Float
    ): ChartPatternCandidate? {
        val p = swings.takeLast(5)

        if (p.map { it.type } != listOf(
                SwingType.LOW, SwingType.HIGH, SwingType.LOW,
                SwingType.HIGH, SwingType.LOW
            )
        ) return null

        val left = p[0]
        val head = p[2]
        val right = p[4]

        if (abs(left.y - right.y) > tolerance ||
            head.y <= left.y + tolerance * 0.25f ||
            head.y <= right.y + tolerance * 0.25f
        ) return null

        return candidate(
            ChartPatternType.INVERSE_HEAD_AND_SHOULDERS,
            PatternDirection.BULLISH,
            left, right, confidence,
            "نمط يشبه الرأس والكتفين المعكوس؛ خط الرقبة غير مؤكد"
        )
    }

    private fun detectTriangles(
        swings: List<SwingPoint>,
        tolerance: Float,
        confidence: Float
    ): List<ChartPatternCandidate> {
        val highs = swings.filter { it.type == SwingType.HIGH }.takeLast(3)
        val lows = swings.filter { it.type == SwingType.LOW }.takeLast(3)

        if (highs.size < 3 || lows.size < 3) return emptyList()

        val flatHighs =
            highs.maxOf { it.y } - highs.minOf { it.y } <= tolerance
        val flatLows =
            lows.maxOf { it.y } - lows.minOf { it.y } <= tolerance

        // Pixel Y decreases when price rises.
        val fallingHighs = highs.last().y > highs.first().y + tolerance * 0.25f
        val risingLows = lows.last().y < lows.first().y - tolerance * 0.25f

        val points = (highs + lows).sortedBy { it.candleIndex }
        val start = points.first()
        val end = points.last()
        val result = mutableListOf<ChartPatternCandidate>()

        when {
            flatHighs && risingLows -> result.add(
                candidate(
                    ChartPatternType.ASCENDING_TRIANGLE,
                    PatternDirection.BULLISH,
                    start, end, confidence,
                    "قمم شبه أفقية وقيعان صاعدة؛ مثلث صاعد محتمل"
                )
            )

            flatLows && fallingHighs -> result.add(
                candidate(
                    ChartPatternType.DESCENDING_TRIANGLE,
                    PatternDirection.BEARISH,
                    start, end, confidence,
                    "قيعان شبه أفقية وقمم هابطة؛ مثلث هابط محتمل"
                )
            )

            fallingHighs && risingLows -> result.add(
                candidate(
                    ChartPatternType.SYMMETRICAL_TRIANGLE,
                    PatternDirection.NEUTRAL,
                    start, end, confidence,
                    "قمم هابطة وقيعان صاعدة؛ مثلث متماثل محتمل"
                )
            )
        }

        return result
    }

    private fun candidate(
        type: ChartPatternType,
        direction: PatternDirection,
        start: SwingPoint,
        end: SwingPoint,
        sourceConfidence: Float,
        description: String
    ) = ChartPatternCandidate(
        type = type,
        direction = direction,
        startCandleIndex = minOf(start.candleIndex, end.candleIndex),
        endCandleIndex = maxOf(start.candleIndex, end.candleIndex),
        confidence = (
            sourceConfidence.coerceIn(0f, 1f) * 0.75f + 0.10f
        ).coerceIn(0f, 0.85f),
        description = description
    )

    private fun emptyResult(
        count: Int,
        confidence: Float
    ) = ChartPatternAnalysis(
        patterns = emptyList(),
        primaryPattern = null,
        analyzedSwingPoints = count,
        sourceStructureConfidence = confidence.coerceIn(0f, 1f),
        breakoutConfirmed = false
    )
}
