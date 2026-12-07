"""Stage 9: build the read-only research bundle consumed by the APK MVP.

The bundle is a frozen snapshot of the research output.  It contains no live
trading instruction: every task carries its admission decision, uncalibrated
probabilities are labelled as raw model scores, and the strategy decision is
surfaced verbatim.
"""
from __future__ import annotations

import json
import os
import sys
from datetime import datetime, timezone

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import (RELEASE, RESULTS, ROOT, ensure_dir,  # noqa: E402
                             load_json_strict, sha256_file, write_json_strict)
from pipeline.pipeline_common import build_all, load_config  # noqa: E402
from pipeline.run_context import SELECTION_JSON, SUMMARY_JSON  # noqa: E402
from pipeline.run_strategies import (_apply_regime_support, _regime_support,  # noqa: E402
                                     build_signal_frames)

ASSET_DIR = os.path.join(os.path.dirname(ROOT), "app", "src", "main", "assets")


def _f(value, digits=6):
    if value is None:
        return None
    try:
        v = float(value)
    except (TypeError, ValueError):
        return None
    if not np.isfinite(v):
        return None
    return round(v, digits)


def main():
    cfg = load_config()
    data = build_all(cfg)
    with open(SUMMARY_JSON, encoding="utf-8") as fh:
        models = json.load(fh)
    with open(SELECTION_JSON, encoding="utf-8") as fh:
        selection = json.load(fh)
    with open(os.path.join(RESULTS, "oos_summary.json"), encoding="utf-8") as fh:
        oos = json.load(fh)

    val_signals = build_signal_frames(cfg, data, "val")
    support = _regime_support(val_signals, "val")
    signals = build_signal_frames(cfg, data, "oos")
    _apply_regime_support(signals, support)

    symbol_entries = []
    history_rows = []
    for symbol in cfg["symbols"]:
        frame = signals.get(symbol)
        if frame is None or frame.empty:
            continue
        last = frame.iloc[-1]
        horizons = []
        for horizon in cfg["horizons"]:
            tag = symbol + "_" + str(horizon) + "_bottom_opportunity"
            info = models.get(tag, {})
            calibration = info.get("calibration", {}).get("chosen", "identity_raw_model_score")
            calibrated = calibration != "identity_raw_model_score"
            horizons.append({
                "horizon_days": int(horizon),
                "p_positive": _f(last.get("p_positive_" + str(horizon))),
                "p_negative": _f(last.get("p_negative_" + str(horizon))),
                "expected_return": _f(last.get("expected_return_" + str(horizon))),
                "expected_drawdown": _f(last.get("expected_drawdown_" + str(horizon))),
                "tail_risk": _f(last.get("tail_risk_" + str(horizon))),
                "model": info.get("selected_model"),
                "decision": info.get("decision"),
                "calibration": calibration,
                "probability_label": "校准概率" if calibrated else "原始模型分数（未校准）",
                "oos_brier": _f(info.get("metrics_oos", {}).get("brier")),
                "oos_brier_baseline": _f(info.get("benchmarks", {}).get("M0_oos_brier")),
                "neff_oos": _f(info.get("neff_oos", {}).get("n_eff"), 1),
            })
        symbol_entries.append({
            "symbol": symbol,
            "date": str(frame.index[-1].date()),
            "market_regime": str(last.get("market_regime", "")),
            "market_regime_v2": str(
                data[symbol]["factors"].loc[frame.index[-1], "market_regime_v2"]
                if "market_regime_v2" in data[symbol]["factors"].columns else ""),
            "data_quality_ok": bool(last.get("data_quality_ok", True)),
            "baseline_bottom_score": int(last.get("baseline_bottom_score", 0)),
            "baseline_top_score": int(last.get("baseline_top_score", 0)),
            "confidence": {
                "data_completeness": _f(last.get("confidence_data")),
                "calibration_confidence": _f(last.get("confidence_calibration")),
                "model_uncertainty": _f(last.get("model_uncertainty")),
                "model_certainty": _f(last.get("confidence_model_uncertainty")),
                "regime_support": _f(last.get("confidence_regime_support")),
                "combined": _f(last.get("confidence_overall")),
            },
            "horizon_agreement": _f(last.get("horizon_agreement")),
            "horizons": horizons,
        })
        tail = frame.tail(30)
        for ts, row in tail.iterrows():
            history_rows.append({
                "date": str(ts.date()),
                "symbol": symbol,
                "p_positive_30": _f(row.get("p_positive_30")),
                "p_negative_30": _f(row.get("p_negative_30")),
                "baseline_bottom_score": int(row.get("baseline_bottom_score", 0)),
                "baseline_top_score": int(row.get("baseline_top_score", 0)),
                "market_regime": str(row.get("market_regime", "")),
            })

    conflicts = []
    conflict_path = os.path.join(RESULTS, "conflict_log.csv")
    if os.path.exists(conflict_path):
        frame = pd.read_csv(conflict_path)
        for _, row in frame.tail(20).iterrows():
            conflicts.append({
                "date": str(row.get("date")), "symbol": str(row.get("symbol")),
                "type": str(row.get("conflict_type")),
                "resolution": str(row.get("resolution")),
                "rule_version": str(row.get("rule_version")),
            })

    decisions = []
    decision_path = os.path.join(RESULTS, "records", "decisions_oos.csv")
    if os.path.exists(decision_path):
        frame = pd.read_csv(decision_path)
        for _, row in frame.tail(20).iterrows():
            decisions.append({
                "date": str(row.get("date")), "symbol": str(row.get("symbol")),
                "side": str(row.get("side")), "status": str(row.get("status")),
                "reason": str(row.get("reason")),
                "notional": _f(row.get("notional"), 2),
                "plan_id": str(row.get("plan_id")),
            })

    tasks = []
    for tag, info in sorted(models.items()):
        tasks.append({
            "task": tag,
            "model": info.get("selected_model"),
            "decision": info.get("decision"),
            "oos_brier": _f(info.get("metrics_oos", {}).get("brier")),
            "m0_brier": _f(info.get("benchmarks", {}).get("M0_oos_brier")),
            "m1_brier": _f(info.get("benchmarks", {}).get("M1_oos_brier")),
            "oos_ece": _f(info.get("metrics_oos", {}).get("ece")),
            "calibration": info.get("calibration", {}).get("chosen"),
            "neff_oos": _f(info.get("neff_oos", {}).get("n_eff"), 1),
            "sample_gate": bool(info.get("admission_checks", {}).get("sample_gate", False)),
        })

    decisions_count = {}
    for value in models.values():
        decisions_count[value["decision"]] = decisions_count.get(value["decision"], 0) + 1

    drift = {}
    drift_path = os.path.join(RELEASE, "drift_expectations.json")
    if os.path.exists(drift_path):
        with open(drift_path, "r", encoding="utf-8") as fh:
            drift = json.load(fh)

    conditional = {}
    conditional_path = os.path.join(RELEASE, "conditional_statistics.json")
    if os.path.exists(conditional_path):
        with open(conditional_path, "r", encoding="utf-8") as fh:
            conditional = json.load(fh)

    bundle = {
        "meta": {
            "generated_at_utc": datetime.now(timezone.utc).isoformat(),
            "bundle_version": "1.0",
            "research_status": "RESEARCH_OBSERVATION",
            "rule_version": "prereg_v1.0 (A-01/A-02/A-03)",
            "data_snapshot_id": "stage1_data_snapshot_manifest",
            "signals_enabled": False,
            "auto_trading_enabled": False,
            "disclaimer": "本包为只读研究快照。全部模型均未通过准入门槛，不构成任何买入、"
                          "加仓或减仓建议，不得用于实盘交易。",
        },
        "admission": {
            "admitted": decisions_count.get("PASS", 0),
            "failed": decisions_count.get("FAIL", 0),
            "insufficient_evidence": decisions_count.get("INSUFFICIENT_EVIDENCE", 0),
            "strategy_decision": oos.get("strategy_decision"),
            "strategy_gates": oos.get("gates", {}),
            "tasks": tasks,
        },
        "frozen_decision_layer": {
            "batch_plan": selection["best_plan"]["id"],
            "position_weights": selection["best_weights"],
            "risk_budget": selection["best_risk_budget"],
            "activation_thresholds": selection.get("activation_thresholds"),
            "cost_model": cfg["costs"],
        },
        "symbols": symbol_entries,
        "history": history_rows,
        "conflicts": conflicts,
        "decisions": decisions,
        "oos": {
            "window": oos.get("oos_window"),
            "strategy_table": oos.get("strategy_table"),
            "cost_sensitivity": oos.get("cost_sensitivity"),
        },
        "conditional_statistics": conditional,
        "drift_expectations": drift,
        "versions": {
            "data_snapshot_sha256": sha256_file(os.path.join(
                ROOT, "DATA", "snapshot_manifest", "stage1_data_snapshot_manifest.json")),
            "research_config_sha256": sha256_file(os.path.join(
                ROOT, "CONFIG", "research_config.yaml")),
            "prereg_sha256": sha256_file(os.path.join(
                ROOT, "SPEC", "experiment_preregistration.md")),
            "baseline_sha256": sha256_file(os.path.join(
                ROOT, "SPEC", "baseline", "original_four_dimension_baseline.md")),
        },
    }

    ensure_dir(ASSET_DIR)
    out_asset = os.path.join(ASSET_DIR, "research_bundle.json")
    write_json_strict(out_asset, bundle)
    out_release = os.path.join(RELEASE, "app_research_bundle.json")
    write_json_strict(out_release, bundle)
    # RFC 8259 gate: re-read both files and fail loudly on NaN / Infinity tokens.
    for path in (out_asset, out_release):
        load_json_strict(path)
    print("bundle written:", out_asset, os.path.getsize(out_asset), "bytes")
    print("symbols:", [s["symbol"] for s in symbol_entries], "history:", len(history_rows))
    return 0


if __name__ == "__main__":
    sys.exit(main())
