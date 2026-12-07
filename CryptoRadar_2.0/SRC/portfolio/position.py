"""Stage 5: dynamic position function and multi-asset capital allocation.

Target_Position = f(E, R, Q, V, C, H) with pre-registered weights (VAL selection).
Hard risk constraints are applied AFTER the model score and BEFORE order sizing.
"""
from __future__ import annotations

import numpy as np
import pandas as pd


def position_score(expected_return: float, risk: float, quality: float, vol_penalty: float,
                   horizon_agreement: float, weights: dict) -> float:
    """Bounded score in [0, 1] from the pre-registered linear mapping."""
    w_e = float(weights.get("w_E", 0.0))
    w_r = float(weights.get("w_R", 0.0))
    w_q = float(weights.get("w_Q", 0.0))
    w_v = float(weights.get("w_V", 0.0))
    w_h = float(weights.get("w_H", 0.0))
    e = float(expected_return) if np.isfinite(expected_return) else 0.0
    r = float(risk) if np.isfinite(risk) else 0.0
    q = float(quality) if np.isfinite(quality) else 0.0
    v = float(vol_penalty) if np.isfinite(vol_penalty) else 0.0
    h = float(horizon_agreement) if np.isfinite(horizon_agreement) else 0.0
    raw = w_e * e + w_q * q + w_h * h - w_r * r - w_v * v
    return float(np.clip(raw, 0.0, 1.0))


def apply_constraints(score: float, current_weight: float, max_single: float,
                      max_total: float, other_weights: dict, max_add: float,
                      cash_available_ratio: float, min_cash_reserve: float) -> dict:
    """Apply hard risk constraints to a desired single-asset weight."""
    score = float(np.clip(score, 0.0, 1.0))
    desired = score * max_single * max_total
    desired = min(desired, max_single)
    other_total = float(sum(v for k, v in other_weights.items() if np.isfinite(v)))
    room_total = max(0.0, max_total - other_total)
    desired = min(desired, room_total)
    add_gap = desired - current_weight
    if add_gap > 0:
        add_gap = min(add_gap, max_add)
    final = max(0.0, current_weight + add_gap) if add_gap > 0 else current_weight
    cash_constraint = cash_available_ratio - min_cash_reserve
    if cash_constraint <= 0:
        final = min(final, current_weight)
    return {
        "score": score,
        "desired_weight": float(desired),
        "final_weight": float(final),
        "add_gap": float(final - current_weight),
        "room_total": float(room_total),
        "cash_room_ratio": float(cash_constraint),
    }


def allocate_cash(targets: dict, current_values: dict, cash: float, equity: float,
                  priority_order: list, min_cash_reserve: float) -> dict:
    """Allocate available cash across assets in pre-registered priority order.

    Returns the per-asset USDT budget that may be deployed, after the cash
    reserve, the maximum single add and the cash available.
    """
    spendable = max(0.0, cash - min_cash_reserve * equity)
    budgets = {}
    remaining = spendable
    for symbol in priority_order:
        if symbol not in targets:
            continue
        gap = max(0.0, targets[symbol] - current_values.get(symbol, 0.0))
        if gap <= 0:
            budgets[symbol] = 0.0
            continue
        budget = min(gap, remaining)
        budgets[symbol] = budget
        remaining -= budget
    return {"budgets": budgets, "spendable": spendable, "unallocated": remaining}


def priority_order(signals: pd.DataFrame, symbols: list, fixed_order: list) -> list:
    """Sort by (expected edge x confidence) descending, tie-break by fixed order."""
    rows = []
    for sym in symbols:
        if sym not in signals.index:
            continue
        row = signals.loc[sym]
        edge = float(row.get("expected_return", 0.0)) if np.isfinite(row.get("expected_return", np.nan)) else 0.0
        conf = float(row.get("confidence_overall", 0.0)) if np.isfinite(row.get("confidence_overall", np.nan)) else 0.0
        rows.append((sym, edge * conf, fixed_order.index(sym) if sym in fixed_order else 99))
    rows.sort(key=lambda t: (-t[1], t[2]))
    return [r[0] for r in rows]


def confidence_components(data_completeness: float, calibration_confidence: float,
                          model_uncertainty: float, regime_support: float) -> dict:
    """Confidence is reported as four separate components plus a combined score."""
    parts = {
        "data_completeness": float(np.clip(data_completeness, 0.0, 1.0)),
        "calibration_confidence": float(np.clip(calibration_confidence, 0.0, 1.0)),
        "model_uncertainty": float(np.clip(model_uncertainty, 0.0, 1.0)),
        "regime_support": float(np.clip(regime_support, 0.0, 1.0)),
    }
    combined = float(np.mean(list(parts.values())))
    parts["combined"] = combined
    return parts
