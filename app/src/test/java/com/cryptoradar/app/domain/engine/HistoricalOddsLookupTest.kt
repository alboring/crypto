package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.data.local.ResearchBundle
import com.cryptoradar.app.data.local.ResearchConditionalCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * App 1.1: the odds card must not go blank when the live score band has no
 * cell (SOL in range_high only has "score<50" and "ALL").
 */
class HistoricalOddsLookupTest {

    private fun cell(
        symbol: String,
        regime: String,
        bucket: String,
        n: Int,
        rate: Double?,
        horizon: Int = 30,
        nEff: Double = n.toDouble(),
    ) =
        ResearchConditionalCell(
            symbol = symbol,
            horizonDays = horizon,
            side = "bottom",
            regime = regime,
            bucket = bucket,
            n = n,
            nEff = nEff,
            rate = rate,
            ciLo = rate?.let { it - 0.05 },
            ciHi = rate?.let { it + 0.05 },
            medianReturn = 0.01,
            event = "positive_net_return",
        )

    private fun bundle(cells: List<ResearchConditionalCell>, baseline: Int = 45) = ResearchBundle(
        generatedAtUtc = "2026-12-08T00:00:00Z",
        researchStatus = "RESEARCH_OBSERVATION",
        ruleVersion = "prereg_v1.3",
        dataSnapshotId = "stage1",
        disclaimer = "研究观察，不产生买入信号。",
        signalsEnabled = false,
        autoTradingEnabled = false,
        admitted = 1,
        failed = 9,
        insufficientEvidence = 8,
        strategyDecision = "FAIL",
        tasks = emptyList(),
        symbols = listOf(
            com.cryptoradar.app.data.local.ResearchSymbolEntry(
                symbol = "SOL",
                date = "2026-12-06",
                marketRegime = "range_high",
                marketRegimeV2 = "range_high",
                dataQualityOk = true,
                baselineBottomScore = baseline,
                baselineTopScore = 20,
                confidence = com.cryptoradar.app.data.local.ResearchConfidence(1.0, 1.0, 0.5, 0.5, 0.9, 0.3),
                horizonAgreement = 0.5,
                horizons = emptyList(),
            ),
        ),
        history = emptyList(),
        conflicts = emptyList(),
        decisions = emptyList(),
        strategyRows = emptyList(),
        conditional = cells,
        costSensitivity = emptyList(),
        frozenBatchPlan = null,
        frozenPositionWeights = null,
        frozenRiskBudget = null,
        versionDataSha = null,
        versionConfigSha = null,
        versionPreregSha = null,
    )

    @Test
    fun solRangeHighUsesTheScoreBandCell() {
        val cells = listOf(
            cell("SOL", "range_high", "score<50", 67, 0.5672),
            cell("SOL", "range_high", "ALL", 67, 0.5672),
        )
        val odds = HistoricalOddsLookup.lookup(bundle(cells), "SOL", "range_high", bottomScore = 45)
        assertNotNull(odds)
        assertEquals(OddsBucketMatch.SCORE_BAND, odds!!.match)
        assertEquals("score<50", odds.bucket)
        assertEquals(0.5672, odds.rate!!, 1e-9)
        assertEquals("<50", HistoricalOddsLookup.bandLabel(odds.bucket))
    }

    @Test
    fun missingScoreBandFallsBackToTheMergedBucket() {
        val cells = listOf(
            cell("SOL", "range_high", "score>=50", 91, 0.4066),
            cell("SOL", "range_high", "ALL", 67, 0.5672),
        )
        val odds = HistoricalOddsLookup.lookup(bundle(cells, baseline = 65), "SOL", "range_high", bottomScore = 65)
        assertNotNull(odds)
        assertEquals(OddsBucketMatch.SCORE_50_PLUS, odds!!.match)
        assertEquals(0.4066, odds.rate!!, 1e-9)
    }

    @Test
    fun missingEverythingFallsBackToTheRegimeAllBucket() {
        val cells = listOf(cell("SOL", "range_high", "ALL", 67, 0.5672))
        val odds = HistoricalOddsLookup.lookup(bundle(cells), "SOL", "range_high", bottomScore = 80)
        assertNotNull(odds)
        assertEquals(OddsBucketMatch.REGIME_ALL, odds!!.match)
        assertEquals("ALL", odds.bucket)
    }

