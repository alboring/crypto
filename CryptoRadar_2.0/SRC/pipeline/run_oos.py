"""Stage 7/8: the single formal OOS evaluation and the admission decision.

The OOS window is executed exactly once with the configuration frozen by
run_selection.py.  Nothing is selected on OOS: the plan, weights, risk budget,
costs, benchmarks and metrics are read from the frozen selection file.

Outputs
  EXPERIMENTS/results/oos_*.csv
  EXPERIMENTS/results/records/{predictions,decisions,user_inputs}.*
  EXPERIMENTS/results/statistics_overfit.json
  RELEASE/approval_records/*.json
  RELEASE/model_cards/*.md
  RELEASE/frozen_versions/*.json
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

from audit.statistics import (deflated_sharpe_ratio, probability_of_backtest_overfitting,  # noqa: E402
                              white_reality_check)
from common import metrics as M  # noqa: E402
from common.util import RELEASE, RESULTS, ensure_dir, log, write_json  # noqa: E402
from pipeline.pipeline_common import build_all, load_config  # noqa: E402
from pipeline.run_strategies import (_apply_regime_support, _regime_support,  # noqa: E402
                                     _run_backtest, buy_and_hold, cash_benchmark,
                                     build_signal_frames)

RECORDS = os.path.join(RESULTS, "records")
SNAPSHOT_ID = "stage1_data_snapshot_manifest"


def baseline_signal_frame(cfg, data, split, factors_by_symbol):
    """Four-dimension baseline strategy: trigger on the frozen baseline score."""
    from pipeline.pipeline_common import split_masks
    out = {}
    for symbol in cfg["symbols"]:
        factors = factors_by_symbol[symbol]
        # Per-symbol mask: the three calendars differ in length (BTC/ETH from
        # 2017-08, SOL from 2020-08), so a BTC-sized mask cannot index SOL rows.
        mask = split_masks(factors.index, cfg)[split]
        days = factors.index[mask]
        frame = pd.DataFrame(index=days)
        bottom = factors.loc[days, "baseline_bottom_score"].astype(float)
        top = factors.loc[days, "baseline_top_score"].astype(float)
        frame["p_positive"] = (bottom >= 50).astype(float)
        frame["p_negative"] = (top >= 70).astype(float)
        frame["expected_return"] = np.where(frame["p_positive"] > 0, 1.0, 0.0)
        frame["risk_drawdown_prob"] = 0.0
        frame["tail_risk"] = 0.0
        frame["expected_drawdown"] = 0.0
        frame["confidence_overall"] = 1.0
        frame["confidence_data"] = 1.0
        frame["confidence_calibration"] = 1.0
        frame["confidence_model_uncertainty"] = 1.0
        frame["confidence_regime_support"] = 1.0
        frame["horizon_agreement"] = 1.0
        frame["vol_penalty"] = 0.0
        frame["data_quality_ok"] = True
        frame["baseline_bottom_score"] = bottom
        frame["baseline_top_score"] = top
        frame["market_regime"] = factors.loc[days, "market_regime"]
        out[symbol] = frame
    return out


def _conflict_log(cfg, signals, orders, split):
    rows = []
    if orders is None or len(orders) == 0:
        orders = pd.DataFrame()
    for symbol, frame in signals.items():
        if frame is None or len(frame) == 0:
            continue
        horizons = [c for c in frame.columns if c.startswith("p_positive_") and c != "p_positive"]
        for day, row in frame.iterrows():
            signs = {h: (1 if float(row[h]) >= 0.5 else -1) for h in horizons if np.isfinite(row[h])}
            if len(set(signs.values())) > 1:
                rows.append({
                    "date": str(day.date()), "symbol": symbol, "split": split,
                    "conflict_type": "horizon_disagreement", "signal_values": json.dumps(signs),
                    "resolution": "shortest_horizon_direction; add requires >=2 horizons agree",
                    "rule_version": "prereg_v1.0_sec12_1",
                })
            if float(row.get("p_positive", 0.0)) >= 0.55 and float(row.get("p_negative", 0.0)) >= 0.55:
                rows.append({
                    "date": str(day.date()), "symbol": symbol, "split": split,
                    "conflict_type": "bottom_and_top_risk_simultaneous",
                    "signal_values": json.dumps({"p_positive": float(row.get("p_positive", 0)),
                                                 "p_negative": float(row.get("p_negative", 0))}),
                    "resolution": "top risk wins; additions paused",
                    "rule_version": "prereg_v1.0_sec12_2",
                })
    if len(orders):
        for _, order in orders.iterrows():
            if str(order.get("status", "")).startswith("REJECTED_INSUFFICIENT_CASH"):
                rows.append({
                    "date": str(order.get("date")), "symbol": order.get("symbol"), "split": split,
                    "conflict_type": "cash_insufficient_multi_asset",
                    "signal_values": json.dumps({"reason": order.get("reason")}),
                    "resolution": "priority order E*Q then BTC>ETH>SOL; unfilled part recorded",
                    "rule_version": "prereg_v1.0_sec12_5",
                })
    return pd.DataFrame(rows)


def main() -> int:
    cfg = load_config()
    data = build_all(cfg)
    factors_by_symbol = {s: data[s]["factors"] for s in cfg["symbols"]}
    with open(os.path.join(RESULTS, "stage45_selection.json"), "r", encoding="utf-8") as fh:
        selection = json.load(fh)
    with open(os.path.join(RESULTS, "stage3_model_summary.json"), "r", encoding="utf-8") as fh:
        model_summary = json.load(fh)

    plan = selection["best_plan"]
    weights = {k: v for k, v in selection["best_weights"].items() if k.startswith("w_")}
    budget = selection["best_risk_budget"]

    val_signals = build_signal_frames(cfg, data, "val")
    support_val = _regime_support(val_signals, "val")
    _apply_regime_support(val_signals, support_val)

    oos_signals = build_signal_frames(cfg, data, "oos")
    _apply_regime_support(oos_signals, support_val)   # regime support comes from VAL only

    log("OOS: running frozen configuration (plan=" + plan["id"] + ", weights="
        + selection["best_weights"]["id"] + ")")
    frozen = _run_backtest(cfg, data, oos_signals, plan, weights, budget, "oos")
    if frozen is None:
        log("OOS backtest produced no result")
        return 1
    bh = buy_and_hold(cfg, data, "oos")
    cb = cash_benchmark(cfg, data, "oos")
    base_signals = baseline_signal_frame(cfg, data, "oos", factors_by_symbol)
    baseline_plan = next(p for p in cfg["batch_plans"] if p["id"] == "B0")
    baseline_res = _run_backtest(cfg, data, base_signals, baseline_plan, weights, budget, "oos")

    def to_row(name, res):
        m = res["metrics"]
        return {"strategy": name, "total_return": m["total_return"],
                "annualized_return": m["annualized_return"], "max_drawdown": m["max_drawdown"],
                "sharpe": m["sharpe"], "sortino": m["sortino"], "profit_factor": m["profit_factor"],
                "win_rate": m["win_rate"], "avg_win_loss_ratio": m["avg_win_loss_ratio"],
                "n_orders": m["n_orders"], "constraint_violations": m["constraint_violations"],
                "capital_utilization": m.get("capital_utilization")}

    rows = [to_row("model_strategy_frozen", frozen), to_row("benchmark_buy_and_hold", bh),
            to_row("benchmark_cash", cb)]
    if baseline_res is not None:
        rows.append(to_row("baseline_four_dimension_strategy", baseline_res))
    oos_table = pd.DataFrame(rows)
    oos_table.to_csv(os.path.join(RESULTS, "oos_strategy_metrics.csv"), index=False,
                     encoding="utf-8")
    frozen["nav"].to_csv(os.path.join(RESULTS, "oos_nav_frozen.csv"))
    if len(frozen["orders"]):
        frozen["orders"].to_csv(os.path.join(RESULTS, "oos_orders.csv"), index=False,
                                encoding="utf-8")
    if baseline_res is not None and len(baseline_res["orders"]):
        baseline_res["orders"].to_csv(os.path.join(RESULTS, "oos_orders_baseline.csv"),
                                      index=False, encoding="utf-8")

    # --- cost sensitivity ------------------------------------------------------------
    sens_rows = []
    for label, fee, slip in (("base", float(cfg["costs"]["fee_per_side"]),
                              float(cfg["costs"]["slippage_per_side"])),
                             ("optimistic", float(cfg["costs"]["fee_per_side"]) / 5.0,
                              float(cfg["costs"]["slippage_per_side"]) * 0.6),
                             ("pessimistic", float(cfg["costs"]["fee_per_side"]) * 1.5,
                              float(cfg["costs"]["slippage_per_side"]) * 3.0)):
        cfg2 = json.loads(json.dumps(cfg))
        cfg2["costs"]["fee_per_side"] = fee
        cfg2["costs"]["slippage_per_side"] = slip
        res = _run_backtest(cfg2, data, oos_signals, plan, weights, budget, "oos")
        if res is None:
            continue
        m = res["metrics"]
        sens_rows.append({"scenario": label, "fee_per_side": fee, "slippage_per_side": slip,
                          "round_trip": 2 * (fee + slip), "total_return": m["total_return"],
                          "sharpe": m["sharpe"], "max_drawdown": m["max_drawdown"]})
    pd.DataFrame(sens_rows).to_csv(os.path.join(RESULTS, "oos_cost_sensitivity.csv"),
                                   index=False, encoding="utf-8")

    # --- overfitting controls on the selection window --------------------------------
    family = {}
    for plan_entry in cfg["batch_plans"]:
        for grid_entry in cfg["position_weights_grid"]:
            w = {k: v for k, v in grid_entry.items() if k.startswith("w_")}
            res = _run_backtest(cfg, data, val_signals, plan_entry, w, budget, "val")
            if res is None:
                continue
            name = plan_entry["id"] + "_" + grid_entry["id"]
            family[name] = res["nav"]["daily_return"].to_numpy()
    bh_val = buy_and_hold(cfg, data, "val")
    if bh_val is not None:
        series = bh_val["nav"].iloc[:, 0]
        bench_val = series.pct_change().fillna(0.0).to_numpy()
    else:
        bench_val = None
    overfit = {
        "pbo_val": probability_of_backtest_overfitting(family, n_splits=8),
        "white_reality_check_val": white_reality_check(family, bench_val, block=30, n_boot=1000),
        "deflated_sharpe_oos_frozen": deflated_sharpe_ratio(
            frozen["nav"]["daily_return"].to_numpy(), trials=int(cfg["multiplicity"]["deflated_sharpe_trials"])),
        "n_family_members": len(family),
        "note": "PBO and Reality Check are computed on the VALIDATION window where the "
                "selection happened; the OOS window is used once for the frozen strategy only.",
    }
    write_json(os.path.join(RESULTS, "statistics_overfit.json"), overfit)

    # --- conflict log -----------------------------------------------------------------
    conflicts = _conflict_log(cfg, oos_signals, frozen["orders"], "oos")
    ensure_dir(RECORDS)
    conflicts.to_csv(os.path.join(RESULTS, "conflict_log.csv"), index=False, encoding="utf-8")

    # --- prediction / decision / user-input record separation -------------------------
    pred_rows = []
    decision_rows = []
    for symbol in cfg["symbols"]:
        frame = oos_signals.get(symbol)
        if frame is None:
            continue
        for day, row in frame.iterrows():
            for horizon in cfg["horizons"]:
                pred_rows.append({
                    "symbol": symbol, "prediction_date": str(day.date()), "horizon_days": horizon,
                    "task": "bottom_opportunity" if str(horizon) == "30" else "bottom_opportunity",
                    "p_positive": float(row.get("p_positive_" + str(horizon), np.nan)),
                    "p_negative": float(row.get("p_negative_" + str(horizon), np.nan)),
                    "expected_return": float(row.get("expected_return_" + str(horizon), np.nan)),
                    "expected_drawdown": float(row.get("expected_drawdown_" + str(horizon), np.nan)),
                    "tail_risk": float(row.get("tail_risk_" + str(horizon), np.nan)),
                    "confidence_overall": float(row.get("confidence_overall", np.nan)),
                    "confidence_data": float(row.get("confidence_data", np.nan)),
                    "confidence_calibration": float(row.get("confidence_calibration", np.nan)),
                    "confidence_model_uncertainty": float(row.get("confidence_model_uncertainty", np.nan)),
                    "confidence_regime_support": float(row.get("confidence_regime_support", np.nan)),
                    "market_regime": row.get("market_regime"),
                    "data_snapshot": SNAPSHOT_ID, "rule_version": "prereg_v1.0",
                    "calibration_status": "see_stage3_model_summary",
                    "admission_state": "RESEARCH_NOT_ADMITTED",
                })
    orders = frozen["orders"]
    for _, order in orders.iterrows():
        decision_rows.append({
            "symbol": order.get("symbol"), "date": order.get("date"), "side": order.get("side"),
            "status": order.get("status"), "reason": order.get("reason"),
            "filled_qty": order.get("filled_qty"), "price": order.get("price"),
            "notional": order.get("notional"), "fee": order.get("fee"),
            "plan_id": order.get("plan_id"), "tier": order.get("tier"),
            "risk_constraints": json.dumps(selection["best_risk_budget"]),
            "allocation_rule": "priority_E_times_Q_then_BTC_ETH_SOL",
            "rule_version": "prereg_v1.0",
        })
    pd.DataFrame(pred_rows).to_csv(os.path.join(RECORDS, "predictions_oos.csv"), index=False,
                                   encoding="utf-8")
    pd.DataFrame(decision_rows).to_csv(os.path.join(RECORDS, "decisions_oos.csv"), index=False,
                                       encoding="utf-8")
    write_json(os.path.join(RECORDS, "user_inputs.json"), {
        "note": "No user position inputs were supplied to this research run. Hold Risk is "
                "therefore computed with neutral defaults (no cost basis, no existing "
                "position, cash-only) and is kept strictly in the decision layer.",
        "hold_risk_inputs": {"cost_basis": None, "current_position": None, "cash_state": None,
                             "manual_overrides": []},
        "separation_rule": "user inputs never enter the prediction fields",
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
    })

    # --- admission decision -----------------------------------------------------------
    model_decisions = {k: v["decision"] for k, v in model_summary.items()}
    admitted_models = [k for k, v in model_decisions.items() if v == "PASS"]
    strat = oos_table[oos_table["strategy"] == "model_strategy_frozen"].iloc[0].to_dict()
    bh_row = oos_table[oos_table["strategy"] == "benchmark_buy_and_hold"].iloc[0].to_dict()
    sens = pd.DataFrame(sens_rows)
    pessimistic = sens[sens["scenario"] == "pessimistic"]
    pessimistic_excess = None
    if len(pessimistic):
        pessimistic_excess = float(pessimistic.iloc[0]["total_return"]) - float(bh_row["total_return"])
    gates = {
        "models_admitted": len(admitted_models),
        "underlying_model_admitted": len(admitted_models) > 0,
        "sharpe_beats_buy_and_hold": bool(strat["sharpe"] is not None
                                          and bh_row["sharpe"] is not None
                                          and strat["sharpe"] > bh_row["sharpe"]),
        "drawdown_not_worse_than_buy_and_hold": bool(strat["max_drawdown"] is not None
                                                     and bh_row["max_drawdown"] is not None
                                                     and strat["max_drawdown"] >= bh_row["max_drawdown"]),
        "pessimistic_cost_excess_positive": bool(pessimistic_excess is not None
                                                 and pessimistic_excess > 0),
        "zero_constraint_violations": int(strat["constraint_violations"]) == 0,
        "oos_neff_available": False,
    }
    if not all(v for k, v in gates.items() if k not in ("models_admitted", "oos_neff_available")):
        strategy_decision = "FAIL"
    elif len(admitted_models) == 0:
        strategy_decision = "FAIL"
    else:
        strategy_decision = "PASS"
    gates["oos_neff_available"] = any(v["neff_oos"]["n_eff"] >= cfg["gates"]["model_oos_neff"]
                                      for v in model_summary.values())

    approval = {
        "approval_id": "APPROVAL-OOS-001",
        "created_at_utc": datetime.now(timezone.utc).isoformat(),
        "scope": "CryptoRadar 2.0 OOS evaluation (single formal run)",
        "frozen_configuration": {"plan": plan, "weights": selection["best_weights"],
                                 "risk_budget": budget,
                                 "cost_model": cfg["costs"], "benchmark_set":
                                 ["cash", "buy_and_hold", "four_dimension_baseline_strategy"],
                                 "metrics": "pre-registered formulas in "
                                             "SPEC/experiment_preregistration.md sec. 14"},
        "model_decisions": model_decisions,
        "strategy_gates": gates,
        "strategy_decision": strategy_decision,
        "admitted_models": admitted_models,
        "approval_role": "research_agent_automatic_gate_evaluation",
        "approval_note": "No user or external approver was available in this run; the gate "
                         "evaluation is machine-generated from the pre-registered thresholds.",
        "code_version": "SRC (see RELEASE/frozen_versions/code_manifest.json)",
        "config_version": "CONFIG/research_config.yaml",
    }
    ensure_dir(os.path.join(RELEASE, "approval_records"))
    write_json(os.path.join(RELEASE, "approval_records", "oos_evaluation_approval.json"), approval)

    summary = {
        "oos_window": {"start": cfg["windows"]["oos_start"], "end": cfg["windows"]["oos_end"]},
        "strategy_table": rows,
        "cost_sensitivity": sens_rows,
        "overfit_controls": overfit,
        "gates": gates,
        "strategy_decision": strategy_decision,
        "model_decisions": model_decisions,
        "n_conflicts_logged": int(len(conflicts)),
    }
    write_json(os.path.join(RESULTS, "oos_summary.json"), summary)
    log("OOS done. strategy=" + str(strategy_decision) + " gates=" + json.dumps(gates))
    return 0


if __name__ == "__main__":
    sys.exit(main())
