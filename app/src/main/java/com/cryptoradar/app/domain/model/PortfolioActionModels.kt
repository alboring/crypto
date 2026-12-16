package com.cryptoradar.app.domain.model

/** App 2.2 asset-level read-only risk action (never an order). */
enum class RiskAction(val label: String) {
    HOLD("死区内/无需动作"),
    ADD_REFERENCE("低配参考（仅人工参考，非下单指令）"),
    ADD_BLOCKED("禁止加仓（刹车/限制生效）"),
    REDUCE_ONLY("仅可维持或减仓"),
    DATA_HOLD("数据质量不足，保持上次有效状态"),
}

enum class RiskReason(val label: String) {
    TAIL_BRAKE_NO_ADD("3σ 尾部刹车：禁止加仓"),
    WITHIN_FRICTION_DEADBAND("仓位差低于摩擦死区"),
    OVER_TARGET("当前权重高于参考上限"),
    UNDER_TARGET("当前权重低于参考上限"),
    ASSET_ALLOCATION_UNKNOWN("未录入逐资产持仓，无法计算逐币差额"),
    POSITION_INPUT_INVALID("持仓输入非法"),
    DATA_QUALITY_NOT_USABLE("行情数据质量不足以更新风险动作"),
    NO_POSITION_INPUT("未录入本地总预算/持仓"),
    PORTFOLIO_GROSS_CAP("组合总暴露上限约束"),
    VOL_CEILING_APPLIED("组合波动率上界超过 ceiling 已缩放"),
    PORTFOLIO_ADD_BLOCKED("组合净增仓被资产级许可或约束阻止"),
    PORTFOLIO_REDUCE_ONLY("组合整体可减仓"),
    UNPRICED_ASSET("资产未估值，未计入权重"),
    ACCOUNT_STALE("账户数据陈旧"),
    BALANCE_SNAPSHOT_INCOMPLETE("账户余额快照不完整"),
    CASH_RESERVE("现金/稳定币储备"),
    MISSING_HOLDING("缺失持仓，无法判定差额"),
    EXCLUDED_ACCOUNT_PARTS("账户含未纳入模型的衍生品或借贷部分"),
    REFERENCE_WEIGHT_UNAVAILABLE("S1+ 参考权重不可用或覆盖不全"),
}

data class AssetRiskAction(
    val symbol: String,
    val currentWeight: Double?,
    val targetWeight: Double?,
    val deltaWeight: Double?,
    val noAddAllowed: Boolean,
    val canAdd: Boolean,
    val canReduce: Boolean,
    val action: RiskAction,
    val reasonCodes: Set<RiskReason>,
    val capReason: String,
    val dataQualityStatus: DataQualityStatus? = null,
)

data class AssetRebalancePlan(
    val assetAllocationKnown: Boolean,
    val assetAllocationStatus: String,
    val assetActions: List<AssetRiskAction>,
    val currentGrossExposure: Double?,
    val targetGrossExposure: Double,
    val portfolioDelta: Double?,
    val portfolioAddAllowed: Boolean,
    val portfolioCanReduce: Boolean,
    val deadbandWeight: Double,
    val roundTripFrictionBps: Double?,
    val portfolioReasonCodes: Set<RiskReason>,
    val summaryText: String,
)
