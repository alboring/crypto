package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.data.local.ResearchBundle
import com.cryptoradar.app.data.local.ResearchTask
import com.cryptoradar.app.domain.model.DriftAssessment
import com.cryptoradar.app.domain.model.DriftStatus
import com.cryptoradar.app.domain.model.ResearchObservationStatus
import com.cryptoradar.app.domain.model.SystemSafetyMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdmissionGateEngineTest {

    private fun bundle(generatedAtUtc: String = "2026-12-15T00:00:00Z"): ResearchBundle =
        ResearchBundle(
            generatedAtUtc = generatedAtUtc,
            researchStatus = "RESEARCH_OBSERVATION",
            ruleVersion = "test",
            dataSnapshotId = "test",
            disclaimer = "test",
            signalsEnabled = false,
            autoTradingEnabled = false,
            admitted = 1,
            failed = 9,
            insufficientEvidence = 8,
            strategyDecision = "OBSERVATION",
            tasks = emptyList(),
            symbols = emptyList(),
            history = emptyList(),
            conflicts = emptyList(),
            decisions = emptyList(),
            strategyRows = emptyList(),
            conditional = emptyList(),
            costSensitivity = emptyList(),
            frozenBatchPlan = null,
            frozenPositionWeights = null,
            frozenRiskBudget = null,
            versionDataSha = null,
            versionConfigSha = null,
            versionPreregSha = null,
        )

    private fun task(
        decision: String = "PASS",
        sampleGate: Boolean = true,
        nEff: Double? = 4.0,
    ): ResearchTask = ResearchTask(
        task = "ETH_7_top_risk",
        model = "m",
        decision = decision,
        oosBrier = 0.18,
        m0Brier = 0.20,
        m1Brier = 0.19,
        oosEce = 0.02,
        calibration = "calibrated",
        neffOos = nEff,
        sampleGate = sampleGate,
    )

    @Test
    fun missingBundleMarksHealthStaleWithoutCrashing() {
        val health = AdmissionGateEngine.assessBundleHealth(null, nowMillis = 1_000_000L)
        assertTrue(health.isStale)
        assertTrue(health.statusText.contains("研究参考"))
    }

    @Test
    fun bundleStaleAfterThirtyDays() {
        val generated = "2026-12-01T00:00:00Z"
        val generatedMs = AdmissionGateEngine.parseIsoUtcMillis(generated)!!
        val fresh = AdmissionGateEngine.assessBundleHealth(bundle(generated), generatedMs + 29 * 86_400_000L)
        assertFalse(fresh.isStale)
        val stale = AdmissionGateEngine.assessBundleHealth(bundle(generated), generatedMs + 31 * 86_400_000L)
        assertTrue(stale.isStale)
        assertEquals(31L, stale.ageDays)
    }

    @Test
    fun rawPassTaskIsObservationOnlyAndTiltIsAlwaysUnavailable() {
        val assessment = AdmissionGateEngine.assessTask(
            task = task(nEff = 7.0),
            bundleHealth = AdmissionGateEngine.assessBundleHealth(bundle(), AdmissionGateEngine.parseIsoUtcMillis("2026-12-15T00:00:00Z")!!),
        )
        assertEquals(ResearchObservationStatus.RAW_PASS_OBSERVATION, assessment.status)
        assertFalse(assessment.statisticalTiltAvailable)
        assertEquals(SystemSafetyMode.NORMAL_LOCAL_ADVISORY, assessment.safetyMode)
        assertFalse(assessment.reason.contains("仓位倾斜可"))
    }

    @Test
    fun failedTaskStaysObservationOnly() {
        val assessment = AdmissionGateEngine.assessTask(task(decision = "FAIL"))
        assertEquals(ResearchObservationStatus.NOT_ADMITTED_OBSERVATION, assessment.status)
        assertFalse(assessment.statisticalTiltAvailable)
    }

    @Test
    fun staleResearchFailsHoldResearchOnlyNotLocalSizing() {
        val staleHealth = AdmissionGateEngine.assessBundleHealth(
            bundle("2026-10-01T00:00:00Z"),
            AdmissionGateEngine.parseIsoUtcMillis("2026-12-15T00:00:00Z")!!,
        )
        val assessment = AdmissionGateEngine.assessTask(task(), bundleHealth = staleHealth)
        assertEquals(ResearchObservationStatus.RESEARCH_BLOCKED, assessment.status)
        assertEquals(SystemSafetyMode.FAIL_HOLD_RESEARCH_DISABLED, assessment.safetyMode)
        assertTrue(assessment.reason.contains("保留本地 S1+"))
        assertTrue(assessment.reason.contains("不自动清仓"))
    }

    @Test
    fun driftPausedDisablesResearchReference() {
        val drift = DriftAssessment(
            symbol = "BTC",
            regime = "bear_high",
            horizonDays = 30,
            status = DriftStatus.PAUSED,
            reason = "drift",
            samples = 20,
            observedHitRate = 0.4,
            observedAverageReturn = -0.01,
            expectedRate = 0.6,
            expectedCiLo = 0.5,
            expectedCiHi = 0.7,
            expectedBaseRate = 0.62,
            expectedSampleSize = 100,
        )
        val assessment = AdmissionGateEngine.assessTask(task(), driftAssessment = drift)
        assertEquals(SystemSafetyMode.FAIL_HOLD_RESEARCH_DISABLED, assessment.safetyMode)
        assertFalse(assessment.statisticalTiltAvailable)
    }

    @Test
    fun marketGapIsFailHoldNotLiquidation() {
        val safety = AdmissionGateEngine.evaluateSafety(
            bundleHealth = AdmissionGateEngine.assessBundleHealth(bundle()),
            marketDataMissingDays = 2,
        )
        assertEquals(SystemSafetyMode.FAIL_HOLD_MARKET_GAP, safety.safetyMode)
        assertTrue(safety.marketGapHold)
        assertTrue(safety.reasons.any { it.contains("不自动清仓") })
        assertFalse(safety.researchBlocked)
    }

    @Test
    fun telemetryDisclosureExplainsFngBtcOnlyAndFundingAnnualization() {
        val nonBtc = AdmissionGateEngine.buildTelemetryDisclosure(
            symbol = "ETH",
            fundingIntervalHours = 4,
            annualizedFundingRate = 0.219,
            isFundingFallbackZero = false,
            isDailyUtcAligned = true,
        )
        assertTrue(nonBtc.isFngBtcOnlyOverlap)
        assertTrue(nonBtc.note.contains("仅跟踪 BTC"))
        assertTrue(nonBtc.note.contains("4h 结算"))
        assertEquals(21.9, nonBtc.annualizedFundingPercent!!, 1e-9)
        val misaligned = AdmissionGateEngine.buildTelemetryDisclosure(
            symbol = "BTC",
            fundingIntervalHours = 8,
            annualizedFundingRate = 0.0,
            isFundingFallbackZero = true,
            isDailyUtcAligned = false,
        )
        assertTrue(misaligned.note.contains("UTC00:00"))
    }
}
