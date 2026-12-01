package com.chartpulse.eye.network

import org.json.JSONObject

/** Parses the task envelope produced by ChartPulse-AI's authenticated Eye queue. */
class BrainResponseParser {

    fun parseTaskEnvelope(body: String): EyeTaskPollResult {
        return try {
            val root = JSONObject(body)
            if (root.optBoolean("trading_execution", true)) {
                return EyeTaskPollResult.Failed("Unsafe trading execution state")
            }
            val task = root.optJSONObject("task") ?: return EyeTaskPollResult.Empty
            val analysisId = task.optString("analysis_id", "").trim()
            val symbol = task.optString("symbol", "").trim()
            val timeframe = task.optString("timeframe", "").trim()
            val brain = task.optJSONObject("brain_opportunity")
                ?: return EyeTaskPollResult.Failed("Brain opportunity is missing")
            val reasonsJson = brain.optJSONArray("reasons")
            val reasons = buildList<String> {
                if (reasonsJson != null) {
                    for (i in 0 until reasonsJson.length()) {
                        reasonsJson.optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
                    }
                }
            }
            val opportunity = BrainOpportunityData(
                symbol = brain.optString("symbol", "").trim(),
                timeframe = brain.optString("timeframe", "").trim(),
                eligible = brain.optBoolean("eligible", false),
                status = brain.optString("status", ""),
                marketState = brain.optString("market_state", ""),
                direction = brain.optString("direction", ""),
                qualityScore = brain.optDouble("quality_score", Double.NaN),
                candlesUsed = brain.optInt("candles_used", 0),
                reasons = reasons
            )
            if (analysisId.isBlank() || symbol.isBlank() || timeframe.isBlank()) {
                return EyeTaskPollResult.Failed("Task identity is incomplete")
            }
            if (opportunity.symbol != symbol || opportunity.timeframe != timeframe ||
                !opportunity.eligible || opportunity.status != "ready" ||
                opportunity.qualityScore < 80.0 || opportunity.candlesUsed < 200 ||
                opportunity.direction !in setOf("BUY", "SELL") ||
                opportunity.marketState !in setOf("UPTREND", "DOWNTREND")) {
                return EyeTaskPollResult.Failed("Brain opportunity failed local validation")
            }
            EyeTaskPollResult.Available(
                EyeAnalysisTask(analysisId, symbol, timeframe, opportunity)
            )
        } catch (_: Exception) {
            EyeTaskPollResult.Failed("Malformed Eye task response")
        }
    }
}
