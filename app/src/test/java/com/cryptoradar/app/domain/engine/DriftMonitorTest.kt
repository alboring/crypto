package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.DriftExpectation
import com.cryptoradar.app.domain.model.DriftObservation
import com.cryptoradar.app.domain.model.DriftStatus
import com.cryptoradar.app.domain.model.DriftThresholds
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A-06.2 drift rules. The thresholds are pre-registered and must never change;
 * these tests pin the four states and their boundaries.
 */
class DriftMonitorTest {

    private val thresholds = DriftThresholds(
        normalMinSamples = 8,
        pauseMinSamples = 20,
        pauseShortfall = 0.10,
    )

    private fun expectation(
        rate: Double? = 0.50,
        ciLo: Double? = 0.40,
        baseRate: Double? = 0.45,
    ) = DriftExpectation(
        symbol = "BTC",
        regime = "bear_normal",
        horizonDays = 7,
        bucket = "score>=50",
        rate = rate,
        ciLo = ciLo,
        ciHi = 0.60,
        baseRate = baseRate,
        sampleSize = 100,
        nEff = 90.0,
    )

    private fun observation(samples: Int, hitRate: Double?) = DriftObservation(
        symbol = "BTC",
        regime = "bear_normal",
        horizonDays = 7,
        samples = samples,
        hitRate = hitRate,
        averageReturn = 0.01,
    )

    @Test
    fun noExpectationMeansNoComparableBaseline() {
        val result = DriftMonitor.assess(observation(30, 0.50), null, thresholds)
        assertEquals(DriftStatus.NO_BASELINE, result.status)
    }

    @Test
    fun fewerThanEightSamplesStaysInWatch() {
        val result = DriftMonitor.assess(observation(7, 0.10), expectation(), thresholds)
        assertEquals(DriftStatus.WATCH, result.status)
    }

    @Test
    fun belowTheCiLowerBoundIsDegraded() {
        val result = DriftMonitor.assess(observation(12, 0.39), expectation(), thresholds)
        assertEquals(DriftStatus.DEGRADED, result.status)
    }

    @Test
    fun belowThePointEstimateInsideTheCiStaysInWatch() {
        val result = DriftMonitor.assess(observation(12, 0.45), expectation(), thresholds)
        assertEquals(DriftStatus.WATCH, result.status)
    }

    @Test
    fun atOrAboveThePointEstimateIsNormal() {
        val result = DriftMonitor.assess(observation(12, 0.50), expectation(), thresholds)
        assertEquals(DriftStatus.NORMAL, result.status)
    }

    @Test
    fun twentySamplesAndATenPointShortfallPausesTheMonitor() {
        val result = DriftMonitor.assess(
            observation(20, 0.34),
            expectation(baseRate = 0.45),
            thresholds,
        )
        assertEquals(DriftStatus.PAUSED, result.status)
    }

    @Test
    fun thePauseRuleNeedsTwentySamples() {
        val result = DriftMonitor.assess(
            observation(19, 0.34),
            expectation(baseRate = 0.45),
            thresholds,
        )
        assertEquals(DriftStatus.DEGRADED, result.status)
    }

    @Test
    fun samplesWithoutASettledHitRateStayInWatch() {
        val result = DriftMonitor.assess(observation(12, null), expectation(), thresholds)
        assertEquals(DriftStatus.WATCH, result.status)
    }
}
