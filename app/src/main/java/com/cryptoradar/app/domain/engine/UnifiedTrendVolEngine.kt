package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.CapBindReason
import com.cryptoradar.app.domain.model.S1PlusCalculationOutput
import com.cryptoradar.app.domain.model.S1PlusPersistedState
import com.cryptoradar.app.domain.model.SigmaEffBasis
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * S1+ Unified Trend & Volatility Reference Engine (CryptoRadar App 2.1).
 *
 * Read-only, deterministic, spot-only long/flat reference sizing for assets that are
 * ALREADY held. It never feeds the four-dimension scores, never triggers notifications,
 * and never places orders.
 *
 * Mathematical specification (3.0 plan + Deep Evaluation P0/P1 fixes):
 *  1. Only closed UTC daily bars are used (`PitMarketNormalizer.filterClosedDailyBars`).
 *  2. `sigma_eff = max(RV30, 0.5*EWMA14 + 0.5*RS20)`. The old `sigma_floor` factor is
 *     removed because `min(1, ceiling/sigma_eff)` already absorbs it. RS20 is unbiased:
 *     negative daily terms are never clipped; only the 20-day window average must be > 0.
 *  3. Trend filter: EMA20/EMA60 with a +/-0.5% hysteresis band persisted per symbol.
 *     Macro filter: T = 1.0 when fast trend is up AND close > SMA200; T = 0.5 below
 *     SMA200 or when 60..199 closed bars exist; T = 0 when trend is down or < 60 bars.
 *  4. `targetVol` is a volatility CEILING (never levers up):
 *     `volRatio = min(1, ceiling / sigma_eff)`; `raw = T * volRatio`.
 *  5. Single explicit per-asset ceiling: strategic risk budget b_i
 *     (BTC 45% / ETH 35% / SOL 20% / custom 10%): `targetWeight = min(b_i, raw)`.
 *  6. Tail brake: a closed-day log return <= -3 * lagged daily sigma (the 30-day sigma
 *     computed BEFORE that bar, so today's crash cannot mask itself) blocks adds for
 *     exactly 48 hours. It keeps the cap and sets `noAddAllowed = true`; it never
 *     liquidates or zeroes the reference weight (Deep Eval P0-4).
 */
object UnifiedTrendVolEngine {

    const val ENGINE_VERSION = "S1_PLUS_V2_2"
    /** 2.1 state is compatible because the formulas are unchanged; unknown states are ignored. */
    val COMPATIBLE_STATE_VERSIONS = setOf("", "S1_PLUS_V2_1", ENGINE_VERSION)
    const val DEFAULT_TARGET_VOL = 0.40
    val SUPPORTED_TARGET_VOLS: List<Double> = listOf(0.10, 0.30, 0.40, 0.60)
    const val MIN_CLOSED_CANDLES = 60
    const val MACRO_SMA_PERIOD = 200
    const val HYSTERESIS_BAND = 0.005
    const val TAIL_BRAKE_Z = 3.0
    const val TAIL_BRAKE_COOLDOWN_DAYS = 2L
    const val DEFAULT_CUSTOM_RISK_BUDGET = 0.10
    private const val EMA_FAST_PERIOD = 20
    private const val EMA_SLOW_PERIOD = 60
    private const val VOL_WINDOW = 30
    private const val EWMA_PERIOD = 14
    private const val RS_WINDOW = 20
    private const val DAYS_PER_YEAR = 365.0

    /** Strategic risk budgets b_i; they are the only per-asset weight ceilings. */
    val RISK_BUDGETS: Map<String, Double> = mapOf(
        "BTC" to 0.45,
        "ETH" to 0.35,
        "SOL" to 0.20,
    )

    fun riskBudgetFor(rawSymbol: String): Double {
        val symbol = rawSymbol.trim().uppercase().substringBefore("-")
        return RISK_BUDGETS[symbol] ?: DEFAULT_CUSTOM_RISK_BUDGET
    }

    fun sanitizeTargetVolCeiling(raw: Double?): Double {
        val value = raw?.takeIf { it.isFinite() } ?: return DEFAULT_TARGET_VOL
        return SUPPORTED_TARGET_VOLS.minByOrNull { abs(it - value) } ?: DEFAULT_TARGET_VOL
    }

    fun calculate(
        symbol: String,
        candles: List<CandlePoint>,
        persistedState: S1PlusPersistedState = S1PlusPersistedState(),
        targetVol: Double = DEFAULT_TARGET_VOL,
        nowMillis: Long = System.currentTimeMillis(),
    ): S1PlusCalculationOutput? {
        // App 2.2 strict input validation: non-finite/non-positive prices, non-positive
        // timestamps or out-of-order/duplicate bars never produce a valid reference cap.
        if (candles.any { !it.close.isFinite() || it.close <= 0.0 || it.timestampMillis <= 0L }) return null
        for (i in 1 until candles.size) {
            if (candles[i].timestampMillis <= candles[i - 1].timestampMillis) return null
        }
        val closed = PitMarketNormalizer.filterClosedDailyBars(candles, nowMillis)
        if (closed.size < MIN_CLOSED_CANDLES) return null
        val compatibleState = persistedState.takeIf {
            it.engineVersion in COMPATIBLE_STATE_VERSIONS
        } ?: S1PlusPersistedState()

        val closes = closed.map { it.close }
        val ema20 = ema(closes, EMA_FAST_PERIOD) ?: return null
        val ema60 = ema(closes, EMA_SLOW_PERIOD) ?: return null
        if (ema60 <= 0.0 || !ema20.isFinite() || !ema60.isFinite()) return null

        val logReturns = computeLogReturns(closes) ?: return null
        val rv30 = annualizedSampleVolatility(logReturns.takeLast(VOL_WINDOW)) ?: return null
        if (rv30 <= 0.0 || !rv30.isFinite()) return null

        val ewma14 = annualizedEwmaVolatility(logReturns, EWMA_PERIOD)
        val rs20 = annualizedRogersSatchellVolatility(closed.takeLast(RS_WINDOW))
        val sigmaBasis: SigmaEffBasis
        val sigmaEff = when {
            rs20 != null && rs20 > 0.0 && ewma14 != null && ewma14 > 0.0 -> {
                sigmaBasis = SigmaEffBasis.HYBRID_RS20_EWMA14
                max(rv30, 0.5 * ewma14 + 0.5 * rs20)
            }
            rs20 != null && rs20 > 0.0 -> {
                sigmaBasis = SigmaEffBasis.RV30_WITH_RS20
                max(rv30, rs20)
            }
            ewma14 != null && ewma14 > 0.0 -> {
                sigmaBasis = SigmaEffBasis.RV30_WITH_EWMA14
                max(rv30, ewma14)
            }
            else -> {
                sigmaBasis = SigmaEffBasis.RV30_ONLY
                rv30
            }
        }
        if (!sigmaEff.isFinite() || sigmaEff <= 0.0) return null

        val emaDiffRatio = (ema20 - ema60) / ema60
        val inHysteresis = abs(emaDiffRatio) <= HYSTERESIS_BAND
        val trendUp = when {
            emaDiffRatio > HYSTERESIS_BAND -> true
            emaDiffRatio < -HYSTERESIS_BAND -> false
            else -> compatibleState.lastTrendUp ?: (emaDiffRatio > 0.0)
        }

        val macroSma200 = if (closes.size >= MACRO_SMA_PERIOD) {
            closes.takeLast(MACRO_SMA_PERIOD).average().takeIf { it.isFinite() && it > 0.0 }
        } else {
            null
        }
        val isAboveMacro = macroSma200 != null && closes.last() > macroSma200
        val trendMultiplier = when {
            !trendUp -> 0.0
            isAboveMacro -> 1.0
            else -> 0.5
        }

        val brakeUntil = detectLatestLaggedTailBrakeUntil(closed, logReturns)
        val persistedBrakeUntil = compatibleState.tailBrakeUntilMillis?.takeIf { it > nowMillis }
        val activeBrakeUntil = listOfNotNull(brakeUntil, persistedBrakeUntil)
            .filter { it > nowMillis }
            .maxOrNull()
        val tailBrakeActive = activeBrakeUntil != null

        val ceiling = sanitizeTargetVolCeiling(targetVol)
        val volRatio = min(1.0, ceiling / sigmaEff)
        val raw = trendMultiplier * volRatio
        val riskBudget = riskBudgetFor(symbol)
        val targetWeight = min(riskBudget, raw).coerceIn(0.0, 1.0)

        val bindReason = when {
            trendMultiplier <= 0.0 -> CapBindReason.TREND_DOWN
            trendMultiplier < 1.0 -> CapBindReason.TREND_HALF_BELOW_MACRO
            raw > riskBudget -> CapBindReason.RISK_BUDGET_CAP
            volRatio < 1.0 -> CapBindReason.VOL_CEILING
            tailBrakeActive -> CapBindReason.TAIL_BRAKE_NO_ADD
            else -> CapBindReason.FULL_CAP
        }

        val cap = TrendVolPositionCap(
            ema20 = ema20,
            ema60 = ema60,
            rv30 = rv30,
            trendUp = trendUp,
            targetWeight = targetWeight,
            sigmaEwma14 = ewma14,
            sigmaRs20 = rs20,
            sigmaEff = sigmaEff,
            sigmaBasis = sigmaBasis,
            stateEngineVersion = ENGINE_VERSION,
            emaDiffRatio = emaDiffRatio,
            inHysteresisBand = inHysteresis,
            macroSma200 = macroSma200,
            macroFactor = trendMultiplier,
            tailBrakeActive = tailBrakeActive,
            tailBrakeUntilMillis = activeBrakeUntil,
            noAddAllowed = tailBrakeActive,
            targetVolUsed = ceiling,
            riskBudgetApplied = riskBudget,
            capBindReason = bindReason,
            closedBarsUsed = closed.size,
            engineVersion = ENGINE_VERSION,
        )
        return S1PlusCalculationOutput(
            cap = cap,
            updatedState = S1PlusPersistedState(
                lastTrendUp = trendUp,
                tailBrakeUntilMillis = activeBrakeUntil,
                engineVersion = ENGINE_VERSION,
            ),
        )
    }

    /**
     * Evaluates the most recent [TAIL_BRAKE_COOLDOWN_DAYS] closed returns. For each one the
     * daily sigma comes strictly from the 30 returns BEFORE it, and only downside shocks
     * (`return <= -3 * laggedDailySigma`) trigger. The brake lasts until
     * `shockBarCloseTime + 2 days`, i.e. exactly 48 hours of closed-day cooling.
     */
    internal fun detectLatestLaggedTailBrakeUntil(
        closed: List<CandlePoint>,
        logReturns: List<Double>,
    ): Long? {
        if (logReturns.size <= VOL_WINDOW) return null
        val startReturnIdx = max(VOL_WINDOW, logReturns.size - TAIL_BRAKE_COOLDOWN_DAYS.toInt())
        var maxUntil: Long? = null
        for (retIdx in startReturnIdx until logReturns.size) {
            val priorReturns = logReturns.subList(retIdx - VOL_WINDOW, retIdx)
            val lagDailySigma = sampleDailyStd(priorReturns) ?: continue
            if (lagDailySigma <= 0.0 || !lagDailySigma.isFinite()) continue
            if (logReturns[retIdx] <= -TAIL_BRAKE_Z * lagDailySigma) {
                val barCloseMillis = closed[retIdx + 1].timestampMillis + PitMarketNormalizer.DAY_MILLIS
                val until = barCloseMillis + TAIL_BRAKE_COOLDOWN_DAYS * PitMarketNormalizer.DAY_MILLIS
                maxUntil = max(maxUntil ?: until, until)
            }
        }
        return maxUntil
    }

    private fun computeLogReturns(closes: List<Double>): List<Double>? {
        if (closes.size < 2) return null
        val returns = ArrayList<Double>(closes.size - 1)
        for (i in 1 until closes.size) {
            val prev = closes[i - 1]
            val curr = closes[i]
            if (prev <= 0.0 || curr <= 0.0) return null
            val r = ln(curr / prev)
            if (!r.isFinite()) return null
            returns.add(r)
        }
        return returns
    }

    internal fun annualizedSampleVolatility(returns: List<Double>): Double? {
        if (returns.size < VOL_WINDOW) return null
        val n = returns.size.toDouble()
        val mean = returns.average()
        val sampleVar = returns.sumOf { r ->
            val d = r - mean
            d * d
        } / (n - 1.0)
        if (!sampleVar.isFinite() || sampleVar <= 0.0) return null
        return sqrt(sampleVar * DAYS_PER_YEAR).takeIf { it.isFinite() }
    }

    internal fun annualizedEwmaVolatility(returns: List<Double>, period: Int): Double? {
        if (returns.size < period) return null
        val alpha = 2.0 / (period + 1.0)
        var variance = returns.take(period).sumOf { it * it } / period.toDouble()
        for (i in period until returns.size) {
            val r = returns[i]
            variance = (1.0 - alpha) * variance + alpha * r * r
        }
        if (!variance.isFinite() || variance <= 0.0) return null
        return sqrt(variance * DAYS_PER_YEAR).takeIf { it.isFinite() }
    }

    /**
     * Unbiased 20-day Rogers-Satchell estimator (P1-1): daily terms are summed as-is and
     * never clipped to zero; only the window average must be positive.
     */
    internal fun annualizedRogersSatchellVolatility(bars: List<CandlePoint>): Double? {
        if (bars.size < RS_WINDOW) return null
        if (!bars.all { it.hasValidOhlc() }) return null
        var sum = 0.0
        for (bar in bars) {
            val o = bar.open ?: return null
            val h = bar.high ?: return null
            val l = bar.low ?: return null
            val c = bar.close
            val term = ln(h / c) * ln(h / o) + ln(l / c) * ln(l / o)
            if (!term.isFinite()) return null
            sum += term
        }
        val meanVariance = sum / bars.size.toDouble()
        if (!meanVariance.isFinite() || meanVariance <= 0.0) return null
        return sqrt(meanVariance * DAYS_PER_YEAR).takeIf { it.isFinite() }
    }

    private fun sampleDailyStd(returns: List<Double>): Double? {
        if (returns.size < 2) return null
        val mean = returns.average()
        val variance = returns.sumOf { (it - mean) * (it - mean) } / (returns.size - 1).toDouble()
        if (!variance.isFinite() || variance <= 0.0) return null
        return sqrt(variance).takeIf { it.isFinite() && it > 0.0 }
    }

    private fun ema(values: List<Double>, period: Int): Double? {
        if (values.size < period) return null
        val k = 2.0 / (period + 1.0)
        var current = values.first()
        for (index in 1 until values.size) {
            current = values[index] * k + current * (1.0 - k)
        }
        return current.takeIf { it.isFinite() }
    }
}
