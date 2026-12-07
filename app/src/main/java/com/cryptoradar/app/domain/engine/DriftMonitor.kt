package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.DriftAssessment
import com.cryptoradar.app.domain.model.DriftExpectation
import com.cryptoradar.app.domain.model.DriftObservation
import com.cryptoradar.app.domain.model.DriftStatus
import com.cryptoradar.app.domain.model.DriftThresholds
import kotlin.math.abs

/**
 * A-06.2 drift monitor (read-only).
 *
 * Rules, verbatim from the pre-registered amendment:
 *  - 正常   : observed >= the expectation's 95% CI lower bound AND samples >= 8
 *  - 观察   : samples < 8 (evidence still accumulating) OR the observed rate is
 *              below the point estimate but still inside the CI
 *  - 降级   : observed < the expectation's 95% CI lower bound AND samples >= 8
 *  - 暂停   : observed < (same-regime unconditional base rate - 10pp) AND samples >= 20
 *
 * The 正常 and 观察 clauses overlap when the observed rate sits between the CI
 * lower bound and the point estimate. The stricter reading wins there: the
 * observation is then 观察, not 正常 - evidence first.
 *
 * The thresholds are pre-registered and must never be re-tuned from observed data.
 */
object DriftMonitor {

    const val MIN_SAMPLES_FOR_NORMAL = 8

    fun assess(
        observation: DriftObservation,
        expectation: DriftExpectation?,
        thresholds: DriftThresholds,
    ): DriftAssessment {
        val base = DriftAssessment(
            symbol = observation.symbol,
            regime = observation.regime,
            horizonDays = observation.horizonDays,
            status = DriftStatus.NO_BASELINE,
            reason = "",
            samples = observation.samples,
            observedHitRate = observation.hitRate,
            observedAverageReturn = observation.averageReturn,
            expectedRate = null,
            expectedCiLo = null,
            expectedCiHi = null,
            expectedBaseRate = null,
            expectedSampleSize = 0,
        )
        if (expectation == null || expectation.rate == null || expectation.ciLo == null) {
            return base.copy(
                status = DriftStatus.NO_BASELINE,
                reason = "该 regime 无历史条件期望（研究样本不足或无基准），不做判定",
                expectedRate = expectation?.rate,
                expectedCiLo = expectation?.ciLo,
                expectedCiHi = expectation?.ciHi,
                expectedBaseRate = expectation?.baseRate,
                expectedSampleSize = expectation?.sampleSize ?: 0,
            )
        }
        val expected = base.copy(
            expectedRate = expectation.rate,
            expectedCiLo = expectation.ciLo,
            expectedCiHi = expectation.ciHi,
            expectedBaseRate = expectation.baseRate,
            expectedSampleSize = expectation.sampleSize,
        )
        val observed = observation.hitRate
        if (observation.samples < thresholds.normalMinSamples) {
            return expected.copy(
                status = DriftStatus.WATCH,
                reason = "样本积累中（" + observation.samples + " < " + thresholds.normalMinSamples + "）",
            )
        }
        if (observed == null) {
            return expected.copy(
                status = DriftStatus.WATCH,
                reason = "已积累 " + observation.samples + " 个样本，但尚无已结算的命中率",
            )
        }
        val baseRate = expectation.baseRate
        if (baseRate != null &&
            observation.samples >= thresholds.pauseMinSamples &&
            observed < baseRate - thresholds.pauseShortfall
        ) {
            return expected.copy(
                status = DriftStatus.PAUSED,
                reason = "实测 " + pct(observed) + " 低于同 regime 无条件基准率 " + pct(baseRate) +
                    " 减 " + pct(thresholds.pauseShortfall) + "（样本 " + observation.samples + "）",
            )
        }
        if (observed < expectation.ciLo) {
            return expected.copy(
                status = DriftStatus.DEGRADED,
                reason = "实测 " + pct(observed) + " 低于期望 95% CI 下界 " + pct(expectation.ciLo),
            )
        }
        if (observed < expectation.rate) {
            return expected.copy(
                status = DriftStatus.WATCH,
                reason = "实测 " + pct(observed) + " 低于期望点估计 " + pct(expectation.rate) + "，但仍在 CI 内",
            )
        }
        return expected.copy(
            status = DriftStatus.NORMAL,
            reason = "实测 " + pct(observed) + " 不低于期望点估计 " + pct(expectation.rate) +
                "（CI 下界 " + pct(expectation.ciLo) + "）",
        )
    }

    private fun pct(value: Double): String {
        val sign = if (value < 0) "-" else ""
        return sign + String.format(java.util.Locale.US, "%.2f", abs(value) * 100.0) + "%"
    }
}
