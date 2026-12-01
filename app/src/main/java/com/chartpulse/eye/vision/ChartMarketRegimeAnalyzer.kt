package com.chartpulse.eye.vision

enum class MarketRegime {
    TRENDING_UP,
    TRENDING_DOWN,
    RANGING,
    HIGH_VOLATILITY,
    TRANSITIONAL,
    UNCLEAR
}

enum class RegimeRisk {
    LOW,
    MODERATE,
    HIGH,
    EXTREME,
    UNDETERMINED
}

data class ChartMarketRegimeAnalysis(
    val regime: MarketRegime,
    val risk: RegimeRisk,
    val confidence: Float,
    val directionAgreement: Float,
    val evidenceCount: Int,
    val conflictingEvidence: Boolean,
    val evidence: List<String>,
    val warnings: List<String>
)

class ChartMarketRegimeAnalyzer {

    companion object {
        private const val MIN_CONFIDENCE = 0.35f
        private const val HIGH_VOLATILITY_CONFIDENCE = 0.50f
        private const val STRONG_AGREEMENT = 0.70f
    }

    fun analyze(
        structure: ChartStructure,
        trend: ChartTrendAnalysis,
        momentum: ChartMomentumAnalysis,
        volatility: ChartVolatilityAnalysis,
        patterns: ChartPatternAnalysis
    ): ChartMarketRegimeAnalysis {

        val evidence = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val validTrend = trend.confidence >= MIN_CONFIDENCE &&
            trend.direction != VisualTrendDirection.UNDETERMINED

        val validMomentum =
            momentum.confidence >= MIN_CONFIDENCE &&
                momentum.direction != VisualMomentumDirection.UNDETERMINED

        val validVolatility =
            volatility.confidence >= MIN_CONFIDENCE &&
                volatility.level != VisualVolatilityLevel.UNDETERMINED

        val validStructure =
            structure.confidence >= MIN_CONFIDENCE &&
                structure.trend != MarketStructureTrend.UNDETERMINED

        if (!validTrend) {
            warnings.add("ثقة تحليل الاتجاه غير كافية")
        }

        if (!validMomentum) {
            warnings.add("ثقة تحليل الزخم غير كافية")
        }

        if (!validVolatility) {
            warnings.add("ثقة تحليل التقلب غير كافية")
        }

        if (!validStructure) {
            warnings.add("ثقة بنية السوق غير كافية")
        }

        val bullishVotes = mutableListOf<Float>()
        val bearishVotes = mutableListOf<Float>()

        if (validTrend) {
            when (trend.direction) {
                VisualTrendDirection.UP ->
                    bullishVotes.add(trend.confidence)

                VisualTrendDirection.DOWN ->
                    bearishVotes.add(trend.confidence)

                else -> Unit
            }
        }

        if (validMomentum) {
            when (momentum.direction) {
                VisualMomentumDirection.BULLISH ->
                    bullishVotes.add(momentum.confidence)

                VisualMomentumDirection.BEARISH ->
                    bearishVotes.add(momentum.confidence)

                else -> Unit
            }
        }

        if (validStructure) {
            when (structure.trend) {
                MarketStructureTrend.UP ->
                    bullishVotes.add(structure.confidence)

                MarketStructureTrend.DOWN ->
                    bearishVotes.add(structure.confidence)

                else -> Unit
            }
        }

        val bullishScore = average(bullishVotes)
        val bearishScore = average(bearishVotes)

        val totalDirectionalVotes =
            bullishVotes.size + bearishVotes.size

        val directionAgreement = when {
            totalDirectionalVotes == 0 -> 0f
            bullishVotes.isEmpty() || bearishVotes.isEmpty() -> 1f
            else -> {
                val total = bullishScore + bearishScore
                if (total <= 0f) 0f
                else maxOf(bullishScore, bearishScore) / total
            }
        }

        val conflicting =
            bullishVotes.isNotEmpty() && bearishVotes.isNotEmpty()

        if (conflicting) {
            warnings.add("تعارض بين أدلة الاتجاه والزخم وبنية السوق")
        }

        val highVolatility =
            validVolatility &&
                (volatility.level == VisualVolatilityLevel.HIGH ||
                    volatility.level == VisualVolatilityLevel.EXTREME)

        val extremeVolatility =
            validVolatility &&
                volatility.level == VisualVolatilityLevel.EXTREME

        if (highVolatility) {
            warnings.add("التقلب مرتفع وقد يؤثر في موثوقية القراءة")
        }

        val patternDirections = patterns.patterns
            .filter { it.confidence >= MIN_CONFIDENCE }
            .map { it.direction }

        val bullishPattern =
            patternDirections.contains(PatternDirection.BULLISH)

        val bearishPattern =
            patternDirections.contains(PatternDirection.BEARISH)

        if (bullishPattern && bearishPattern) {
            warnings.add("الأنماط المكتشفة تعطي إشارات متعارضة")
        }

        if (patterns.patterns.isEmpty()) {
            evidence.add("لم يتم اكتشاف نمط سعري مؤهل")
        } else {
            evidence.add(
                "الأنماط المحتملة المكتشفة: ${patterns.patterns.size}"
            )
        }

        if (validTrend) {
            evidence.add("اتجاه الشارت: ${trend.direction}")
        }

        if (validMomentum) {
            evidence.add("اتجاه الزخم: ${momentum.direction}")
        }

        if (validVolatility) {
            evidence.add("مستوى التقلب: ${volatility.level}")
        }

        if (validStructure) {
            evidence.add("بنية السوق: ${structure.trend}")
        }

        val regime = when {
            !validVolatility &&
                !validTrend &&
                !validMomentum ->
                MarketRegime.UNCLEAR

            extremeVolatility &&
                volatility.confidence >= HIGH_VOLATILITY_CONFIDENCE ->
                MarketRegime.HIGH_VOLATILITY

            highVolatility &&
                volatility.confidence >= HIGH_VOLATILITY_CONFIDENCE &&
                conflicting ->
                MarketRegime.HIGH_VOLATILITY

            conflicting ->
                MarketRegime.TRANSITIONAL

            bullishVotes.isNotEmpty() &&
                bearishVotes.isEmpty() &&
                directionAgreement >= STRONG_AGREEMENT ->
                MarketRegime.TRENDING_UP

            bearishVotes.isNotEmpty() &&
                bullishVotes.isEmpty() &&
                directionAgreement >= STRONG_AGREEMENT ->
                MarketRegime.TRENDING_DOWN

            structure.trend == MarketStructureTrend.SIDEWAYS &&
                validStructure &&
                !highVolatility ->
                MarketRegime.RANGING

            validTrend &&
                validMomentum &&
                trend.direction == VisualTrendDirection.SIDEWAYS &&
                momentum.direction == VisualMomentumDirection.BALANCED ->
                MarketRegime.RANGING

            else ->
                MarketRegime.UNCLEAR
        }

        val validEvidenceCount = listOf(
            validTrend,
            validMomentum,
            validVolatility,
            validStructure
        ).count { it }

        val averageConfidence = average(
            listOf(
                trend.confidence.takeIf { validTrend },
                momentum.confidence.takeIf { validMomentum },
                volatility.confidence.takeIf { validVolatility },
                structure.confidence.takeIf { validStructure }
            ).filterNotNull()
        )

        val confidence = (
            averageConfidence *
                (0.70f + validEvidenceCount * 0.075f)
        ).coerceIn(0f, 1f)

        val risk = when {
            regime == MarketRegime.UNCLEAR ->
                RegimeRisk.UNDETERMINED

            extremeVolatility ->
                RegimeRisk.EXTREME

            highVolatility || conflicting ||
                regime == MarketRegime.TRANSITIONAL ->
                RegimeRisk.HIGH

            confidence < MIN_CONFIDENCE ->
                RegimeRisk.HIGH

            regime == MarketRegime.RANGING ->
                RegimeRisk.MODERATE

            else ->
                RegimeRisk.LOW
        }

        return ChartMarketRegimeAnalysis(
            regime = regime,
            risk = risk,
            confidence = confidence,
            directionAgreement = directionAgreement,
            evidenceCount = validEvidenceCount,
            conflictingEvidence = conflicting,
            evidence = evidence,
            warnings = warnings
        )
    }

    private fun average(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        return values.average().toFloat().coerceIn(0f, 1f)
    }
}
