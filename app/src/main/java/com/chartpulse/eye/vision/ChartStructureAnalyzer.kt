package com.chartpulse.eye.vision

import kotlin.math.abs
import kotlin.math.max

enum class MarketStructureTrend {
    UP,
    DOWN,
    SIDEWAYS,
    UNDETERMINED
}

enum class SwingType {
    HIGH,
    LOW
}

data class SwingPoint(
    val candleIndex: Int,
    val x: Int,
    val y: Int,
    val type: SwingType
)

data class ChartStructure(
    val trend: MarketStructureTrend,
    val swingPoints: List<SwingPoint>,
    val higherHighs: Boolean,
    val higherLows: Boolean,
    val lowerHighs: Boolean,
    val lowerLows: Boolean,
    val averageRangeRatio: Float,
    val candleOverlapRatio: Float,
    val momentumRatio: Float,
    val confidence: Float,
    val analyzedCandles: Int
)

class ChartStructureAnalyzer {

    companion object {
        private const val PIVOT_RADIUS = 2
        private const val MIN_CANDLES = 7
    }

    fun analyze(
        analysis: CandleAnalysis
    ): ChartStructure {
        val candles = analysis.candles.sortedBy { it.left }
        val imageHeight = analysis.imageHeight

        if (candles.size < MIN_CANDLES || imageHeight <= 0) {
            return emptyResult(candles.size)
        }

        val swings = detectSwings(candles)

        val highs = swings.filter { it.type == SwingType.HIGH }
        val lows = swings.filter { it.type == SwingType.LOW }

        val higherHighs = hasHigherHighs(highs)
        val higherLows = hasHigherLows(lows)
        val lowerHighs = hasLowerHighs(highs)
        val lowerLows = hasLowerLows(lows)

        val trend = when {
            higherHighs && higherLows ->
                MarketStructureTrend.UP

            lowerHighs && lowerLows ->
                MarketStructureTrend.DOWN

            highs.size >= 2 && lows.size >= 2 ->
                MarketStructureTrend.SIDEWAYS

            else ->
                MarketStructureTrend.UNDETERMINED
        }

        val averageRange = candles.map {
            (it.low - it.high).coerceAtLeast(0)
        }.average().toFloat()

        val averageRangeRatio =
            (averageRange / imageHeight).coerceIn(0f, 1f)

        val overlapRatio = calculateOverlap(candles)

        val momentumRatio = calculateMomentum(
            candles,
            imageHeight
        )

        val confidence = calculateConfidence(
            candles,
            swings,
            trend,
            imageHeight
        )

        return ChartStructure(
            trend = trend,
            swingPoints = swings,
            higherHighs = higherHighs,
            higherLows = higherLows,
            lowerHighs = lowerHighs,
            lowerLows = lowerLows,
            averageRangeRatio = averageRangeRatio,
            candleOverlapRatio = overlapRatio,
            momentumRatio = momentumRatio,
            confidence = confidence,
            analyzedCandles = candles.size
        )
    }

    private fun detectSwings(
        candles: List<CandleCandidate>
    ): List<SwingPoint> {
        val result = mutableListOf<SwingPoint>()

        if (candles.size < PIVOT_RADIUS * 2 + 1) {
            return result
        }

        for (index in PIVOT_RADIUS until candles.size - PIVOT_RADIUS) {
            val current = candles[index]

            val neighbors = (
                index - PIVOT_RADIUS until index + PIVOT_RADIUS + 1
            ).filter { it != index }

            val isHigh = neighbors.all {
                current.high < candles[it].high
            }

            val isLow = neighbors.all {
                current.low > candles[it].low
            }

            if (isHigh) {
                result.add(
                    SwingPoint(
                        candleIndex = index,
                        x = (current.left + current.right) / 2,
                        y = current.high,
                        type = SwingType.HIGH
                    )
                )
            }

            if (isLow) {
                result.add(
                    SwingPoint(
                        candleIndex = index,
                        x = (current.left + current.right) / 2,
                        y = current.low,
                        type = SwingType.LOW
                    )
                )
            }
        }

        return result.sortedBy { it.candleIndex }
    }

