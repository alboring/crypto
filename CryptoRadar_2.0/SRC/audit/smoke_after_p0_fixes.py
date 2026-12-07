"""Smoke test after the ISO-01 / LEAK-01 fixes.

Exercises the decision layer end to end (signals -> gate -> backtest) WITHOUT
writing any stored result artifact, so no historical result is overwritten.
"""
from __future__ import annotations

import json
import os
import sys

import numpy as np

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
if SRC not in sys.path:
    sys.path.insert(0, SRC)

from pipeline.pipeline_common import build_all, load_config, split_masks
from pipeline.run_strategies import (_apply_regime_support, _regime_support,
                                     _run_backtest, build_signal_frames)


def main():
    cfg = load_config()
    data = build_all(cfg)
    masks = split_masks(data[cfg["symbols"][0]]["factors"].index, cfg)
    print("VAL rows: %d | OOS rows: %d" % (int(masks["val"].sum()), int(masks["oos"].sum())))

    val_signals = build_signal_frames(cfg, data, "val")
    support = _regime_support(val_signals, "val")
    _apply_regime_support(val_signals, support)
    oos_signals = build_signal_frames(cfg, data, "oos")
    _apply_regime_support(oos_signals, support)

    tiers = {}
    for symbol, frame in oos_signals.items():
        if frame is None or len(frame) == 0:
            continue
        counts = frame["gate_tier"].value_counts().to_dict()
        tiers[symbol] = counts
        print("%-6s OOS signal rows=%d gate tiers=%s" % (symbol, len(frame), counts))

    with open(os.path.join(os.path.dirname(SRC), "EXPERIMENTS", "results",
                           "stage45_selection.json"), encoding="utf-8") as fh:
        selection = json.load(fh)
    plan = selection["best_plan"]
    weights = {k: v for k, v in selection["best_weights"].items() if k.startswith("w_")}
    budget = selection["best_risk_budget"]
    result = _run_backtest(cfg, data, oos_signals, plan, weights, budget, "oos")
    if result is None:
        print("backtest produced no result")
        return 1
    metrics = result["metrics"]
    print("smoke backtest: orders=%s violations=%s exposure=%.4f" % (
        metrics["n_orders"], metrics["constraint_violations"],
        float((result["nav"]["position_value"] / result["nav"]["equity"]).mean())))
    print("PASS: decision layer runs end to end with the point-in-time gate")
    return 0


if __name__ == "__main__":
    sys.exit(main())
