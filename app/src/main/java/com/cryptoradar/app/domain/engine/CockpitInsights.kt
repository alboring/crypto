package com.cryptoradar.app.domain.engine

/**
 * App 1.0 cockpit helpers.
 *
 * Both helpers are pure functions: they translate existing local state into
 * plain language. They never call the AI, never change a score, never touch
 * the alert chain and never produce a buy signal.
 */

/**
 * The one-line conclusion shown on the dashboard card.
 *
 * @property headline The full sentence shown to the user.
 * @property trendText Trend part, e.g. "趋势走弱（参考上限 0%）".
 * @property scoreText Four dimension score part, e.g. "情绪偏恐慌（底部分 65）".
 * @property actionText What the user may reasonably do, e.g. "观望".
 * @property isDefensive True when the tone is defensive.
 */
data class CockpitStatusBrief(
    val headline: String,
    val trendText: String,
    val scoreText: String,
    val actionText: String,
    val isDefensive: Boolean,
)

/**
 * Composes the one-line cockpit status from the S1_EMA trend state, the
 * current four dimension score and the 1m flash-crash state.
 *
 * The score zones are the existing ones (bottom: 75/50, top: 70/50); no
 * threshold is introduced or changed here.
 */
object CockpitStatusComposer {

    const val TREND_UNAVAILABLE = "趋势参考暂不可用"
    const val TREND_WEAK = "趋势走弱"
    const val TREND_STRONG = "趋势走强"

    fun compose(
        trendUp: Boolean?,
        capWeight: Double?,
        bottomScore: Int?,
        topScore: Int?,
        flashCrashDropPercent: Double? = null,
    ): CockpitStatusBrief {
        val trendText = when {
            trendUp == null -> TREND_UNAVAILABLE
            trendUp -> TREND_STRONG + "（参考上限 " + percent(capWeight) + "）"
            else -> TREND_WEAK + "（参考上限 0%）"
        }
        val bottom = bottomScore
        val top = topScore
        val scoreText = when {
            bottom != null -> "情绪" + bottomTone(bottom) + "（底部分 " + bottom + "）"
            top != null -> "情绪" + topTone(top) + "（顶部分 " + top + "）"
            else -> "四维分暂不可用"
        }
        val overheated = top != null && top >= 70
        val actionText = when {
            flashCrashDropPercent != null -> "刚出现 1m 急跌插针，先观望别动手"
            trendUp == false -> "当前仅适合极小仓位观察或观望"
            overheated -> "情绪偏热，按纪律分批止盈，不追高"
            else -> "可按个人纪律分批观察"
        }
        val headline = trendText + " · " + scoreText + " · " + actionText
        return CockpitStatusBrief(
            headline = headline,
            trendText = trendText,
            scoreText = scoreText,
            actionText = actionText,
            isDefensive = flashCrashDropPercent != null || trendUp == false || overheated,
        )
    }

    /** Bottom score zones: >=75 oversold, 50..74 watch zone, <50 normal. */
    private fun bottomTone(score: Int): String = when {
        score >= 75 -> "极度恐慌"
        score >= 50 -> "偏恐慌"
        else -> "中性"
    }

    /** Top score zones: >=70 overheated, 50..69 distribution watch, <50 normal. */
    private fun topTone(score: Int): String = when {
        score >= 70 -> "偏热"
        score >= 50 -> "中性偏热"
        else -> "中性"
    }

    private fun percent(weight: Double?): String {
        if (weight == null || !weight.isFinite()) return "—"
        return String.format(java.util.Locale.US, "%.0f%%", weight * 100.0)
    }
}

/**
 * The link between the user's own position and the S1_EMA reference cap.
 *
 * @property hasBudget True when a total budget is known locally.
 * @property positionWeight Current position as a fraction of the budget.
 * @property capWeight The S1_EMA reference cap as a fraction.
 * @property gapWeight capWeight - positionWeight (negative means over the cap).
 * @property gapUsdt The gap expressed in USDT when a budget is known.
 * @property isOverCap True when the position is above the reference cap.
 */
data class PositionCapLink(
    val hasBudget: Boolean,
    val positionWeight: Double?,
    val capWeight: Double?,
    val gapWeight: Double?,
    val gapUsdt: Double?,
    val isOverCap: Boolean,
)

/**
 * Links the locally entered position with the read-only S1_EMA reference cap.
 *
 * The position may be entered as an amount (with a total budget) or as a
 * percentage; nothing is fetched from an exchange.
 */
object PositionCapLinker {

    fun link(
        totalBudgetUsdt: Double?,
        positionUsdt: Double?,
        positionPercent: Double?,
        capWeight: Double?,
    ): PositionCapLink {
        val budget = totalBudgetUsdt?.takeIf { it.isFinite() && it > 0.0 }
        val position = positionUsdt?.takeIf { it.isFinite() && it >= 0.0 }
        val weight = when {
            budget != null && position != null -> position / budget
            positionPercent != null -> positionPercent / 100.0
            else -> null
        }?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
        val cap = capWeight?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
        val gap = if (weight != null && cap != null) cap - weight else null
        return PositionCapLink(
            hasBudget = budget != null,
            positionWeight = weight,
            capWeight = cap,
            gapWeight = gap,
            gapUsdt = if (gap != null && budget != null) gap * budget else null,
            isOverCap = gap != null && gap < 0.0,
        )
    }
}
