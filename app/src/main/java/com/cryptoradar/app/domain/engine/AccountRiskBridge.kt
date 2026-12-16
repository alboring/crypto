package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountAsset
import com.cryptoradar.app.domain.model.AccountAssetRisk
import com.cryptoradar.app.domain.model.AccountDataSource
import com.cryptoradar.app.domain.model.AccountRiskReport
import com.cryptoradar.app.domain.model.AccountRiskState
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.PortfolioRiskSummary
import com.cryptoradar.app.domain.model.RiskAction
import com.cryptoradar.app.domain.model.RiskReason
import com.cryptoradar.app.domain.model.ValuationStatus
import kotlin.math.abs

/**
 * App 2.3 bridge between real/local holdings and the read-only S1+ risk model.
 *
 * Hard rules:
 *  - actual weight = value / totalPricedEquity, never clamped; over-budget ratios stay visible;
 *  - prices missing/stale => UNPRICED asset kept, portfolio enters DATA_HOLD;
 *  - account stale (>2 min) => DATA_HOLD, no add direction;
 *  - account balances incomplete => missing target assets get DATA_HOLD (never assumed zero);
 *  - local mode without per-asset positions => DATA_HOLD and no per-coin direction;
 *  - actions are model references only, never orders.
 */
object AccountRiskBridge {

    const val ACCOUNT_STALE_MILLIS = 120_000L
    private const val EPS = 1e-9