    private fun hasHigherHighs(
        highs: List<SwingPoint>
    ): Boolean {
        if (highs.size < 2) return false

        val previous = highs[highs.size - 2]
        val latest = highs.last()

        // Pixel Y decreases as chart price rises.
        return latest.y < previous.y
    }

    private fun hasHigherLows(
        lows: List<SwingPoint>
    ): Boolean {
        if (lows.size < 2) return false

        val previous = lows[lows.size - 2]
        val latest = lows.last()

        return latest.y < previous.y
    }

    private fun hasLowerHighs(
        highs: List<SwingPoint>
    ): Boolean {
        if (highs.size < 2) return false

        val previous = highs[highs.size - 2]
        val latest = highs.last()

        return latest.y > previous.y
    }

    private fun hasLowerLows(
        lows: List<SwingPoint>
    ): Boolean {
        if (lows.size < 2) return false

        val previous = lows[lows.size - 2]
        val latest = lows.last()

        return latest.y > previous.y
    }

    private fun calculateOverlap(
        candles: List<CandleCandidate>
    ): Float {
        if (candles.size < 2) return 0f

        var overlapCount = 0

        for (index in 1 until candles.size) {
            val previous = candles[index - 1]
            val current = candles[index]

            val overlapTop = max(previous.high, current.high)
            val overlapBottom = minOf(previous.low, current.low)

            val overlap = (overlapBottom - overlapTop).coerceAtLeast(0)

            val previousRange =
                (previous.low - previous.high).coerceAtLeast(1)

            val currentRange =
                (current.low - current.high).coerceAtLeast(1)

            val smallerRange = minOf(previousRange, currentRange)

            if (overlap.toFloat() / smallerRange >= 0.50f) {
                overlapCount++
            }
        }

        return overlapCount.toFloat() / (candles.size - 1)
    }

    private fun calculateMomentum(
        candles: List<CandleCandidate>,
        imageHeight: Int
    ): Float {
        if (candles.size < 2 || imageHeight <= 0) return 0f

        val sampleSize = minOf(8, candles.size)
        val recent = candles.takeLast(sampleSize)

        fun closeY(candle: CandleCandidate): Int {
            return when (candle.direction) {
                CandleDirection.BULLISH -> candle.bodyTop
                CandleDirection.BEARISH -> candle.bodyBottom
                CandleDirection.UNKNOWN ->
                    (candle.bodyTop + candle.bodyBottom) / 2
            }
        }

        val first = closeY(recent.first())
        val last = closeY(recent.last())

        // Positive means upward movement in chart coordinates.
        return ((first - last).toFloat() / imageHeight)
            .coerceIn(-1f, 1f)
    }

    private fun calculateConfidence(
        candles: List<CandleCandidate>,
        swings: List<SwingPoint>,
        trend: MarketStructureTrend,
        imageHeight: Int
    ): Float {
        if (candles.isEmpty() || imageHeight <= 0) return 0f

        val averageCandleConfidence = candles.map {
            it.confidence.coerceIn(0f, 1f)
        }.average().toFloat()

        val swingEvidence =
            (swings.size / 6f).coerceIn(0f, 1f)

        val trendEvidence = when (trend) {
            MarketStructureTrend.UP,
            MarketStructureTrend.DOWN -> 1f

            MarketStructureTrend.SIDEWAYS -> 0.65f

            MarketStructureTrend.UNDETERMINED -> 0.25f
        }

        return (
            averageCandleConfidence * 0.50f +
            swingEvidence * 0.25f +
            trendEvidence * 0.25f
        ).coerceIn(0f, 1f)
    }

    private fun emptyResult(
        candleCount: Int
    ): ChartStructure {
        return ChartStructure(
            trend = MarketStructureTrend.UNDETERMINED,
            swingPoints = emptyList(),
            higherHighs = false,
            higherLows = false,
            lowerHighs = false,
            lowerLows = false,
            averageRangeRatio = 0f,
            candleOverlapRatio = 0f,
            momentumRatio = 0f,
            confidence = 0f,
            analyzedCandles = candleCount
        )
    }
}
