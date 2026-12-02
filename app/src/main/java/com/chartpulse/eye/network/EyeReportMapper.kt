package com.chartpulse.eye.network

import com.chartpulse.eye.vision.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

object EyeReportMapper {

    fun map(
        analysisId: String,
        opportunity: BrainOpportunity,
        snapshot: VisualAnalysisSnapshot,
        verification: ChartSignalVerificationResult
    ): JSONObject {
        require(analysisId.isNotBlank())
        require(verification.tradingExecution == "disabled")

        val identity = snapshot.identity

        val identityMatched =
            identity.symbolStatus == IdentityReadStatus.MATCHED &&
            identity.timeframeStatus == IdentityReadStatus.MATCHED

        val direction = when (verification.direction) {
            VerifiedDirection.BULLISH -> "BUY"
            VerifiedDirection.BEARISH -> "SELL"
            VerifiedDirection.UNKNOWN -> "NEUTRAL"
        }

        val reasoning = JSONArray().apply {
            verification.checks.forEach {
                put("${it.name}: ${it.details} (passed=${it.passed})")
            }
            verification.reasons.forEach { put(it) }
            identity.evidence.forEach { put("OCR: $it") }
        }

        val warnings = JSONArray().apply {
            verification.warnings.forEach { put(it) }
            identity.warnings.forEach { put(it) }
            snapshot.warnings.forEach { put(it) }
        }

        val summary = buildString {
            append("Eye decision=${verification.decision.name}; ")
            append("direction=$direction; ")
            append("visual confidence=${verification.confidence}; ")
            append("identity=${if (identityMatched) "MATCHED" else "UNVERIFIED"}")
        }

        return JSONObject().apply {
            put("analysis_id", analysisId)
            put("symbol", opportunity.symbol)
            put("timeframe", opportunity.timeframe)
            put("decision", verification.decision.name)
            put("direction", direction)
            put("confidence", (verification.confidence * 100.0).coerceIn(0.0, 100.0))
            put(
                "identity_status",
                if (identityMatched) "MATCHED"
                else if (
                    identity.symbolStatus == IdentityReadStatus.MISMATCH ||
                    identity.timeframeStatus == IdentityReadStatus.MISMATCH
                ) "MISMATCH" else "UNREADABLE"
            )
            put("identity_confidence", identity.confidence.toDouble().coerceIn(0.0, 1.0))
            put("market_type", identity.marketType ?: JSONObject.NULL)
            put("candles_detected", snapshot.candles.candles.size)
            put("trend", snapshot.trend.direction.name)
            put("momentum", snapshot.momentum.direction.name)
            put("volatility", snapshot.volatility.level.name)
            put("market_regime", snapshot.marketRegime.regime.name)
            put("summary", summary)
            put("reasoning", reasoning)
            put("warnings", warnings)
            put("generated_at", Instant.now().toString())
            put("trading_execution", false)
        }
    }
}
