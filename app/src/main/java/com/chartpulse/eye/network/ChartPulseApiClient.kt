package com.chartpulse.eye.network

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Authenticated, read-only lifecycle client for the ChartPulse-AI <-> Eye protocol. */
class ChartPulseApiClient(
    private val tokenProvider: ApiTokenProvider,
    private val parser: BrainResponseParser = BrainResponseParser()
) {
    companion object {
        private const val BASE_URL = "https://chartpulse-ai-cloud.onrender.com/api/v1"
        private const val CONNECT_TIMEOUT_MS = 15000
        private const val READ_TIMEOUT_MS = 30000
    }

    fun createAnalysisTask(assetId: Int, timeframeSeconds: Int): ApiCallResult {
        if (assetId <= 0) return ApiCallResult.Failed("Asset ID must be positive")
        if (timeframeSeconds !in setOf(60, 300, 900, 1800)) {
            return ApiCallResult.Failed("Only M1, M5, M15 and M30 are supported")
        }
        val body = JSONObject().apply {
            put("asset_id", assetId)
            put("timeframe_seconds", timeframeSeconds)
            put("limit", 500)
        }
        val response = request("POST", "$BASE_URL/analysis/tasks", body)
        return if (response.first in 200..299) ApiCallResult.Success
        else ApiCallResult.Failed(safeError(response.second, response.first), response.first)
    }

    fun claimNextTask(): EyeTaskPollResult {
        val response = request("GET", "$BASE_URL/eye/tasks/next-analysis")
        if (response.first !in 200..299) {
            return EyeTaskPollResult.Failed(
                safeError(response.second, response.first), response.first
            )
        }
        return parser.parseTaskEnvelope(response.second)
    }

    fun submitEyeReport(report: JSONObject): ApiCallResult {
        if (report.optBoolean("trading_execution", true)) {
            return ApiCallResult.Failed("Trading execution must remain disabled")
        }
        val response = request("POST", "$BASE_URL/eye/reports", report)
        return if (response.first in 200..299 || response.first == 409) ApiCallResult.Success
        else ApiCallResult.Failed(safeError(response.second, response.first), response.first)
    }

    fun finalizeAnalysis(analysisId: String): ApiCallResult {
        if (analysisId.isBlank()) return ApiCallResult.Failed("Analysis ID is required")
        val response = request(
            "POST", "$BASE_URL/analysis/tasks/${analysisId}/finalize", JSONObject()
        )
        return if (response.first in 200..299) ApiCallResult.Success
        else ApiCallResult.Failed(safeError(response.second, response.first), response.first)
    }

    private fun request(
        method: String,
        endpoint: String,
        body: JSONObject? = null
    ): Pair<Int, String> {
        val token = tokenProvider.getToken()?.trim()
            ?: throw IOException("API authentication is not configured")
        if (token.isBlank()) throw IOException("API authentication is not configured")

        var connection: HttpURLConnection? = null
        try {
            connection = URL(endpoint).openConnection() as HttpURLConnection
            connection.requestMethod = method
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return status to responseBody
        } finally {
            connection?.disconnect()
        }
    }

    private fun safeError(body: String, status: Int): String {
        val detail = runCatching { JSONObject(body).optString("detail") }.getOrNull()
        return when (status) {
            401, 403 -> "API authentication failed"
            503 -> "ChartPulse-AI service is unavailable or not configured"
            else -> detail?.takeIf { it.isNotBlank() } ?: "API request failed"
        }
    }
}
