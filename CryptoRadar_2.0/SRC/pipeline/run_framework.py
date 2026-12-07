# Evaluation framework v2 runner (amendment A-04).
# Multi-window evaluation of the frozen decision layer against risk-matched
# benchmarks with alpha attribution, exposure floor and regime stratification.
# This is a FRAMEWORK evaluation on the research window; it does not replace the
# single formal OOS run and produces no admission conclusion by itself.
from __future__ import annotations

import json
import os
import sys

import numpy as np
import pandas as pd

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
sys.path.insert(0, SRC)
from audit.attribution import attribute, base_rate_of_window, regime_of_window
from backtest.benchmarks import equal_exposure_benchmark, exposure_check, vol_target_benchmark
from common import metrics as M
from common.util import RESULTS, ensure_dir, log
from pipeline.pipeline_common import build_all, load_config
from pipeline.run_context import (CANONICAL_FRAMEWORK_WINDOWS_CSV,  # noqa: E402
                                  FRAMEWORK_DIR, FRAMEWORK_SUMMARY_JSON,
                                  FRAMEWORK_WINDOWS_CSV, SELECTION_JSON)
from pipeline.run_strategies import (_apply_regime_support, _regime_support,
                                     _run_backtest, build_signal_frames)

WINDOWS = [
    ("W1", "2021-12-01", "2022-05-31"), ("W2", "2022-06-01", "2022-11-30"),
    ("W3", "2022-12-01", "2023-05-31"), ("W4", "2023-06-01", "2023-11-30"),
    ("W5", "2023-12-01", "2024-05-31"), ("W6", "2024-06-01", "2024-11-30"),
    ("W7", "2024-12-01", "2025-05-31"), ("W8", "2025-06-01", "2025-11-30"),
    ("W9", "2025-12-01", "2026-05-31"), ("W10", "2026-06-01", "2026-12-06"),
]


def main():
    cfg = load_config()
    data = build_all(cfg)
    with open(SELECTION_JSON, encoding="utf-8") as fh:
        selection = json.load(fh)
    plan = selection["best_plan"]
    weights = {k: v for k, v in selection["best_weights"].items() if k.startswith("w_")}
    budget = selection["best_risk_budget"]

    val_signals = build_signal_frames(cfg, data, "val")
    support = _regime_support(val_signals, "val")
    _apply_regime_support(val_signals, support)

    rows = []
    for tag, start_s, end_s in WINDOWS:
        start = pd.Timestamp(start_s)
        end = pd.Timestamp(end_s)
        signals = build_signal_frames(cfg, data, "oos", date_range=(start, end))
        _apply_regime_support(signals, support)
        strat = _run_backtest(cfg, data, signals, plan, weights, budget, "oos",
                              date_range=(start, end))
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
        attr_bh = attribute(sr, eq["returns"].to_numpy(), "equal_exposure_bh")
        attr_vt = attribute(sr, vt["returns"].to_numpy(), "vol_target_bh")
        regime = regime_of_window(data["BTC"]["factors"], start, end)
        br = base_rate_of_window(data["BTC"]["labels"], 30, start, end)
        rows.append({
            "window": tag, "start": start_s, "end": end_s, "regime": regime,
            "days": int(len(nav)),
            "strategy_return": sm["total_return"], "strategy_sharpe": sm["sharpe"],
            "strategy_maxdd": sm["max_drawdown"], "avg_exposure": exp["avg_exposure"],
            "n_orders": exp["n_orders"], "degenerate": exp["degenerate"],
            "degenerate_reason": exp["reason"],
            "constraint_violations": sm["constraint_violations"],
            "eq_bh_return": float(eq["nav"].iloc[-1] / eq["nav"].iloc[0] - 1.0),
            "vt_bh_return": float(vt["nav"].iloc[-1] / vt["nav"].iloc[0] - 1.0),
            "alpha_vs_eq_bh": attr_bh["alpha"], "alpha_vs_eq_bh_t": attr_bh["t_alpha"],
            "alpha_vs_eq_bh_ci_lo": attr_bh["alpha_ci_lo"],
            "alpha_vs_eq_bh_ci_hi": attr_bh["alpha_ci_hi"],
            "alpha_vs_vt_bh": attr_vt["alpha"], "alpha_vs_vt_bh_t": attr_vt["t_alpha"],
            "base_rate_30d": br,
        })
        log(tag + " " + regime + " exposure=" + ("%.4f" % exp["avg_exposure"])
            + " orders=" + str(exp["n_orders"])
            + " degenerate=" + str(exp["degenerate"])
            + " alpha_eq_t=" + (("%.2f" % attr_bh["t_alpha"]) if attr_bh["t_alpha"] is not None else "-"))

    df = pd.DataFrame(rows)
    ensure_dir(FRAMEWORK_DIR)
    df.to_csv(FRAMEWORK_WINDOWS_CSV, index=False, encoding="utf-8")
    df.to_csv(CANONICAL_FRAMEWORK_WINDOWS_CSV, index=False, encoding="utf-8")
    comparable = df[~df["degenerate"]]
    summary = {
        "windows": int(len(df)),
        "degenerate_windows": int(df["degenerate"].sum()),
        "comparable_windows": int(len(comparable)),
        "alpha_ci_lower_bound_positive_windows": int(
            (comparable["alpha_vs_eq_bh_ci_lo"] > 0).sum()) if len(comparable) else 0,
        "alpha_significant_windows": int(
            (comparable["alpha_vs_eq_bh_t"].abs() > 1.96).sum()) if len(comparable) else 0,
        "strategy_beats_equal_exposure_windows": int(
            (comparable["strategy_return"] > comparable["eq_bh_return"]).sum()) if len(comparable) else 0,
        "strategy_beats_vol_target_windows": int(
            (comparable["strategy_return"] > comparable["vt_bh_return"]).sum()) if len(comparable) else 0,
        "constraint_violations_total": int(df["constraint_violations"].sum()),
        "base_rate_30d_min": float(df["base_rate_30d"].min()),
        "base_rate_30d_max": float(df["base_rate_30d"].max()),
        "regimes_covered": sorted(df["regime"].unique().tolist()),
        "gate_summary": {
            "alpha_gate": "alpha vs equal-exposure B&H, 95% CI lower bound > 0",
            "exposure_floor": "avg exposure >= 2% AND fills >= 3",
        },
    }
    with open(FRAMEWORK_SUMMARY_JSON, "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)
    print(json.dumps(summary, ensure_ascii=False, indent=1))
    print(df[["window", "regime", "strategy_return", "eq_bh_return", "vt_bh_return",
              "avg_exposure", "n_orders", "degenerate", "alpha_vs_eq_bh",
              "alpha_vs_eq_bh_t", "alpha_vs_eq_bh_ci_lo", "base_rate_30d"]].to_string(index=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
