package com.chartpulse.eye.vision

import kotlin.math.abs

enum class VisualMomentumDirection {
    BULLISH,
    BEARISH,
    BALANCED,
    UNDETERMINED
}

enum class VisualMomentumState {
    ACCELERATING,
    DECELERATING,
    STABLE,
    REVERSING,
    INSUFFICIENT_DATA
}

data class ChartMomentumAnalysis(
    val direction: VisualMomentumDirection,
    val state: VisualMomentumState,
    val confidence: Float,
    val directionalDominance: Float,
    val averageBodyRatio: Float,
    val recentVelocity: Float,
    val previousVelocity: Float,
    val accelerationRatio: Float,
    val analyzedCandles: Int,
    val evidence: List<String>
)

class ChartMomentumAnalyzer {

    companion object {
        private const val MIN_CANDLES = 6
        private const val WINDOW_SIZE = 6
        private const val MIN_DIRECTIONAL_DOMINANCE = 0.60f
        private const val VELOCITY_EPSILON = 0.002f
        private const val ACCELERATION_THRESHOLD = 0.20f
    }

    fun analyze(analysis: CandleAnalysis): ChartMomentumAnalysis {
        val candles = analysis.candles.sortedBy { it.left }
        val imageHeight = analysis.imageHeight

        if (
            candles.size < MIN_CANDLES ||
            imageHeight <= 0
        ) {
            return emptyResult(candles.size)
        }

        val recent = candles.takeLast(WINDOW_SIZE)
        val previous = candles.dropLast(WINDOW_SIZE).takeLast(WINDOW_SIZE)

        val bullishCount = recent.count {
            it.direction == CandleDirection.BULLISH
        }

        val bearishCount = recent.count {
            it.direction == CandleDirection.BEARISH
        }

        val knownCount = bullishCount + bearishCount

        if (knownCount < 3) {
            return emptyResult(candles.size)
        }

        val dominance = (
            maxOf(bullishCount, bearishCount).toFloat() / knownCount
        ).coerceIn(0f, 1f)

        val averageBody = recent
            .filter { it.direction != CandleDirection.UNKNOWN }
            .map {
                abs(it.bodyBottom - it.bodyTop).toFloat() / imageHeight
            }
            .average()
            .toFloat()
            .coerceIn(0f, 1f)

        val recentVelocity = calculateVelocity(recent, imageHeight)

        val hasPreviousWindow = previous.size >= 3

        val previousVelocity = if (hasPreviousWindow) {
            calculateVelocity(previous, imageHeight)
        } else {
            0f
        }

        val acceleration = if (
            hasPreviousWindow &&
            abs(previousVelocity) > VELOCITY_EPSILON
        ) {
            (
                abs(recentVelocity) - abs(previousVelocity)
            ) / abs(previousVelocity)
        } else {
            0f
        }

        val direction = when {
            bullishCount > bearishCount &&
                dominance >= MIN_DIRECTIONAL_DOMINANCE ->
                VisualMomentumDirection.BULLISH

            bearishCount > bullishCount &&
                dominance >= MIN_DIRECTIONAL_DOMINANCE ->
                VisualMomentumDirection.BEARISH

            else ->
                VisualMomentumDirection.BALANCED
        }

        val state = when {
            !hasPreviousWindow ->
                VisualMomentumState.INSUFFICIENT_DATA

            abs(recentVelocity) <= VELOCITY_EPSILON ->
                VisualMomentumState.STABLE

            recentVelocity * previousVelocity < 0f ->
                VisualMomentumState.REVERSING

            acceleration > ACCELERATION_THRESHOLD ->
                VisualMomentumState.ACCELERATING

            acceleration < -ACCELERATION_THRESHOLD ->
                VisualMomentumState.DECELERATING

            else ->
                VisualMomentumState.STABLE
        }

        val sampleQuality = (
            knownCount.toFloat() / WINDOW_SIZE
        ).coerceIn(0f, 1f)

        val confidence = (
            sampleQuality * 0.35f +
                dominance * 0.40f +
                (averageBody * 10f).coerceIn(0f, 1f) * 0.25f
        ).coerceIn(0f, 1f)

        val evidence = mutableListOf<String>()

        evidence.add("الشموع الصاعدة: $bullishCount")
        evidence.add("الشموع الهابطة: $bearishCount")
        evidence.add("هيمنة الاتجاه: ${(dominance * 100).toInt()}%")

        when (direction) {
            VisualMomentumDirection.BULLISH ->
                evidence.add("الزخم البصري يميل للصعود")

            VisualMomentumDirection.BEARISH ->
                evidence.add("الزخم البصري يميل للهبوط")

            VisualMomentumDirection.BALANCED ->
                evidence.add("لا توجد هيمنة اتجاهية واضحة")

            VisualMomentumDirection.UNDETERMINED ->
                evidence.add("الاتجاه غير قابل للتحديد")
        }

        when (state) {
            VisualMomentumState.ACCELERATING ->
                evidence.add("سرعة الحركة البصرية تزداد")

            VisualMomentumState.DECELERATING ->
                evidence.add("سرعة الحركة البصرية تتراجع")

            VisualMomentumState.REVERSING ->
                evidence.add("إشارة تغير في اتجاه الحركة البصرية")

            VisualMomentumState.STABLE ->
                evidence.add("الزخم البصري مستقر نسبيًا")

            VisualMomentumState.INSUFFICIENT_DATA ->
                evidence.add("لا توجد نافذة سابقة كافية لمقارنة التسارع")
        }

        return ChartMomentumAnalysis(
            direction = direction,
            state = state,
            confidence = confidence,
            directionalDominance = dominance,
            averageBodyRatio = averageBody,
            recentVelocity = recentVelocity,
            previousVelocity = previousVelocity,
            accelerationRatio = acceleration.coerceIn(-5f, 5f),
            analyzedCandles = candles.size,
            evidence = evidence
        )
    }

    private fun calculateVelocity(
        candles: List<CandleCandidate>,
        imageHeight: Int
    ): Float {
        if (candles.size < 2 || imageHeight <= 0) return 0f

        val first = candles.first()
        val last = candles.last()

        val firstCloseY = closeY(first)
        val lastCloseY = closeY(last)

        // Pixel Y decreases as chart price rises.
        return (
            firstCloseY - lastCloseY
        ).toFloat() / imageHeight / (candles.size - 1)
    }

    private fun closeY(candle: CandleCandidate): Int {
        return when (candle.direction) {
            CandleDirection.BULLISH -> candle.bodyTop

            CandleDirection.BEARISH -> candle.bodyBottom

            CandleDirection.UNKNOWN ->
                (candle.bodyTop + candle.bodyBottom) / 2
        }
    }

    private fun emptyResult(count: Int) = ChartMomentumAnalysis(
        direction = VisualMomentumDirection.UNDETERMINED,
        state = VisualMomentumState.INSUFFICIENT_DATA,
        confidence = 0f,
        directionalDominance = 0f,
        averageBodyRatio = 0f,
        recentVelocity = 0f,
        previousVelocity = 0f,
        accelerationRatio = 0f,
        analyzedCandles = count,
        evidence = listOf("الشموع المرئية غير كافية لتحليل الزخم")
    )
}
