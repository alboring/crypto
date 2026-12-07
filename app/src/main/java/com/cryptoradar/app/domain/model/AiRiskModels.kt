package com.cryptoradar.app.domain.model

enum class AiScoreMode(val wireValue: String, val label: String) {
    BOTTOM("bottom", "抄底"),
    TOP("top", "逃顶"),
}

enum class BatchCalculatorMode(val wireValue: String, val label: String) {
    ENTRY("entry", "分批抄底"),
    DISTRIBUTION("distribution", "分批止盈"),
}

/** A model-proposed price offset and relative allocation weight. */
data class AiSuggestedTier(
    val discount: Double,
    val weight: Double,
)

data class BatchPlanAuditTier(
    val level: Int,
    val price: Double,
    /** Positive means below P0; negative means above P0. */
    val discountPercent: Double,
    val weightPercent: Double,
    val amountUsdt: Double,
    val quantity: Double,
)

data class BatchPlanAuditSnapshot(
    val mode: BatchCalculatorMode,
    val basePrice: Double?,
    val tiers: List<BatchPlanAuditTier> = emptyList(),
)

data class AiAuditRequestContext(
    val scoreMode: AiScoreMode = AiScoreMode.BOTTOM,
    val batchPlan: BatchPlanAuditSnapshot? = null,
)

data class StructuredRiskAudit(
    val disciplineCheck: String,
    val counterEvidence: String,
    val suggestedTiers: List<AiSuggestedTier> = emptyList(),
)
