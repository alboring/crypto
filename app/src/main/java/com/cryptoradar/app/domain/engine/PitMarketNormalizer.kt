package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AssetLiquidityTier
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.FundingNormalizedDetail
import com.cryptoradar.app.domain.model.InstrumentMeta
import java.math.BigDecimal

/**
 * Point-in-Time (PIT) normalization helpers for L1 data integrity (CryptoRadar v2.1).
 */
object PitMarketNormalizer {

    const val DAY_MILLIS = 24L * 60L * 60L * 1_000L
    const val DEFAULT_FUNDING_INTERVAL_HOURS = 8
    private const val HOUR_MILLIS = 60L * 60L * 1_000L
    private const val DAYS_PER_YEAR = 365.0
    private val ALLOWED_SETTLEMENT_HOURS = listOf(1, 2, 4, 6, 8)
    private val TIER_1_SYMBOLS = setOf("BTC", "ETH")
    private val TIER_2_SYMBOLS = setOf(
        "SOL", "XRP", "BNB", "DOGE", "ADA", "AVAX", "LINK", "TON", "SUI", "LTC", "DOT", "TRX",
    )

    fun inferLiquidityTier(symbol: String): AssetLiquidityTier {
        val clean = symbol.trim().uppercase().substringBefore("-")
        return when {
            clean in TIER_1_SYMBOLS -> AssetLiquidityTier.TIER_1_CORE
            clean in TIER_2_SYMBOLS -> AssetLiquidityTier.TIER_2_MAJOR
            else -> AssetLiquidityTier.TIER_3_ALT
        }
    }

    /**
     * Normalizes an OKX funding reading into actual settlement interval `{1, 2, 4, 6, 8}h`
     * and annualized rate `r * (24 / deltaH) * 365`.
     */
    fun normalizeFunding(
        periodRate: Double,
        fundingTimeMillis: Long?,
        nextFundingTimeMillis: Long?,
        isFallbackZero: Boolean,
    ): FundingNormalizedDetail {
        val safeRate = if (periodRate.isFinite()) periodRate else 0.0
        val intervalHours = inferFundingIntervalHours(fundingTimeMillis, nextFundingTimeMillis)
        val annualized = if (isFallbackZero) {
            0.0
        } else {
            safeRate * (24.0 / intervalHours.toDouble()) * DAYS_PER_YEAR
        }
        return FundingNormalizedDetail(
            periodRate = if (isFallbackZero) 0.0 else safeRate,
            intervalHours = intervalHours,
            annualizedRate = annualized,
            isFallbackZero = isFallbackZero,
        )
    }

    fun inferFundingIntervalHours(
        fundingTimeMillis: Long?,
        nextFundingTimeMillis: Long?,
    ): Int {
        if (fundingTimeMillis == null || nextFundingTimeMillis == null) {
            return DEFAULT_FUNDING_INTERVAL_HOURS
        }
        val diffMillis = nextFundingTimeMillis - fundingTimeMillis
        if (diffMillis <= 0L) return DEFAULT_FUNDING_INTERVAL_HOURS
        val rawHours = ((diffMillis + HOUR_MILLIS / 2L) / HOUR_MILLIS).toInt()
        if (rawHours in ALLOWED_SETTLEMENT_HOURS) return rawHours
        if (rawHours !in 1..12) return DEFAULT_FUNDING_INTERVAL_HOURS
        return ALLOWED_SETTLEMENT_HOURS.minByOrNull { kotlin.math.abs(it - rawHours) }
            ?: DEFAULT_FUNDING_INTERVAL_HOURS
    }

    /**
     * Filters daily bars strictly to confirmed closed bars with positive finite prices.
     * Enforces `timestampMillis + DAY_MILLIS <= nowMillis` even if exchange confirm flag
     * says `"1"`, and respects `isConfirmedClosed == false` unconditionally.
     */
    fun filterClosedDailyBars(
        candles: List<CandlePoint>,
        nowMillis: Long,
    ): List<CandlePoint> {
        if (candles.isEmpty()) return emptyList()
        return candles
            .asSequence()
            .filter { bar ->
                bar.timestampMillis > 0L &&
                    bar.close.isFinite() &&
                    bar.close > 0.0 &&
                    bar.timestampMillis + DAY_MILLIS <= nowMillis &&
                    bar.isConfirmedClosed != false
            }
            .distinctBy { it.timestampMillis }
            .sortedBy { it.timestampMillis }
            .toList()
    }

    fun areDailyBarsUtcAligned(candles: List<CandlePoint>): Boolean {
        if (candles.isEmpty()) return true
        return candles.all { it.timestampMillis % DAY_MILLIS == 0L }
    }

    fun buildInstrumentMeta(
        instId: String,
        symbol: String,
        tickSz: String?,
        lotSz: String?,
        minSz: String?,
        listTime: String?,
    ): InstrumentMeta = InstrumentMeta(
        instId = instId,
        symbol = symbol,
        tickSz = sanitizePositiveDecimalStep(tickSz),
        lotSz = sanitizePositiveDecimalStep(lotSz),
        minSz = sanitizePositiveDecimalStep(minSz),
        listTimeMillis = listTime?.trim()?.toLongOrNull()?.takeIf { it > 0L },
        liquidityTier = inferLiquidityTier(symbol),
    )

    internal fun sanitizePositiveDecimalStep(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val decimal = trimmed.toBigDecimalOrNull() ?: return null
        if (decimal.compareTo(BigDecimal.ZERO) <= 0) return null
        return decimal.stripTrailingZeros().toPlainString()
    }
}
