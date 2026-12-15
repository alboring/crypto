package com.cryptoradar.app.domain.engine

/**
 * App 1.5: the research vocabulary in plain Chinese.
 *
 * The bundle and the AI payload speak in research identifiers (bear_high,
 * score>=50, n_eff, hold_risk_context). Those are for the audit trail, not for
 * the person reading the screen, so every user visible place maps them here.
 */
object TermLabels {

    /** Market state (research market_regime_v2) in plain Chinese. */
    fun regime(regime: String): String = when (regime.trim()) {
        "bear_high" -> "熊市高波动"
        "bear_normal" -> "熊市常态"
        "bear_low" -> "熊市低波动"
        "bull_high" -> "牛市高波动"
        "bull_normal" -> "牛市常态"
        "bull_low" -> "牛市低波动"
        "range_high" -> "震荡高位"
        "range_normal" -> "震荡中位"
        "range_low" -> "震荡低位"
        "" -> "状态未知"
        else -> regime
    }

    /** Score bucket in plain Chinese. */
    fun bucket(bucket: String): String = when (bucket.trim()) {
        "score<50" -> "底部评分 < 50 分"
        "score 50-74" -> "底部评分 50-74 分"
        "score>=75" -> "底部评分 ≥ 75 分"
        "score>=50" -> "底部评分 ≥ 50 分"
        "ALL" -> "该状态全部样本"
        "" -> "全部样本"
        else -> bucket
    }

    /**
     * Alternative.me ships its Fear & Greed classification in English
     * ("Extreme Fear"); the app is Chinese, so it is translated here.
     */
    fun fearGreed(classification: String?): String = when (classification?.trim()?.lowercase()) {
        "extreme fear" -> "极度恐慌"
        "fear" -> "恐慌"
        "neutral" -> "中性"
        "greed" -> "贪婪"
        "extreme greed" -> "极度贪婪"
        null, "" -> "等待数据"
        else -> classification
    }

    /** Human readable caliber of the matched conditional cell. */
    fun caliber(caliber: String?): String = caliber?.takeIf { it.isNotBlank() } ?: "同状态历史样本"
}

/**
 * App 1.5: safety net for the AI text.
 *
 * The prompts already forbid internal identifiers, but a model can still leak
 * one. This sanitizer runs on every AI answer before it reaches the screen, so
 * the user never sees snake_case payloads or raw research codes.
 */
object AiTextSanitizer {

    private val TOKEN_MAP: List<Pair<String, String>> = listOf(
        "hold_risk_context" to "持仓上下文",
        "research_context" to "研究上下文",
        "trend_vol_position_cap" to "趋势控波参考上限",
        "market_regime_v2" to "市场状态",
        "regime_v2" to "市场状态",
        "conditional_hit_rate" to "条件命中率",
        "conditional_ci_lo" to "条件命中率下界",
        "conditional_ci_hi" to "条件命中率上界",
        "conditional_n_eff" to "独立事件数",
        "conditional_sample_size" to "样本天数",
        "conditional_bucket" to "命中分数段",
        "conditional_caliber" to "样本口径",
        "conditional_horizon_days" to "统计区间",
        "research_status" to "研究状态",
        "admitted_tasks" to "已准入任务",
        "bottom_direction_admitted_models" to "底部方向准入模型数",
        "drift_status" to "漂移状态",
        "drift_settled_samples" to "已结算漂移样本",
        "drift_observed_hit_rate" to "本机实测命中率",
        "drift_expected_hit_rate" to "研究期望命中率",
        "drift_note" to "漂移说明",
        "regime_attribution" to "状态归属",
        "symbol_regime" to "币种市场状态",
        "position_percent" to "当前仓位",
        "average_cost_usdt" to "持仓均价",
        "target_weight_cap" to "参考仓位上限",
        "ema20" to "20 日均线",
        "ema60" to "60 日均线",
        "rv_30" to "30 日波动率",
        "funding_rate" to "资金费率",
        "fear_greed" to "恐慌贪婪指数",
        "n_eff" to "独立事件数",
        "drift" to "漂移",
        "ohlc" to "开高低收",
        "oi" to "持仓量",
    )

    private val REGIME_MAP: List<Pair<String, String>> = listOf(
        "bear_high" to "熊市高波动",
        "bear_normal" to "熊市常态",
        "bear_low" to "熊市低波动",
        "bull_high" to "牛市高波动",
        "bull_normal" to "牛市常态",
        "bull_low" to "牛市低波动",
        "range_high" to "震荡高位",
        "range_normal" to "震荡中位",
        "range_low" to "震荡低位",
    )

    private val BUCKET_MAP: List<Pair<String, String>> = listOf(
        "score 50-74" to "底部评分 50-74 分",
        "score>=75" to "底部评分 ≥ 75 分",
        "score>=50" to "底部评分 ≥ 50 分",
        "score<50" to "底部评分 < 50 分",
        "ALL" to "该状态全部样本",
    )

    private val CODE_MAP: List<Pair<String, String>> = listOf(
        "EMA20" to "20 日均线",
        "EMA60" to "60 日均线",
        "S1_EMA" to "趋势控波参考",
        "S1+" to "趋势控波参考",
        "S1_PLUS_V2_1" to "S1+ 趋势控波参考",
        "RV_30" to "30 日波动率",
        "Brier" to "概率评分",
        "ECE" to "校准误差",
        "P0" to "首档价格",
    )

    private val SNAKE_CASE = Regex("\\b[a-zA-Z]+(_[a-zA-Z0-9]+)+\\b")
    private val RAW_PROBABILITY = Regex("(?<![\\d.])0\\.(\\d{3,4})(?![\\d])")

    /**
     * Replaces research identifiers with their Chinese wording and turns a raw
     * probability such as 0.7288 into 72.9%.
     */
    fun sanitize(text: String): String {
        if (text.isBlank()) return text
        var out = text
        for ((code, label) in TOKEN_MAP) {
            out = out.replace(code, label)
        }
        for ((code, label) in REGIME_MAP) {
            out = out.replace(code, label)
        }
        for ((code, label) in BUCKET_MAP) {
            out = out.replace(code, label)
        }
        for ((code, label) in CODE_MAP) {
            out = out.replace(code, label)
        }
        // Any leftover snake_case token is an internal identifier: turn it into
        // spaced words so it at least reads as language, never as code.
        out = SNAKE_CASE.replace(out) { match -> match.value.replace("_", " ") }
        out = RAW_PROBABILITY.replace(out) { match ->
            // 0.7288 -> 72.9% (the digits after the dot are already in 1/10000 units)
            val percent = match.groupValues[1].toDouble() / 100.0
            String.format(java.util.Locale.US, "%.1f%%", percent)
        }
        return out
    }
}
