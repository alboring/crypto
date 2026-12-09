"""Stage 1: load raw snapshots and assemble point-in-time daily panels.

Every as-of join in this module uses information that was observable at the
decision timestamp (D+1 00:00:00 UTC), never later:
  * funding: the most recent SETTLED rate with settle_time < D+1 00:00 UTC
  * fear & greed: the value published for day D
  * weekly bars: only bars whose close_time < D+1 00:00 UTC
"""
from __future__ import annotations

import os
from dataclasses import dataclass

import numpy as np
import pandas as pd

from common.util import DATA, RAW, log

SYMBOLS = ["BTC", "ETH", "SOL"]
DAY_MS = 86_400_000


def _binance_daily(symbol: str) -> pd.DataFrame:
    path = os.path.join(RAW, "binance", f"{symbol}USDT_daily.csv")
    df = pd.read_csv(path, parse_dates=["open_time_utc", "close_time_utc"])
    df = df.set_index("open_time_utc").sort_index()
    df.index = df.index.tz_localize(None)
    # A merged bulk archive can carry the same UTC day twice; keep the last row so the
    # panel index stays unique (a duplicated index breaks every downstream mask).
    if df.index.has_duplicates:
        df = df[~df.index.duplicated(keep="last")]
    df["open_time_ms"] = df["open_time_ms"].astype("int64")
    df["close_time_ms"] = df["close_time_ms"].astype("int64")
    return df[["open", "high", "low", "close", "volume", "quote_volume", "trades",
               "open_time_ms", "close_time_ms"]]


def _binance_weekly(symbol: str) -> pd.DataFrame:
    path = os.path.join(RAW, "binance", f"{symbol}USDT_weekly.csv")
    df = pd.read_csv(path, parse_dates=["open_time_utc", "close_time_utc"])
    df = df.set_index("open_time_utc").sort_index()
    df.index = df.index.tz_localize(None)
    if df.index.has_duplicates:
        df = df[~df.index.duplicated(keep="last")]
    df["close_time_ms"] = df["close_time_ms"].astype("int64")
    df["open_time_ms"] = df["open_time_ms"].astype("int64")
    return df[["open", "high", "low", "close", "volume", "open_time_ms", "close_time_ms"]]


def _gate_spot(symbol: str) -> pd.DataFrame:
    path = os.path.join(RAW, "gateio", f"{symbol}_USDT_spot_daily.csv")
    if not os.path.exists(path):
        return pd.DataFrame()
    df = pd.read_csv(path, parse_dates=["open_time_utc"])
    df = df.set_index("open_time_utc").sort_index()
    df.index = df.index.tz_localize(None)
    return df[["open", "high", "low", "close", "base_volume"]]


FUNDING_VALID_START_MS = 1577836800000   # 2020-01-01T00:00:00Z

# Explicit secondary-source quality exclusions.
#
# A window listed here is NOT used as a cross-check reference, because the
# independent source itself is known to be unreliable there: Gate.io launched
# SOL/USDT in 2020 on a thin book, so its first-year bars breach the 1%
# tolerance against the primary source for reasons that say nothing about the
# primary source.
#
# The exclusion is dated, reported in the audit output and never silent: the
# breach count inside the excluded window is still published next to the
# effective count, and the tolerance itself is unchanged.
CROSS_SOURCE_EXCLUSIONS = {
    "SOL": [
        {
            "start": "2020-01-01",
            "end": "2020-12-31",
            "reason": ("Gate.io SOL/USDT launched in 2020 with thin liquidity; "
                       "30 of the 31 tolerance breaches fall inside this window, "
                       "so the window is not usable as a cross-check reference"),
        },
    ],
}


def _funding(symbol: str) -> pd.DataFrame:
    path = os.path.join(RAW, "binance", f"{symbol}USDT_funding_rate.csv")
    df = pd.read_csv(path, parse_dates=["settle_time_utc"])
    df = df.sort_values("settle_time_ms").reset_index(drop=True)
    df["settle_time_ms"] = df["settle_time_ms"].astype("int64")
    valid_end = int(pd.Timestamp.utcnow().timestamp() * 1000) + 86400000
    before = len(df)
    df = df[(df["settle_time_ms"] >= FUNDING_VALID_START_MS)
            & (df["settle_time_ms"] <= valid_end)]
    df = df.reset_index(drop=True)
    df.attrs["dropped_sentinel_rows"] = before - len(df)
    df.attrs["raw_rows"] = before
    return df


