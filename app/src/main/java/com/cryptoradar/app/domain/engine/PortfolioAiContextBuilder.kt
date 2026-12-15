package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountAssetRisk
import com.cryptoradar.app.domain.model.RiskAction

/**
 * Small UI label mapping for read-only risk actions. The actual AI context,
 * evidence registry and versioned contract live in [PortfolioAiContextV2Builder].
 */
object PortfolioAiContextBuilder {

    fun uiActionLabel(row: AccountAssetRisk): String = when (row.action) {
        RiskAction.ADD_REFERENCE -> "低于参考区间"
        RiskAction.HOLD ->
            if (row.isCashReserve) "现金/稳定币" else "已达到参考区间"
        RiskAction.REDUCE_ONLY -> "高于参考区间"
        RiskAction.ADD_BLOCKED -> "风险刹车 · 暂不增加"
        RiskAction.DATA_HOLD -> "数据不足 · 暂不判断"
    }
}