    fun buildFromAccount(
        snapshot: AccountSnapshot?,
        summary: PortfolioRiskSummary,
        nowMillis: Long,
        roundTripFrictionBps: Double? = null,
        marketDataHoldSymbols: Set<String> = emptySet(),
        staleAfterMillis: Long = ACCOUNT_STALE_MILLIS,
    ): AccountRiskReport? {
        if (snapshot == null) return null
        val deadband = PortfolioRiskPlanner.deadbandWeight(roundTripFrictionBps)
        val stale = snapshot.receivedAtMillis <= 0L ||
            abs(nowMillis - snapshot.receivedAtMillis) > staleAfterMillis ||
            snapshot.receivedAtMillis > nowMillis + 60_000L
        val equity = snapshot.pricedEquityUsdt
        val targetBySymbol = summary.items.associate { it.symbol.uppercase() to it.normalizedWeight }
        val noAddSymbols = summary.items.filter { it.noAddAllowed }.map { it.symbol.uppercase() }.toSet()
        val capReasonBySymbol = summary.items.associate { it.symbol.uppercase() to it.capReason }
        val hasUnpriced = snapshot.unpricedAssetCount > 0
        val incompleteBalances = !snapshot.balancesComplete
        // App 2.31: missing S1+ caps must never be mistaken for a 0% target. If the summary
        // is empty or any priced non-cash holding has no reference weight (unmonitored coin
        // or a cap that could not be computed yet), the whole portfolio holds with no direction.
        val pricedNonCashSymbols = snapshot.assets
            .filter { it.valuationStatus == ValuationStatus.PRICED && !it.isCashLike }
            .map { it.symbol.uppercase() }
            .toSet()
        val referenceHold = summary.items.isEmpty() ||
            pricedNonCashSymbols.any { it !in targetBySymbol }
        val globalHold = stale || hasUnpriced || incompleteBalances || referenceHold
        val presentPricedSymbols = snapshot.assets
            .filter { it.valuationStatus == ValuationStatus.PRICED }
            .map { it.symbol.uppercase() }
            .toSet()

        val assetRows = mutableListOf<AccountAssetRisk>()
        snapshot.assets.forEach { asset ->
            assetRows += accountAssetRisk(
                asset = asset,
                equity = equity,
                targetWeight = targetBySymbol[asset.symbol.uppercase()],
                noAdd = asset.symbol.uppercase() in noAddSymbols,
                globalHold = globalHold,
                stale = stale,
                hasUnpriced = hasUnpriced,
                incompleteBalances = incompleteBalances,
                referenceHold = referenceHold,
                marketHold = asset.symbol.uppercase() in marketDataHoldSymbols,
                deadband = deadband,
                capReason = capReasonBySymbol[asset.symbol.uppercase()] ?: "未在监控/参考列表",
            )
        }
        // Missing target symbols: explicit zero only in a complete exchange snapshot.
        targetBySymbol.forEach { (symbol, targetWeight) ->
            if (snapshot.assets.any { it.symbol.uppercase() == symbol }) return@forEach
            if (symbol in AccountAsset.STABLE_SYMBOLS) return@forEach
            val zeroHoldingExplicit = snapshot.balancesComplete && !stale
            val noAdd = symbol in noAddSymbols
            val reasons = linkedSetOf<RiskReason>()
            val action: RiskAction
            if (globalHold || !zeroHoldingExplicit) {
                action = RiskAction.DATA_HOLD
                if (incompleteBalances) reasons += RiskReason.BALANCE_SNAPSHOT_INCOMPLETE
                if (stale) reasons += RiskReason.ACCOUNT_STALE
                if (hasUnpriced) reasons += RiskReason.UNPRICED_ASSET
                if (incompleteBalances || stale) reasons += RiskReason.MISSING_HOLDING
            } else {
                val delta = targetWeight
                if (delta > deadband) {
                    if (noAdd) {
                        action = RiskAction.ADD_BLOCKED
                        reasons += RiskReason.TAIL_BRAKE_NO_ADD
                    } else {
                        action = RiskAction.ADD_REFERENCE
                        reasons += RiskReason.UNDER_TARGET
                    }
                } else {
                    action = RiskAction.HOLD
                    reasons += RiskReason.WITHIN_FRICTION_DEADBAND
                }
            }
            assetRows += AccountAssetRisk(
                symbol = symbol,
                valueUsdt = if (zeroHoldingExplicit) 0.0 else null,
                actualWeight = if (zeroHoldingExplicit && equity > 0.0) 0.0 else null,
                targetWeight = targetWeight,
                deltaWeight = if (zeroHoldingExplicit) targetWeight else null,
                deltaValueUsdt = if (zeroHoldingExplicit) targetWeight * equity else null,
                valuationStatus = if (zeroHoldingExplicit) ValuationStatus.PRICED else ValuationStatus.UNPRICED,
                action = action,
                reasonCodes = reasons,
                isCashReserve = false,
            )
        }

        val nonCashPriced = snapshot.assets.filter {
            it.valuationStatus == ValuationStatus.PRICED && !it.isCashLike
        }
        val cashPriced = snapshot.assets.filter {
            it.valuationStatus == ValuationStatus.PRICED && it.isCashLike
        }
        val actualInvested = if (equity > 0.0) {
            nonCashPriced.sumOf { it.valueUsdt ?: 0.0 } / equity
        } else {
            null
        }
        val cashWeight = if (equity > 0.0) cashPriced.sumOf { it.valueUsdt ?: 0.0 } / equity else null
        val targetInvested: Double? = if (referenceHold) null else summary.totalAllocatedWeight
        val portfolioDelta = if (actualInvested != null && targetInvested != null) targetInvested - actualInvested else null
        val currentGross = actualInvested
        val anyHold = assetRows.any { it.action == RiskAction.DATA_HOLD && !it.isCashReserve }
        val anyReduce = assetRows.any { it.action == RiskAction.REDUCE_ONLY && !it.isCashReserve }
        val anyBlocked = assetRows.any { it.action == RiskAction.ADD_BLOCKED && !it.isCashReserve }
        val riskState: AccountRiskState
        val primaryReason: String
        when {
            stale -> {
                riskState = AccountRiskState.DATA_HOLD
                primaryReason = "账户数据陈旧 · 暂停判断"
            }
            hasUnpriced -> {
                riskState = AccountRiskState.DATA_HOLD
                primaryReason = "${snapshot.unpricedAssetCount} 项资产未估值 · 暂停判断"
            }
            incompleteBalances -> {
                riskState = AccountRiskState.DATA_HOLD
                primaryReason = "账户余额未完整同步 · 暂不判断"
            }
            referenceHold -> {
                riskState = AccountRiskState.DATA_HOLD
                primaryReason = "参考权重不可用或覆盖不全 · 暂停判断"
            }
            anyHold -> {
                riskState = AccountRiskState.DATA_HOLD
                primaryReason = "行情数据不足 · 暂停更新"
            }
            anyReduce || (portfolioDelta != null && portfolioDelta < -deadband) -> {
                riskState = AccountRiskState.REDUCE_ONLY
                primaryReason = "实际高于参考 · 仅减仓参考"
            }
            anyBlocked -> {
                riskState = AccountRiskState.ATTENTION
                primaryReason = "风险刹车 · 暂不增加"
            }
            portfolioDelta != null && abs(portfolioDelta) > deadband -> {
                riskState = AccountRiskState.ATTENTION
                primaryReason = "实际与参考存在偏离"
            }
            portfolioDelta == null -> {
                riskState = AccountRiskState.ATTENTION
                primaryReason = "账户暂无已估值资产"
            }
            else -> {
                riskState = AccountRiskState.NORMAL
                primaryReason = "实际与参考基本一致"
            }
        }
        return AccountRiskReport(
            dataSource = AccountDataSource.OKX_ACCOUNT,
            snapshotAtMillis = snapshot.receivedAtMillis,
            riskState = riskState,
            primaryReason = primaryReason,
            actualInvestedWeight = actualInvested,
            targetInvestedWeight = targetInvested,
            cashReserveWeight = cashWeight,
            currentGrossExposure = currentGross,
            targetGrossExposure = targetInvested ?: summary.totalAllocatedWeight,
            portfolioDelta = portfolioDelta,
            assets = assetRows,
            deadbandWeight = deadband,
            unpricedAssetCount = snapshot.unpricedAssetCount,
            stale = stale,
            hasExcludedParts = snapshot.hasExcludedParts,
        )
    }

