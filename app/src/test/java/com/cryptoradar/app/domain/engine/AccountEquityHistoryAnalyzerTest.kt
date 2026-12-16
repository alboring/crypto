package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountHistoryDeltaStatus
import com.cryptoradar.app.domain.model.AccountHistoryRange
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountEquityHistoryAnalyzerTest {

    private val now = 1_800_000_000_000L
    private val hour = 60L * 60L * 1_000L
    private val day = 24L * hour

    private fun point(
        id: String,
        at: Long,
        equity: Double? = 1_000.0,
        unpriced: Int? = 0,
        coverage: Double? = 1.0,
    ): CompactAccountSnapshot = CompactAccountSnapshot(
        snapshotId = "snap-$id",
        receivedAtMillis = at,
        sourceTimeMillis = at - 1_000L,
        pricedEquityUsdt = equity,
        unpricedAssetCount = unpriced,
        valuationCoverage = coverage,
        cashWeight = 0.2,
        maxAssetWeight = 0.5,
        top3Weight = 0.9,
        hhi = 0.3,
        riskState = "NORMAL",
        dataQualityStatus = "PASS",
        assets = emptyList(),
    )

    @Test
    fun emptyOrSinglePointDoesNotInventAChange() {
        val empty = AccountEquityHistoryAnalyzer.analyze(emptyList(), now, AccountHistoryRange.H24)
        assertEquals(AccountHistoryDeltaStatus.INSUFFICIENT_SAMPLE, empty.deltaStatus)
        assertNull(empty.deltaUsdt)
        assertNull(empty.deltaPercent)
        assertNull(empty.firstUsdt)
        assertNull(empty.highUsdt)
        assertTrue(empty.points.isEmpty())
        assertEquals(AccountEquityHistoryAnalyzer.NOTE_EMPTY, empty.note)

        val single = AccountEquityHistoryAnalyzer.analyze(
            listOf(point(id = "a", at = now - hour, equity = 1_234.5)),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(AccountHistoryDeltaStatus.INSUFFICIENT_SAMPLE, single.deltaStatus)
        assertNull(single.deltaUsdt)
        assertNull(single.deltaPercent)
        assertEquals(1_234.5, single.firstUsdt!!, 0.0)
        assertEquals(1_234.5, single.lastUsdt!!, 0.0)
        assertEquals(1_234.5, single.highUsdt!!, 0.0)
        assertEquals(1_234.5, single.lowUsdt!!, 0.0)
        assertTrue(single.note.contains(AccountEquityHistoryAnalyzer.NOTE_SINGLE))
        assertFalse(single.note.contains(AccountEquityHistoryAnalyzer.NOTE_UNPRICED_ENDPOINT))
    }

    @Test
    fun knownChangeUsesFirstAndLastPricedEndpoints() {
        val view = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = now - 3 * hour, equity = 1_000.0),
                point(id = "b", at = now - 2 * hour, equity = 1_100.0),
                point(id = "c", at = now - hour, equity = 990.0),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(AccountHistoryDeltaStatus.KNOWN, view.deltaStatus)
        assertEquals(3, view.points.size)
        assertEquals(1_000.0, view.firstUsdt!!, 0.0)
        assertEquals(990.0, view.lastUsdt!!, 0.0)
        assertEquals(-10.0, view.deltaUsdt!!, 1e-9)
        assertEquals(-0.01, view.deltaPercent!!, 1e-9)
        assertEquals(1_100.0, view.highUsdt!!, 0.0)
        assertEquals(990.0, view.lowUsdt!!, 0.0)
        assertEquals(2 * hour, view.spanMillis)
        assertEquals(0, view.unpricedPointCount)
        assertTrue(view.note.contains(AccountEquityHistoryAnalyzer.NOTE_BASE))
    }

    @Test
    fun rangesFilterByWindowWithoutBorrowingOlderPoints() {
        val snapshots = listOf(
            point(id = "ten-days", at = now - 10 * day, equity = 800.0),
            point(id = "three-days", at = now - 3 * day, equity = 900.0),
            point(id = "two-hours", at = now - 2 * hour, equity = 1_000.0),
        )
        val h24 = AccountEquityHistoryAnalyzer.analyze(snapshots, now, AccountHistoryRange.H24)
        assertEquals(1, h24.points.size)
        assertEquals("snap-two-hours", h24.points.single().snapshotId)
        assertEquals(AccountHistoryDeltaStatus.INSUFFICIENT_SAMPLE, h24.deltaStatus)
        assertEquals(now - day, h24.rangeStartMillis)
        assertEquals(now, h24.rangeEndMillis)

        val d7 = AccountEquityHistoryAnalyzer.analyze(snapshots, now, AccountHistoryRange.D7)
        assertEquals(listOf("snap-three-days", "snap-two-hours"), d7.points.map { it.snapshotId })
        assertEquals(100.0, d7.deltaUsdt!!, 1e-9)
        assertTrue(d7.rangeStartMillis <= now - 3 * day)

        val d30 = AccountEquityHistoryAnalyzer.analyze(snapshots, now, AccountHistoryRange.D30)
        assertEquals(3, d30.points.size)
        assertEquals(200.0, d30.deltaUsdt!!, 1e-9)

        val all = AccountEquityHistoryAnalyzer.analyze(snapshots, now, AccountHistoryRange.ALL)
        assertEquals(3, all.points.size)
        assertEquals(now - 10 * day, all.rangeStartMillis)
        assertEquals(now, all.rangeEndMillis)
        assertEquals(200.0, all.deltaUsdt!!, 1e-9)
    }

    @Test
    fun rangeWithNoRecentRecordsStaysEmptyEvenWhenOlderHistoryExists() {
        val view = AccountEquityHistoryAnalyzer.analyze(
            listOf(point(id = "old", at = now - 10 * day, equity = 500.0)),
            now,
            AccountHistoryRange.H24,
        )
        assertTrue(view.points.isEmpty())
        assertEquals(AccountHistoryDeltaStatus.INSUFFICIENT_SAMPLE, view.deltaStatus)
        assertNull(view.deltaUsdt)
        assertNull(view.highUsdt)
        assertEquals(AccountEquityHistoryAnalyzer.NOTE_EMPTY, view.note)
        assertEquals(now - day, view.rangeStartMillis)
    }

    @Test
    fun unpricedEndpointBlocksTheChangeButKeepsPlottedPoints() {
        val firstUnpriced = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = now - 2 * hour, equity = 1_000.0, unpriced = 1, coverage = 0.8),
                point(id = "b", at = now - hour, equity = 1_200.0, unpriced = 0, coverage = 1.0),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(AccountHistoryDeltaStatus.INCOMPLETE_UNPRICED, firstUnpriced.deltaStatus)
        assertNull(firstUnpriced.deltaUsdt)
        assertNull(firstUnpriced.deltaPercent)
        assertEquals(2, firstUnpriced.points.size)
        assertEquals(1, firstUnpriced.unpricedPointCount)
        assertTrue(firstUnpriced.note.contains(AccountEquityHistoryAnalyzer.NOTE_UNPRICED_ENDPOINT))
        assertTrue(firstUnpriced.note.contains(AccountEquityHistoryAnalyzer.NOTE_UNPRICED_INSIDE))

        val lastUnpriced = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = now - 2 * hour, equity = 1_000.0),
                point(id = "b", at = now - hour, equity = 1_200.0, unpriced = 2),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(AccountHistoryDeltaStatus.INCOMPLETE_UNPRICED, lastUnpriced.deltaStatus)
        assertNull(lastUnpriced.deltaUsdt)
    }

    @Test
    fun missingUnpricedCountIsTreatedAsIncompleteNotZero() {
        val view = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = now - 2 * hour, equity = 1_000.0, unpriced = null),
                point(id = "b", at = now - hour, equity = 1_200.0, unpriced = 0),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(AccountHistoryDeltaStatus.INCOMPLETE_UNPRICED, view.deltaStatus)
        assertTrue(view.points.first().hasUnpricedAssets)
        assertEquals(1, view.unpricedPointCount)
    }

    @Test
    fun unpricedInteriorStillAllowsAComparableEndpointChange() {
        val view = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = now - 3 * hour, equity = 1_000.0),
                point(id = "b", at = now - 2 * hour, equity = 1_100.0, unpriced = 1),
                point(id = "c", at = now - hour, equity = 1_200.0),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(AccountHistoryDeltaStatus.KNOWN, view.deltaStatus)
        assertEquals(200.0, view.deltaUsdt!!, 1e-9)
        assertEquals(0.2, view.deltaPercent!!, 1e-9)
        assertEquals(1, view.unpricedPointCount)
        assertTrue(view.note.contains(AccountEquityHistoryAnalyzer.NOTE_UNPRICED_INSIDE))
        assertFalse(view.note.contains(AccountEquityHistoryAnalyzer.NOTE_UNPRICED_ENDPOINT))
    }

    @Test
    fun invalidFutureAndNonFiniteRecordsAreIgnoredAndDisclosed() {
        val view = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "ok-a", at = now - 2 * hour, equity = 1_000.0),
                point(id = "ok-b", at = now - hour, equity = 1_100.0),
                point(id = "future", at = now + 5 * 60L * 1_000L, equity = 9_999.0),
                point(id = "epoch", at = 0L, equity = 9_999.0),
                point(id = "negative", at = now - hour, equity = -5.0),
                point(id = "nan", at = now - hour, equity = Double.NaN),
                point(id = "null", at = now - hour, equity = null),
                point(id = "blank", at = now - hour, equity = 9_999.0).copy(snapshotId = " "),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(listOf("snap-ok-a", "snap-ok-b"), view.points.map { it.snapshotId })
        assertEquals(6, view.ignoredCount)
        assertEquals(100.0, view.deltaUsdt!!, 1e-9)
        assertTrue(view.note.contains(AccountEquityHistoryAnalyzer.NOTE_IGNORED))
    }

    @Test
    fun freshSnapshotWithinClockSkewToleranceIsIncluded() {
        val futureWithinSkew = now + 30L * 1_000L
        val view = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = now - hour, equity = 1_000.0),
                point(id = "b", at = futureWithinSkew, equity = 1_050.0),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(2, view.points.size)
        assertEquals(50.0, view.deltaUsdt!!, 1e-9)
        assertEquals(futureWithinSkew, view.rangeEndMillis)
        assertEquals(0, view.ignoredCount)
    }

    @Test
    fun duplicateIdsAreKeptOnceAndSortedByTime() {
        val view = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "b", at = now - hour, equity = 1_050.0),
                point(id = "a", at = now - 2 * hour, equity = 1_000.0),
                point(id = "a", at = now - 2 * hour, equity = 9_999.0),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(listOf("snap-a", "snap-b"), view.points.map { it.snapshotId })
        assertEquals(1_000.0, view.firstUsdt!!, 0.0)
        assertEquals(50.0, view.deltaUsdt!!, 1e-9)
    }

    @Test
    fun flatSeriesGivesZeroChangeAndZeroStartEquityKeepsOnlyAbsoluteChange() {
        val flat = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = now - 2 * hour, equity = 1_000.0),
                point(id = "b", at = now - hour, equity = 1_000.0),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(AccountHistoryDeltaStatus.KNOWN, flat.deltaStatus)
        assertEquals(0.0, flat.deltaUsdt!!, 0.0)
        assertEquals(0.0, flat.deltaPercent!!, 0.0)
        assertEquals(1_000.0, flat.highUsdt!!, 0.0)
        assertEquals(1_000.0, flat.lowUsdt!!, 0.0)

        val fromZero = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = now - 2 * hour, equity = 0.0),
                point(id = "b", at = now - hour, equity = 100.0),
            ),
            now,
            AccountHistoryRange.H24,
        )
        assertEquals(AccountHistoryDeltaStatus.KNOWN, fromZero.deltaStatus)
        assertEquals(100.0, fromZero.deltaUsdt!!, 0.0)
        assertNull(fromZero.deltaPercent)
        assertNotNull(fromZero.lastUsdt)
    }

    @Test
    fun missingClockFallsBackToLatestSnapshotInsteadOfEpochWindow() {
        val latest = now - hour
        val view = AccountEquityHistoryAnalyzer.analyze(
            listOf(
                point(id = "a", at = latest - hour, equity = 1_000.0),
                point(id = "b", at = latest, equity = 1_100.0),
            ),
            0L,
            AccountHistoryRange.H24,
        )
        assertEquals(100.0, view.deltaUsdt!!, 1e-9)
        assertEquals(latest - 24 * hour, view.rangeStartMillis)
        assertEquals(latest, view.rangeEndMillis)
    }
}
