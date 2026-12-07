# Regime gate with evidence tiers (amendment A-05) and point-in-time statistics.

# Audit fix LEAK-01: a trading decision may only use gate statistics that were
# computable at the decision time. Two gate flavours exist:

#   * load_gate / lookup   - descriptive only. Reads a pre-computed table that
#                             covers the whole research window. It is used by the
#                             research report and by the audit comparison, never
#                             for a trading decision.
#   * PointInTimeGate      - the decision-layer gate. It rebuilds the statistics
#                             from samples whose label exit date is on or before
#                             the decision day, so no future label or return can
#                             enter a decision.
# 
# Tier thresholds are unchanged from amendment A-05.
from __future__ import annotations

import os
from typing import Optional

import numpy as np
import pandas as pd

STRONG_N_EFF = 12.0
MODERATE_N_EFF = 8.0
WEAK_N_EFF = 5.0
STRONG_EDGE = 0.0
MODERATE_EDGE = 0.08
WEAK_EDGE = 0.0
MIN_TARGET_WEIGHT = 0.15
MIN_TARGET_WEIGHT_MODERATE = 0.08
MAX_LAG = 90

BOTTOM_BUCKETS = [
    {"id": "score<50", "lo": 0, "hi": 49},
    {"id": "score 50-74", "lo": 50, "hi": 74},
    {"id": "score>=75", "lo": 75, "hi": 100},
]


def bucket_for_score(score: Optional[float], buckets=None) -> Optional[str]:
    if score is None or pd.isna(score):
        return None
    for entry in (buckets or BOTTOM_BUCKETS):
        if entry["lo"] <= float(score) <= entry["hi"]:
            return entry["id"]
    return None


def wilson_interval(k, n, z=1.96):
    if n <= 0:
        return (None, None)
    p = k / n
    denom = 1.0 + z * z / n
    centre = (p + z * z / (2 * n)) / denom
    margin = z * np.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / denom
    return (float(max(0.0, centre - margin)), float(min(1.0, centre + margin)))


def effective_events(flags, max_lag: int = MAX_LAG) -> float:
    # Bartlett-weighted effective sample size for a binary indicator series.
    s = np.asarray([f for f in flags], dtype=float)
    n = len(s)
    if n < 10:
        return float(n)
    x = s - s.mean()
    denom = float(np.dot(x, x))
    if denom <= 0:
        return float(n)
    k_max = min(max_lag, n - 2)
    rho_sum = 0.0
    for k in range(1, k_max + 1):
        rho = float(np.dot(x[:-k], x[k:]) / denom)
        rho_sum += (1.0 - k / (k_max + 1.0)) * rho
    return float(min(float(n), max(1.0, n / (1.0 + 2.0 * rho_sum))))


def tier_of(rate, ci_lo, base_rate, n_eff):
    if rate is None or base_rate is None or ci_lo is None:
        return "INACTIVE"
    edge = float(rate) - float(base_rate)
    if n_eff >= STRONG_N_EFF and float(ci_lo) > float(base_rate) and edge > STRONG_EDGE:
        return "STRONG"
    if n_eff >= MODERATE_N_EFF and edge >= MODERATE_EDGE:
        return "MODERATE"
    if n_eff >= WEAK_N_EFF and edge > WEAK_EDGE:
        return "WEAK"
    return "INACTIVE"


def _cell_stats(sub: pd.DataFrame):
    n = int(len(sub))
    if n == 0:
        return {"rate": None, "ci_lo": None, "ci_hi": None, "n_eff": 0.0, "n": 0,
                "base_rate": None, "edge": None, "tier": "INACTIVE"}
    positive = int((sub["y"] > 0.5).sum())
    rate = positive / n
    lo, hi = wilson_interval(positive, n)
    n_eff = effective_events((sub["y"] > 0.5).to_numpy())
    return {"rate": rate, "ci_lo": lo, "ci_hi": hi, "n_eff": n_eff, "n": n,
            "base_rate": None, "edge": None, "tier": "INACTIVE"}


