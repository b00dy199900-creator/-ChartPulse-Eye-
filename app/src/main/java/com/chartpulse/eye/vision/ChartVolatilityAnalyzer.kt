package com.chartpulse.eye.vision

import kotlin.math.abs

enum class VisualVolatilityLevel {
    QUIET,
    NORMAL,
    HIGH,
    EXTREME,
    UNDETERMINED
}

enum class VisualVolatilityChange {
    EXPANDING,
    CONTRACTING,
    STABLE,
    INSUFFICIENT_DATA
}

data class ChartVolatilityAnalysis(
    val level: VisualVolatilityLevel,
    val change: VisualVolatilityChange,
    val confidence: Float,
    val averageRangeRatio: Float,
    val recentRangeRatio: Float,
    val previousRangeRatio: Float,
    val volatilityRatio: Float,
    val largeCandleCount: Int,
    val analyzedCandles: Int,
    val evidence: List<String>
)

class ChartVolatilityAnalyzer {

    companion object {
        private const val MIN_CANDLES = 8
        private const val WINDOW_SIZE = 6
        private const val QUIET_THRESHOLD = 0.008f
        private const val HIGH_THRESHOLD = 0.035f
        private const val EXTREME_THRESHOLD = 0.070f
        private const val EXPANSION_THRESHOLD = 1.30f
        private const val CONTRACTION_THRESHOLD = 0.75f
    }

    fun analyze(analysis: CandleAnalysis): ChartVolatilityAnalysis {
        val candles = analysis.candles.sortedBy { it.left }
        val imageHeight = analysis.imageHeight

        if (candles.size < MIN_CANDLES || imageHeight <= 0) {
            return emptyResult(candles.size)
        }

        val recent = candles.takeLast(WINDOW_SIZE)
        val previous = candles.dropLast(WINDOW_SIZE).takeLast(WINDOW_SIZE)

        if (previous.size < 2) {
            return emptyResult(candles.size)
        }

        fun rangeRatio(
            items: List<CandleCandidate>
        ): Float {
            if (items.isEmpty()) return 0f

            return items.map {
                (it.low - it.high).coerceAtLeast(0).toFloat() /
                    imageHeight
            }.average().toFloat()
        }

        val recentRange = rangeRatio(recent)
        val previousRange = rangeRatio(previous)
        val averageRange = rangeRatio(candles)

        val ratio = if (previousRange > 0f) {
            recentRange / previousRange
        } else {
            1f
        }

        val level = when {
            recentRange >= EXTREME_THRESHOLD ->
                VisualVolatilityLevel.EXTREME

            recentRange >= HIGH_THRESHOLD ->
                VisualVolatilityLevel.HIGH

            recentRange <= QUIET_THRESHOLD ->
                VisualVolatilityLevel.QUIET

            else ->
                VisualVolatilityLevel.NORMAL
        }

        val change = when {
            previousRange <= 0f ->
                VisualVolatilityChange.INSUFFICIENT_DATA

            ratio >= EXPANSION_THRESHOLD ->
                VisualVolatilityChange.EXPANDING

            ratio <= CONTRACTION_THRESHOLD ->
                VisualVolatilityChange.CONTRACTING

            else ->
                VisualVolatilityChange.STABLE
        }

        val largeCandleCount = recent.count {
            val candleRange =
                (it.low - it.high).coerceAtLeast(0).toFloat() /
                    imageHeight

            candleRange >= maxOf(averageRange * 1.8f, 0.015f)
        }

        val sampleQuality =
            (candles.size.coerceAtMost(30) / 30f).coerceIn(0f, 1f)

        val consistency = when {
            ratio >= EXPANSION_THRESHOLD ||
                ratio <= CONTRACTION_THRESHOLD -> 0.9f

            else -> 0.7f
        }

        val confidence = (
            sampleQuality * 0.40f +
                consistency * 0.35f +
                (recent.size / WINDOW_SIZE.toFloat()) * 0.25f
        ).coerceIn(0f, 1f)

        val evidence = mutableListOf<String>()

        evidence.add(
            "متوسط مدى الشموع الأخيرة: ${(recentRange * 100).toInt()}% من ارتفاع الصورة"
        )
        evidence.add("عدد الشموع الكبيرة: $largeCandleCount")
        evidence.add("نسبة التقلب مقارنة بالفترة السابقة: ${ratio.toInt()}")

        when (level) {
            VisualVolatilityLevel.QUIET ->
                evidence.add("الحركة البصرية هادئة")

            VisualVolatilityLevel.NORMAL ->
                evidence.add("التقلب البصري ضمن النطاق الطبيعي")

            VisualVolatilityLevel.HIGH ->
                evidence.add("التقلب مرتفع ويحتاج حذرًا")

            VisualVolatilityLevel.EXTREME ->
                evidence.add("تقلب شديد؛ قد تكون القراءة غير مستقرة")

            VisualVolatilityLevel.UNDETERMINED ->
                evidence.add("تعذر تحديد مستوى التقلب")
        }

        when (change) {
            VisualVolatilityChange.EXPANDING ->
                evidence.add("مدى الشموع يتسع")

            VisualVolatilityChange.CONTRACTING ->
                evidence.add("مدى الشموع يتقلص")

            VisualVolatilityChange.STABLE ->
                evidence.add("التقلب مستقر نسبيًا")

            VisualVolatilityChange.INSUFFICIENT_DATA ->
                evidence.add("لا توجد بيانات سابقة كافية للمقارنة")
        }

        return ChartVolatilityAnalysis(
            level = level,
            change = change,
            confidence = confidence,
            averageRangeRatio = averageRange,
            recentRangeRatio = recentRange,
            previousRangeRatio = previousRange,
            volatilityRatio = ratio.coerceIn(0f, 20f),
            largeCandleCount = largeCandleCount,
            analyzedCandles = candles.size,
            evidence = evidence
        )
    }

    private fun emptyResult(count: Int) = ChartVolatilityAnalysis(
        level = VisualVolatilityLevel.UNDETERMINED,
        change = VisualVolatilityChange.INSUFFICIENT_DATA,
        confidence = 0f,
        averageRangeRatio = 0f,
        recentRangeRatio = 0f,
        previousRangeRatio = 0f,
        volatilityRatio = 0f,
        largeCandleCount = 0,
        analyzedCandles = count,
        evidence = listOf("الشموع المرئية غير كافية لتحليل التقلب")
    )
}
