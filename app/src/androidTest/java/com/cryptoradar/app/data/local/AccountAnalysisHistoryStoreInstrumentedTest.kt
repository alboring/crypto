package com.cryptoradar.app.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.cryptoradar.app.domain.model.AccountAnalysisOverallStatus
import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AiKeyFindingV2
import com.cryptoradar.app.domain.model.AnalysisConfidence
import com.cryptoradar.app.domain.model.AnalysisSeverity
import com.cryptoradar.app.domain.model.AnalysisValueStatus
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import com.cryptoradar.app.domain.model.CompactAssetSnapshot
import com.cryptoradar.app.domain.model.PortfolioReadthroughV2
import com.cryptoradar.app.domain.model.StoredAccountAnalysis
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Device-only persistence check for App 2.3 AI v2 bounded history (NOT run in JVM CI). */
@RunWith(AndroidJUnit4::class)
class AccountAnalysisHistoryStoreInstrumentedTest {

    @Test
    fun snapshotAndAnalysisSurviveNewStoreInstanceAndKeepCodedFormat() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = DataStoreAccountAnalysisHistoryStore(context)
        val snapshot = CompactAccountSnapshot(
            snapshotId = "snap-integration-1",
            receivedAtMillis = 1_800_000_000_000L,
            sourceTimeMillis = 1_800_000_000_000L,
            pricedEquityUsdt = 100.0,
            unpricedAssetCount = 0,
            valuationCoverage = 1.0,
            cashWeight = 0.0,
            maxAssetWeight = 1.0,
            top3Weight = 1.0,
            hhi = 1.0,
            riskState = "ATTENTION",
            dataQualityStatus = "PASS",
            assets = listOf(CompactAssetSnapshot("BTC", 1.0, 100.0, 100.0, AnalysisValueStatus.KNOWN)),
        )
        store.recordSnapshot(snapshot)
        val analysis = StoredAccountAnalysis(
            analysisId = "ana-integration-1",
            inputSnapshotId = snapshot.snapshotId,
            snapshotAtMillis = snapshot.receivedAtMillis,
            generatedAtMillis = snapshot.receivedAtMillis + 1_000L,
            model = "deepseek-chat",
            promptVersion = "account_opinion_prompt.v2",
            contractVersion = "account_opinion.v2",
            overallStatus = AccountAnalysisOverallStatus.ATTENTION,
            executiveSummary = "组合存在集中度风险",
            keyFindings = listOf(
                AiKeyFindingV2(
                    findingId = "F001",
                    title = "资产集中度偏高",
                    severity = AnalysisSeverity.MEDIUM,
                    confidence = AnalysisConfidence.MEDIUM,
                    claim = "单一资产占比较高",
                    evidenceIds = listOf("E001"),
                    riskPath = "集中会放大波动",
                    counterEvidenceIds = emptyList(),
                    whatToWatch = "观察集中度",
                    invalidatedIf = "集中度下降",
                ),
            ),
            readthrough = PortfolioReadthroughV2("结构", "历史不足", "联动不足", "市场不足", "非预测"),
            blindSpots = listOf("历史样本不足"),
            dataLimitations = listOf("仅覆盖 OKX 现货账户"),
            correctionNotes = emptyList(),
            dataQualityStatus = AccountDataQualityStatus.PARTIAL,
            evidenceItems = emptyList(),
        )
        store.recordAnalysis(analysis)
        val reloaded = DataStoreAccountAnalysisHistoryStore(context).load()
        val saved = reloaded.snapshots.firstOrNull { it.snapshotId == snapshot.snapshotId }
        assertNotNull(saved)
        assertEquals(100.0, saved!!.pricedEquityUsdt!!, 1e-9)
        val savedAnalysis = reloaded.analyses.firstOrNull { it.analysisId == analysis.analysisId }
        assertNotNull(savedAnalysis)
        assertEquals("组合存在集中度风险", savedAnalysis!!.executiveSummary)
        assertEquals(1, savedAnalysis.keyFindings.size)

        // App 2.31: explicit local reset removes both trajectories and analyses.
        val cleared = store.clear()
        assertTrue(cleared.snapshots.isEmpty())
        assertTrue(cleared.analyses.isEmpty())
        val afterClear = DataStoreAccountAnalysisHistoryStore(context).load()
        assertTrue(afterClear.snapshots.isEmpty())
        assertTrue(afterClear.analyses.isEmpty())
    }
}
