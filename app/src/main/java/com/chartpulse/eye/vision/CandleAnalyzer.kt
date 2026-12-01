package com.chartpulse.eye.vision

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max

enum class CandleDirection {
    BULLISH,
    BEARISH,
    UNKNOWN
}

data class CandleCandidate(
    val left: Int,
    val right: Int,
    val high: Int,
    val low: Int,
    val bodyTop: Int,
    val bodyBottom: Int,
    val upperWickLength: Int,
    val lowerWickLength: Int,
    val direction: CandleDirection,
    val confidence: Float
)

data class CandleAnalysis(
    val candles: List<CandleCandidate>,
    val acceptedCount: Int,
    val rejectedCount: Int,
    val imageWidth: Int,
    val imageHeight: Int
)

class CandleAnalyzer {

    companion object {
        private const val MAX_SAMPLE_WIDTH = 1200
        private const val MAX_SAMPLE_HEIGHT = 900
        private const val MIN_CONFIDENCE = 0.62f
        private const val MAX_CANDLE_SAMPLE_WIDTH = 18
    }

    private data class ColumnSample(
        val x: Int,
        val direction: CandleDirection,
        val coloredCount: Int,
        val purity: Float
    )

    private data class CandleGroup(
        val columns: List<ColumnSample>,
        val direction: CandleDirection
    )

    fun analyze(bitmap: Bitmap): CandleAnalysis {
        require(!bitmap.isRecycled) { "Bitmap is recycled" }
        require(bitmap.width >= 100 && bitmap.height >= 80) {
            "Chart image is too small"
        }

        val xStep = max(1, bitmap.width / MAX_SAMPLE_WIDTH)
        val yStep = max(1, bitmap.height / MAX_SAMPLE_HEIGHT)

        val columns = scanColumns(bitmap, xStep, yStep)
        val groups = buildGroups(columns)

        val accepted = mutableListOf<CandleCandidate>()
        var rejected = 0

        for (group in groups) {
            val candidate = analyzeGroup(
                bitmap,
                group,
                xStep,
                yStep
            )

            if (candidate != null && candidate.confidence >= MIN_CONFIDENCE) {
                accepted.add(candidate)
            } else {
                rejected++
            }
        }

        return CandleAnalysis(
            candles = accepted.sortedBy { it.left },
            acceptedCount = accepted.size,
            rejectedCount = rejected,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height
        )
    }

    private fun scanColumns(
        bitmap: Bitmap,
        xStep: Int,
        yStep: Int
    ): List<ColumnSample> {
        val result = mutableListOf<ColumnSample>()

        var x = 0
        while (x < bitmap.width) {
            var redCount = 0
            var greenCount = 0
            var y = 0

            while (y < bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                val direction = classifyColor(pixel)

                when (direction) {
                    CandleDirection.BULLISH -> greenCount++
                    CandleDirection.BEARISH -> redCount++
                    CandleDirection.UNKNOWN -> Unit
                }

                y += yStep
            }

            val total = redCount + greenCount
            val dominant = max(redCount, greenCount)
            val purity = if (total == 0) 0f else dominant.toFloat() / total

            if (dominant >= 2 && purity >= 0.65f) {
                result.add(
                    ColumnSample(
                        x = x,
                        direction = if (greenCount > redCount) {
                            CandleDirection.BULLISH
                        } else {
                            CandleDirection.BEARISH
                        },
                        coloredCount = dominant,
                        purity = purity
                    )
                )
            }

            x += xStep
        }

        return result
    }

    private fun classifyColor(pixel: Int): CandleDirection {
        val red = (pixel shr 16) and 0xFF
        val green = (pixel shr 8) and 0xFF
        val blue = pixel and 0xFF

        val isGreen =
            green > red * 1.25f &&
            green > blue * 1.10f &&
            green - red >= 35

        val isRed =
            red > green * 1.25f &&
            red > blue * 1.15f &&
            red - green >= 35

        return when {
            isGreen -> CandleDirection.BULLISH
            isRed -> CandleDirection.BEARISH
            else -> CandleDirection.UNKNOWN
        }
    }

    private fun buildGroups(
        columns: List<ColumnSample>
    ): List<CandleGroup> {
        if (columns.isEmpty()) return emptyList()

        val groups = mutableListOf<CandleGroup>()
        var current = mutableListOf<ColumnSample>()
        var direction = CandleDirection.UNKNOWN

        fun finishGroup() {
            if (current.isNotEmpty()) {
                groups.add(
                    CandleGroup(
                        columns = current.toList(),
                        direction = direction
                    )
                )
                current = mutableListOf()
                direction = CandleDirection.UNKNOWN
            }
        }

        for (column in columns) {
            if (current.isEmpty()) {
                current.add(column)
                direction = column.direction
                continue
            }

            val previous = current.last()
            val closeEnough = column.x - previous.x <= 3

            if (column.direction == direction &&
                closeEnough &&
                current.size < MAX_CANDLE_SAMPLE_WIDTH
            ) {
                current.add(column)
            } else {
                finishGroup()
                current.add(column)
                direction = column.direction
            }
        }

        finishGroup()
        return groups
    }

    private fun analyzeGroup(
        bitmap: Bitmap,
        group: CandleGroup,
        xStep: Int,
        yStep: Int
    ): CandleCandidate? {
        if (group.columns.isEmpty()) return null

        val left = group.columns.first().x
        val right = group.columns.last().x

        val rowCounts = IntArray(bitmap.height / yStep + 1)
        var high = bitmap.height
        var low = 0
        var totalColored = 0

        for (column in group.columns) {
            var y = 0
            while (y < bitmap.height) {
                if (classifyColor(bitmap.getPixel(column.x, y)) == group.direction) {
                    val row = y / yStep
                    rowCounts[row]++

                    high = minOf(high, y)
                    low = maxOf(low, y)
                    totalColored++
                }
                y += yStep
            }
        }

        if (totalColored < 3 || high >= low) return null

        val requiredColumns = max(
            1,
            (group.columns.size * 0.45f).toInt()
        )

        var bodyTop = -1
        var bodyBottom = -1
        var bodyRows = 0

        for (row in rowCounts.indices) {
            if (rowCounts[row] >= requiredColumns) {
                val y = row * yStep

                if (bodyTop == -1) bodyTop = y
                bodyBottom = y
                bodyRows++
            }
        }

        if (bodyTop < 0 || bodyBottom <= bodyTop) return null

        val bodyHeight = bodyBottom - bodyTop
        val fullHeight = low - high

        if (bodyHeight < yStep * 2 || fullHeight < bodyHeight) return null

        val averagePurity =
            group.columns.map { it.purity }.average().toFloat()

        val bodyEvidence =
            (bodyHeight.toFloat() / max(1, fullHeight)).coerceIn(0f, 1f)

        val widthEvidence =
            (group.columns.size / 3f).coerceIn(0f, 1f)

        val confidence = (
            averagePurity * 0.40f +
            bodyEvidence * 0.35f +
            widthEvidence * 0.25f
        ).coerceIn(0f, 1f)

        val upperWick = max(0, bodyTop - high)
        val lowerWick = max(0, low - bodyBottom)

        return CandleCandidate(
            left = left,
            right = right + xStep,
            high = high,
            low = low,
            bodyTop = bodyTop,
            bodyBottom = bodyBottom,
            upperWickLength = upperWick,
            lowerWickLength = lowerWick,
            direction = group.direction,
            confidence = confidence
        )
    }
}
