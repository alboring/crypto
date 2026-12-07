"""Stage 3 factor library: point-in-time research features plus baseline scores.

Every factor uses only information observable at the decision stamp D+1 00:00 UTC:
no forward fill from the future, no centred windows, no cross-sectional leakage.

The baseline four-dimension scores are recomputed here from the same components
the frozen Kotlin engine uses (Mayer/SMA200, Wilder RSI daily+weekly, settled
funding, Fear and Greed) so that baseline and new models share one data path.
"""
from __future__ import annotations

import math

import numpy as np
import pandas as pd

from features import baseline as bl


def compute_factors(panel, btc_factors=None) -> pd.DataFrame:
    """Return a daily factor frame for one symbol (indexed by UTC day)."""
    d = panel.daily
    f = pd.DataFrame(index=d.index)
    close = d["close"].astype(float)
    high = d["high"].astype(float)
    low = d["low"].astype(float)
    volume = d["volume"].astype(float)

    # --- trend / valuation ---------------------------------------------------------
    f["sma200"] = close.rolling(200, min_periods=200).mean()
    f["sma50"] = close.rolling(50, min_periods=50).mean()
    f["sma50_over_sma200"] = f["sma50"] / f["sma200"] - 1.0
    f["mayer_multiple"] = close / f["sma200"]
    f["distance_sma200_pct"] = (close / f["sma200"] - 1.0) * 100.0
    f["sma200_slope_60d"] = f["sma200"] / f["sma200"].shift(60) - 1.0

    # --- momentum -------------------------------------------------------------------
    for n in (7, 30, 90, 180):
        f["mom_" + str(n) + "d"] = close / close.shift(n) - 1.0

    # --- drawdown -------------------------------------------------------------------
    f["drawdown_from_365d_high_pct"] = (
        close / close.rolling(365, min_periods=60).max() - 1.0) * 100.0
    f["drawdown_from_200d_high_pct"] = (
        close / close.rolling(200, min_periods=60).max() - 1.0) * 100.0

    # --- volatility ------------------------------------------------------------------
    logret = np.log(close / close.shift(1))
    f["vol_30d_annualized"] = logret.rolling(30, min_periods=20).std() * math.sqrt(365)
    f["vol_90d_annualized"] = logret.rolling(90, min_periods=60).std() * math.sqrt(365)
    f["vol_30d_pct_rank_2y"] = f["vol_30d_annualized"].rolling(730, min_periods=120).rank(pct=True)

    # --- RSI (baseline-compatible Wilder recursion) ----------------------------------
    closes = close.to_numpy(dtype=float)
    rsi_series = bl.wilder_rsi_series(list(closes))
    f["rsi_daily14"] = rsi_series

    # --- volume ---------------------------------------------------------------------
    vol_mean30 = volume.rolling(30, min_periods=20).mean()
    vol_std30 = volume.rolling(30, min_periods=20).std()
    f["volume_z_30d"] = (volume - vol_mean30) / vol_std30.replace(0, np.nan)
    f["volume_ratio_5_30"] = (volume.rolling(5, min_periods=3).mean()
                              / vol_mean30.replace(0, np.nan))

    # --- funding / sentiment (as-of joins already applied in the panel) --------------
    f["funding_rate"] = d["funding_rate"].astype(float)
    fmean = f["funding_rate"].rolling(90, min_periods=30).mean()
    fstd = f["funding_rate"].rolling(90, min_periods=30).std()
    f["funding_z_90d"] = (f["funding_rate"] - fmean) / fstd.replace(0, np.nan)
    f["funding_annualized_pct"] = f["funding_rate"] * 3 * 365 * 100.0
    f["fng_value"] = d["fng_value"].astype(float)
    f["fng_change_7d"] = f["fng_value"] - f["fng_value"].shift(7)

    # --- candle shape ----------------------------------------------------------------
    prev_close = close.shift(1)
    f["intraday_range_pct"] = (high - low) / prev_close * 100.0
    f["close_position_in_range"] = (close - low) / (high - low).replace(0, np.nan)
    f["up_day"] = (close > prev_close).astype(float)

    # --- baseline four-dimension scores ----------------------------------------------
    weekly_closes = panel.weekly["close"].to_numpy(dtype=float)
    weekly_rsi_series = bl.wilder_rsi_series(list(weekly_closes))
    week_idx = d["weekly_bar_index"].to_numpy()
    weekly_rsi_daily = np.full(len(d), np.nan)
    for i in range(len(d)):
        wi = week_idx[i]
        if wi >= 0:
            value = weekly_rsi_series[int(wi)]
            if value is not None:
                weekly_rsi_daily[i] = value
    f["rsi_weekly14"] = weekly_rsi_daily

    # The frozen Kotlin baseline averages ALL available closes while fewer than 200
    # bars exist (isPartialSma).  The strict 200-day SMA above stays NaN there so the
    # feature layer can gate on data quality; the baseline path below reproduces the
    # original partial behaviour exactly.
    sma200_baseline = close.rolling(200, min_periods=1).mean()
    mayer_series = (close / sma200_baseline).to_numpy(dtype=float)
    partial_flags = (close.rolling(200, min_periods=1).count() < 200).to_numpy()
    rsi_daily_arr = f["rsi_daily14"].to_numpy(dtype=float)
    funding_arr = f["funding_rate"].to_numpy(dtype=float)
    fng_arr = f["fng_value"].to_numpy(dtype=float)
    bottom_totals, top_totals = [], []
    for i in range(len(d)):
        fr = float(funding_arr[i]) if np.isfinite(funding_arr[i]) else 0.0
        fng_val = int(fng_arr[i]) if np.isfinite(fng_arr[i]) else None
        drsi = float(rsi_daily_arr[i]) if np.isfinite(rsi_daily_arr[i]) else None
        wrsi = float(weekly_rsi_daily[i]) if np.isfinite(weekly_rsi_daily[i]) else None
        ratio = float(mayer_series[i]) if np.isfinite(mayer_series[i]) else None
        b = (bl.score_mayer_bottom(ratio)
             + bl.score_rsi_bottom(drsi, wrsi)
             + bl.score_funding_bottom(fr)
             + bl.score_fng_bottom(fng_val))
        t = (bl.score_mayer_top(ratio, bool(partial_flags[i]))
             + bl.score_rsi_top(drsi, wrsi)
             + bl.score_funding_top(fr)
             + bl.score_fng_top(fng_val))
        bottom_totals.append(min(100, b))
        top_totals.append(min(100, t))
    f["baseline_bottom_score"] = bottom_totals
    f["baseline_top_score"] = top_totals
    f["baseline_bottom_zone"] = [bl.bottom_zone(int(s)) for s in bottom_totals]
    f["baseline_top_zone"] = [bl.top_zone(int(s)) for s in top_totals]

    # --- market regime (point-in-time) -----------------------------------------------
    bull = (close > f["sma200"]) & (f["sma200_slope_60d"] > 0)
    bear = (close < f["sma200"]) & (f["sma200_slope_60d"] < 0)
    f["trend_regime"] = np.where(bull, "bull", np.where(bear, "bear", "range"))
    vol_rank = f["vol_30d_pct_rank_2y"]
    f["vol_regime"] = np.where(vol_rank > 0.75, "high",
                               np.where(vol_rank < 0.25, "low", "normal"))
    f["market_regime"] = f["trend_regime"] + "_" + f["vol_regime"]

    # Regime v2: identical definitions to market_regime EXCEPT the volatility percentile
    # uses a 250-day trailing window instead of 730 days. The Android app only fetches
    # 250 daily candles, so v2 is the regime the live app can reproduce exactly.
    f["vol_30d_pct_rank_250d"] = f["vol_30d_annualized"].rolling(250, min_periods=120).rank(pct=True)
    f["vol_regime_v2"] = np.where(f["vol_30d_pct_rank_250d"] > 0.75, "high",
                                 np.where(f["vol_30d_pct_rank_250d"] < 0.25, "low", "normal"))
    f["market_regime_v2"] = f["trend_regime"] + "_" + f["vol_regime_v2"]

    # --- cross asset ------------------------------------------------------------------
    if btc_factors is not None:
        f["btc_mom_30d"] = btc_factors["mom_30d"].reindex(f.index)
        f["btc_mom_90d"] = btc_factors["mom_90d"].reindex(f.index)
        f["btc_vol_30d_annualized"] = btc_factors["vol_30d_annualized"].reindex(f.index)
        f["btc_trend_regime"] = btc_factors["trend_regime"].reindex(f.index)
    else:
        f["btc_mom_30d"] = f["mom_30d"]
        f["btc_mom_90d"] = f["mom_90d"]
        f["btc_vol_30d_annualized"] = f["vol_30d_annualized"]
        f["btc_trend_regime"] = f["trend_regime"]

    f["data_quality_ok"] = (f["sma200"].notna() & f["funding_rate"].notna()
                            & f["fng_value"].notna() & f["rsi_daily14"].notna())
    return f


