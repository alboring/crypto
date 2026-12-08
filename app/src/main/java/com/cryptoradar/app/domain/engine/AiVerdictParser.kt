package com.cryptoradar.app.domain.engine

/**
 * Tone of the AI verdict badge.
 *
 * The AI is asked to start its verdict with 「通过：」/「谨慎：」/「否决：」; when it
 * does not, the parser falls back to keyword detection. The raw JSON never
 * reaches the UI.
 */
enum class AiVerdictTone {
    APPROVED,
    CAUTION,
    REJECTED,
    UNKNOWN,
}

/**
 * Human readable verdict for the AI audit card (App 1.0 / 1.1).
 *
 * @property isApproved True only when the AI explicitly approves the plan.
 * @property label Short badge text: 通过 / 谨慎 / 否决 / 待确认.
 * @property detail The reason of the first line (without the label).
 * @property bullets The short follow-up lines ("- " prefixed) of the verdict.
 */
data class AiVerdict(
    val isApproved: Boolean,
    val label: String,
    val detail: String,
    val bullets: List<String>,
    val tone: AiVerdictTone,
)

object AiVerdictParser {

    private val NEGATIVE_MARKERS = listOf("否决", "不通过", "不可", "违反", "与纪律冲突")
    private val POSITIVE_MARKERS = listOf("通过", "一致", "合规", "无冲突")
    private val CAUTION_MARKERS = listOf("谨慎", "偏紧", "留意", "注意")

    /** Splits a multi line answer into its bullet items. */
    fun bulletItems(text: String): List<String> =
        text.split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.removePrefix("- ").removePrefix("• ").removePrefix("· ").trim() }
            .filter { it.isNotEmpty() }

    fun parse(disciplineCheck: String): AiVerdict {
        val lines = disciplineCheck.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        val first = lines.firstOrNull()
            ?: return AiVerdict(false, "待确认", "", emptyList(), AiVerdictTone.UNKNOWN)
        val bullets = lines.drop(1).map {
            it.removePrefix("- ").removePrefix("• ").removePrefix("· ").trim()
        }.filter { it.isNotEmpty() }

        val colon = first.indexOf('：').takeIf { it >= 0 } ?: first.indexOf(':').takeIf { it >= 0 }
        var label = ""
        var reason = first
        if (colon != null && colon in 0 until 8) {
            val head = first.substring(0, colon)
            reason = first.substring(colon + 1).trim()
            label = when {
                head.contains("否决") -> "否决"
                head.contains("谨慎") -> "谨慎"
                head.contains("通过") -> "通过"
                else -> ""
            }
        }
        if (label.isEmpty()) {
            label = when {
                NEGATIVE_MARKERS.any { first.contains(it) } -> "否决"
                CAUTION_MARKERS.any { first.contains(it) } -> "谨慎"
                POSITIVE_MARKERS.any { first.contains(it) } -> "通过"
                else -> "待确认"
            }
            reason = first
        }
        val tone = when (label) {
            "通过" -> AiVerdictTone.APPROVED
            "谨慎" -> AiVerdictTone.CAUTION
            "否决" -> AiVerdictTone.REJECTED
            else -> AiVerdictTone.UNKNOWN
        }
        return AiVerdict(
            isApproved = tone == AiVerdictTone.APPROVED,
            label = label,
            detail = reason,
            bullets = bullets,
            tone = tone,
        )
    }
}
