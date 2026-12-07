package com.cryptoradar.app.domain.model

/**
 * Drift-monitor domain types (read-only, amendment A-06.2).
 *
 * The expectation comes from the research bundle (conditional statistics table);
 * the observation comes from the app's own Room signal snapshots. Nothing in
 * this file writes research parameters or emits trading signals.
 */

/** A-06.2 states. [NO_BASELINE] is not a rule state but the "no comparable baseline" case. */
enum class DriftStatus(val label: String) {
    NORMAL("正常"),
    WATCH("观察"),
    DEGRADED("降级"),
    PAUSED("暂停"),
    NO_BASELINE("无基准可比"),
}

/** One expectation row: conditional probability of the event for a regime. */
data class DriftExpectation(
    val symbol: String?,
    val regime: String,
    val horizonDays: Int,
    val bucket: String,
    val rate: Double?,
    val ciLo: Double?,
    val ciHi: Double?,
    val baseRate: Double?,
    val sampleSize: Int,
    val nEff: Double?,
)

/** Pre-registered thresholds (A-06.2). Never re-tuned from observed data. */
data class DriftThresholds(
    val normalMinSamples: Int = 8,
    val pauseMinSamples: Int = 20,
    val pauseShortfall: Double = 0.10,
)

/** The app's own observation for one symbol / horizon. */
data class DriftObservation(
    val symbol: String,
    val regime: String,
    val horizonDays: Int,
    val samples: Int,
    val hitRate: Double?,
    val averageReturn: Double?,
)

/** The read-only comparison shown in the app. */
data class DriftAssessment(
    val symbol: String,
    val regime: String,
    val horizonDays: Int,
    val status: DriftStatus,
    val reason: String,
    val samples: Int,
    val observedHitRate: Double?,
    val observedAverageReturn: Double?,
    val expectedRate: Double?,
    val expectedCiLo: Double?,
    val expectedCiHi: Double?,
    val expectedBaseRate: Double?,
    val expectedSampleSize: Int,
) {
    /** "样本积累中" until the pre-registered normal-sample threshold is reached. */
    val sampleSizeLabel: String
        get() = if (samples < 8) "样本积累中（" + samples + "）" else samples.toString()
}
