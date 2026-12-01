package com.chartpulse.eye.network

data class BrainOpportunityData(
    val symbol: String,
    val timeframe: String,
    val eligible: Boolean,
    val status: String,
    val marketState: String,
    val direction: String,
    val qualityScore: Double,
    val candlesUsed: Int,
    val reasons: List<String>
)

data class EyeAnalysisTask(
    val analysisId: String,
    val symbol: String,
    val timeframe: String,
    val brainOpportunity: BrainOpportunityData
)

sealed class EyeTaskPollResult {
    data class Available(val task: EyeAnalysisTask) : EyeTaskPollResult()
    data object Empty : EyeTaskPollResult()
    data class Failed(val reason: String, val httpStatus: Int? = null) : EyeTaskPollResult()
}

sealed class ApiCallResult {
    data object Success : ApiCallResult()
    data class Failed(val reason: String, val httpStatus: Int? = null) : ApiCallResult()
}

fun interface ApiTokenProvider {
    fun getToken(): String?
}
