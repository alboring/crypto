package com.cryptoradar.app.data.local

import com.cryptoradar.app.domain.model.ResearchAdmissionState
import com.cryptoradar.app.domain.model.ResearchFreshness
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResearchBundleIntegrityTest {

    private val now = 1_800_000_000_000L
    private val day = 24L * 60L * 60L * 1_000L
    private val iso = "2026-12-09T06:57:46.271038+00:00"

    private fun bundle(
        signalsEnabled: Boolean = false,
        modelAdmitted: Int = 0,
        strategy: String = "FAIL",
        tasks: List<ResearchTask> = listOf(
            ResearchTask("ETH_7_top_risk", "m", "PASS", 0.18, 0.20, 0.19, 0.02, "platt", 4.0, true),
            ResearchTask("BTC_7_bottom", "m", "FAIL", 0.21, 0.20, 0.19, 0.03, "platt", 10.0, true),
            ResearchTask("BTC_90_bottom", "m", "INSUFFICIENT_EVIDENCE", null, null, null, null, null, 1.0, false),
        ),
        generated: String = iso,
    ): ResearchBundle = ResearchBundle(
        generatedAtUtc = generated,
        researchStatus = "RESEARCH_OBSERVATION",
        ruleVersion = "v1",
        dataSnapshotId = "snap",
        disclaimer = "仅观察",
        signalsEnabled = signalsEnabled,
        autoTradingEnabled = false,
        admitted = 1,
        failed = 9,
        insufficientEvidence = 8,
        strategyDecision = strategy,
        tasks = tasks,
        symbols = listOf(
            ResearchSymbolEntry(
                symbol = "BTC",
                date = "2026-12-09",
                marketRegime = "bear_high",
                marketRegimeV2 = "bear_high",
                dataQualityOk = true,
                baselineBottomScore = 45,
                baselineTopScore = 55,
                confidence = ResearchConfidence(0.9, 0.8, 0.7, 0.7, 0.8, 0.8),
                horizonAgreement = 0.6,
                horizons = emptyList(),
            ),
        ),
        history = emptyList(),
        conflicts = emptyList(),
        decisions = emptyList(),
        strategyRows = emptyList(),
        conditional = emptyList(),
        costSensitivity = emptyList(),
        frozenBatchPlan = null,
        frozenPositionWeights = null,
        frozenRiskBudget = null,
        versionDataSha = "a".repeat(64),
        versionConfigSha = "b".repeat(64),
        versionPreregSha = "c".repeat(64),
        modelAdmittedCount = modelAdmitted,
        taskRawPassCount = tasks.count { it.decision == "PASS" },
        taskFailCount = tasks.count { it.decision == "FAIL" },
        taskInsufficientEvidenceCount = tasks.count { it.decision == "INSUFFICIENT_EVIDENCE" },
    )

    @Test
    fun taskRawPassIsSeparateFromModelAdmissionAndSignalsStayClosed() {
        val report = ResearchBundleIntegrityChecker.assessBundle(
            bundle = bundle(),
            sha256 = "d".repeat(64),
            byteSize = 100,
            nowMillis = ResearchBundleIntegrityChecker.parseUtcMillis(iso)!! + 2 * day,
        )
        assertTrue(report.isValid)
        assertEquals(1, report.taskRawPassCount)
        assertEquals(listOf("ETH_7_top_risk"), report.taskRawPassNames)
        assertEquals(0, report.modelAdmittedCount)
        assertEquals(ResearchAdmissionState.STRATEGY_REJECTED, report.status)
        assertFalse(report.canEmitSignalReference)
        assertTrue(report.statusLabel.contains("不代表整体准入"))
        assertTrue(report.statusLabel.contains("产品信号权限关闭"))
        assertFalse(report.pipelineRebuildAvailable)
    }

    @Test
    fun signalsEnabledWithoutModelAdmissionIsInvalid() {
        val report = ResearchBundleIntegrityChecker.assessBundle(
            bundle = bundle(signalsEnabled = true, modelAdmitted = 0),
            sha256 = "d".repeat(64),
            nowMillis = ResearchBundleIntegrityChecker.parseUtcMillis(iso)!! + day,
        )
        assertFalse(report.isValid)
        assertEquals(ResearchAdmissionState.BUNDLE_INVALID, report.status)
        assertTrue(report.violations.any { it.contains("权限不一致") })
        assertFalse(report.canEmitSignalReference)
    }

    @Test
    fun autoTradingTrueOrBadRangeOrBadHashIsInvalid() {
        val badAuto = bundle().copy(autoTradingEnabled = true)
        assertFalse(
            ResearchBundleIntegrityChecker.assessBundle(
                badAuto, "d".repeat(64), nowMillis = ResearchBundleIntegrityChecker.parseUtcMillis(iso)!!,
            ).isValid,
        )
        val badTask = bundle(tasks = listOf(
            ResearchTask("X", "m", "FAIL", 1.2, 0.2, 0.2, 0.03, null, -1.0, true),
        ))
        val report = ResearchBundleIntegrityChecker.assessBundle(
            badTask, "not-a-sha", nowMillis = ResearchBundleIntegrityChecker.parseUtcMillis(iso)!!,
        )
        assertFalse(report.isValid)
        assertTrue(report.violations.any { it.contains("Brier") })
        assertTrue(report.violations.any { it.contains("N_eff") })
        assertTrue(report.violations.any { it.contains("SHA-256") })
    }

    @Test
    fun freshnessTiersAtSevenAndThirtyDays() {
        val gen = ResearchBundleIntegrityChecker.parseUtcMillis(iso)!!
        val fresh = ResearchBundleIntegrityChecker.assessBundle(bundle(), "d".repeat(64), nowMillis = gen + 7 * day)
        assertEquals(ResearchFreshness.FRESH, fresh.freshness)
        val warning = ResearchBundleIntegrityChecker.assessBundle(bundle(), "d".repeat(64), nowMillis = gen + 8 * day)
        assertEquals(ResearchFreshness.WARNING, warning.freshness)
        assertTrue(warning.warnings.any { it.contains("非最新") })
        val expired = ResearchBundleIntegrityChecker.assessBundle(bundle(), "d".repeat(64), nowMillis = gen + 31 * day)
        assertEquals(ResearchFreshness.EXPIRED, expired.freshness)
        val future = ResearchBundleIntegrityChecker.assessBundle(
            bundle(), "d".repeat(64), nowMillis = gen - day,
        )
        assertFalse(future.isValid)
        assertTrue(future.violations.any { it.contains("未来") })
    }

    @Test
    fun missingOrMalformedLoadResultIsInvalidNotUsable() {
        assertFalse(
            ResearchBundleIntegrityChecker.assess(ResearchBundleLoadResult.AssetMissing("x"), now).isValid,
        )
        assertFalse(
            ResearchBundleIntegrityChecker.assess(ResearchBundleLoadResult.ParseFailed("x", "bad"), now).isValid,
        )
        assertEquals(
            ResearchAdmissionState.BUNDLE_INVALID,
            ResearchBundleIntegrityChecker.assess(null, now).status,
        )
    }

    @Test
    fun shippedAssetMatchesArchiveBytesAndSha() {
        val asset = locate("app/src/main/assets/research_bundle.json")
        val archive = locate("CryptoRadar_2.1/RELEASE/app_research_bundle.json")
        val assetBytes = asset.readBytes()
        val archiveBytes = archive.readBytes()
        assertTrue(assetBytes.contentEquals(archiveBytes))
        assertEquals(
            ResearchBundleIntegrityChecker.sha256Hex(assetBytes),
            ResearchBundleIntegrityChecker.sha256Hex(archiveBytes),
        )
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        error("cannot locate $relative")
    }
}
