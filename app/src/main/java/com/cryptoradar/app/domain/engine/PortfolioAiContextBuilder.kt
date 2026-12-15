package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountRiskReport
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.PortfolioAiAsset
import com.cryptoradar.app.domain.model.PortfolioAiContext
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds the user-approved portfolio summary sent to the configured AI provider.
 * It contains only assets, valued amounts/weights, risk actions and data times.
 * 交易所凭据、账户 UID、密钥与订单号绝不进入本摘要。
 */
object PortfolioAiContextBuilder {

    fun build(
        snapshot: AccountSnapshot?,
        report: AccountRiskReport?,
        nowMillis: Long,
    ): PortfolioAiContext? {
        if (report == null) return null
        val limitations = mutableListOf<String>()
        if (report.stale) limitations += "账户数据陈旧（超过 2 分钟未更新），不得给出加仓方向"
        if (report.unpricedAssetCount > 0) limitations += "有 ${report.unpricedAssetCount} 项资产未估值，净值仅为部分估值"
        if (report.hasExcludedParts) limitations += "账户含衍生品/杠杆/借贷等未纳入本版组合模型的部分"
        if (report.dataSource == com.cryptoradar.app.domain.model.AccountDataSource.OKX_ACCOUNT) {
            limitations += "仅覆盖 OKX 现货交易账户与资金账户；不包含其他交易所、链上钱包或未同步资产"
        } else {
            limitations += "当前为本地手动输入，不是交易所实时账户数据"
        }
        if (snapshot?.balancesComplete == false) limitations += "余额快照不完整，缺失持仓不能视为零"
        limitations += "所有估值来自公开行情快照，非交易所实时净值；稳定币也按市场价估值"
        val assets = report.assets.map { row ->
            val asset = snapshot?.assets?.firstOrNull { it.symbol.uppercase() == row.symbol }
            PortfolioAiAsset(
                symbol = row.symbol,
                quantity = asset?.quantity ?: 0.0,
                valueUsdt = row.valueUsdt,
                weight = row.actualWeight,
                targetWeight = row.targetWeight,
                deltaWeight = row.deltaWeight,
                actionLabel = uiActionLabel(row),
                valuationStatus = row.valuationStatus.name,
                dataTimestampMillis = asset?.balanceAtMillis?.takeIf { it > 0L }
                    ?: report.snapshotAtMillis,
            )
        }
        val json = JSONObject()
            .put("task", "portfolio_risk_explanation")
            .put("read_only", true)
            .put("data_source", report.dataSource.name)
            .put("snapshot_time_ms", report.snapshotAtMillis)
            .put("generated_at_ms", nowMillis)
            .put("total_priced_equity_usdt", snapshot?.pricedEquityUsdt ?: 0.0)
            .put("unpriced_asset_count", report.unpricedAssetCount)
            .put("cash_reserve_weight", report.cashReserveWeight?.let(::jsonNumber) ?: JSONObject.NULL)
            .put("actual_invested_weight", report.actualInvestedWeight?.let(::jsonNumber) ?: JSONObject.NULL)
            .put("target_invested_weight", jsonNumber(report.targetInvestedWeight))
            .put("risk_state", report.riskState.name)
            .put("risk_state_label", report.riskState.label)
            .put("primary_reason", report.primaryReason)
            .put("stale", report.stale)
            .put("has_excluded_parts", report.hasExcludedParts)
            .put("data_limitations", JSONArray(limitations))
            .put(
                "assets",
                JSONArray().apply {
                    assets.forEach { asset ->
                        put(
                            JSONObject()
                                .put("symbol", asset.symbol)
                                .put("quantity", jsonNumber(asset.quantity))
                                .put("value_usdt", asset.valueUsdt?.let(::jsonNumber) ?: JSONObject.NULL)
                                .put("actual_weight", asset.weight?.let(::jsonNumber) ?: JSONObject.NULL)
                                .put("target_weight", asset.targetWeight?.let(::jsonNumber) ?: JSONObject.NULL)
                                .put("delta_weight", asset.deltaWeight?.let(::jsonNumber) ?: JSONObject.NULL)
                                .put("action", asset.actionLabel)
                                .put("valuation_status", asset.valuationStatus)
                                .put("data_time_ms", asset.dataTimestampMillis ?: JSONObject.NULL),
                        )
                    }
                },
            )
        val preview = buildList {
            add("数据来源：${report.dataSource.label} · 快照时间 ${formatTime(report.snapshotAtMillis)}")
            add(
                "已估值合计 ${formatUsdt(snapshot?.pricedEquityUsdt ?: 0.0)} USDT" +
                    if (snapshot != null) " · 未估值 ${snapshot.unpricedAssetCount} 项" else "",
            )
            assets.take(12).forEach { asset ->
                val weight = asset.weight?.let { formatPct(it) } ?: "—"
                val value = asset.valueUsdt?.let { formatUsdt(it) } ?: "未估值"
                add("${asset.symbol} · ${value} USDT · 实际 $weight · 参考 ${asset.targetWeight?.let { formatPct(it) } ?: "—"} · ${asset.actionLabel}")
            }
            add("风险状态：${report.riskState.label} · ${report.primaryReason}")
        }
        return PortfolioAiContext(
            dataSource = report.dataSource.label,
            snapshotAtMillis = report.snapshotAtMillis,
            totalPricedEquityUsdt = snapshot?.pricedEquityUsdt ?: 0.0,
            unpricedAssetCount = report.unpricedAssetCount,
            cashReserveWeight = report.cashReserveWeight,
            actualInvestedWeight = report.actualInvestedWeight,
            targetInvestedWeight = report.targetInvestedWeight,
            riskState = report.riskState.name,
            primaryReason = report.primaryReason,
            assets = assets,
            dataLimitations = limitations,
            payloadJson = json.toString(),
            previewLines = preview,
        )
    }

    /** UI translation of 2.2 risk actions (short user language, never a trade instruction). */
    fun uiActionLabel(row: com.cryptoradar.app.domain.model.AccountAssetRisk): String = when (row.action) {
        com.cryptoradar.app.domain.model.RiskAction.ADD_REFERENCE -> "低于参考区间"
        com.cryptoradar.app.domain.model.RiskAction.HOLD ->
            if (row.isCashReserve) "现金/稳定币" else "已达到参考区间"
        com.cryptoradar.app.domain.model.RiskAction.REDUCE_ONLY -> "高于参考区间"
        com.cryptoradar.app.domain.model.RiskAction.ADD_BLOCKED -> "风险刹车 · 暂不增加"
        com.cryptoradar.app.domain.model.RiskAction.DATA_HOLD -> "数据不足 · 暂不判断"
    }

    private fun jsonNumber(value: Double): Any = if (value.isFinite()) value else JSONObject.NULL

    private fun formatUsdt(value: Double): String = String.format(Locale.US, "%,.2f", value)

    private fun formatPct(value: Double): String = String.format(Locale.US, "%.1f%%", value * 100.0)

    private fun formatTime(millis: Long): String =
        if (millis <= 0L) "未知" else java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
            .format(java.util.Date(millis))
}
