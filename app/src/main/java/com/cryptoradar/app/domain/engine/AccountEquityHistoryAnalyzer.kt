package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountHistoryDeltaStatus
import com.cryptoradar.app.domain.model.AccountHistoryPoint
import com.cryptoradar.app.domain.model.AccountHistoryRange
import com.cryptoradar.app.domain.model.AccountHistoryView
import com.cryptoradar.app.domain.model.CompactAccountSnapshot

/**
 * Pure, local-only analysis of persisted compact account snapshots.
 *
 * The card plots and summarizes the account's "已估值合计" (priced assets only).
 * It deliberately does not call that complete net worth or investment return:
 * unpriced assets are excluded from the line, deposits/withdrawals/trades are not
 * separated, and a change is only stated when both endpoints have zero unpriced
 * assets. Missing data or future/clock-invalid records are disclosed, never
 * silently zero-filled.
 */
object AccountEquityHistoryAnalyzer {

    const val NOTE_BASE = "本机记录的已估值合计，不含未估值资产；变化含充值、提现与交易，不代表投资收益。"
    const val NOTE_EMPTY = "该区间暂无本机记录。"
    const val NOTE_SINGLE = "仅有 1 个记录点，至少需要 2 个点才能比较变化。"
    const val NOTE_UNPRICED_ENDPOINT = "首尾快照存在未估值项，不计算区间变化。"
    const val NOTE_UNPRICED_INSIDE = "区间内有含未估值资产的快照，已估值合计可能跳变。"
    const val NOTE_IGNORED = "已忽略异常或未来时间的记录。"

    /** Clock-skew tolerance: a fresh snapshot may be a few seconds ahead of the UI clock tick. */
    const val FUTURE_TOLERANCE_MILLIS = 60L * 1_000L

    fun analyze(
        snapshots: List<CompactAccountSnapshot>,
        nowMillis: Long,
        range: AccountHistoryRange,
    ): AccountHistoryView {
        // A missing clock must not invent a time window from 1970.
        val now = nowMillis.takeIf { it > 0L }
            ?: snapshots.maxOfOrNull { it.receivedAtMillis }?.takeIf { it > 0L }
            ?: 0L
        var ignored = 0
        val valid = snapshots
            .asSequence()
            .filter { s ->
                val ok = s.snapshotId.isNotBlank() &&
                    s.receivedAtMillis > 0L &&
                    s.receivedAtMillis <= now + FUTURE_TOLERANCE_MILLIS &&
                    s.pricedEquityUsdt != null &&
                    s.pricedEquityUsdt.isFinite() &&
                    s.pricedEquityUsdt >= 0.0
                if (!ok) ignored++
                ok
            }
            .distinctBy { it.snapshotId }
            .sortedBy { it.receivedAtMillis }
            .toList()

        val fixedStart = range.durationMillis?.let { (now - it).coerceAtLeast(0L) }
        val inRange = if (fixedStart == null) {
            valid
        } else {
            valid.filter { it.receivedAtMillis >= fixedStart }
        }
        val points = inRange.map { s ->
            AccountHistoryPoint(
                snapshotId = s.snapshotId,
                atMillis = s.receivedAtMillis,
                pricedEquityUsdt = s.pricedEquityUsdt!!,
                unpricedAssetCount = s.unpricedAssetCount,
                valuationCoverage = s.valuationCoverage,
                riskState = s.riskState,
            )
        }

        val first = points.firstOrNull()
        val last = points.lastOrNull()
        val firstEquity = first?.pricedEquityUsdt
        val lastEquity = last?.pricedEquityUsdt
        val unpricedCount = points.count { it.hasUnpricedAssets }
        val deltaStatus: AccountHistoryDeltaStatus
        val deltaUsdt: Double?
        val deltaPercent: Double?
        when {
            points.size < 2 -> {
                deltaStatus = AccountHistoryDeltaStatus.INSUFFICIENT_SAMPLE
                deltaUsdt = null
                deltaPercent = null
            }
            first!!.hasUnpricedAssets || last!!.hasUnpricedAssets -> {
                deltaStatus = AccountHistoryDeltaStatus.INCOMPLETE_UNPRICED
                deltaUsdt = null
                deltaPercent = null
            }
            else -> {
                deltaStatus = AccountHistoryDeltaStatus.KNOWN
                deltaUsdt = lastEquity!! - firstEquity!!
                deltaPercent = if (firstEquity > 0.0) deltaUsdt / firstEquity else null
            }
        }

        val rangeStart = fixedStart ?: first?.atMillis ?: now
        val rangeEnd = maxOf(now, last?.atMillis ?: now)
        val note = buildNote(
            hasPoints = points.isNotEmpty(),
            pointCount = points.size,
            unpricedCount = unpricedCount,
            deltaStatus = deltaStatus,
            ignored = ignored,
        )
        return AccountHistoryView(
            range = range,
            rangeStartMillis = rangeStart,
            rangeEndMillis = rangeEnd,
            points = points,
            firstUsdt = firstEquity,
            lastUsdt = lastEquity,
            deltaUsdt = deltaUsdt,
            deltaPercent = deltaPercent,
            highUsdt = points.maxOfOrNull { it.pricedEquityUsdt },
            lowUsdt = points.minOfOrNull { it.pricedEquityUsdt },
            spanMillis = if (points.size >= 2) last!!.atMillis - first!!.atMillis else 0L,
            unpricedPointCount = unpricedCount,
            ignoredCount = ignored,
            deltaStatus = deltaStatus,
            note = note,
        )
    }

    private fun buildNote(
        hasPoints: Boolean,
        pointCount: Int,
        unpricedCount: Int,
        deltaStatus: AccountHistoryDeltaStatus,
        ignored: Int,
    ): String = buildString {
        append(if (hasPoints) NOTE_BASE else NOTE_EMPTY)
        if (hasPoints && pointCount == 1) append(' ').append(NOTE_SINGLE)
        if (unpricedCount > 0) append(' ').append(NOTE_UNPRICED_INSIDE)
        if (deltaStatus == AccountHistoryDeltaStatus.INCOMPLETE_UNPRICED) {
            append(' ').append(NOTE_UNPRICED_ENDPOINT)
        }
        if (ignored > 0) append(' ').append(NOTE_IGNORED)
    }
}