    private fun accountAssetRisk(
        asset: AccountAsset,
        equity: Double,
        targetWeight: Double?,
        noAdd: Boolean,
        globalHold: Boolean,
        stale: Boolean,
        hasUnpriced: Boolean,
        incompleteBalances: Boolean,
        referenceHold: Boolean,
        marketHold: Boolean,
        deadband: Double,
        capReason: String,
    ): AccountAssetRisk {
        val symbol = asset.symbol.uppercase()
        val priced = asset.valuationStatus == ValuationStatus.PRICED && asset.valueUsdt != null && equity > 0.0
        val actualWeight = if (priced) asset.valueUsdt!! / equity else null
        if (asset.isCashLike && priced) {
            return AccountAssetRisk(
                symbol = symbol,
                valueUsdt = asset.valueUsdt,
                actualWeight = actualWeight,
                targetWeight = null,
                deltaWeight = null,
                deltaValueUsdt = null,
                valuationStatus = asset.valuationStatus,
                action = RiskAction.HOLD,
                reasonCodes = setOf(RiskReason.CASH_RESERVE),
                isCashReserve = true,
            )
        }
        if (!priced || targetWeight == null) {
            val reasons = linkedSetOf<RiskReason>()
            if (asset.valuationStatus == ValuationStatus.UNPRICED) reasons += RiskReason.UNPRICED_ASSET
            if (stale) reasons += RiskReason.ACCOUNT_STALE
            if (incompleteBalances) reasons += RiskReason.BALANCE_SNAPSHOT_INCOMPLETE
            if (asset.valuationStatus == ValuationStatus.PRICED && targetWeight == null) {
                // Priced asset outside the S1+ reference list: show it, never infer a direction.
                if (globalHold) {
                    val holdReasons = linkedSetOf<RiskReason>()
                    if (referenceHold) holdReasons += RiskReason.REFERENCE_WEIGHT_UNAVAILABLE
                    if (stale) holdReasons += RiskReason.ACCOUNT_STALE
                    if (hasUnpriced) holdReasons += RiskReason.UNPRICED_ASSET
                    if (incompleteBalances) holdReasons += RiskReason.BALANCE_SNAPSHOT_INCOMPLETE
                    if (marketHold) holdReasons += RiskReason.DATA_QUALITY_NOT_USABLE
                    return AccountAssetRisk(
                        symbol = symbol,
                        valueUsdt = asset.valueUsdt,
                        actualWeight = actualWeight,
                        targetWeight = null,
                        deltaWeight = null,
                        deltaValueUsdt = null,
                        valuationStatus = asset.valuationStatus,
                        action = RiskAction.DATA_HOLD,
                        reasonCodes = holdReasons,
                        isCashReserve = false,
                    )
                }
                return AccountAssetRisk(
                    symbol = symbol,
                    valueUsdt = asset.valueUsdt,
                    actualWeight = actualWeight,
                    targetWeight = null,
                    deltaWeight = null,
                    deltaValueUsdt = null,
                    valuationStatus = asset.valuationStatus,
                    action = RiskAction.HOLD,
                    reasonCodes = setOf(RiskReason.WITHIN_FRICTION_DEADBAND),
                    isCashReserve = false,
                )
            }
            return AccountAssetRisk(
                symbol = symbol,
                valueUsdt = asset.valueUsdt,
                actualWeight = actualWeight,
                targetWeight = targetWeight,
                deltaWeight = null,
                deltaValueUsdt = null,
                valuationStatus = asset.valuationStatus,
                action = RiskAction.DATA_HOLD,
                reasonCodes = reasons.ifEmpty { setOf(RiskReason.UNPRICED_ASSET) },
                isCashReserve = false,
            )
        }
        val current = actualWeight ?: 0.0
        val diff = targetWeight - current
        if (globalHold || marketHold) {
            val reasons = linkedSetOf<RiskReason>()
            if (referenceHold) reasons += RiskReason.REFERENCE_WEIGHT_UNAVAILABLE
            if (stale) reasons += RiskReason.ACCOUNT_STALE
            if (hasUnpriced) reasons += RiskReason.UNPRICED_ASSET
            if (incompleteBalances) reasons += RiskReason.BALANCE_SNAPSHOT_INCOMPLETE
            if (marketHold) reasons += RiskReason.DATA_QUALITY_NOT_USABLE
            if (asset.liability > 1e-12) reasons += RiskReason.EXCLUDED_ACCOUNT_PARTS
            return AccountAssetRisk(
                symbol = symbol,
                valueUsdt = asset.valueUsdt,
                actualWeight = actualWeight,
                targetWeight = targetWeight,
                deltaWeight = diff,
                deltaValueUsdt = diff * equity,
                valuationStatus = asset.valuationStatus,
                action = RiskAction.DATA_HOLD,
                reasonCodes = reasons,
                isCashReserve = false,
            )
        }
        val reasons = linkedSetOf<RiskReason>()
        val action: RiskAction
        when {
            diff > deadband -> {
                if (noAdd) {
                    action = RiskAction.ADD_BLOCKED
                    reasons += RiskReason.TAIL_BRAKE_NO_ADD
                } else {
                    action = RiskAction.ADD_REFERENCE
                    reasons += RiskReason.UNDER_TARGET
                }
            }
            diff < -deadband -> {
                action = RiskAction.REDUCE_ONLY
                reasons += RiskReason.OVER_TARGET
            }
            else -> {
                action = RiskAction.HOLD
                reasons += RiskReason.WITHIN_FRICTION_DEADBAND
                if (noAdd) reasons += RiskReason.TAIL_BRAKE_NO_ADD
            }
        }
        if (asset.liability > 1e-12) reasons += RiskReason.EXCLUDED_ACCOUNT_PARTS
        return AccountAssetRisk(
            symbol = symbol,
            valueUsdt = asset.valueUsdt,
            actualWeight = actualWeight,
            targetWeight = targetWeight,
            deltaWeight = diff,
            deltaValueUsdt = diff * equity,
            valuationStatus = asset.valuationStatus,
            action = action,
            reasonCodes = reasons,
            isCashReserve = false,
        )
    }