class PointInTimeGate:
    # Decision-layer gate. Statistics are rebuilt from the samples that were
    # already observable at the rebuild date and never from later samples.

    REBUILD_DAYS = 7

    def __init__(self, records: pd.DataFrame, rebuild_days: int = REBUILD_DAYS):
        self.records = records
        self.rebuild_days = int(rebuild_days)
        self._groups = {}
        self._tables = {}
        self._as_of = {}
        if len(records):
            self._groups = dict(list(records.groupby(["symbol", "horizon", "regime", "bucket"],
                                                     sort=False)))
        self._rebuild_log = []

    def _rebuild(self, symbol, horizon, as_of):
        table = {}
        base_rates = {}
        for (sym, hor, regime, bucket), group in self._groups.items():
            if sym != symbol or hor != horizon:
                continue
            eligible = group[group["exit_date"] <= as_of]
            cell = _cell_stats(eligible)
            base_rates[(regime, bucket)] = cell
        for regime in sorted(set(key[0] for key in base_rates)):
            members = [cell for (reg, bucket), cell in base_rates.items() if reg == regime]
            total = sum(cell["n"] for cell in members)
            if total > 0:
                rate = sum((cell["rate"] or 0.0) * cell["n"] for cell in members) / total
            else:
                rate = None
            for (reg, bucket), cell in list(base_rates.items()):
                if reg != regime:
                    continue
                cell["base_rate"] = rate
                cell["edge"] = None if (cell["rate"] is None or rate is None) else cell["rate"] - rate
                cell["tier"] = tier_of(cell["rate"], cell["ci_lo"], rate, cell["n_eff"])
                table[(symbol, horizon, regime, bucket)] = cell
        self._tables[(symbol, horizon)] = table
        self._as_of[(symbol, horizon)] = as_of
        self._rebuild_log.append({"symbol": symbol, "horizon": horizon, "as_of": str(as_of)})
        return table

    def lookup(self, symbol, horizon, regime, score, decision_date):
        bucket = bucket_for_score(score, BOTTOM_BUCKETS)
        if bucket is None or not regime:
            return {"tier": "INACTIVE", "reason": "NO_BUCKET_OR_REGIME", "bucket": bucket,
                    "source": "point_in_time", "as_of": None}
        key = (symbol, int(horizon))
        current = self._as_of.get(key)
        if current is None or (decision_date - current).days >= self.rebuild_days:
            self._rebuild(symbol, int(horizon), decision_date)
        table = self._tables.get(key, {})
        cell = table.get((symbol, int(horizon), regime, bucket))
        if cell is None:
            return {"tier": "INACTIVE", "reason": "NO_CELL", "bucket": bucket,
                    "source": "point_in_time", "as_of": str(self._as_of.get(key))}
        result = dict(cell)
        result["bucket"] = bucket
        result["source"] = "point_in_time"
        result["as_of"] = str(self._as_of.get(key))
        result["reason"] = result["tier"]
        return result

    def rebuild_log(self):
        return list(self._rebuild_log)


def load_gate(path: str) -> dict:
    # Descriptive-only loader (whole-window table). NOT for trading decisions.
    if not os.path.exists(path):
        return {}
    table = pd.read_csv(path)
    base = {}
    for _, row in table.iterrows():
        if row["bucket"] == "ALL":
            key = (row["symbol"], int(row["horizon_days"]), row["scope_value"])
            base[key] = None if pd.isna(row["rate"]) else float(row["rate"])
    gate = {}
    for _, row in table.iterrows():
        if row["bucket"] == "ALL":
            continue
        key = (row["symbol"], int(row["horizon_days"]), row["scope_value"], row["bucket"])
        rate = None if pd.isna(row["rate"]) else float(row["rate"])
        ci_lo = None if pd.isna(row["ci_lo"]) else float(row["ci_lo"])
        base_rate = base.get((row["symbol"], int(row["horizon_days"]), row["scope_value"]))
        n_eff = 0.0 if pd.isna(row["n_eff"]) else float(row["n_eff"])
        edge = None if (rate is None or base_rate is None) else rate - base_rate
        gate[key] = {"rate": rate, "ci_lo": ci_lo,
                     "ci_hi": None if pd.isna(row["ci_hi"]) else float(row["ci_hi"]),
                     "base_rate": base_rate, "edge": edge, "n_eff": n_eff, "n": int(row["n"]),
                     "tier": tier_of(rate, ci_lo, base_rate, n_eff)}
    return gate


def lookup(gate: dict, symbol: str, horizon: int, regime: str, score: Optional[float],
           buckets=None) -> dict:
    # Descriptive-only lookup (whole-window table).
    bucket = bucket_for_score(score, buckets or BOTTOM_BUCKETS)
    if bucket is None or not regime:
        return {"tier": "INACTIVE", "reason": "NO_BUCKET_OR_REGIME", "bucket": bucket,
                "source": "whole_window_descriptive"}
    symbol_cell = gate.get((symbol, int(horizon), regime, bucket))
    pooled_cell = gate.get(("ALL", int(horizon), regime, bucket))
    candidates = []
    if symbol_cell is not None:
        candidates.append(("symbol", symbol_cell))
    if pooled_cell is not None:
        candidates.append(("pooled", pooled_cell))
    if not candidates:
        return {"tier": "INACTIVE", "reason": "NO_CELL", "bucket": bucket,
                "source": "whole_window_descriptive"}
    order = {"STRONG": 0, "MODERATE": 1, "WEAK": 2, "INACTIVE": 3}
    candidates.sort(key=lambda item: order.get(item[1]["tier"], 9))
    source, cell = candidates[0]
    result = dict(cell)
    result["bucket"] = bucket
    result["source"] = source
    result["reason"] = cell["tier"]
    return result
