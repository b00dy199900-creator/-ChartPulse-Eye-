package com.chartpulse.eye.vision

import kotlin.math.roundToInt

/**
 * Unified result produced by the visual analysis pipeline.
 *
 * All coordinates and price levels are image-relative.
 * They must not be interpreted as calibrated market prices.
 */
data class VisualAnalysisSnapshot(
    val region: ChartRegion,
    val textItems: List<ChartTextItem>,
    val candles: CandleAnalysis,
    val structure: ChartStructure,
    val trend: ChartTrendAnalysis,
    val momentum: ChartMomentumAnalysis,
    val volatility: ChartVolatilityAnalysis,
    val patterns: ChartPatternAnalysis,
    val priceLevels: ChartPriceLevelAnalysis,
    val marketRegime: ChartMarketRegimeAnalysis,
    val identity: VisibleChartIdentity,
    val warnings: List<String>
)

class VisualAnalysisPipeline(
    private val candleAnalyzer: CandleAnalyzer = CandleAnalyzer(),
    private val structureAnalyzer: ChartStructureAnalyzer = ChartStructureAnalyzer(),
    private val trendAnalyzer: ChartTrendAnalyzer = ChartTrendAnalyzer(),
    private val momentumAnalyzer: ChartMomentumAnalyzer = ChartMomentumAnalyzer(),
    private val volatilityAnalyzer: ChartVolatilityAnalyzer = ChartVolatilityAnalyzer(),
    private val patternAnalyzer: ChartPatternAnalyzer = ChartPatternAnalyzer(),
    private val priceLevelAnalyzer: ChartPriceLevelAnalyzer = ChartPriceLevelAnalyzer(),
    private val marketRegimeAnalyzer: ChartMarketRegimeAnalyzer =
        ChartMarketRegimeAnalyzer(),
    private val identityParser: VisibleChartIdentityParser =
        VisibleChartIdentityParser(),
    private val levelToleranceRatio: Float = 0.015f
) {

    init {
        require(levelToleranceRatio in 0.001f..0.1f) {
            "Invalid price-level tolerance ratio"
        }
    }

    /**
     * The caller retains ownership of frameAnalysis.
     * It must call frameAnalysis.close() after this analysis
     * and all other consumers have finished using its bitmap.
     *
     * Run this method on a background thread.
     */
    fun analyze(
        frameAnalysis: ChartFrameAnalysis,
        expectedSymbol: String,
        expectedTimeframe: String
    ): VisualAnalysisSnapshot {
        require(!frameAnalysis.isReleased) {
            "Chart frame analysis has already been released"
        }

        val bitmap = frameAnalysis.chartBitmap

        require(!bitmap.isRecycled) {
            "Chart bitmap is recycled"
        }

        val identity = identityParser.parse(
            textItems = frameAnalysis.textItems,
            expectedSymbol = expectedSymbol,
            expectedTimeframe = expectedTimeframe
        )

        val candles = candleAnalyzer.analyze(bitmap)

        val structure = structureAnalyzer.analyze(candles)

        val trend = trendAnalyzer.analyze(structure)

        val momentum = momentumAnalyzer.analyze(candles)

        val volatility = volatilityAnalyzer.analyze(candles)

        val patterns = patternAnalyzer.analyze(structure)

        val tolerancePixels = (
            bitmap.height * levelToleranceRatio
        ).roundToInt().coerceAtLeast(1)

        val priceLevels = priceLevelAnalyzer.analyze(
            structure = structure,
            tolerancePixels = tolerancePixels
        )

        val marketRegime = marketRegimeAnalyzer.analyze(
            structure = structure,
            trend = trend,
            momentum = momentum,
            volatility = volatility,
            patterns = patterns
        )

        val warnings = buildList {
            addAll(marketRegime.warnings)

            if (candles.acceptedCount < 6) {
                add("عدد الشموع المرئية غير كافٍ للتحليل")
            }

            if (candles.rejectedCount > candles.acceptedCount) {
                add("عدد كبير من مجموعات الشموع رُفض أثناء الكشف")
            }

            if (structure.confidence < 0.35f) {
                add("ثقة تحليل البنية السعرية منخفضة")
            }

            if (priceLevels.levels.isNotEmpty()) {
                add("مستويات الدعم والمقاومة بصرية وغير معايرة سعرياً")
            }

            if (!frameAnalysis.hasReadableText) {
                add("لم يتم التعرف على نصوص واضحة داخل الشارت")
            }
            addAll(identity.warnings)
        }.distinct()

        return VisualAnalysisSnapshot(
            region = frameAnalysis.region,
            textItems = frameAnalysis.textItems,
            candles = candles,
            structure = structure,
            trend = trend,
            momentum = momentum,
            volatility = volatility,
            patterns = patterns,
            priceLevels = priceLevels,
            marketRegime = marketRegime,
            identity = identity,
            warnings = warnings
        )
    }
}
