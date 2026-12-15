package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountAsset
import com.cryptoradar.app.domain.model.AccountSection
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.SpotPriceQuote
import com.cryptoradar.app.domain.model.ValuationCompleteness
import com.cryptoradar.app.domain.model.ValuationStatus
import kotlin.math.abs

/**
 * App 2.3 account valuation:
 *  - quantity comes from the exchange balance, price from the public market source;
 *  - stablecoins are not assumed to equal 1 USDT;
 *  - missing, invalid or stale prices keep quantity and mark UNPRICED (never value 0);
 *  - trading and funding balances of the same coin are aggregated once.
 */
object AccountValuationEngine {

    const val PRICE_STALE_MILLIS = 45_000L
    private const val FUTURE_TOLERANCE_MILLIS = 60_000L

    fun valuate(
        raw: RawAccountSnapshot?,
        quotes: Map<String, SpotPriceQuote>,
        nowMillis: Long,
        maxPriceAgeMillis: Long = PRICE_STALE_MILLIS,
    ): AccountSnapshot? {
        if (raw == null) return null
        val grouped = raw.entries
            .filter { it.asset.isNotBlank() && it.quantity.isFinite() && it.quantity >= 0.0 }
            .groupBy { it.asset.trim().uppercase(java.util.Locale.US) }
        val assets = grouped.map { (symbol, entries) ->
            val quantity = entries.sumOf { it.quantity }
            val available = entries.sumOf { it.available }
            val frozen = entries.sumOf { it.frozen }
            val liability = entries.sumOf { it.liability }
            val sections: Set<AccountSection> = entries.map { it.section }.toSet()
            val quote = quotes[symbol]
            val priceValid = quote != null && quote.priceUsdt.isFinite() && quote.priceUsdt > 0.0
            val priceFresh = priceValid && quote!!.timestampMillis > 0L &&
                quote.timestampMillis <= nowMillis + FUTURE_TOLERANCE_MILLIS &&
                abs(nowMillis - quote.timestampMillis) <= maxPriceAgeMillis
            val priceStale = priceValid && !priceFresh &&
                (quote.timestampMillis <= 0L || abs(nowMillis - quote.timestampMillis) > maxPriceAgeMillis)
            val priced = priceValid && priceFresh
            AccountAsset(
                symbol = symbol,
                sections = sections,
                quantity = quantity,
                available = available,
                frozen = frozen,
                liability = liability,
                priceUsdt = if (priceValid) quote!!.priceUsdt else null,
                valueUsdt = if (priced) quantity * quote!!.priceUsdt else null,
                priceAtMillis = quote?.timestampMillis?.takeIf { it > 0L },
                priceSource = quote?.source,
                valuationStatus = if (priced) ValuationStatus.PRICED else ValuationStatus.UNPRICED,
                balanceAtMillis = entries.maxOfOrNull { it.updatedAtMillis } ?: raw.sourceTimeMillis,
                note = when {
                    !priceValid -> "无可用 USDT 现货价格，保留数量不计入估值"
                    priceStale -> "公开价格陈旧，保留数量不计入估值"
                    quote!!.timestampMillis > nowMillis + FUTURE_TOLERANCE_MILLIS -> "价格时间异常，保留数量不计入估值"
                    else -> if (liability > 1e-12) "含负债 ${liability}（未纳入本版组合模型）" else null
                },
            )
        }.sortedWith(
            compareByDescending<AccountAsset> { it.valueUsdt ?: -1.0 }
                .thenByDescending { it.quantity }
                .thenBy { it.symbol },
        )
        val pricedEquity = assets.sumOf { it.valueUsdt ?: 0.0 }
        val unpricedCount = assets.count { it.valuationStatus == ValuationStatus.UNPRICED }
        val completeness = when {
            assets.isEmpty() -> ValuationCompleteness.EMPTY
            unpricedCount > 0 -> ValuationCompleteness.PARTIAL_UNPRICED
            else -> ValuationCompleteness.COMPLETE
        }
        return AccountSnapshot(
            exchange = raw.exchange,
            alias = raw.alias,
            accountType = raw.accountType,
            assets = assets,
            pricedEquityUsdt = pricedEquity,
            unpricedAssetCount = unpricedCount,
            completeness = completeness,
            sourceTimeMillis = raw.sourceTimeMillis,
            receivedAtMillis = raw.receivedAtMillis,
            hasExcludedParts = raw.hasExcludedParts,
            excludedNote = raw.excludedNote,
            balancesComplete = raw.balancesComplete,
        )
    }
}
