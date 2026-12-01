package com.chartpulse.eye.vision

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Independent visual verification of opportunities received from ChartPulse-AI.
 *
 * This component never executes trades.
 * ACCEPT means visual evidence passed the configured checks only.
 */
enum class VerificationDecision {
    ACCEPT,
    REJECT,
    RECHECK
}

enum class VerifiedDirection {
    BULLISH,
    BEARISH,
    UNKNOWN
}

data class BrainOpportunity(
    val symbol: String,
    val timeframe: String,
    val eligible: Boolean,
    val status: String,
    val marketState: String,
    val qualityScore: Double,
    val candlesUsed: Int,
    val reasons: List<String>,
    val direction: String = ""
) {
    companion object {
        /**
         * Reads the actual ChartPulse-AI API response:
         * {
         *   "analysis": {
         *     "eligible": true,
         *     "status": "ready",
         *     "symbol": "...",
         *     "timeframe": "...",
         *     "quality": {"score": 85},
         *     "candles_used": 100,
         *     "market_regime": {"state": "UPTREND"}
         *   },
         *   "trading_execution": "disabled"
         * }
         */
        fun fromApiResponse(response: JSONObject): BrainOpportunity? {
            return try {
                if (response.optString("trading_execution") != "disabled") {
                    return null
                }

                val analysis = response.optJSONObject("analysis")
                    ?: return null

                val quality = analysis.optJSONObject("quality")
                    ?: return null

                val regime = analysis.optJSONObject("market_regime")
                    ?: return null

                val reasonsArray = analysis.optJSONArray("block_reasons")
                val reasons = buildList {
                    if (reasonsArray != null) {
                        for (index in 0 until reasonsArray.length()) {
                            val value = reasonsArray.optString(index)
                            if (value.isNotBlank()) add(value)
                        }
                    }
                }

                val score = quality.optDouble("score", Double.NaN)
                if (!score.isFinite()) return null

                BrainOpportunity(
                    symbol = analysis.optString("symbol", "").trim(),
                    timeframe = analysis.optString("timeframe", "").trim(),
                    eligible = analysis.optBoolean("eligible", false),
                    status = analysis.optString("status", ""),
                    marketState = regime.optString("state", ""),
                    qualityScore = score,
                    candlesUsed = analysis.optInt("candles_used", 0),
                    reasons = reasons
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

data class VerificationCheck(
    val name: String,
    val passed: Boolean,
    val details: String
)

data class ChartSignalVerificationResult(
    val decision: VerificationDecision,
    val direction: VerifiedDirection,
    val confidence: Float,
    val checks: List<VerificationCheck>,
    val reasons: List<String>,
    val warnings: List<String>,
    val tradingExecution: String = "disabled"
)

class ChartSignalVerification {

    companion object {
        private const val MIN_BRAIN_SCORE = 80.0
        private const val MIN_CANDLES = 6
        private const val MIN_VISUAL_CONFIDENCE = 0.60f
        private const val STRONG_PATTERN_CONFIDENCE = 0.75f
        private const val MAX_CONFIDENCE = 1.0f
    }

    /**
     * Runs all seven independent verification groups.
     *
     * The caller must provide the results produced by the existing
     * visual analyzers. This class does not capture the screen itself.
     */
    fun verify(
        opportunity: BrainOpportunity,
        identity: VisibleChartIdentity,
        candles: CandleAnalysis,
        structure: ChartStructure,
        trend: ChartTrendAnalysis,
        momentum: ChartMomentumAnalysis,
        volatility: ChartVolatilityAnalysis,
        patterns: ChartPatternAnalysis,
        levels: ChartPriceLevelAnalysis,
        regime: ChartMarketRegimeAnalysis
    ): ChartSignalVerificationResult {

        val checks = mutableListOf<VerificationCheck>()
        val reasons = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val regimeDirection = directionFromMarketState(opportunity.marketState)
        val declaredBrainDirection = when (opportunity.direction.uppercase()) {
            "BUY", "BULLISH", "CALL" -> VerifiedDirection.BULLISH
            "SELL", "BEARISH", "PUT" -> VerifiedDirection.BEARISH
            else -> VerifiedDirection.UNKNOWN
        }
        val brainDirection = if (declaredBrainDirection != VerifiedDirection.UNKNOWN) {
            declaredBrainDirection
        } else {
            regimeDirection
        }
        val brainDirectionConsistent =
            declaredBrainDirection != VerifiedDirection.UNKNOWN &&
                declaredBrainDirection == regimeDirection

        // 1. Verify identity using OCR evidence produced by the eye.
        val identityConfidenceValid =
            identity.confidence.isFinite() &&
                identity.confidence in 0.90f..1.0f

        val assetMatches =
            identity.symbolStatus == IdentityReadStatus.MATCHED &&
                normalizeSymbol(opportunity.symbol).isNotEmpty() &&
                identity.symbol?.let {
                    normalizeSymbol(opportunity.symbol) == normalizeSymbol(it)
                } == true &&
                identityConfidenceValid

        checks += VerificationCheck(
            name = "asset_identity",
            passed = assetMatches,
            details = "status=${identity.symbolStatus}, " +
                "confidence=${identity.confidence}, " +
                "visibleSymbol=${identity.symbol ?: "unreadable"}"
        )

        if (!assetMatches) {
            reasons += "لم تتمكن العين من إثبات هوية الأصل بصريًا بدرجة ثقة كافية"
        }

        // 2. Verify timeframe using independently recognized screen text.
        val timeframeMatches =
            identity.timeframeStatus == IdentityReadStatus.MATCHED &&
                normalizeTimeframe(opportunity.timeframe).isNotEmpty() &&
                normalizeTimeframe(opportunity.timeframe) ==
                normalizeTimeframe(identity.timeframe.orEmpty()) &&
                identityConfidenceValid

        checks += VerificationCheck(
            name = "timeframe",
            passed = timeframeMatches,
            details = "status=${identity.timeframeStatus}, " +
                "confidence=${identity.confidence}, " +
                "visibleTimeframe=${identity.timeframe ?: "unreadable"}"
        )

        if (!timeframeMatches) {
            reasons += "لم تتمكن العين من إثبات الفريم الظاهر بصريًا بدرجة ثقة كافية"
        }

        if (identity.marketType == null) {
            warnings += "نوع السوق غير مؤكد بصريًا"
        }

        // 3. Verify that the brain actually qualified the opportunity.
        val brainQualified =
            opportunity.eligible &&
            opportunity.status.equals("ready", ignoreCase = true) &&
            opportunity.qualityScore >= MIN_BRAIN_SCORE &&
            opportunity.qualityScore <= 100.0 &&
            opportunity.candlesUsed >= 100 &&
            brainDirection != VerifiedDirection.UNKNOWN &&
            brainDirectionConsistent

        checks += VerificationCheck(
            name = "brain_qualification",
            passed = brainQualified,
            details = "eligible=${opportunity.eligible}, " +
                "score=${opportunity.qualityScore}, " +
                "candles=${opportunity.candlesUsed}, " +
                "marketState=${opportunity.marketState}, " +
                "direction=${opportunity.direction}, consistent=$brainDirectionConsistent"
        )

        if (!brainQualified) {
            reasons += "العقل لم يقدم فرصة مؤهلة مكتملة أو لم يحدد اتجاهًا واضحًا"
            reasons += opportunity.reasons
        }

        // 4. Verify visual trend and momentum against the brain direction.
        val visualTrendDirection = trend.direction.name
        val visualMomentumDirection = momentum.direction.name

        val trendMatches = directionMatches(
            visualTrendDirection,
            brainDirection
        )
        val momentumMatches = directionMatches(
            visualMomentumDirection,
            brainDirection
        )
        val trendIsOpposite = directionOpposes(
            visualTrendDirection,
            brainDirection
        )
        val momentumIsOpposite = directionOpposes(
            visualMomentumDirection,
            brainDirection
        )
        val momentumIsUnclear =
            momentum.direction == VisualMomentumDirection.BALANCED ||
            momentum.direction == VisualMomentumDirection.UNDETERMINED

        val trendMomentumConfidence = averageConfidence(
            trend.confidence,
            momentum.confidence
        )
        val directionAgreement = trendMatches && momentumMatches

        checks += VerificationCheck(
            name = "visual_direction",
            passed = directionAgreement &&
                trendMomentumConfidence >= MIN_VISUAL_CONFIDENCE,
            details = "trend=$visualTrendDirection, " +
                "momentum=$visualMomentumDirection, " +
                "confidence=$trendMomentumConfidence"
        )

        if (trendIsOpposite || momentumIsOpposite) {
            reasons += "الاتجاه المرئي أو الزخم يعارض اتجاه العقل"
        } else if (momentumIsUnclear) {
            warnings += "الزخم متوازن أو غير محدد؛ يلزم إعادة الفحص"
        } else if (!directionAgreement) {
            warnings += "الاتجاه المرئي أو الزخم غير حاسم"
        }

        // 5. Verify volatility and overall visual market risk.
        val volatilityName = volatility.level.name
        val riskName = regime.risk.name

        val extremeVolatility = volatilityName.contains("EXTREME")
        val highVolatility = volatilityName.contains("HIGH")
        val extremeRisk = riskName.contains("EXTREME")
        val highRisk = riskName.contains("HIGH")
        val dangerousRisk = extremeRisk
        val regimeConflicted = regime.conflictingEvidence

        val riskIsAcceptable =
            !extremeVolatility &&
            !highVolatility &&
            !extremeRisk &&
            !highRisk &&
            !regimeConflicted &&
            volatility.level != VisualVolatilityLevel.UNDETERMINED &&
            volatility.confidence >= MIN_VISUAL_CONFIDENCE

        checks += VerificationCheck(
            name = "volatility_and_risk",
            passed = riskIsAcceptable,
            details = "volatility=$volatilityName, " +
                "risk=$riskName, " +
                "conflictingEvidence=$regimeConflicted"
        )

        if (extremeVolatility || extremeRisk) {
            reasons += "التقلب أو المخاطر المرئية شديدة"
        } else if (highVolatility || highRisk) {
            warnings += "التقلب أو المخاطر مرتفعة؛ يلزم إعادة الفحص"
        }

        if (regimeConflicted) {
            reasons += "أدلة حالة السوق المرئية متعارضة"
        }

        // 6. Review patterns and support/resistance evidence.
        val opposingPatterns = patterns.patterns.filter { pattern ->
            pattern.confidence >= STRONG_PATTERN_CONFIDENCE &&
                patternDirectionOpposes(
                    pattern.direction.name,
                    brainDirection
                )
        }

        val strongOpposingPattern = opposingPatterns.isNotEmpty()

        val patternConfidence = patterns.primaryPattern?.confidence ?: 0f

        val levelsHaveEvidence =
            levels.levels.isNotEmpty() &&
            levels.sourceStructureConfidence >= MIN_VISUAL_CONFIDENCE

        checks += VerificationCheck(
            name = "patterns_and_price_levels",
            passed = !strongOpposingPattern,
            details = "patterns=${patterns.patterns.size}, " +
                "opposingStrongPatterns=${opposingPatterns.size}, " +
                "levels=${levels.levels.size}, " +
                "levelEvidence=$levelsHaveEvidence"
        )

        if (strongOpposingPattern) {
            reasons += "تم اكتشاف نموذج مرئي قوي يعارض اتجاه الفرصة"
        }

        if (!levelsHaveEvidence) {
            warnings += "أدلة الدعم والمقاومة غير كافية"
        } else {
            warnings += "مستويات الدعم والمقاومة إحداثيات بصرية وليست أسعارًا معايرة"
        }

        if (patterns.patterns.any { !it.confidence.isFinite() }) {
            warnings += "بعض درجات ثقة الأنماط غير صالحة"
        }

        // 7. Validate data quality and produce the independent decision.
        val candleCountValid =
            candles.candles.size >= MIN_CANDLES &&
            candles.acceptedCount >= MIN_CANDLES

        val candleConfidenceValues = candles.candles.map { it.confidence }
        val candleConfidenceValuesValid =
            candleConfidenceValues.isNotEmpty() &&
            candleConfidenceValues.all { it.isFinite() && it in 0f..1f }

        val candleConfidence = if (candleConfidenceValuesValid) {
            candleConfidenceValues.average().toFloat()
        } else {
            0f
        }

        val sourceConfidences = listOf(
            structure.confidence,
            trend.confidence,
            momentum.confidence,
            volatility.confidence,
            regime.confidence,
            patterns.sourceStructureConfidence
        )

        val patternConfidenceValuesValid =
            patterns.patterns.all {
                it.confidence.isFinite() && it.confidence in 0f..1f
            } &&
            (patterns.primaryPattern == null ||
                (patterns.primaryPattern.confidence.isFinite() &&
                    patterns.primaryPattern.confidence in 0f..1f))

        val confidenceValuesValid =
            sourceConfidences.all { it.isFinite() && it in 0f..1f } &&
            candleConfidenceValuesValid &&
            candleConfidence.isFinite() &&
            candleConfidence in 0f..1f &&
            patternConfidenceValuesValid

        val dataQualityValid =
            candleCountValid &&
            confidenceValuesValid &&
            candleConfidence >= MIN_VISUAL_CONFIDENCE &&
            structure.analyzedCandles >= MIN_CANDLES &&
            trend.analyzedSwingPoints >= 4 &&
            momentum.analyzedCandles >= MIN_CANDLES &&
            volatility.analyzedCandles >= MIN_CANDLES &&
            regime.evidenceCount > 0

        checks += VerificationCheck(
            name = "visual_data_quality",
            passed = dataQualityValid,
            details = "candles=${candles.candles.size}, " +
                "accepted=${candles.acceptedCount}, " +
                "candleConfidence=$candleConfidence, " +
                "structureCandles=${structure.analyzedCandles}, " +
                "trendSwings=${trend.analyzedSwingPoints}"
        )

        if (!candleCountValid) {
            warnings += "عدد الشموع المرئية غير كافٍ"
        }

        if (!confidenceValuesValid ||
            candleConfidence < MIN_VISUAL_CONFIDENCE
        ) {
            warnings += "ثقة القراءة البصرية منخفضة أو غير صالحة"
        }

        if (!dataQualityValid) {
            warnings += "لا يمكن اعتماد التحقق بسبب نقص جودة البيانات المرئية"
        }

        val confidence = calculateConfidence(
            brainScore = opportunity.qualityScore,
            candleConfidence = candleConfidence,
            structureConfidence = structure.confidence,
            trendConfidence = trend.confidence,
            momentumConfidence = momentum.confidence,
            volatilityConfidence = volatility.confidence,
            regimeConfidence = regime.confidence,
            patternConfidence = patternConfidence
        )

        val hardRejection =
            !assetMatches ||
            !timeframeMatches ||
            !brainQualified ||
            trendIsOpposite ||
            momentumIsOpposite ||
            extremeVolatility ||
            dangerousRisk ||
            regimeConflicted ||
            strongOpposingPattern

        val allRequiredChecksPassed =
            checks.all { it.passed } &&
            dataQualityValid &&
            confidence >= MIN_VISUAL_CONFIDENCE

        val decision = when {
            hardRejection -> VerificationDecision.REJECT
            allRequiredChecksPassed -> VerificationDecision.ACCEPT
            else -> VerificationDecision.RECHECK
        }

        if (decision == VerificationDecision.RECHECK) {
            reasons += "تحتاج الفرصة إلى إعادة قراءة قبل إصدار قرار قبول"
        }

        return ChartSignalVerificationResult(
            decision = decision,
            direction = brainDirection,
            confidence = confidence,
            checks = checks,
            reasons = reasons.distinct(),
            warnings = warnings.distinct()
        )
    }

    private fun directionFromMarketState(state: String): VerifiedDirection {
        return when (state.uppercase()) {
            "UPTREND" -> VerifiedDirection.BULLISH
            "DOWNTREND" -> VerifiedDirection.BEARISH
            else -> VerifiedDirection.UNKNOWN
        }
    }

    private fun directionMatches(
        visualDirection: String,
        expected: VerifiedDirection
    ): Boolean {
        return when (expected) {
            VerifiedDirection.BULLISH ->
                visualDirection.contains("UP") ||
                    visualDirection.contains("BULLISH")

            VerifiedDirection.BEARISH ->
                visualDirection.contains("DOWN") ||
                    visualDirection.contains("BEARISH")

            VerifiedDirection.UNKNOWN -> false
        }
    }

    private fun directionOpposes(
        visualDirection: String,
        expected: VerifiedDirection
    ): Boolean {
        return when (expected) {
            VerifiedDirection.BULLISH ->
                visualDirection.contains("DOWN") ||
                    visualDirection.contains("BEARISH")

            VerifiedDirection.BEARISH ->
                visualDirection.contains("UP") ||
                    visualDirection.contains("BULLISH")

            VerifiedDirection.UNKNOWN -> false
        }
    }

    private fun patternDirectionOpposes(
        patternDirection: String,
        expected: VerifiedDirection
    ): Boolean {
        return when (expected) {
            VerifiedDirection.BULLISH ->
                patternDirection.contains("BEARISH") ||
                    patternDirection.contains("DOWN")

            VerifiedDirection.BEARISH ->
                patternDirection.contains("BULLISH") ||
                    patternDirection.contains("UP")

            VerifiedDirection.UNKNOWN -> false
        }
    }

    private fun normalizeSymbol(value: String): String {
        return value.trim().uppercase()
    }

    private fun normalizeTimeframe(value: String): String {
        val normalized = value.trim()
            .uppercase()
            .replace(" ", "")
            .replace("_", "")

        val match = Regex("^(\\d+)(S|SEC|SECS|SECOND|SECONDS|M|MIN|MINS|MINUTE|MINUTES|H|HR|HRS|HOUR|HOURS)$")
            .matchEntire(normalized)

        if (match != null) {
            val amount = match.groupValues[1].toLongOrNull() ?: return ""
            val unit = match.groupValues[2]

            val multiplier = when (unit) {
                "S", "SEC", "SECS", "SECOND", "SECONDS" -> 1L
                "M", "MIN", "MINS", "MINUTE", "MINUTES" -> 60L
                "H", "HR", "HRS", "HOUR", "HOURS" -> 3600L
                else -> return ""
            }

            return (amount * multiplier).toString() + "s"
        }

        val reversed = Regex("^(S|SEC|SECS|SECOND|SECONDS|M|MIN|MINS|MINUTE|MINUTES|H|HR|HRS|HOUR|HOURS)(\\d+)$")
            .matchEntire(normalized)

        if (reversed != null) {
            val amount = reversed.groupValues[2].toLongOrNull() ?: return ""
            val unit = reversed.groupValues[1]
            val multiplier = when (unit) {
                "S", "SEC", "SECS", "SECOND", "SECONDS" -> 1L
                "M", "MIN", "MINS", "MINUTE", "MINUTES" -> 60L
                "H", "HR", "HRS", "HOUR", "HOURS" -> 3600L
                else -> return ""
            }
            return (amount * multiplier).toString() + "s"
        }

        return ""
    }

    private fun averageConfidence(vararg values: Float): Float {
        if (values.isEmpty() || values.any {
                !it.isFinite() || it !in 0f..1f
            }
        ) {
            return 0f
        }

        return values.average().toFloat()
            .coerceIn(0f, MAX_CONFIDENCE)
    }

    private fun calculateConfidence(
        brainScore: Double,
        candleConfidence: Float,
        structureConfidence: Float,
        trendConfidence: Float,
        momentumConfidence: Float,
        volatilityConfidence: Float,
        regimeConfidence: Float,
        patternConfidence: Float
    ): Float {
        val brain = if (brainScore.isFinite()) {
            (brainScore / 100.0).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }

        val values = listOf(
            brain,
            candleConfidence,
            structureConfidence,
            trendConfidence,
            momentumConfidence,
            volatilityConfidence,
            regimeConfidence
        )

        if (values.any { !it.isFinite() || it !in 0f..1f }) {
            return 0f
        }

        // Pattern confidence is not mandatory when no pattern exists.
        val base = values.average().toFloat()
        val patternContribution = if (patternConfidence.isFinite()) {
            patternConfidence.coerceIn(0f, 1f) * 0.05f
        } else {
            0f
        }

        return min(1f, max(0f, base * 0.95f + patternContribution))
    }
}
