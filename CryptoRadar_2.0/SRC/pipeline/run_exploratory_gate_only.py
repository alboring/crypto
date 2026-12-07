"""PATH B - exploratory counterfactual: gate-only opening permission.

**THIS IS NOT AN ADMISSION PATH.** Amendment A-12 section 21.3 defines path B as
an *Exploratory Counterfactual*: the point-in-time regime gate
(STRONG / MODERATE) is the only opening permission, so the frozen probability
and confidence thresholds are not constraints. Its purpose is attribution
diagnosis ("what would the gate alone have produced"), and its results

  * must not be used to decide whether a strategy passes admission,
  * do not mean the trigger rule has been changed,
  * must never be written into an admission conclusion.

Path A (the formal admission path) keeps the frozen trigger
(gate AND p_positive >= 0.55 AND confidence_overall >= 0.50) and is evaluated
by run_framework.py.

Outputs land in a separate file and a separate summary with an explicit
"not an admission path" label.
"""
from __future__ import annotations

import copy
import json
import os
import sys

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from audit.attribution import attribute, block_bootstrap_alpha  # noqa: E402
from backtest.benchmarks import equal_exposure_benchmark, exposure_check, vol_target_benchmark  # noqa: E402
from common.util import ensure_dir, log  # noqa: E402
from pipeline.pipeline_common import build_all, load_config  # noqa: E402
from pipeline.run_context import (FRAMEWORK_DIR, RUN_ID, SELECTION_JSON)  # noqa: E402
from pipeline.run_strategies import (  # noqa: E402
    _apply_regime_support,
    _regime_support,
    _run_backtest,
    build_signal_frames,
)

WINDOWS = [
    ("W1", "2021-12-01", "2022-05-31"), ("W2", "2022-06-01", "2022-11-30"),
    ("W3", "2022-12-01", "2023-05-31"), ("W4", "2023-06-01", "2023-11-30"),
    ("W5", "2023-12-01", "2024-05-31"), ("W6", "2024-06-01", "2024-11-30"),
    ("W7", "2024-12-01", "2025-05-31"), ("W8", "2025-06-01", "2025-11-30"),
    ("W9", "2025-12-01", "2026-05-31"), ("W10", "2026-06-01", "2026-12-06"),
]

OUT_DIR = os.path.join(FRAMEWORK_DIR, "exploratory")
CSV_OUT = os.path.join(OUT_DIR, "exploratory_gate_only_windows.csv")
JSON_OUT = os.path.join(OUT_DIR, "exploratory_gate_only_summary.json")

LABEL = "EXPLORATORY_COUNTERFACTUAL_NOT_AN_ADMISSION_PATH"


def _gate_only_cfg(cfg):
    """Same pipeline, but the probability/confidence thresholds do not gate entry."""
    out = copy.deepcopy(cfg)
    out["state_machine"]["activate_p_positive"] = 0.0
    out["state_machine"]["activate_confidence"] = 0.0
    return out


def _pessimistic_cfg(cfg):
    """Pessimistic cost scenario: round trip 0.60% (config pessimistic_round_trip)."""
    out = copy.deepcopy(cfg)
    target = float(cfg["costs"]["pessimistic_round_trip"]) / 2.0
    base = float(cfg["costs"]["fee_per_side"]) + float(cfg["costs"]["slippage_per_side"])
    scale = (target / base) if base > 0 else 1.0
    out["costs"]["fee_per_side"] = float(cfg["costs"]["fee_per_side"]) * scale
    out["costs"]["slippage_per_side"] = float(cfg["costs"]["slippage_per_side"]) * scale
    return out


