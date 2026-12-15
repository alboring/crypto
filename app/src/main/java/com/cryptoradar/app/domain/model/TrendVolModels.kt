package com.cryptoradar.app.domain.model

/** Why the S1+ reference position cap was bound; shown next to the cap for auditability. */
/** Which degradation branch produced `sigmaEff` (never mislabel RV30-only as hybrid). */
enum class SigmaEffBasis(val label: String) {
    HYBRID_RS20_EWMA14("混合波动率：max(RV30, 0.5×EWMA14 + 0.5×RS20)"),
    RV30_WITH_RS20("降级分支：max(RV30, RS20)（EWMA14 不可用）"),
    RV30_WITH_EWMA14("降级分支：max(RV30, EWMA14)（RS20 不可用）"),
    RV30_ONLY("降级分支：仅 RV30（RS20 与 EWMA14 均不可用）"),
}

enum class CapBindReason(val label: String) {
    /** EMA20 below EMA60 or fewer than 60 closed UTC daily bars. */
    TREND_DOWN("均线空头 / 样本不足(60根)"),
    /** Fast trend is up but price is below SMA200 or 200D history is not yet available. */
    TREND_HALF_BELOW_MACRO("200D均线下方 / 不足200根减半"),
    /** `targetVolCeiling / sigmaEff` capped the exposure below the risk budget. */
    VOL_CEILING("波动率上限压顶"),
    /** The strategic risk budget (BTC 45% / ETH 35% / SOL 20% / 自定义 10%) capped exposure. */
    RISK_BUDGET_CAP("风险预算上限生效"),
    /** Tail brake is active: cap itself is kept but no add is allowed. */
    TAIL_BRAKE_NO_ADD("3σ尾部刹车：禁止加仓"),
    /** No ceiling bound; full reference cap stands. */
    FULL_CAP("趋势与波动率满配参考"),
}

/**
 * Persisted S1+ hysteresis / tail-brake state for one symbol.
 *
 * Persisting this off-device memory is required: if the app restarts while the
 * EMA spread sits inside the +/-0.5% hysteresis band, losing `lastTrendUp`
 * would restart the state machine from the wrong side and produce a spurious
 * rebalance signal.
 */
data class S1PlusPersistedState(
    val lastTrendUp: Boolean? = null,
    /** Epoch millis at which the 48-hour tail-brake cooldown expires. */
    val tailBrakeUntilMillis: Long? = null,
    /** App 2.2: state producer version. Unknown future versions are ignored, not reinterpreted. */
    val engineVersion: String = "",
)

/**
 * Read-only S1+ reference position cap (App 2.1, upgraded from S1_EMA).
 *
 * Semantics fixed by the 3.0 deep evaluation:
 *  - `targetVolUsed` is a volatility **ceiling**, never a target that can lever up:
 *    `volRatio = min(1, ceiling / sigmaEff)` only shrinks exposure.
 *  - `sigmaEff = max(RV30, 0.5*EWMA14 + 0.5*RS20)`; there is no hidden `sigma_floor`
 *    that would be absorbed by `min(1, ...)`.
 *  - The risk budget `b_i` (BTC 45% / ETH 35% / SOL 20% / custom 10%) is the single
 *    explicit per-asset ceiling. No second "single-asset cap" is claimed.
 *  - A tail brake never liquidates: it keeps the cap and sets [noAddAllowed] so the
 *    user can hold or trim but must not add.
 *  - Derived strictly from closed UTC daily bars (zero live-tick lookahead), and it is
 *    a sizing reference for an asset that is ALREADY held: never an entry signal,
 *    never feeds BottomScoreCalculator / TopScoreCalculator, never triggers alerts.
 */
data class TrendVolPositionCap(
    /** EMA over the closed daily bars (seeded with the first close). */
    val ema20: Double,
    val ema60: Double,
    /** Annualized realized volatility over the last 30 closed daily log returns. */
    val rv30: Double,
    /** True when the fast trend filter is active after the +/-0.5% hysteresis band. */
    val trendUp: Boolean,
    /** Final S1+ reference cap in [0, 1]; 0 while trend is weak. */
    val targetWeight: Double,
    /** 14-day EWMA annualized volatility (RiskMetrics-style span EWMA). */
    val sigmaEwma14: Double? = null,
    /** 20-day unbiased Rogers-Satchell annualized volatility (no per-day clipping). */
    val sigmaRs20: Double? = null,
    /** Effective conservative volatility `max(RV30, 0.5*EWMA14 + 0.5*RS20)`. */
    val sigmaEff: Double = rv30,
    /** App 2.2: exact branch actually used for [sigmaEff]. */
    val sigmaBasis: SigmaEffBasis = SigmaEffBasis.RV30_ONLY,
    /** App 2.2: state schema engine version that produced this cap. */
    val stateEngineVersion: String = "S1_PLUS_V2_2",
    /** Signed EMA distance `(ema20 - ema60) / ema60`. */
    val emaDiffRatio: Double = if (ema60 > 0.0) (ema20 - ema60) / ema60 else 0.0,
    /** True when EMA spread sits inside the +/-0.5% hysteresis band. */
    val inHysteresisBand: Boolean = false,
    /** Closed-bar 200D SMA when >= 200 closed daily bars are available. */
    val macroSma200: Double? = null,
    /** 1.0 when fast trend is up and close > SMA200; 0.5 below SMA200 or <200 bars; 0 if trend down. */
    val macroFactor: Double = 1.0,
    /** True while the 48-hour lagged 3-sigma tail brake is active. */
    val tailBrakeActive: Boolean = false,
    /** Epoch millis when the 48-hour tail brake expires, if active. */
    val tailBrakeUntilMillis: Long? = null,
    /** Tail brake blocks new adds; it never forces liquidation or zeroes the cap. */
    val noAddAllowed: Boolean = tailBrakeActive,
    /** Volatility ceiling used by the engine (default 0.40, optional 0.10 / 0.30 / 0.60). */
    val targetVolUsed: Double = 0.40,
    /** Strategic risk budget `b_i` applied to this symbol before portfolio aggregation. */
    val riskBudgetApplied: Double = 0.10,
    val capBindReason: CapBindReason = if (trendUp) CapBindReason.VOL_CEILING else CapBindReason.TREND_DOWN,
    val closedBarsUsed: Int = 0,
    val engineVersion: String = "S1_PLUS_V2_2",
)

data class S1PlusCalculationOutput(
    val cap: TrendVolPositionCap,
    val updatedState: S1PlusPersistedState,
)
