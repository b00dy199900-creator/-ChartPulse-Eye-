package com.chartpulse.eye.network

import com.chartpulse.eye.vision.BrainOpportunity

object EyeOpportunityMapper {

    fun map(data: BrainOpportunityData): BrainOpportunity {
        return BrainOpportunity(
            symbol = data.symbol,
            timeframe = data.timeframe,
            eligible = data.eligible,
            status = data.status,
            marketState = data.marketState,
            qualityScore = data.qualityScore,
            candlesUsed = data.candlesUsed,
            reasons = data.reasons,
            direction = data.direction
        )
    }
}