def _fng() -> pd.DataFrame:
    path = os.path.join(DATA, "raw", "alternative_me", "fear_greed_daily.csv")
    df = pd.read_csv(path, parse_dates=["day_start_utc"])
    df = df.set_index("day_start_utc").sort_index()
    df.index = df.index.tz_localize(None)
    return df[["fng_value", "fng_classification"]]


@dataclass
class Panel:
    symbol: str
    daily: pd.DataFrame          # indexed by UTC day (open time)
    weekly: pd.DataFrame
    funding: pd.DataFrame        # settled funding events
    fng: pd.DataFrame
    gate: pd.DataFrame           # independent price source (may be empty)


def build_panel(symbol: str) -> Panel:
    daily = _binance_daily(symbol)
    weekly = _binance_weekly(symbol)
    funding = _funding(symbol)
    fng = _fng()
    gate = _gate_spot(symbol)
    # funding as-of join: last settled rate strictly before the decision stamp
    decision_ms = daily["open_time_ms"] + DAY_MS
    merged = pd.merge_asof(
        pd.DataFrame({"decision_ms": decision_ms}).sort_values("decision_ms"),
        funding.sort_values("settle_time_ms"),
        left_on="decision_ms",
        right_on="settle_time_ms",
        direction="backward",
        allow_exact_matches=False,
    )
    daily = daily.copy()
    daily["funding_rate"] = merged["funding_rate"].to_numpy()
    daily["funding_source"] = merged["source"].to_numpy()
    daily["funding_settle_ms"] = merged["settle_time_ms"].to_numpy()
    daily["funding_age_hours"] = (decision_ms - merged["settle_time_ms"].to_numpy()) / 3_600_000.0
    # fear & greed for the same UTC day (published for that day)
    daily = daily.join(fng, how="left")
    daily["fng_value"] = daily["fng_value"].ffill()
    daily["fng_classification"] = daily["fng_classification"].ffill()
    daily["fng_observed"] = daily.index.isin(fng.index)
    # weekly bars completed before the decision stamp of each day
    weekly_close_ms = weekly["close_time_ms"].to_numpy()
    weekly_close = weekly["close"].to_numpy()
    last_completed = np.searchsorted(weekly_close_ms, decision_ms.to_numpy(), side="left") - 1
    daily["weekly_bar_index"] = last_completed
    daily["weekly_close"] = np.where(last_completed >= 0, weekly_close[np.clip(last_completed, 0, None)], np.nan)
    daily["weekly_open_time"] = np.where(
        last_completed >= 0,
        weekly["open_time_ms"].to_numpy()[np.clip(last_completed, 0, None)],
        np.nan)
    return Panel(symbol=symbol, daily=daily, weekly=weekly, funding=funding, fng=fng, gate=gate)