    /** Local-input temporary mode used only when no exchange account is connected. */
    fun buildFromLocal(
        summary: PortfolioRiskSummary,
        totalBudgetUsdt: Double?,
        totalPositionUsdt: Double?,
        assetPositionsUsdt: Map<String, Double>,
        nowMillis: Long,
        roundTripFrictionBps: Double? = null,
        marketDataHoldSymbols: Set<String> = emptySet(),
    ): AccountRiskReport? {
        val budget = totalBudgetUsdt?.takeIf { it.isFinite() && it > 0.0 }
        val deadband = PortfolioRiskPlanner.deadbandWeight(roundTripFrictionBps)
        val targetBySymbol = summary.items.associate { it.symbol.uppercase() to it.normalizedWeight }
        val noAddSymbols = summary.items.filter { it.noAddAllowed }.map { it.symbol.uppercase() }.toSet()
        val cleanAssets = assetPositionsUsdt
            .filterKeys { it.isNotBlank() }
            .filterValues { it.isFinite() && it >= 0.0 }
            .mapKeys { it.key.uppercase() }
        if (budget == null || cleanAssets.isEmpty()) {
            if (budget == null && (totalPositionUsdt == null || totalPositionUsdt <= 0.0)) {
                return null
            }
            val fallbackWeight = if (budget != null && totalPositionUsdt != null && totalPositionUsdt >= 0.0) {
                totalPositionUsdt / budget
            } else {
                null
            }
            val referenceAvailable = summary.items.isNotEmpty()
            return AccountRiskReport(
                dataSource = AccountDataSource.LOCAL_INPUT,
                snapshotAtMillis = nowMillis,
                riskState = if (fallbackWeight == null || !referenceAvailable) AccountRiskState.DATA_HOLD else AccountRiskState.ATTENTION,
                primaryReason = if (!referenceAvailable) "参考权重不可用 · 暂停判断" else "未录入逐资产持仓 · 仅看组合总暴露",
                actualInvestedWeight = fallbackWeight,
                targetInvestedWeight = if (referenceAvailable) summary.totalAllocatedWeight else null,
                cashReserveWeight = fallbackWeight?.let { (1.0 - it).coerceAtLeast(0.0) },
                currentGrossExposure = fallbackWeight,
                targetGrossExposure = summary.totalAllocatedWeight,
                portfolioDelta = if (fallbackWeight != null && referenceAvailable) summary.totalAllocatedWeight - fallbackWeight else null,
                assets = summary.items.map { item ->
                    AccountAssetRisk(
                        symbol = item.symbol.uppercase(),
                        valueUsdt = null,
                        actualWeight = null,
                        targetWeight = item.normalizedWeight,
                        deltaWeight = null,
                        deltaValueUsdt = null,
                        valuationStatus = ValuationStatus.UNPRICED,
                        action = RiskAction.DATA_HOLD,
                        reasonCodes = setOf(RiskReason.ASSET_ALLOCATION_UNKNOWN),
                        isCashReserve = false,
                    )
                },
                deadbandWeight = deadband,
            )
        }
        val actualInvested = cleanAssets.values.sum() / budget
        val symbols = linkedSetOf<String>().apply {
            addAll(summary.items.map { it.symbol.uppercase() })
            addAll(cleanAssets.keys)
        }
        // Same App 2.31 guard as the live path: a missing reference is not a 0% target.
        val referenceHold = summary.items.isEmpty() || cleanAssets.keys.any {
            it !in AccountAsset.STABLE_SYMBOLS && it !in targetBySymbol
        }
        val rows = symbols.map { symbol ->
            val value = cleanAssets[symbol]
            val actualWeight = value?.let { it / budget }
            val target = targetBySymbol[symbol]
            val noAdd = symbol in noAddSymbols
            if (value == null) {
                return@map AccountAssetRisk(
                    symbol = symbol,
                    valueUsdt = null,
                    actualWeight = null,
                    targetWeight = target,
                    deltaWeight = null,
                    deltaValueUsdt = null,
                    valuationStatus = ValuationStatus.UNPRICED,
                    action = RiskAction.DATA_HOLD,
                    reasonCodes = setOf(RiskReason.MISSING_HOLDING),
                    isCashReserve = false,
                )
            }
            if (symbol in AccountAsset.STABLE_SYMBOLS) {
                return@map AccountAssetRisk(
                    symbol = symbol,
                    valueUsdt = value,
                    actualWeight = actualWeight,
                    targetWeight = null,
                    deltaWeight = null,
                    deltaValueUsdt = null,
                    valuationStatus = ValuationStatus.PRICED,
                    action = RiskAction.HOLD,
                    reasonCodes = setOf(RiskReason.CASH_RESERVE),
                    isCashReserve = true,
                )
            }
            if (target == null) {
                return@map AccountAssetRisk(
                    symbol = symbol,
                    valueUsdt = value,
                    actualWeight = actualWeight,
                    targetWeight = null,
                    deltaWeight = null,
                    deltaValueUsdt = null,
                    valuationStatus = ValuationStatus.PRICED,
                    action = RiskAction.DATA_HOLD,
                    reasonCodes = setOf(RiskReason.REFERENCE_WEIGHT_UNAVAILABLE),
                    isCashReserve = false,
                )
            }
            val current = actualWeight ?: 0.0
            val diff = target - current
            val reasons = linkedSetOf<RiskReason>()
            val action: RiskAction
            if (symbol in marketDataHoldSymbols) {
                action = RiskAction.DATA_HOLD
                reasons += RiskReason.DATA_QUALITY_NOT_USABLE
            } else when {
                diff > deadband -> {
                    if (noAdd) {
                        action = RiskAction.ADD_BLOCKED
                        reasons += RiskReason.TAIL_BRAKE_NO_ADD
                    } else {
                        action = RiskAction.ADD_REFERENCE
                        reasons += RiskReason.UNDER_TARGET
                    }
                }
                diff < -deadband -> {
                    action = RiskAction.REDUCE_ONLY
                    reasons += RiskReason.OVER_TARGET
                }
                else -> {
                    action = RiskAction.HOLD
                    reasons += RiskReason.WITHIN_FRICTION_DEADBAND
                    if (noAdd) reasons += RiskReason.TAIL_BRAKE_NO_ADD
                }
            }
            AccountAssetRisk(
                symbol = symbol,
                valueUsdt = value,
                actualWeight = actualWeight,
                targetWeight = target,
                deltaWeight = diff,
                deltaValueUsdt = diff * budget,
                valuationStatus = ValuationStatus.PRICED,
                action = action,
                reasonCodes = reasons,
                isCashReserve = false,
            )
        }
        val cashWeight = cleanAssets.filterKeys { it in AccountAsset.STABLE_SYMBOLS }.values.sum() / budget
        val investedNonCash = cleanAssets.filterKeys { it !in AccountAsset.STABLE_SYMBOLS }.values.sum() / budget
        val targetInvested: Double? = if (referenceHold) null else summary.totalAllocatedWeight
        val pDelta: Double? = if (targetInvested != null) targetInvested - investedNonCash else null
        val holdPresent = rows.any { it.action == RiskAction.DATA_HOLD && !it.isCashReserve }
        val reducePresent = rows.any { it.action == RiskAction.REDUCE_ONLY && !it.isCashReserve }
        val blockedPresent = rows.any { it.action == RiskAction.ADD_BLOCKED && !it.isCashReserve }
        val state: AccountRiskState
        val reason: String
        when {
            referenceHold -> {
                state = AccountRiskState.DATA_HOLD
                reason = "参考权重不可用或覆盖不全 · 暂停判断"
            }
            holdPresent -> {
                state = AccountRiskState.DATA_HOLD
                reason = "数据不足 · 暂不判断"
            }
            reducePresent || (pDelta != null && pDelta < -deadband) -> {
                state = AccountRiskState.REDUCE_ONLY
                reason = "实际高于参考 · 仅减仓参考"
            }
            blockedPresent -> {
                state = AccountRiskState.ATTENTION
                reason = "风险刹车 · 暂不增加"
            }
            pDelta != null && abs(pDelta) > deadband -> {
                state = AccountRiskState.ATTENTION
                reason = "实际与参考存在偏离"
            }
            pDelta == null -> {
                state = AccountRiskState.DATA_HOLD
                reason = "参考权重不可用 · 暂停判断"
            }
            else -> {
                state = AccountRiskState.NORMAL
                reason = "实际与参考基本一致"
            }
        }
        return AccountRiskReport(
            dataSource = AccountDataSource.LOCAL_INPUT,
            snapshotAtMillis = nowMillis,
            riskState = state,
            primaryReason = reason,
            actualInvestedWeight = investedNonCash,
            targetInvestedWeight = targetInvested,
            cashReserveWeight = cashWeight,
            currentGrossExposure = actualInvested,
            targetGrossExposure = targetInvested ?: summary.totalAllocatedWeight,
            portfolioDelta = pDelta,
            assets = rows,
            deadbandWeight = deadband,
            stale = false,
        )
    }
}
