"""Minimal post-fix validation for ISO-01 / LEAK-01.

Runs ONLY the strategy -> gate -> backtest chain with the repaired code:
  * correct purge split (pipeline_common.split_masks)
  * point-in-time gate (strategies.regime_gate.PointInTimeGate)
The trained models on disk are reused as-is; nothing is retrained, no parameter,
threshold, cost or position limit is touched, and no historical result file is
overwritten. Output goes to EXPERIMENTS/results/post_p0_fix/.

This run produces FACTS about the chain. It is not an admission result.
"""
from __future__ import annotations

import json
import os
import sys

import numpy as np
import pandas as pd

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
if SRC not in sys.path:
    sys.path.insert(0, SRC)

from analysis.sample_records import build_sample_records
from pipeline.pipeline_common import build_all, load_config, split_masks
from pipeline.run_strategies import (_apply_regime_support, _regime_support,
                                     _run_backtest, build_signal_frames)
from strategies.regime_gate import PointInTimeGate

OUT = "D:/crypto/CryptoRadar_2.0/EXPERIMENTS/results/post_p0_fix"
WINDOWS = [
    ("W1", "2021-12-01", "2022-05-31"), ("W2", "2022-06-01", "2022-11-30"),
    ("W3", "2022-12-01", "2023-05-31"), ("W4", "2023-06-01", "2023-11-30"),
    ("W5", "2023-12-01", "2024-05-31"), ("W6", "2024-06-01", "2024-11-30"),
    ("W7", "2024-12-01", "2025-05-31"), ("W8", "2025-06-01", "2025-11-30"),
    ("W9", "2025-12-01", "2026-05-31"), ("W10", "2026-06-01", "2026-12-06"),
]
TIERS = ["STRONG", "MODERATE", "WEAK", "INACTIVE"]


def label_exit_leakage(cfg, data, masks):
    out = {}
    for symbol in cfg["symbols"]:
        calendar = data[symbol]["factors"].index
        position = {stamp: i for i, stamp in enumerate(calendar)}
        for horizon in cfg["horizons"]:
            own = split_masks(data[symbol]["factors"].index, cfg)
            for split, limit in (("train", own["val_start"]), ("val", own["oos_start"])):
                count = 0
                for stamp in data[symbol]["factors"].index[own[split]]:
                    i = position[stamp]
                    exit_index = i + 1 + int(horizon)
                    if exit_index < len(calendar) and calendar[exit_index] >= limit:
                        count += 1
                out["%s|%s|%s" % (symbol, horizon, split)] = count
    return out