    @Test
    fun noCellAtAllReturnsNull() {
        assertNull(HistoricalOddsLookup.lookup(bundle(emptyList()), "SOL", "range_high", 45))
        assertNull(HistoricalOddsLookup.lookup(bundle(emptyList()), "SOL", "", 45))
    }

    @Test
    fun sparseSingleCoinBandFallsBackToThePooledCell() {
        val cells = listOf(
            cell("SOL", "range_high", "ALL", 67, 0.5672),
            cell("ALL", "range_high", "score>=75", 91, 0.42),
        )
        val odds = HistoricalOddsLookup.lookup(bundle(cells), "SOL", "range_high", bottomScore = 80)
        assertNotNull(odds)
        assertEquals(OddsBucketMatch.POOLED_SCORE_BAND, odds!!.match)
        assertEquals("score>=75", odds.bucket)
        assertEquals(0.42, odds.rate!!, 1e-9)
    }

    @Test
    fun thinLocalCellFallsBackToAdequatePooledCell() {
        val cells = listOf(
            cell("SOL", "range_high", "score>=75", 30, 0.9, nEff = 9.99),
            cell("ALL", "range_high", "score>=75", 40, 0.6, nEff = 10.0),
        )

        val odds = HistoricalOddsLookup.lookup(bundle(cells), "SOL", "range_high", bottomScore = 80)

        assertNotNull(odds)
        assertEquals(OddsBucketMatch.POOLED_SCORE_BAND, odds!!.match)
        assertEquals(10.0, odds.cell.nEff, 0.0)
    }

    @Test
    fun pooledCellCanBeUsedWhenSymbolHasNoCells() {
        val odds = HistoricalOddsLookup.lookup(
            bundle(listOf(cell("ALL", "range_high", "score<50", 20, 0.55))),
            "SOL",
            "range_high",
            bottomScore = 40,
        )

        assertNotNull(odds)
        assertEquals(OddsBucketMatch.POOLED_SCORE_BAND, odds!!.match)
    }

    @Test
    fun allThinCellsAreNeverPromotedToAConclusion() {
        val cells = listOf(
            cell("SOL", "range_high", "score>=75", 30, 0.9, nEff = 9.99),
            cell("SOL", "range_high", "ALL", 30, 0.5, nEff = 9.0),
            cell("ALL", "range_high", "score>=75", 40, 0.8, nEff = 9.5),
            cell("ALL", "range_high", "ALL", 40, 0.5, nEff = 9.5),
        )

        assertNull(HistoricalOddsLookup.lookup(bundle(cells), "SOL", "range_high", bottomScore = 80))
    }

    @Test
    fun horizonSelectsTheMatchingCellAndNeverLeaksAcrossHorizons() {
        val cells = listOf(
            cell("SOL", "range_high", "score<50", 67, 0.5672, horizon = 7),
            cell("SOL", "range_high", "score<50", 67, 0.4120, horizon = 30),
            cell("SOL", "range_high", "score<50", 40, 0.3310, horizon = 90),
        )
        val seven = HistoricalOddsLookup.lookup(
            bundle(cells), "SOL", "range_high", bottomScore = 45, horizonDays = 7,
        )
        assertNotNull(seven)
        assertEquals(0.5672, seven!!.rate!!, 1e-9)
        val thirty = HistoricalOddsLookup.lookup(
            bundle(cells), "SOL", "range_high", bottomScore = 45, horizonDays = 30,
        )
        assertEquals(0.4120, thirty!!.rate!!, 1e-9)
        val ninety = HistoricalOddsLookup.lookup(
            bundle(cells), "SOL", "range_high", bottomScore = 45, horizonDays = 90,
        )
        assertEquals(0.3310, ninety!!.rate!!, 1e-9)
        // A horizon without cells must return null instead of borrowing another one.
        val missing = HistoricalOddsLookup.lookup(
            bundle(cells), "SOL", "range_high", bottomScore = 45, horizonDays = 14,
        )
        assertNull(missing)
    }

    @Test
    fun scoreBandMappingFollowsTheBottomZones() {
        assertEquals("score>=75", HistoricalOddsLookup.bucketForScore(75))
        assertEquals("score 50-74", HistoricalOddsLookup.bucketForScore(50))
        assertEquals("score<50", HistoricalOddsLookup.bucketForScore(49))
    }
}
