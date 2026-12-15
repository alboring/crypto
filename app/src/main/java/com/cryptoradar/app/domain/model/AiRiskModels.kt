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

/**
 * Read-only research facts injected into the AI audit payload (A-06.2 / A-13).
 * Everything here is a *snapshot*: nothing in it may be treated as a trading
 * instruction, and the bottom direction has no admitted model at all.
 */
data class ResearchContextPayload(
    val researchStatus: String,
    val admittedTasks: List<String>,
    val bottomAdmittedCount: Int,
    val symbolRegime: String?,
    val regimeAttribution: String,
    val conditionalHorizonDays: Int,
    val conditionalRate: Double?,
    val conditionalCiLo: Double?,
    val conditionalCiHi: Double?,
    val conditionalNEff: Double?,
    val conditionalSampleSize: Int,
    /** App 1.4: which bucket the probability came from, and its caliber. */
    val conditionalBucket: String? = null,
    val conditionalCaliber: String? = null,
    val driftStatus: String,
    val driftSamples: Int,
    val driftObservedHitRate: Double?,
    val driftExpectedRate: Double?,
    val driftNote: String,
    /** App 2.2: research permission separation (raw task pass != model admitted). */
    val taskRawPassCount: Int = 0,
    val taskRawPassNames: List<String> = emptyList(),
    val modelAdmittedCount: Int = 0,
    val strategyDecision: String = "",
    val signalsEnabled: Boolean = false,
    val autoTradingEnabled: Boolean = false,
    val freshnessLabel: String = "",
    val integrityValid: Boolean = true,
    val integrityViolations: List<String> = emptyList(),
    val bundleSha256: String = "",
    val generatedAtUtc: String = "",
)

/**
 * Optional, purely local position state. It is never fetched from an exchange
 * and is used only to check the user's own holding discipline.
 */
data class HoldRiskContext(
    val positionPercent: Double?,
    val averageCostUsdt: Double?,
)