def main():
    os.makedirs(OUT, exist_ok=True)
    cfg = load_config()
    data = build_all(cfg)
    masks = split_masks(data[cfg["symbols"][0]]["factors"].index, cfg)  # boundaries only
    print("splits (fixed purge): TRAIN %s..%s | VAL %s..%s | OOS %s..%s" % (
        masks["train_start"].date(), masks["train_raw_end"].date(),
        masks["val_start"].date(), masks["val_raw_end"].date(),
        masks["oos_start"].date(), masks["oos_end"].date()))
    print("gaps: TRAIN->VAL %d d (purge %d) | VAL->OOS %d d (purge %d)" % (
        masks["gap_train_val_days"], masks["purge_after_train_days"],
        masks["gap_val_oos_days"], masks["purge_after_val_days"]))

    leakage = label_exit_leakage(cfg, data, masks)
    print("label-exit leakage across splits: %s" % json.dumps(leakage))
    leakage_total = sum(leakage.values())

    with open(os.path.join(os.path.dirname(SRC), "EXPERIMENTS", "results",
                           "stage45_selection.json"), encoding="utf-8") as fh:
        selection = json.load(fh)
    plan = selection["best_plan"]
    weights = {k: v for k, v in selection["best_weights"].items() if k.startswith("w_")}
    budget = selection["best_risk_budget"]
    activate_p = float(cfg["state_machine"]["activate_p_positive"])
    activate_conf = float(cfg["state_machine"]["activate_confidence"])
    print("frozen config: plan=%s weights=%s activate=(P>=%.2f, conf>=%.2f) require_gate=%s" % (
        plan["id"], selection["best_weights"]["id"], activate_p, activate_conf,
        cfg.get("decision", {}).get("require_gate")))

    val_signals = build_signal_frames(cfg, data, "val")
    support = _regime_support(val_signals, "val")
    _apply_regime_support(val_signals, support)

    rows = []
    tier_rows = []
    for tag, start_s, end_s in WINDOWS:
        start = pd.Timestamp(start_s)
        end = pd.Timestamp(end_s)
        signals = build_signal_frames(cfg, data, "oos", date_range=(start, end))
        _apply_regime_support(signals, support)
        gate_days = 0
        activation_days = 0
        both_days = 0
        tier_counts = {t: 0 for t in TIERS}
        for symbol, frame in signals.items():
            if frame is None or len(frame) == 0:
                continue
            for tier in TIERS:
                tier_counts[tier] += int((frame["gate_tier"] == tier).sum())
            gate_ok = frame["gate_tier"].isin(["STRONG", "MODERATE"])
            activation = ((frame["p_positive"] >= activate_p)
                          & (frame["confidence_overall"] >= activate_conf))
            gate_days += int(gate_ok.sum())
            activation_days += int(activation.sum())
            both_days += int((gate_ok & activation).sum())
        result = _run_backtest(cfg, data, signals, plan, weights, budget, "oos",
                               date_range=(start, end))
        metrics = result["metrics"] if result is not None else None
        nav = result["nav"] if result is not None else None
        exposure = float((nav["position_value"] / nav["equity"]).mean()) if nav is not None else 0.0
        total_days = sum(tier_counts.values())
        rows.append({
            "window": tag, "start": start_s, "end": end_s,
            "avg_exposure": exposure,
            "orders": int(metrics["n_orders"]) if metrics else 0,
            "degenerate": bool((metrics is None) or exposure < 0.02 or (metrics and metrics["n_orders"] < 3)),
            "constraint_violations": int(metrics["constraint_violations"]) if metrics else 0,
            "total_return": float(metrics["total_return"]) if metrics else None,
            "gate_ok_days": gate_days,
            "activation_met_days": activation_days,
            "gate_and_activation_days": both_days,
        })
        tier_rows.append({
            "window": tag,
            "symbol_days": total_days,
            **{("tier_" + t.lower()): tier_counts[t] for t in TIERS},
            **{("tier_" + t.lower() + "_pct"): round(tier_counts[t] / total_days * 100, 2)
               if total_days else 0.0 for t in TIERS},
        })

    windows_df = pd.DataFrame(rows)
    tiers_df = pd.DataFrame(tier_rows)
    windows_df.to_csv(os.path.join(OUT, "post_p0_fix_windows.csv"), index=False, encoding="utf-8")
    tiers_df.to_csv(os.path.join(OUT, "post_p0_fix_gate_tiers.csv"), index=False, encoding="utf-8")

    # gate look-ahead audit
    records = build_sample_records(cfg, data)
    gate = PointInTimeGate(records)
    violations = 0
    for symbol in cfg["symbols"]:
        factors = data[symbol]["factors"]
        own = split_masks(factors.index, cfg)
        days = factors.index[own["oos"]]
        for stamp in days:
            info = gate.lookup(symbol, 30, str(factors.loc[stamp, "market_regime_v2"]),
                               float(factors.loc[stamp, "baseline_bottom_score"]), stamp)
            as_of = info.get("as_of")
            if as_of is not None and pd.Timestamp(as_of) > stamp:
                violations += 1
    future_sample_rebuilds = 0
    for entry in gate.rebuild_log():
        as_of = pd.Timestamp(entry["as_of"])
        subset = records[(records["symbol"] == entry["symbol"])
                         & (records["horizon"] == entry["horizon"])]
        eligible = subset[subset["exit_date"] <= as_of]
        if len(eligible) and eligible["exit_date"].max() > as_of:
            future_sample_rebuilds += 1

    # comparison with the pre-fix framework run
    pre_path = os.path.join(os.path.dirname(SRC), "EXPERIMENTS", "results",
                            "framework_v2_windows.csv")
    pre = pd.read_csv(pre_path)
    comparison = windows_df[["window", "avg_exposure", "orders", "degenerate"]].merge(
        pre[["window", "avg_exposure", "n_orders", "degenerate"]], on="window",
        suffixes=("_post_fix", "_pre_fix"))
    comparison.to_csv(os.path.join(OUT, "post_p0_fix_vs_pre_fix.csv"), index=False,
                      encoding="utf-8")

    summary = {
        "generated_at_utc": pd.Timestamp.utcnow().isoformat(),
        "purpose": "chain verification only - not an admission result",
        "windows": int(len(windows_df)),
        "degenerate_windows_post_fix": int(windows_df["degenerate"].sum()),
        "degenerate_windows_pre_fix": int(pre["degenerate"].sum()),
        "windows_with_exposure_post_fix": int((windows_df["avg_exposure"] > 0).sum()),
        "windows_with_exposure_pre_fix": int((pre["avg_exposure"] > 0).sum()),
        "total_orders_post_fix": int(windows_df["orders"].sum()),
        "total_orders_pre_fix": int(pre["n_orders"].sum()),
        "label_exit_leakage_total": int(leakage_total),
        "label_exit_leakage_detail": leakage,
        "gate_lookahead_violations": int(violations),
        "rebuilds_using_future_sample": int(future_sample_rebuilds),
        "gate_rebuilds": len(gate.rebuild_log()),
        "constraint_violations_total": int(windows_df["constraint_violations"].sum()),
    }
    with open(os.path.join(OUT, "post_p0_fix_summary.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)
    print()
    print(windows_df.to_string(index=False))
    print()
    print(tiers_df.to_string(index=False))
    print()
    print(json.dumps(summary, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