def verify_against_reference(panel, factors: pd.DataFrame, sample: int = 25) -> dict:
    """Re-derive the baseline scores through the slow reference path and compare.

    This proves the vectorised factor path reproduces the frozen Kotlin logic.
    """
    d = panel.daily
    closes = list(d["close"].astype(float).to_numpy())
    weekly_closes = list(panel.weekly["close"].astype(float).to_numpy())
    week_idx = d["weekly_bar_index"].to_numpy()
    funding = list(factors["funding_rate"].to_numpy(dtype=float))
    fng = list(factors["fng_value"].to_numpy(dtype=float))
    idxs = np.linspace(0, len(d) - 1, num=min(sample, len(d)), dtype=int)
    mismatches = []
    checked = 0
    for i in idxs:
        i = int(i)
        wi = int(week_idx[i]) if week_idx[i] >= 0 else -1
        w_hist = list(weekly_closes[: wi + 1]) if wi >= 0 else []
        fng_val = int(fng[i]) if np.isfinite(fng[i]) else None
        fr = funding[i] if np.isfinite(funding[i]) else 0.0
        ref_b = bl.bottom_score(closes[: i + 1], w_hist, fr, fng_val)["total_score"]
        ref_t = bl.top_score(closes[: i + 1], w_hist, fr, fng_val)["total_score"]
        got_b = int(factors["baseline_bottom_score"].iloc[i])
        got_t = int(factors["baseline_top_score"].iloc[i])
        checked += 1
        if ref_b != got_b or ref_t != got_t:
            mismatches.append({"index": i, "date": str(d.index[i].date()),
                               "ref_bottom": ref_b, "vec_bottom": got_b,
                               "ref_top": ref_t, "vec_top": got_t})
    return {"checked_days": checked, "mismatches": mismatches,
            "status": "PASS" if not mismatches else "FAIL"}
