package com.chartpulse.eye.vision

import kotlin.math.abs
import kotlin.math.max

enum class PriceLevelType {
    SUPPORT,
    RESISTANCE,
    UNCLASSIFIED
}

data class ChartPriceLevel(
    val topY: Int,
    val bottomY: Int,
    val centerY: Int,
    val type: PriceLevelType,
    val touches: Int,
    val firstCandleIndex: Int,
    val lastCandleIndex: Int,
    val confidence: Float,
    val strength: Float
)

data class ChartPriceLevelAnalysis(
    val levels: List<ChartPriceLevel>,
    val supports: List<ChartPriceLevel>,
    val resistances: List<ChartPriceLevel>,
    val strongestSupport: ChartPriceLevel?,
    val strongestResistance: ChartPriceLevel?,
    val analyzedSwingPoints: Int,
    val sourceStructureConfidence: Float
)

class ChartPriceLevelAnalyzer {

    companion object {
        private const val MIN_TOUCHES = 2
        private const val MIN_SOURCE_CONFIDENCE = 0.25f
        private const val MIN_LEVEL_CONFIDENCE = 0.30f
        private const val MAX_LEVEL_WIDTH_RATIO = 0.12f
    }

    private data class Cluster(
        val points: MutableList<SwingPoint>
    ) {
        val centerY: Float
            get() = points.map { it.y }.average().toFloat()

        val topY: Int
            get() = points.minOf { it.y }

        val bottomY: Int
            get() = points.maxOf { it.y }
    }

    fun analyze(
        structure: ChartStructure,
        tolerancePixels: Int
    ): ChartPriceLevelAnalysis {
        val swings = structure.swingPoints.sortedBy { it.candleIndex }
        val sourceConfidence = structure.confidence.coerceIn(0f, 1f)

        if (swings.size < MIN_TOUCHES ||
            sourceConfidence < MIN_SOURCE_CONFIDENCE ||
            tolerancePixels <= 0
        ) {
            return emptyResult(swings.size, sourceConfidence)
        }

        val tolerance = tolerancePixels.toFloat()
        val clusters = buildClusters(swings, tolerance)

        val latest = swings.last()
        val levels = clusters.mapNotNull { cluster ->
            createLevel(cluster, latest, tolerance, sourceConfidence)
        }.filter {
            it.confidence >= MIN_LEVEL_CONFIDENCE
        }.sortedBy { it.centerY }

        val supports = levels.filter {
            it.type == PriceLevelType.SUPPORT
        }.sortedByDescending { it.strength }

        val resistances = levels.filter {
            it.type == PriceLevelType.RESISTANCE
        }.sortedByDescending { it.strength }

        return ChartPriceLevelAnalysis(
            levels = levels,
            supports = supports,
            resistances = resistances,
            strongestSupport = supports.firstOrNull(),
            strongestResistance = resistances.firstOrNull(),
            analyzedSwingPoints = swings.size,
            sourceStructureConfidence = sourceConfidence
        )
    }

    private fun buildClusters(
        swings: List<SwingPoint>,
        tolerance: Float
    ): List<Cluster> {
        val sorted = swings.sortedBy { it.y }
        val clusters = mutableListOf<Cluster>()

        for (point in sorted) {
            val matching = clusters
                .filter { abs(it.centerY - point.y) <= tolerance }
                .minByOrNull { abs(it.centerY - point.y) }

            if (matching == null) {
                clusters.add(Cluster(mutableListOf(point)))
            } else {
                matching.points.add(point)
            }
        }

        return clusters
    }

    private fun createLevel(
        cluster: Cluster,
        latest: SwingPoint,
        tolerance: Float,
        sourceConfidence: Float
    ): ChartPriceLevel? {
        val points = cluster.points
        if (points.size < MIN_TOUCHES) return null

        val width = cluster.bottomY - cluster.topY
        if (width > tolerance * 2f) return null

        val center = cluster.centerY
        val type = when {
            center > latest.y + tolerance * 0.25f ->
                PriceLevelType.SUPPORT

            center < latest.y - tolerance * 0.25f ->
                PriceLevelType.RESISTANCE

            else ->
                PriceLevelType.UNCLASSIFIED
        }

        val touches = points.size
        val touchScore = (touches / 5f).coerceIn(0f, 1f)
        val compactness = (
            1f - width / (tolerance * 2f).coerceAtLeast(1f)
        ).coerceIn(0f, 1f)

        val confidence = (
            sourceConfidence * 0.55f +
                touchScore * 0.25f +
                compactness * 0.20f
        ).coerceIn(0f, 1f)

        val strength = (
            touchScore * 0.60f +
                compactness * 0.40f
        ).coerceIn(0f, 1f)

        return ChartPriceLevel(
            topY = cluster.topY,
            bottomY = cluster.bottomY,
            centerY = center.toInt(),
            type = type,
            touches = touches,
            firstCandleIndex = points.minOf { it.candleIndex },
            lastCandleIndex = points.maxOf { it.candleIndex },
            confidence = confidence,
            strength = strength
        )
    }

    private fun emptyResult(
        count: Int,
        confidence: Float
    ) = ChartPriceLevelAnalysis(
        levels = emptyList(),
        supports = emptyList(),
        resistances = emptyList(),
        strongestSupport = null,
        strongestResistance = null,
        analyzedSwingPoints = count,
        sourceStructureConfidence = confidence
    )
}
