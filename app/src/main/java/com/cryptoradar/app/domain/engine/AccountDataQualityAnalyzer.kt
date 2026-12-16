package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountDataQualityContext
import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AccountQualityCheck
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.ValuationStatus
import kotlin.math.abs

/**
 * Local account data quality audit. AI can never change this status.
 * PASS = complete and fresh; PARTIAL = limited analysis possible; HOLD = no deterministic conclusion.
 */
object AccountDataQualityAnalyzer {

    const val SNAPSHOT_HOLD_AGE_MILLIS = 120_000L
    const val PRICE_FRESH_MILLIS = 45_000L
    const val FUTURE_TOLERANCE_MILLIS = 60_000L
    const val SOURCE_TIME_ALIGN_TOLERANCE_MILLIS = 5L * 60L * 1_000L

    fun analyze(
        snapshot: AccountSnapshot?,
        nowMillis: Long,
        historySnapshotCount: Int = 0,
        correlationStatus: AnalysisModuleStatus? = null,
        marketStatus: AnalysisModuleStatus? = null,
    ): AccountDataQualityContext {
        val checks = mutableListOf<AccountQualityCheck>()
        if (snapshot == null) {
            return AccountDataQualityContext(
                status = AccountDataQualityStatus.HOLD,
                accountSnapshotAgeMillis = null,
                oldestPriceAgeMillis = null,
                newestPriceAgeMillis = null,
                valuationCoverage = null,
                unpricedAssetCount = null,
                checks = listOf(
                    AccountQualityCheck(
                        code = "ACCOUNT_SNAPSHOT",
                        label = "账户快照",
                        passed = false,
                        status = AccountDataQualityStatus.HOLD,
                        detail = "缺少账户快照（API 失败不等于空账户）",
                        asOfMillis = null,
                    ),
                ),
                reasons = listOf("缺少账户快照"),
            )
        }
        val received = snapshot.receivedAtMillis
        val future = received > nowMillis + FUTURE_TOLERANCE_MILLIS
        val age = if (received > 0L && !future) (nowMillis - received).coerceAtLeast(0L) else null
        val snapshotFresh = received > 0L && !future && age != null && age <= SNAPSHOT_HOLD_AGE_MILLIS
        checks += AccountQualityCheck(
            code = "ACCOUNT_SNAPSHOT",
            label = "账户快照",
            passed = snapshotFresh,
            status = if (snapshotFresh) AccountDataQualityStatus.PASS else AccountDataQualityStatus.HOLD,
            detail = when {
                received <= 0L -> "快照时间缺失"
                future -> "快照时间位于未来"
                age != null && age > SNAPSHOT_HOLD_AGE_MILLIS -> "账户快照已 ${age / 1000}s 未更新（超过 120s）"
                else -> "账户快照新鲜"
            },
            asOfMillis = received.takeIf { it > 0L },
        )
        checks += AccountQualityCheck(
            code = "BALANCE_COMPLETE",
            label = "余额接口完整性",
            passed = snapshot.balancesComplete,
            status = if (snapshot.balancesComplete) AccountDataQualityStatus.PASS else AccountDataQualityStatus.HOLD,
            detail = if (snapshot.balancesComplete) "交易与资金账户余额均已同步"
            else "余额快照不完整，缺失持仓不能视为零",
            asOfMillis = received.takeIf { it > 0L },
        )
        // App 2.31: OKX `uTime` is when the balance last CHANGED, not when the REST
        // snapshot was produced. An idle account can legitimately have an old uTime;
        // it must not put the whole snapshot on HOLD. Freshness is governed by
        // receivedAtMillis and asset price times above. Only a future uTime is invalid.
        val sourceTime = snapshot.sourceTimeMillis?.takeIf { it > 0L }
        val sourceDiff = sourceTime?.let { abs(received - it) }
        val sourceFuture = sourceTime?.let { it > nowMillis + FUTURE_TOLERANCE_MILLIS } == true
        val timeReferenceStatus = when {
            sourceFuture -> AccountDataQualityStatus.HOLD
            sourceTime == null -> AccountDataQualityStatus.PARTIAL
            else -> AccountDataQualityStatus.PASS
        }
        checks += AccountQualityCheck(
            code = "TIME_ALIGNMENT",
            label = "余额最后变更时间",
            passed = timeReferenceStatus == AccountDataQualityStatus.PASS,
            status = timeReferenceStatus,
            detail = when {
                sourceFuture -> "余额最后变更时间位于未来"
                sourceTime == null -> "未提供余额最后变更时间（不参与快照新鲜度判断）"
                sourceDiff != null && sourceDiff > SOURCE_TIME_ALIGN_TOLERANCE_MILLIS ->
                    "余额最后变更于 ${sourceDiff / 1000}s 前（仅作参考；快照新鲜度以接收时间为准）"
                else -> "余额最后变更时间与接收时间相近"
            },
            asOfMillis = sourceTime,
        )
        val invalidQuantities = snapshot.assets.filter { !it.quantity.isFinite() || it.quantity < 0.0 }
        checks += AccountQualityCheck(
            code = "QUANTITIES_VALID",
            label = "资产数量数值",
            passed = invalidQuantities.isEmpty(),
            status = if (invalidQuantities.isEmpty()) AccountDataQualityStatus.PASS else AccountDataQualityStatus.HOLD,
            detail = if (invalidQuantities.isEmpty()) "资产数量均为有限非负数"
            else "存在非法资产数量：${invalidQuantities.joinToString("、") { it.symbol }}",
            asOfMillis = received.takeIf { it > 0L },
        )
        val priced = snapshot.assets.filter { it.valuationStatus == ValuationStatus.PRICED }
        val priceAges = priced.mapNotNull { asset ->
            val at = asset.priceAtMillis ?: return@mapNotNull null
            if (at <= 0L || at > nowMillis + FUTURE_TOLERANCE_MILLIS) null else (nowMillis - at).coerceAtLeast(0L)
        }
        val missingPriceAt = priced.any { it.priceAtMillis == null || it.priceAtMillis <= 0L || it.priceAtMillis > nowMillis + FUTURE_TOLERANCE_MILLIS }
        val stalePriced = priceAges.any { it > PRICE_FRESH_MILLIS }
        val priceCheckOk = priced.isEmpty() || (!missingPriceAt && !stalePriced)
        checks += AccountQualityCheck(
            code = "PRICE_FRESHNESS",
            label = "价格快照时效",
            passed = priceCheckOk,
            status = if (priceCheckOk) AccountDataQualityStatus.PASS else AccountDataQualityStatus.HOLD,
            detail = when {
                priced.isEmpty() -> "无已估值资产"
                missingPriceAt -> "已估值资产缺少有效价格时间"
                stalePriced -> "已估值资产价格超过 45s 未更新"
                else -> "已估值资产价格均在 45s 时效内"
            },
            asOfMillis = priced.mapNotNull { it.priceAtMillis }.maxOrNull(),
        )
        val coverage = if (snapshot.assets.isEmpty()) null
        else priced.size.toDouble() / snapshot.assets.size.toDouble()
        val unpricedCount = snapshot.unpricedAssetCount
        val valuationStatus = if (unpricedCount == 0) AccountDataQualityStatus.PASS else AccountDataQualityStatus.PARTIAL
        checks += AccountQualityCheck(
            code = "VALUATION_COVERAGE",
            label = "估值覆盖率",
            passed = unpricedCount == 0,
            status = valuationStatus,
            detail = if (unpricedCount == 0) "全部资产已估值"
            else "$unpricedCount 项资产未估值，已估值合计不代表完整净值",
            asOfMillis = received.takeIf { it > 0L },
        )
        checks += AccountQualityCheck(
            code = "EXCLUDED_PARTS",
            label = "账户范围",
            passed = !snapshot.hasExcludedParts,
            status = if (snapshot.hasExcludedParts) AccountDataQualityStatus.PARTIAL else AccountDataQualityStatus.PASS,
            detail = if (snapshot.hasExcludedParts) {
                snapshot.excludedNote?.takeIf { it.isNotBlank() }
                    ?: "账户含衍生品/杠杆/借贷等未纳入本版模型的部分"
            } else "仅覆盖 OKX 现货交易与资金账户",
            asOfMillis = received.takeIf { it > 0L },
        )
        val historyStatus = if (historySnapshotCount <= 1) AccountDataQualityStatus.PARTIAL
        else AccountDataQualityStatus.PASS
        checks += AccountQualityCheck(
            code = "HISTORY_SNAPSHOTS",
            label = "本地历史快照",
            passed = historyStatus == AccountDataQualityStatus.PASS,
            status = historyStatus,
            detail = if (historyStatus == AccountDataQualityStatus.PASS) "本地历史快照可用"
            else "历史样本不足（当前记录 $historySnapshotCount 条），不能判断趋势",
        )
        correlationStatus?.let { status ->
            val partial = status != AnalysisModuleStatus.PASS
            checks += AccountQualityCheck(
                code = "CORRELATION_COVERAGE",
                label = "相关性样本覆盖率",
                passed = !partial,
                status = if (!partial) AccountDataQualityStatus.PASS else AccountDataQualityStatus.PARTIAL,
                detail = when (status) {
                    AnalysisModuleStatus.INSUFFICIENT_SAMPLE -> "相关性样本不足，不输出联动结论"
                    AnalysisModuleStatus.PARTIAL -> "部分资产缺少足够日线，相关性覆盖不完整"
                    AnalysisModuleStatus.UNAVAILABLE -> "相关性模块不可用"
                    else -> "相关性样本覆盖完整"
                },
            )
        }
        marketStatus?.let { status ->
            val partial = status != AnalysisModuleStatus.PASS
            checks += AccountQualityCheck(
                code = "MARKET_CONTEXT",
                label = "市场状态覆盖",
                passed = !partial,
                status = if (!partial) AccountDataQualityStatus.PASS else AccountDataQualityStatus.PARTIAL,
                detail = if (!partial) "持仓风险资产市场状态完整" else "部分持仓缺少最新市场状态",
            )
        }
        val overall = when {
            checks.any { it.status == AccountDataQualityStatus.HOLD } -> AccountDataQualityStatus.HOLD
            checks.any { it.status == AccountDataQualityStatus.PARTIAL } -> AccountDataQualityStatus.PARTIAL
            else -> AccountDataQualityStatus.PASS
        }
        val failedReasons = checks.filter { it.status != AccountDataQualityStatus.PASS }.map { it.detail }
        return AccountDataQualityContext(
            status = overall,
            accountSnapshotAgeMillis = age,
            oldestPriceAgeMillis = priceAges.maxOrNull(),
            newestPriceAgeMillis = priceAges.minOrNull(),
            valuationCoverage = coverage,
            unpricedAssetCount = unpricedCount,
            checks = checks,
            reasons = failedReasons,
        )
    }
}
