package com.cryptoradar.app.domain.model

/**
 * Research-side health only. App 2.1 adopts "Option A" from the 3.0 deep evaluation:
 * the 2.0 statistical tilt path stays permanently OFF (no task can unlock a position
 * tilt). The admission gate therefore reports observation facts and a fail-hold safety
 * mode; it NEVER produces an executable signal or a liquidation instruction.
 */
/** App 2.2: finer freshness tiers that never change local S1+ or auto-liquidate. */
enum class ResearchFreshness(val label: String) {
    FRESH("时效正常（0–7天）"),
    WARNING("时效警告（8–30天，非最新）"),
    EXPIRED("已过期（>30天，研究参考停用）"),
    UNKNOWN("时间戳不可用"),
}

/** App 2.2: unified research admission state vocabulary. */
enum class ResearchAdmissionState(val label: String) {
    RESEARCH_OBSERVATION("研究观察状态"),
    TASK_RAW_PASS("单任务原始门禁通过（不代表整体准入）"),
    STRATEGY_REJECTED("整体策略门禁未通过"),
    MODEL_ADMITTED("模型经整体准入通过"),
    SIGNALS_DISABLED("产品信号权限关闭"),
    BUNDLE_INVALID("研究快照无效（BUNDLE_INVALID）"),
}

enum class ResearchObservationStatus(val label: String) {
    /** Raw research decision is PASS + sample gate true, still observation-only. */
    RAW_PASS_OBSERVATION("原始门禁通过 · 仅观察"),
    /** Raw research decision failed or lacks evidence. */
    NOT_ADMITTED_OBSERVATION("未准入 · 仅观察"),
    /** Health gate failed (stale / drift paused / data quality) → research disabled. */
    RESEARCH_BLOCKED("研究参考停用（Fail-Hold）"),
}

/**
 * Fail-hold safety modes (Deep Eval P0-4 fix). None of these clears positions:
 *  - market gaps keep the previous deterministic state (no auto liquidation),
 *  - research failures disable research display credibility only, local S1+ stays alive.
 */
enum class SystemSafetyMode(val label: String) {
    NORMAL_LOCAL_ADVISORY("本地确定性参考就绪"),
    FAIL_HOLD_RESEARCH_DISABLED("研究参考停用（保留本地 S1+，不自动清仓）"),
    FAIL_HOLD_MARKET_GAP("行情链路缺失（保持先验状态，不自动清仓）"),
}

data class BundleHealthAssessment(
    val generatedAtUtc: String,
    val ageDays: Long?,
    val isStale: Boolean,
    val statusText: String,
    val freshness: ResearchFreshness = ResearchFreshness.FRESH,
    val integrityValid: Boolean = true,
)

data class TaskAdmissionAssessment(
    val taskName: String,
    val status: ResearchObservationStatus,
    val safetyMode: SystemSafetyMode,
    /** OOS effective clusters reported by the bundle; never used to unlock a tilt. */
    val nEff: Double?,
    /** Always false in 2.1 (statistical tilt path deleted, not merely locked). */
    val statisticalTiltAvailable: Boolean = false,
    val reason: String,
)

data class SafetyEvaluation(
    val safetyMode: SystemSafetyMode,
    val researchBlocked: Boolean,
    val marketGapHold: Boolean,
    val reasons: List<String>,
)
