package com.chartpulse.eye.vision

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ChartRegion(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val confidence: Float
)

class ChartRegionDetector {

    companion object {
        private const val SAMPLE_WIDTH = 48
        private const val SAMPLE_HEIGHT = 32
        private const val MIN_CONFIDENCE = 0.58f
    }

    private data class Features(
        val horizontalLines: Float,
        val verticalLines: Float,
        val verticalActivity: Float,
        val colorActivity: Float
    )

    fun detect(bitmap: Bitmap): ChartRegion? {
        val width = bitmap.width
        val height = bitmap.height

        if (bitmap.isRecycled || width < 320 || height < 240) {
            return null
        }

        val candidates = mutableListOf<ChartRegion>()

        val widthRatios = floatArrayOf(0.58f, 0.68f, 0.78f)
        val heightRatios = floatArrayOf(0.32f, 0.42f, 0.52f)

        for (widthRatio in widthRatios) {
            val candidateWidth = (width * widthRatio).toInt()
            if (candidateWidth >= width) continue

            val xStep = max(1, width / 10)
            val xPositions = positions(
                width - candidateWidth,
                xStep
            )

            for (heightRatio in heightRatios) {
                val candidateHeight = (height * heightRatio).toInt()
                if (candidateHeight >= height) continue

                val yStep = max(1, height / 10)
                val yPositions = positions(
                    height - candidateHeight,
                    yStep
                )

                for (top in yPositions) {
                    for (left in xPositions) {
                        val features = analyze(
                            bitmap,
                            left,
                            top,
                            candidateWidth,
                            candidateHeight
                        )

                        val confidence = calculateConfidence(features)

                        if (confidence >= MIN_CONFIDENCE) {
                            candidates.add(
                                ChartRegion(
                                    left = left,
                                    top = top,
                                    right = left + candidateWidth,
                                    bottom = top + candidateHeight,
                                    confidence = confidence
                                )
                            )
                        }
                    }
                }
            }
        }

        return candidates.maxByOrNull { it.confidence }
    }

    private fun positions(
        maximum: Int,
        step: Int
    ): List<Int> {
        val result = mutableListOf<Int>()
        var position = 0

        while (position < maximum) {
            result.add(position)
            position += step
        }

        if (result.lastOrNull() != maximum) {
            result.add(maximum)
        }

        return result
    }

    private fun analyze(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        regionWidth: Int,
        regionHeight: Int
    ): Features {
        val pixels = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)

        for (y in 0 until SAMPLE_HEIGHT) {
            val sourceY = top +
                (y * (regionHeight - 1) / (SAMPLE_HEIGHT - 1))

            for (x in 0 until SAMPLE_WIDTH) {
                val sourceX = left +
                    (x * (regionWidth - 1) / (SAMPLE_WIDTH - 1))

                pixels[y * SAMPLE_WIDTH + x] =
                    bitmap.getPixel(sourceX, sourceY)
            }
        }

        val luma = IntArray(pixels.size)
        val chroma = BooleanArray(pixels.size)

        for (i in pixels.indices) {
            val pixel = pixels[i]

            val red = (pixel shr 16) and 0xFF
            val green = (pixel shr 8) and 0xFF
            val blue = pixel and 0xFF

            luma[i] =
                (red * 299 + green * 587 + blue * 114) / 1000

            chroma[i] =
                abs(red - green) > 28 ||
                abs(green - blue) > 28 ||
                abs(red - blue) > 28
        }

        var horizontalLineCount = 0
        var verticalLineCount = 0

        for (y in 1 until SAMPLE_HEIGHT - 1) {
            var variation = 0

            for (x in 1 until SAMPLE_WIDTH) {
                variation += abs(
                    luma[y * SAMPLE_WIDTH + x] -
                    luma[y * SAMPLE_WIDTH + x - 1]
                )
            }

            val averageVariation =
                variation.toFloat() / (SAMPLE_WIDTH - 1)

            var contrast = 0

            for (x in 0 until SAMPLE_WIDTH) {
                val current = luma[y * SAMPLE_WIDTH + x]
                val above = luma[(y - 1) * SAMPLE_WIDTH + x]
                val below = luma[(y + 1) * SAMPLE_WIDTH + x]

                contrast +=
                    (abs(current - above) + abs(current - below)) / 2
            }

            val averageContrast =
                contrast.toFloat() / SAMPLE_WIDTH

            if (averageVariation < 12f && averageContrast > 7f) {
                horizontalLineCount++
            }
        }

        for (x in 1 until SAMPLE_WIDTH - 1) {
            var variation = 0

            for (y in 1 until SAMPLE_HEIGHT) {
                variation += abs(
                    luma[y * SAMPLE_WIDTH + x] -
                    luma[y * SAMPLE_WIDTH + x - 1]
                )
            }

            val averageVariation =
                variation.toFloat() / (SAMPLE_HEIGHT - 1)

            if (averageVariation > 10f) {
                verticalLineCount++
            }
        }

        var verticalChanges = 0
        var verticalSamples = 0
        var colorCount = 0

        for (y in 1 until SAMPLE_HEIGHT) {
            for (x in 0 until SAMPLE_WIDTH) {
                val current = luma[y * SAMPLE_WIDTH + x]
                val previous = luma[(y - 1) * SAMPLE_WIDTH + x]

                if (abs(current - previous) > 18) {
                    verticalChanges++
                }

                verticalSamples++

                if (chroma[y * SAMPLE_WIDTH + x]) {
                    colorCount++
                }
            }
        }

        val horizontalScore =
            horizontalLineCount.toFloat() / (SAMPLE_HEIGHT - 2)

        val verticalScore =
            verticalLineCount.toFloat() / (SAMPLE_WIDTH - 2)

        val activityScore =
            if (verticalSamples > 0) {
                verticalChanges.toFloat() / verticalSamples
            } else {
                0f
            }

        val colorScore =
            colorCount.toFloat() /
                (SAMPLE_WIDTH * SAMPLE_HEIGHT)

        return Features(
            horizontalLines = horizontalScore,
            verticalLines = verticalScore,
            verticalActivity = activityScore,
            colorActivity = colorScore
        )
    }

    private fun calculateConfidence(features: Features): Float {
        val horizontal = features.horizontalLines.coerceIn(0f, 0.45f)
        val vertical = features.verticalLines.coerceIn(0f, 0.45f)
        val activity = features.verticalActivity.coerceIn(0f, 0.55f)
        val color = features.colorActivity.coerceIn(0f, 0.60f)

        val score =
            horizontal * 0.40f +
            vertical * 0.15f +
            activity * 0.30f +
            color * 0.15f

        return (score / 0.45f).coerceIn(0f, 1f)
    }
}
