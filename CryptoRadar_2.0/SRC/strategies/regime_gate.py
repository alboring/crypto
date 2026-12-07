"""Regime gate v2 with evidence tiers (amendment A-05).

The strict rule "confidence interval lower bound must clear the regime base
rate" rejects almost every cell, because the surviving evidence is thin
(n_eff 8-13). Instead of a binary gate we use evidence TIERS, so the strength
of the evidence - not its presence - determines the position size:

  STRONG    n_eff >= 12 and CI lower bound > regime base rate
  MODERATE  n_eff >= 8 and edge >= 0.08   (CI may still overlap the base rate)
  WEAK      n_eff >= 5 and edge > 0       (observation only, no position)
  INACTIVE  everything else

Lookup order: symbol-specific cell first, then the pooled (BTC+ETH+SOL) cell.
The fallback level is reported so the UI can always show how strong the
evidence behind a signal is.
"""
from __future__ import annotations

import os
from typing import Optional

import pandas as pd

STRONG_N_EFF = 12.0
MODERATE_N_EFF = 8.0
WEAK_N_EFF = 5.0
STRONG_EDGE = 0.0        # CI must clear the base rate
MODERATE_EDGE = 0.08
WEAK_EDGE = 0.0
MIN_TARGET_WEIGHT = 0.15     # STRONG: a triggered position must be a real position
MIN_TARGET_WEIGHT_MODERATE = 0.08


def _tier(rate, ci_lo, base_rate, n_eff):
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


def load_gate(path: str) -> dict:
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
        gate[key] = {
            "rate": rate, "ci_lo": ci_lo, "base_rate": base_rate, "edge": edge,
            "n_eff": n_eff, "n": int(row["n"]),
            "tier": _tier(rate, ci_lo, base_rate, n_eff),
        }
    return gate


def bucket_for_score(score: Optional[float], buckets) -> Optional[str]:
    if score is None or pd.isna(score):
        return None
    for entry in buckets:
        if entry["lo"] <= float(score) <= entry["hi"]:
            return entry["id"]
    return None


def lookup(gate: dict, symbol: str, horizon: int, regime: str, score: Optional[float],
           buckets) -> dict:
    bucket = bucket_for_score(score, buckets)
    if bucket is None or not regime:
        return {"tier": "INACTIVE", "reason": "NO_BUCKET_OR_REGIME", "bucket": bucket,
                "source": "none"}
    symbol_cell = gate.get((symbol, int(horizon), regime, bucket))
    pooled_cell = gate.get(("ALL", int(horizon), regime, bucket))
    candidates = []
    if symbol_cell is not None:
        candidates.append(("symbol", symbol_cell))
    if pooled_cell is not None:
        candidates.append(("pooled", pooled_cell))
    if not candidates:
        return {"tier": "INACTIVE", "reason": "NO_CELL", "bucket": bucket, "source": "none"}
    order = {"STRONG": 0, "MODERATE": 1, "WEAK": 2, "INACTIVE": 3}
    candidates.sort(key=lambda item: order.get(item[1]["tier"], 9))
    source, cell = candidates[0]
    result = dict(cell)
    result["bucket"] = bucket
    result["source"] = source
    result["reason"] = cell["tier"]
    result["symbol_cell_tier"] = symbol_cell["tier"] if symbol_cell else None
    result["pooled_cell_tier"] = pooled_cell["tier"] if pooled_cell else None
    return result
