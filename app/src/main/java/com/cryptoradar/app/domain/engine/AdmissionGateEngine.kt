package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.data.local.ResearchBundle
import com.cryptoradar.app.data.local.ResearchTask
import com.cryptoradar.app.data.local.ResearchBundleIntegrityChecker
import com.cryptoradar.app.domain.model.BundleHealthAssessment
import com.cryptoradar.app.domain.model.DriftAssessment
import com.cryptoradar.app.domain.model.DriftStatus
import com.cryptoradar.app.domain.model.ResearchFreshness
import com.cryptoradar.app.domain.model.ResearchObservationStatus
import com.cryptoradar.app.domain.model.SafetyEvaluation
import com.cryptoradar.app.domain.model.SystemSafetyMode
import com.cryptoradar.app.domain.model.TaskAdmissionAssessment
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.math.max

/**
 * L2 Research health & fail-hold safety gate (CryptoRadar App 2.1).
 *
 * Deep Evaluation P0-1 (Option A): the 2.0 statistical tilt path is deleted, not merely
 * locked. No task can ever produce a position tilt or an executable signal, so the old
 * unreachable `N_eff >= 30` branch, `canUseStatisticalTilt`, `bhAdjustedQValue` and the
 * "ADMITTED_FULL" state no longer exist. The research bundle is observation-only.
 *
 * Deep Evaluation P0-4: data gaps never trigger auto-liquidation.
 *  - Research failures (missing/stale bundle, drift PAUSED, bad data quality) disable
 *    research credibility only: `FAIL_HOLD_RESEARCH_DISABLED`; local S1+ stays active.
 *  - Market-feed gaps return `FAIL_HOLD_MARKET_GAP` meaning "stop trading, keep the last
 *    known state" (fail-hold); callers must never zero target weights from this.
 */
object AdmissionGateEngine {

    const val BUNDLE_STALE_DAYS = 30L
    private const val DAY_MILLIS = 24L * 60L * 60L * 1_000L

    fun assessBundleHealth(
        bundle: ResearchBundle?,
        nowMillis: Long = System.currentTimeMillis(),
        staleAfterDays: Long = BUNDLE_STALE_DAYS,
        integrityValid: Boolean = true,
    ): BundleHealthAssessment {
        if (bundle == null) {
            return BundleHealthAssessment(
                generatedAtUtc = "",
                ageDays = null,
                isStale = true,
                statusText = "研究快照不可用，已自动停用研究参考（不影响本地 S1+ 趋势控波）",
                freshness = ResearchFreshness.UNKNOWN,
                integrityValid = false,
            )
        }
        if (!integrityValid) {
            return BundleHealthAssessment(
                generatedAtUtc = bundle.generatedAtUtc,
                ageDays = null,
                isStale = true,
                statusText = "研究快照校验失败（BUNDLE_INVALID）：研究参考停用，本地 S1+ 与评分不受影响",
                freshness = ResearchFreshness.UNKNOWN,
                integrityValid = false,
            )
        }
        val parsedMillis = ResearchBundleIntegrityChecker.parseUtcMillis(bundle.generatedAtUtc)
        if (parsedMillis == null || parsedMillis > nowMillis + 5L * 60L * 1_000L) {
            return BundleHealthAssessment(
                generatedAtUtc = bundle.generatedAtUtc,
                ageDays = null,
                isStale = true,
                statusText = "快照时间无法解析或位于未来（${bundle.generatedAtUtc.ifBlank { "空" }}），" +
                    "研究参考停用（BUNDLE_INVALID）",
                freshness = ResearchFreshness.UNKNOWN,
                integrityValid = false,
            )
        }
        val ageDays = max(0L, (nowMillis - parsedMillis) / DAY_MILLIS)
        val stale = ageDays > staleAfterDays
        val freshness = when {
            stale -> ResearchFreshness.EXPIRED
            ageDays > ResearchBundleIntegrityChecker.WARNING_AFTER_DAYS -> ResearchFreshness.WARNING
            else -> ResearchFreshness.FRESH
        }
        val text = when (freshness) {
            ResearchFreshness.EXPIRED ->
                "研究快照已生成 $ageDays 天（超过 ${staleAfterDays} 天阈值），研究参考已停用，仅保留本地 S1+"
            ResearchFreshness.WARNING ->
                "研究快照已生成 $ageDays 天（超过 7 天）：时效警告，非最新市场状态，仍仅作历史观察"
            else ->
                "研究快照时效正常（已生成 $ageDays 天）· 仅供观察"
        }
        return BundleHealthAssessment(
            generatedAtUtc = bundle.generatedAtUtc,
            ageDays = ageDays,
            isStale = stale,
            statusText = text,
            freshness = freshness,
            integrityValid = true,
        )
    }