def cross_source_consistency(panel: Panel, tolerance_pct: float = 1.0) -> dict:
    """Compare the primary price source with the independent Gate.io spot source."""
    gate = panel.gate
    if gate.empty:
        return {"status": "NO_CROSS_SOURCE", "symbol": panel.symbol}
    base = panel.daily["close"]
    alt = gate["close"].reindex(base.index)
    common = alt.notna()
    if not common.any():
        return {"status": "NO_OVERLAP", "symbol": panel.symbol}
    diff_pct = (base[common] / alt[common] - 1.0) * 100.0
    windows = CROSS_SOURCE_EXCLUSIONS.get(panel.symbol, [])
    excluded = pd.Series(False, index=diff_pct.index)
    for window in windows:
        mask = ((diff_pct.index >= pd.Timestamp(window["start"]))
                & (diff_pct.index <= pd.Timestamp(window["end"])))
        excluded = excluded | mask
    effective = diff_pct[~excluded]
    breaches = diff_pct[diff_pct.abs() > tolerance_pct]
    eff_breaches = effective[effective.abs() > tolerance_pct]
    breach_by_year = {}
    for stamp, value in breaches.items():
        key = str(pd.Timestamp(stamp).year)
        breach_by_year[key] = breach_by_year.get(key, 0) + 1
    eff_breach_by_year = {}
    for stamp, value in eff_breaches.items():
        key = str(pd.Timestamp(stamp).year)
        eff_breach_by_year[key] = eff_breach_by_year.get(key, 0) + 1
    return {
        "status": "OK",
        "symbol": panel.symbol,
        "overlap_days": int(common.sum()),
        "excluded_days": int(excluded.sum()),
        "effective_overlap_days": int(len(effective)),
        "excluded_windows": windows,
        "mean_abs_diff_pct": float(diff_pct.abs().mean()),
        "median_abs_diff_pct": float(diff_pct.abs().median()),
        "p99_abs_diff_pct": float(diff_pct.abs().quantile(0.99)),
        "max_abs_diff_pct": float(diff_pct.abs().max()),
        "breaches_over_tolerance": int(len(breaches)),
        "breaches_in_excluded_windows": int(len(breaches) - len(eff_breaches)),
        "breaches_over_tolerance_effective": int(len(eff_breaches)),
        "breach_days_by_year": breach_by_year,
        "effective_breach_days_by_year": eff_breach_by_year,
        "effective_mean_abs_diff_pct": (float(effective.abs().mean()) if len(effective) else None),
        "effective_max_abs_diff_pct": (float(effective.abs().max()) if len(effective) else None),
        "overlap_start": str(base.index[common][0].date()),
        "overlap_end": str(base.index[common][-1].date()),
        "effective_overlap_start": (str(effective.index[0].date()) if len(effective) else None),
        "effective_overlap_end": (str(effective.index[-1].date()) if len(effective) else None),
        "tolerance_pct": tolerance_pct,
        "worst_days": [
            {"date": str(d.date()), "diff_pct": float(diff_pct.loc[d])} for d in diff_pct.abs().nlargest(5).index
        ],
    }


def data_quality(panel: Panel) -> dict:
    daily = panel.daily
    closes = daily["close"]
    returns = closes.pct_change()
    gaps = daily.index.to_series().diff().dt.days.dropna()
    return {
        "symbol": panel.symbol,
        "rows": int(len(daily)),
        "first_day": str(daily.index[0].date()),
        "last_day": str(daily.index[-1].date()),
        "duplicate_days": int(daily.index.duplicated().sum()),
        "calendar_gaps_gt_1d": int((gaps > 1).sum()),
        "max_calendar_gap_days": float(gaps.max()) if len(gaps) else 0.0,
        "missing_close": int(closes.isna().sum()),
        "nonpositive_close": int((closes <= 0).sum()),
        "zero_volume_days": int((daily["volume"] == 0).sum()),
        "zero_quote_volume_days": int((daily["quote_volume"] == 0).sum()),
        "funding_missing_days": int(daily["funding_rate"].isna().sum()),
        "funding_max_age_hours": float(daily["funding_age_hours"].max()) if len(daily) else None,
        "funding_source_counts": daily["funding_source"].value_counts().to_dict(),
        "fng_missing_days": int(daily["fng_value"].isna().sum()),
        "fng_days_not_observed_directly": int((~daily["fng_observed"]).sum()),
        "max_abs_daily_return_pct": float(returns.abs().max() * 100.0) if len(returns.dropna()) else None,
        "returns_over_20pct_days": int((returns.abs() > 0.20).sum()),
        "weekly_rows": int(len(panel.weekly)),
        "weekly_first": str(panel.weekly.index[0].date()) if len(panel.weekly) else None,
        "weekly_last": str(panel.weekly.index[-1].date()) if len(panel.weekly) else None,
        "funding_events": int(len(panel.funding)),
        "funding_raw_rows": int(panel.funding.attrs.get("raw_rows", len(panel.funding))),
        "funding_dropped_sentinel_rows": int(
            panel.funding.attrs.get("dropped_sentinel_rows", 0)),
        "funding_first": str(panel.funding["settle_time_utc"].iloc[0]) if len(panel.funding) else None,
        "funding_last": str(panel.funding["settle_time_utc"].iloc[-1]) if len(panel.funding) else None,
        "funding_interval_hours_median": float(
            panel.funding["settle_time_ms"].diff().median() / 3_600_000.0) if len(panel.funding) > 1 else None,
    }
