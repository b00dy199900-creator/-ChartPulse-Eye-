package com.chartpulse.eye.vision

import kotlin.math.abs

enum class VisualTrendDirection {
    UP,
    DOWN,
    SIDEWAYS,
    UNDETERMINED
}

enum class VisualTrendStrength {
    STRONG,
    MODERATE,
    WEAK,
    NONE
}

data class ChartTrendAnalysis(
    val direction: VisualTrendDirection,
    val strength: VisualTrendStrength,
    val confidence: Float,
    val higherHighs: Boolean,
    val higherLows: Boolean,
    val lowerHighs: Boolean,
    val lowerLows: Boolean,
    val highSequenceConsistency: Float,
    val lowSequenceConsistency: Float,
    val priceDisplacementRatio: Float,
    val analyzedSwingPoints: Int,
    val evidence: List<String>
)

class ChartTrendAnalyzer {

    companion object {
        private const val MIN_SWINGS_PER_SIDE = 2
        private const val STRONG_THRESHOLD = 0.75f
        private const val MODERATE_THRESHOLD = 0.50f
    }

    fun analyze(structure: ChartStructure): ChartTrendAnalysis {
        val swings = structure.swingPoints.sortedBy { it.candleIndex }

        val highs = swings.filter { it.type == SwingType.HIGH }
        val lows = swings.filter { it.type == SwingType.LOW }

        if (
            highs.size < MIN_SWINGS_PER_SIDE ||
            lows.size < MIN_SWINGS_PER_SIDE
        ) {
            return emptyResult(swings.size)
        }

        // Screen Y decreases when price moves upward.
        val higherHighs = highs.last().y < highs[highs.size - 2].y
        val higherLows = lows.last().y < lows[lows.size - 2].y

        val lowerHighs = highs.last().y > highs[highs.size - 2].y
        val lowerLows = lows.last().y > lows[lows.size - 2].y

        val direction = when {
            higherHighs && higherLows ->
                VisualTrendDirection.UP

            lowerHighs && lowerLows ->
                VisualTrendDirection.DOWN

            structure.trend == MarketStructureTrend.SIDEWAYS ->
                VisualTrendDirection.SIDEWAYS

            else ->
                VisualTrendDirection.UNDETERMINED
        }

        // Rising price means decreasing screen Y.
        // Falling price means increasing screen Y.
        val highConsistency = when (direction) {
            VisualTrendDirection.UP ->
                sequenceConsistency(highs, rising = true)

            VisualTrendDirection.DOWN ->
                sequenceConsistency(highs, rising = false)

            else -> 0f
        }

        val lowConsistency = when (direction) {
            VisualTrendDirection.UP ->
                sequenceConsistency(lows, rising = true)

            VisualTrendDirection.DOWN ->
                sequenceConsistency(lows, rising = false)

            else -> 0f
        }

        val allY = swings.map { it.y }

        val totalRange = (
            allY.maxOrNull()!! - allY.minOrNull()!!
        ).coerceAtLeast(1).toFloat()

        val first = swings.first()
        val last = swings.last()

        val displacement = abs(last.y - first.y) / totalRange

        val consistency = when (direction) {
            VisualTrendDirection.UP,
            VisualTrendDirection.DOWN ->
                (highConsistency + lowConsistency) / 2f

            VisualTrendDirection.SIDEWAYS ->
                1f - displacement.coerceIn(0f, 1f)

            VisualTrendDirection.UNDETERMINED ->
                0f
        }.coerceIn(0f, 1f)

        val confidence = (
            structure.confidence.coerceIn(0f, 1f) * 0.55f +
                consistency * 0.30f +
                (swings.size.coerceAtMost(10) / 10f) * 0.15f
        ).coerceIn(0f, 1f)

        val strength = when {
            direction == VisualTrendDirection.UNDETERMINED ->
                VisualTrendStrength.NONE

            confidence >= STRONG_THRESHOLD && displacement >= 0.35f ->
                VisualTrendStrength.STRONG

            confidence >= MODERATE_THRESHOLD ->
                VisualTrendStrength.MODERATE

            else ->
                VisualTrendStrength.WEAK
        }

        val evidence = mutableListOf<String>()

        when (direction) {
            VisualTrendDirection.UP -> {
                evidence.add("القمم والقيعان الأخيرة تتحرك إلى أعلى")
                evidence.add("اتساق القمم: ${percent(highConsistency)}%")
                evidence.add("اتساق القيعان: ${percent(lowConsistency)}%")
            }

            VisualTrendDirection.DOWN -> {
                evidence.add("القمم والقيعان الأخيرة تتحرك إلى أسفل")
                evidence.add("اتساق القمم: ${percent(highConsistency)}%")
                evidence.add("اتساق القيعان: ${percent(lowConsistency)}%")
            }

            VisualTrendDirection.SIDEWAYS ->
                evidence.add("لا يوجد توافق كافٍ لإثبات اتجاه صاعد أو هابط")

            VisualTrendDirection.UNDETERMINED ->
                evidence.add("بيانات القمم والقيعان غير كافية لتحديد الاتجاه")
        }

        if (displacement < 0.15f) {
            evidence.add("الإزاحة السعرية البصرية محدودة")
        }

        return ChartTrendAnalysis(
            direction = direction,
            strength = strength,
            confidence = confidence,
            higherHighs = higherHighs,
            higherLows = higherLows,
            lowerHighs = lowerHighs,
            lowerLows = lowerLows,
            highSequenceConsistency = highConsistency,
            lowSequenceConsistency = lowConsistency,
            priceDisplacementRatio = displacement.coerceIn(0f, 1f),
            analyzedSwingPoints = swings.size,
            evidence = evidence
        )
    }

    /**
     * rising=true:
     * Price rises while screen Y decreases.
     *
     * rising=false:
     * Price falls while screen Y increases.
     */
    private fun sequenceConsistency(
        points: List<SwingPoint>,
        rising: Boolean
    ): Float {
        if (points.size < 2) return 0f

        var matching = 0
        var comparisons = 0

        for (index in 1 until points.size) {
            val previous = points[index - 1].y
            val current = points[index].y

            if (current == previous) continue

            comparisons++

            val matches = if (rising) {
                current < previous
            } else {
                current > previous
            }

            if (matches) matching++
        }

        return if (comparisons == 0) {
            0f
        } else {
            matching.toFloat() / comparisons
        }
    }

    private fun percent(value: Float): Int =
        (value.coerceIn(0f, 1f) * 100f).toInt()

    private fun emptyResult(count: Int) = ChartTrendAnalysis(
        direction = VisualTrendDirection.UNDETERMINED,
        strength = VisualTrendStrength.NONE,
        confidence = 0f,
        higherHighs = false,
        higherLows = false,
        lowerHighs = false,
        lowerLows = false,
        highSequenceConsistency = 0f,
        lowSequenceConsistency = 0f,
        priceDisplacementRatio = 0f,
        analyzedSwingPoints = count,
        evidence = listOf("نقاط التأرجح غير كافية لتحليل الاتجاه")
    )
}
