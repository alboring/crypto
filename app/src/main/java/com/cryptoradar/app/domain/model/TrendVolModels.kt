package com.cryptoradar.app.domain.model

/**
 * S1_EMA reference position cap (App 0.6).
 *
 * A read-only position-sizing reference derived from the research probe
 * `CryptoRadar_2.0/REPORTS/audit/simple_trend_vol_plateau.md`:
 *
 *   EMA20 <= EMA60 -> target weight 0 (trend weak)
 *   EMA20 >  EMA60 -> target weight = min(1.0, 0.40 / RV_30)
 *
 * It describes how much of an asset that is ALREADY held the reference rule
 * would allow. It is never an entry signal, it is not part of the four
 * dimension score, and it never triggers a notification.
 */
data class TrendVolPositionCap(
    /** EMA over the last 20 closed daily bars. */
    val ema20: Double,
    /** EMA over the last 60 closed daily bars. */
    val ema60: Double,
    /** Annualized realized volatility over the last 30 closed daily log returns. */
    val rv30: Double,
    /** True when EMA20 > EMA60 (trend intact). */
    val trendUp: Boolean,
    /** Reference position cap in [0, 1]; 0 while the trend is weak. */
    val targetWeight: Double,
)