def main() -> int:
    cfg = load_config()
    data = build_all(cfg)
    with open(SELECTION_JSON, encoding="utf-8") as fh:
        selection = json.load(fh)
    plan = selection["best_plan"]
    weights = {k: v for k, v in selection["best_weights"].items() if k.startswith("w_")}
    budget = selection["best_risk_budget"]

    cfg_gate_only = _gate_only_cfg(cfg)
    cfg_pessimistic = _pessimistic_cfg(cfg_gate_only)

    val_signals = build_signal_frames(cfg, data, "val")
    support = _regime_support(val_signals, "val")
    _apply_regime_support(val_signals, support)

    rows = []
    for tag, start_s, end_s in WINDOWS:
        start = pd.Timestamp(start_s)
        end = pd.Timestamp(end_s)
        signals = build_signal_frames(cfg, data, "oos", date_range=(start, end))
        _apply_regime_support(signals, support)

        strat = _run_backtest(cfg_gate_only, data, signals, plan, weights, budget,
                              "oos", date_range=(start, end))
        if strat is None:
            continue
        nav = strat["nav"]
        sm = strat["metrics"]
        exp = exposure_check(nav, sm["n_orders"])
        eq = equal_exposure_benchmark(cfg, data, start, end, exp["avg_exposure"])
        vt = vol_target_benchmark(cfg, data, start, end)
        if eq is None or vt is None:
            continue
        sr = nav["daily_return"].to_numpy()
        attr_eq = attribute(sr, eq["returns"].to_numpy(), "equal_exposure_bh")
        attr_vt = attribute(sr, vt["returns"].to_numpy(), "vol_target_bh")
        boot_eq = block_bootstrap_alpha(eq["returns"].to_numpy(), sr,
                                        block=10, n_boot=1000, seed=int(cfg["seed"]))

        # pessimistic cost variant (same gate-only trigger)
        strat_p = _run_backtest(cfg_pessimistic, data, signals, plan, weights, budget,
                                "oos", date_range=(start, end))
        alpha_p_ci_lo = None
        alpha_p = None
        exp_p = None
        if strat_p is not None:
            nav_p = strat_p["nav"]
            sm_p = strat_p["metrics"]
            exp_p = exposure_check(nav_p, sm_p["n_orders"])
            eq_p = equal_exposure_benchmark(cfg, data, start, end, exp_p["avg_exposure"])
            if eq_p is not None:
                attr_p = attribute(nav_p["daily_return"].to_numpy(),
                                   eq_p["returns"].to_numpy(), "equal_exposure_bh")
                alpha_p = attr_p["alpha"]
                alpha_p_ci_lo = attr_p["alpha_ci_lo"]

        rows.append({
            "window": tag, "start": start_s, "end": end_s,
            "path": "B_exploratory_gate_only",
            "status": LABEL,
            "strategy_return": sm["total_return"],
            "avg_exposure": exp["avg_exposure"],
            "n_orders": exp["n_orders"],
            "degenerate": exp["degenerate"],
            "constraint_violations": sm["constraint_violations"],
            "eq_bh_return": float(eq["nav"].iloc[-1] / eq["nav"].iloc[0] - 1.0),
            "vt_bh_return": float(vt["nav"].iloc[-1] / vt["nav"].iloc[0] - 1.0),
            "alpha_vs_eq_bh": attr_eq["alpha"],
            "alpha_vs_eq_bh_t": attr_eq["t_alpha"],
            "alpha_vs_eq_bh_ci_lo": attr_eq["alpha_ci_lo"],
            "alpha_vs_eq_bh_ci_hi": attr_eq["alpha_ci_hi"],
            "alpha_vs_eq_bh_boot_ci_lo": boot_eq["alpha_ci_lo"],
            "alpha_vs_eq_bh_boot_ci_hi": boot_eq["alpha_ci_hi"],
            "alpha_vs_eq_bh_boot_status": boot_eq["status"],
            "alpha_vs_vt_bh": attr_vt["alpha"],
            "alpha_vs_vt_bh_t": attr_vt["t_alpha"],
            "pessimistic_avg_exposure": exp_p["avg_exposure"] if exp_p else None,
            "pessimistic_n_orders": exp_p["n_orders"] if exp_p else None,
            "pessimistic_alpha_vs_eq_bh": alpha_p,
            "pessimistic_alpha_vs_eq_bh_ci_lo": alpha_p_ci_lo,
        })
        log("pathB %s exposure=%.4f orders=%d alpha_eq=%s boot_lo=%s"
            % (tag, exp["avg_exposure"], exp["n_orders"], attr_eq["alpha"],
               boot_eq["alpha_ci_lo"]))

    df = pd.DataFrame(rows)
    ensure_dir(OUT_DIR)
    df.to_csv(CSV_OUT, index=False, encoding="utf-8")

    comparable = df[~df["degenerate"]] if len(df) else df
    summary = {
        "label": LABEL,
        "run_id": RUN_ID,
        "is_admission_path": False,
        "warning": ("Exploratory counterfactual (gate-only trigger). It is NOT an admission "
                    "path, it does not change the frozen trigger rule, and its results must "
                    "not be used to decide admission."),
        "windows": int(len(df)),
        "comparable_windows": int(len(comparable)),
        "windows_with_exposure": int((df["avg_exposure"] > 0).sum()) if len(df) else 0,
        "total_orders": int(df["n_orders"].sum()) if len(df) else 0,
        "constraint_violations_total": int(df["constraint_violations"].sum()) if len(df) else 0,
        "alpha_ci_lower_bound_positive_windows": int(
            (comparable["alpha_vs_eq_bh_ci_lo"] > 0).sum()) if len(comparable) else 0,
        "alpha_boot_ci_lower_bound_positive_windows": int(
            (comparable["alpha_vs_eq_bh_boot_ci_lo"] > 0).sum()) if len(comparable) else 0,
        "pessimistic_alpha_ci_lower_bound_positive_windows": int(
            (comparable["pessimistic_alpha_vs_eq_bh_ci_lo"] > 0).sum()) if len(comparable) else 0,
        "windows_detail": rows,
    }
    with open(JSON_OUT, "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)
    print(json.dumps({k: v for k, v in summary.items() if k != "windows_detail"},
                     ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
