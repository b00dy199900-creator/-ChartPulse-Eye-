package com.chartpulse.eye.vision

enum class IdentityReadStatus {
    MATCHED,
    MISMATCH,
    UNREADABLE
}

data class VisibleChartIdentity(
    val symbol: String?,
    val timeframe: String?,
    val marketType: String?,
    val symbolStatus: IdentityReadStatus,
    val timeframeStatus: IdentityReadStatus,
    val confidence: Float,
    val evidence: List<String>,
    val warnings: List<String>
) {
    val isFullyVerified: Boolean
        get() = symbolStatus == IdentityReadStatus.MATCHED &&
            timeframeStatus == IdentityReadStatus.MATCHED &&
            confidence >= 0.90f
}

/**
 * Reads chart identity only from OCR evidence.
 *
 * Expected values are used as comparison candidates, never as
 * substitutes for missing visual evidence.
 */
class VisibleChartIdentityParser {

    fun parse(
        textItems: List<ChartTextItem>,
        expectedSymbol: String,
        expectedTimeframe: String
    ): VisibleChartIdentity {

        val evidence = textItems
            .map { it.text.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        val warnings = mutableListOf<String>()

        if (evidence.isEmpty()) {
            return unreadable(
                "لم يعثر OCR على نصوص يمكن استخدامها لتحديد هوية الشارت"
            )
        }

        val expectedSymbolKey = normalizeSymbol(expectedSymbol)
        val expectedTimeframeKey = normalizeTimeframe(expectedTimeframe)

        if (expectedSymbolKey.isBlank()) {
            warnings += "صيغة الأصل المطلوب غير صالحة"
        }

        if (expectedTimeframeKey.isBlank()) {
            warnings += "صيغة الفريم المطلوب غير معروفة"
        }

        val symbolCandidates = evidence.mapNotNull { text ->
            val key = normalizeSymbol(text)
            if (key.isNotBlank()) text to key else null
        }

        val symbolMatches = symbolCandidates.filter { (_, key) ->
            expectedSymbolKey.isNotBlank() &&
                containsExactSymbol(key, expectedSymbolKey)
        }

        val symbolStatus = when {
            expectedSymbolKey.isBlank() -> IdentityReadStatus.UNREADABLE
            symbolMatches.size == 1 -> IdentityReadStatus.MATCHED
            symbolMatches.size > 1 -> IdentityReadStatus.UNREADABLE
            else -> IdentityReadStatus.MISMATCH
        }

        val timeframeCandidates = evidence.mapNotNull { text ->
            val key = normalizeTimeframe(text)
            if (key.isNotBlank()) text to key else null
        }

        val timeframeMatches = timeframeCandidates.filter { (_, key) ->
            expectedTimeframeKey.isNotBlank() &&
                key == expectedTimeframeKey
        }

        val timeframeStatus = when {
            expectedTimeframeKey.isBlank() -> IdentityReadStatus.UNREADABLE
            timeframeMatches.size == 1 -> IdentityReadStatus.MATCHED
            timeframeMatches.size > 1 -> IdentityReadStatus.UNREADABLE
            else -> IdentityReadStatus.MISMATCH
        }

        val visibleSymbol = symbolMatches.singleOrNull()?.first
        val visibleTimeframe = timeframeMatches.singleOrNull()?.first

        val marketType = when {
            evidence.any { Regex("\\bOTC\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) } ->
                "OTC"
            evidence.any {
                Regex("\\b(REGULAR|NORMAL)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it)
            } -> "REGULAR"
            else -> null
        }

        if (symbolStatus != IdentityReadStatus.MATCHED) {
            warnings += "لم يتم إثبات تطابق هوية الأصل من النص المرئي"
        }

        if (timeframeStatus != IdentityReadStatus.MATCHED) {
            warnings += "لم يتم إثبات تطابق الفريم من النص المرئي"
        }

        if (marketType == null) {
            warnings += "نوع السوق غير واضح من النصوص المقروءة"
        }

        val confidence = when {
            symbolStatus == IdentityReadStatus.MATCHED &&
                timeframeStatus == IdentityReadStatus.MATCHED -> 0.90f
            symbolStatus == IdentityReadStatus.MATCHED ||
                timeframeStatus == IdentityReadStatus.MATCHED -> 0.45f
            else -> 0.0f
        }

        return VisibleChartIdentity(
            symbol = visibleSymbol,
            timeframe = visibleTimeframe,
            marketType = marketType,
            symbolStatus = symbolStatus,
            timeframeStatus = timeframeStatus,
            confidence = confidence,
            evidence = evidence,
            warnings = warnings.distinct()
        )
    }

    private fun unreadable(reason: String) = VisibleChartIdentity(
        symbol = null,
        timeframe = null,
        marketType = null,
        symbolStatus = IdentityReadStatus.UNREADABLE,
        timeframeStatus = IdentityReadStatus.UNREADABLE,
        confidence = 0f,
        evidence = emptyList(),
        warnings = listOf(reason)
    )

    private fun normalizeSymbol(value: String): String {
        return value.uppercase()
            .replace(Regex("[^A-Z0-9]"), "")
    }

    private fun normalizeTimeframe(value: String): String {
        val normalized = value.uppercase()
            .replace(Regex("\\s+"), "")
            .replace("_", "")

        val forward = Regex(
            "^(\\d+)(S|SEC|SECS|SECOND|SECONDS|M|MIN|MINS|MINUTE|MINUTES|H|HR|HRS|HOUR|HOURS)$"
        ).matchEntire(normalized)

        val reversed = Regex(
            "^(S|SEC|SECS|SECOND|SECONDS|M|MIN|MINS|MINUTE|MINUTES|H|HR|HRS|HOUR|HOURS)(\\d+)$"
        ).matchEntire(normalized)

        val amountText = forward?.groupValues?.get(1)
            ?: reversed?.groupValues?.get(2)
            ?: return ""

        val unit = forward?.groupValues?.get(2)
            ?: reversed?.groupValues?.get(1)
            ?: return ""

        val amount = amountText.toLongOrNull() ?: return ""

        val multiplier = when (unit) {
            "S", "SEC", "SECS", "SECOND", "SECONDS" -> 1L
            "M", "MIN", "MINS", "MINUTE", "MINUTES" -> 60L
            "H", "HR", "HRS", "HOUR", "HOURS" -> 3600L
            else -> return ""
        }

        return runCatching { "${Math.multiplyExact(amount, multiplier)}s" }
            .getOrDefault("")
    }

    private fun containsExactSymbol(
        visible: String,
        expected: String
    ): Boolean {
        if (visible == expected) return true

        val suffix = visible.removePrefix(expected)
        return visible.startsWith(expected) &&
            suffix in setOf("OTC", "REGULAR", "NORMAL")
    }
}
