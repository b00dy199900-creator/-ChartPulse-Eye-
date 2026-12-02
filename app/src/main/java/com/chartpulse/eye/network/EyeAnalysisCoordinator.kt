package com.chartpulse.eye.network

import com.chartpulse.eye.vision.ChartSignalVerification
import com.chartpulse.eye.vision.VisualAnalysisPipeline
import com.chartpulse.eye.vision.ChartFrameAnalysis
import org.json.JSONObject

class EyeAnalysisCoordinator(
    private val visualPipeline: VisualAnalysisPipeline = VisualAnalysisPipeline(),
    private val verifier: ChartSignalVerification = ChartSignalVerification()
) {

    fun analyze(
        task: EyeAnalysisTask,
        frame: ChartFrameAnalysis
    ): JSONObject {
        require(task.analysisId.isNotBlank())
        require(task.symbol.isNotBlank() && task.timeframe.isNotBlank())

        val opportunity = EyeOpportunityMapper.map(task.brainOpportunity)

        require(opportunity.symbol.equals(task.symbol, ignoreCase = true))
        require(opportunity.timeframe.equals(task.timeframe, ignoreCase = true))

        val snapshot = visualPipeline.analyze(
            frameAnalysis = frame,
            expectedSymbol = task.symbol,
            expectedTimeframe = task.timeframe
        )

        val verification = verifier.verify(
            opportunity = opportunity,
            identity = snapshot.identity,
            candles = snapshot.candles,
            structure = snapshot.structure,
            trend = snapshot.trend,
            momentum = snapshot.momentum,
            volatility = snapshot.volatility,
            patterns = snapshot.patterns,
            levels = snapshot.priceLevels,
            regime = snapshot.marketRegime
        )

        return EyeReportMapper.map(
            analysisId = task.analysisId,
            opportunity = opportunity,
            snapshot = snapshot,
            verification = verification
        )
    }
}
