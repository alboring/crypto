package com.cryptoradar.app.domain.engine

/**
 * Turns the AI discipline verdict into a human readable label (App 1.0).
 *
 * The AI is asked to start its verdict with 「通过：」 or 「否决：」; when it does
 * not, the parser falls back to keyword detection. The raw JSON never reaches
 * the UI.
 */
data class AiVerdict(
    /** True when the AI explicitly approves the plan. */
    val isApproved: Boolean,
    /** Short badge text: 通过 / 否决 / 待确认. */
    val label: String,
    /** The explanation without the leading label. */
    val detail: String,
)

object AiVerdictParser {

    private val NEGATIVE_MARKERS = listOf("否决", "不通过", "不可", "违反", "与纪律冲突")
    private val POSITIVE_MARKERS = listOf("通过", "一致", "合规", "无冲突")

    fun parse(disciplineCheck: String): AiVerdict {
        val raw = disciplineCheck.trim()
        if (raw.isEmpty()) return AiVerdict(false, "待确认", "")
        val fullWidth = raw.indexOf('：')
        val halfWidth = raw.indexOf(':')
        val colonIndex = when {
            fullWidth >= 0 -> fullWidth
            halfWidth >= 0 -> halfWidth
            else -> -1
        }
        if (colonIndex in 0 until 8) {
            val head = raw.substring(0, colonIndex)
            val rest = raw.substring(colonIndex + 1).trim()
            if (NEGATIVE_MARKERS.any { head.contains(it) }) return AiVerdict(false, "否决", rest)
            if (POSITIVE_MARKERS.any { head.contains(it) }) return AiVerdict(true, "通过", rest)
        }
        val negative = NEGATIVE_MARKERS.any { raw.contains(it) }
        val positive = POSITIVE_MARKERS.any { raw.contains(it) }
        return when {
            negative && !positive -> AiVerdict(false, "否决", raw)
            positive && !negative -> AiVerdict(true, "通过", raw)
            else -> AiVerdict(false, "待确认", raw)
        }
    }
}