    /**
     * Describes one research task without ever granting a position tilt.
     * `statisticalTiltAvailable` is hard-coded false for every branch.
     */
    fun assessTask(
        task: ResearchTask?,
        symbolDataQualityOk: Boolean = true,
        bundleHealth: BundleHealthAssessment? = null,
        driftAssessment: DriftAssessment? = null,
    ): TaskAdmissionAssessment {
        val taskName = task?.task.orEmpty().ifBlank { "UNKNOWN" }
        val stale = bundleHealth?.isStale == true
        val driftPaused = driftAssessment?.status == DriftStatus.PAUSED
        if (stale || driftPaused || !symbolDataQualityOk) {
            val reasons = buildList {
                if (stale) add("研究快照过期或不可用")
                if (driftPaused) add("实盘漂移监控触发 PAUSED")
                if (!symbolDataQualityOk) add("研究数据质量标记未通过")
            }.joinToString("、")
            return TaskAdmissionAssessment(
                taskName = taskName,
                status = ResearchObservationStatus.RESEARCH_BLOCKED,
                safetyMode = SystemSafetyMode.FAIL_HOLD_RESEARCH_DISABLED,
                nEff = task?.neffOos,
                statisticalTiltAvailable = false,
                reason = "$reasons — Fail-Hold：仅停用研究参考，保留本地 S1+，不自动清仓",
            )
        }

        val rawPassed = task != null &&
            task.decision.equals("PASS", ignoreCase = true) &&
            task.sampleGate
        if (!rawPassed) {
            return TaskAdmissionAssessment(
                taskName = taskName,
                status = ResearchObservationStatus.NOT_ADMITTED_OBSERVATION,
                safetyMode = SystemSafetyMode.NORMAL_LOCAL_ADVISORY,
                nEff = task?.neffOos,
                statisticalTiltAvailable = false,
                reason = "未通过研究原始门禁（${task?.decision ?: "无任务"}），仅作观察",
            )
        }
        val nEff = task?.neffOos
        return TaskAdmissionAssessment(
            taskName = taskName,
            status = ResearchObservationStatus.RAW_PASS_OBSERVATION,
            safetyMode = SystemSafetyMode.NORMAL_LOCAL_ADVISORY,
            nEff = nEff,
            statisticalTiltAvailable = false,
            reason = "原始门禁通过（N_eff=${nEff?.let { formatOneDecimal(it) } ?: "—"}），" +
                "2.1 已关闭统计倾斜层，仅作观察，不改变 S1+ 仓位上限",
        )
    }

    /**
     * Top-level fail-hold evaluation. A market gap is a STOP-TRADING / HOLD-STATE state,
     * never a liquidation state; research problems never touch local S1+ sizing.
     */
    fun evaluateSafety(
        bundleHealth: BundleHealthAssessment?,
        driftAssessment: DriftAssessment? = null,
        marketDataMissingDays: Int = 0,
        symbolDataQualityOk: Boolean = true,
        researchIntegrityValid: Boolean = true,
    ): SafetyEvaluation {
        val reasons = mutableListOf<String>()
        val researchBlocked = bundleHealth?.isStale == true ||
            bundleHealth?.integrityValid == false ||
            !researchIntegrityValid ||
            driftAssessment?.status == DriftStatus.PAUSED ||
            !symbolDataQualityOk
        if (bundleHealth?.integrityValid == false || !researchIntegrityValid) {
            reasons += "研究快照校验失败（BUNDLE_INVALID）"
        }
        if (bundleHealth?.isStale == true) reasons += "研究快照过期或不可用"
        if (driftAssessment?.status == DriftStatus.PAUSED) reasons += "实盘漂移监控 PAUSED"
        if (!symbolDataQualityOk) reasons += "研究数据质量未通过"
        val marketGapHold = marketDataMissingDays >= 1
        if (marketGapHold) {
            reasons += "行情缺失 $marketDataMissingDays 天：停止交易、保持先验状态，不自动清仓"
        }
        val mode = when {
            marketGapHold -> SystemSafetyMode.FAIL_HOLD_MARKET_GAP
            researchBlocked -> SystemSafetyMode.FAIL_HOLD_RESEARCH_DISABLED
            else -> SystemSafetyMode.NORMAL_LOCAL_ADVISORY
        }
        if (reasons.isEmpty()) reasons += "本地确定性 S1+ 参考就绪；研究仅观察"
        return SafetyEvaluation(
            safetyMode = mode,
            researchBlocked = researchBlocked,
            marketGapHold = marketGapHold,
            reasons = reasons,
        )
    }

    fun buildTelemetryDisclosure(
        symbol: String,
        fundingIntervalHours: Int,
        annualizedFundingRate: Double?,
        isFundingFallbackZero: Boolean,
        isDailyUtcAligned: Boolean,
    ): com.cryptoradar.app.domain.model.TelemetryDisclosure {
        val notes = buildList {
            if (!symbol.equals("BTC", ignoreCase = true)) {
                add("F&G 仅跟踪 BTC 且与动量重叠")
            } else {
                add("F&G 与价格动量高度重叠，避免重复加权")
            }
            if (!isFundingFallbackZero && annualizedFundingRate != null && annualizedFundingRate.isFinite()) {
                val aprPct = String.format(java.util.Locale.US, "%+.1f%%", annualizedFundingRate * 100.0)
                add("资金费率 ${fundingIntervalHours}h 结算 · 年化 $aprPct")
            }
            if (!isDailyUtcAligned) {
                add("日线非整点 UTC00:00，请检查节点时间口径")
            }
        }
        return com.cryptoradar.app.domain.model.TelemetryDisclosure(
            isFngBtcOnlyOverlap = true,
            fundingIntervalHours = fundingIntervalHours,
            annualizedFundingPercent = annualizedFundingRate?.takeIf { it.isFinite() }?.times(100.0),
            isDailyUtcAligned = isDailyUtcAligned,
            note = notes.joinToString(" · "),
        )
    }

    internal fun parseIsoUtcMillis(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
    }

    private fun formatOneDecimal(value: Double): String =
        String.format(java.util.Locale.US, "%.1f", value)
}
