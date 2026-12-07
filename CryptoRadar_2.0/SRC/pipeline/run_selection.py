"""Stage 4/5 selection on the VALIDATION window (pre-registered amendment A-02).

Order (fixed before any OOS run):
  1. batch plan          -> selected by VAL Sharpe, tie-break VAL Sortino
  2. position weights    -> selected by VAL Sharpe, tie-break VAL Sortino
  3. risk budget         -> selected by VAL Sharpe, tie-break VAL Sortino

The plan comparison uses the neutral weight grid entry g01 and the neutral risk
budget (single 40%, total 80%, cash reserve 20%, single add 20%, drawdown 35%).
"""
from __future__ import annotations

import os
import sys
from datetime import datetime, timezone

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import RESULTS, ensure_dir, log, write_json  # noqa: E402
from pipeline.pipeline_common import build_all, load_config  # noqa: E402
from pipeline.run_context import (CANONICAL_SELECTION_JSON, RUN_DIR,  # noqa: E402
                                  SELECTION_JSON)
import json  # noqa: E402
from pipeline.run_strategies import (_apply_regime_support, _regime_support,  # noqa: E402
                                     _run_backtest, buy_and_hold, cash_benchmark,
                                     build_signal_frames)

DEFAULT_BUDGET = {"max_single_position": 0.40, "max_total_position": 0.80,
                  "min_cash_reserve": 0.20, "max_single_add": 0.20,
                  "max_portfolio_drawdown": 0.35}
DEFAULT_WEIGHTS = {"w_E": 0.50, "w_R": 0.25, "w_Q": 0.25, "w_V": 0.00, "w_H": 0.25}


def _rank_key(row):
    sharpe = row.get("sharpe")
    sortino = row.get("sortino")
    sharpe = -1e9 if sharpe is None or not np.isfinite(sharpe) else sharpe
    sortino = -1e9 if sortino is None or not np.isfinite(sortino) else sortino
    return (sharpe, sortino)


def main() -> int:
    cfg = load_config()
    data = build_all(cfg)
    signals = build_signal_frames(cfg, data, "val")
    support = _regime_support(signals, "val")
    _apply_regime_support(signals, support)

    ensure_dir(RUN_DIR)
    comparison_rows = []

    # --- 0. activation thresholds (amendment A-03) ----------------------------------
    # A candidate is only eligible if it actually trades on VAL (no degenerate no-ops).
    activation_rows = []
    for activate_p in cfg["state_machine"]["activate_p_positive_grid"]:
        for activate_conf in cfg["state_machine"]["activate_confidence_grid"]:
            cfg_act = json.loads(json.dumps(cfg))
            cfg_act["state_machine"]["activate_p_positive"] = activate_p
            cfg_act["state_machine"]["activate_confidence"] = activate_conf
            res = _run_backtest(cfg_act, data, signals, cfg["batch_plans"][0],
                                DEFAULT_WEIGHTS, DEFAULT_BUDGET, "val")
            if res is None:
                activation_rows.append({"activate_p": activate_p,
                                        "activate_confidence": activate_conf,
                                        "status": "FAILED"})
                continue
            m = res["metrics"]
            activation_rows.append({"activate_p": activate_p,
                                    "activate_confidence": activate_conf, "status": "OK",
                                    "n_orders": m["n_orders"], "total_return": m["total_return"],
                                    "sharpe": m["sharpe"], "sortino": m["sortino"],
                                    "max_drawdown": m["max_drawdown"],
                                    "constraint_violations": m["constraint_violations"]})
    eligible = [r for r in activation_rows if r["status"] == "OK" and r["n_orders"] > 0]
    if eligible:
        best_activation = sorted(eligible, key=_rank_key, reverse=True)[0]
        activation_choice = {"activate_p": best_activation["activate_p"],
                             "activate_confidence": best_activation["activate_confidence"]}
    else:
        activation_choice = {"activate_p": cfg["state_machine"]["activate_p_positive"],
                             "activate_confidence": cfg["state_machine"]["activate_confidence"]}
    cfg["state_machine"]["activate_p_positive"] = activation_choice["activate_p"]
    cfg["state_machine"]["activate_confidence"] = activation_choice["activate_confidence"]
    log("activation selection: " + json.dumps(activation_choice)
        + " (eligible=" + str(len(eligible)) + ")")
    for row in activation_rows:
        comparison_rows.append({"stage": "activation", **row})

    # --- 1. batch plan --------------------------------------------------------------
    plan_rows = []
    for plan in cfg["batch_plans"]:
        res = _run_backtest(cfg, data, signals, plan, DEFAULT_WEIGHTS, DEFAULT_BUDGET, "val")
        if res is None:
            plan_rows.append({"plan_id": plan["id"], "status": "FAILED"})
            continue
        m = res["metrics"]
        row = {"plan_id": plan["id"], "name": plan["name"],
               "status": "OK" if m["n_orders"] > 0 else "DEGENERATE_NO_TRADES",
               "total_return": m["total_return"], "annualized_return": m["annualized_return"],
               "max_drawdown": m["max_drawdown"], "sharpe": m["sharpe"], "sortino": m["sortino"],
               "profit_factor": m["profit_factor"], "win_rate": m["win_rate"],
               "avg_win_loss_ratio": m["avg_win_loss_ratio"], "n_orders": m["n_orders"],
               "constraint_violations": m["constraint_violations"]}
        plan_rows.append(row)
    plan_rows_sorted = sorted([r for r in plan_rows if r["status"] == "OK"], key=_rank_key,
                              reverse=True)
    if not plan_rows_sorted:
        plan_rows_sorted = sorted([r for r in plan_rows if r["status"] == "DEGENERATE_NO_TRADES"],
                                  key=_rank_key, reverse=True)
    best_plan_id = plan_rows_sorted[0]["plan_id"] if plan_rows_sorted else None
    best_plan = next(p for p in cfg["batch_plans"] if p["id"] == best_plan_id)
    for row in plan_rows:
        comparison_rows.append({"stage": "plan", **row})
    log("plan selection: best=" + str(best_plan_id))

    # --- 2. position weights ---------------------------------------------------------
    weight_rows = []
    for grid_entry in cfg["position_weights_grid"]:
        weights = {k: v for k, v in grid_entry.items() if k.startswith("w_")}
        res = _run_backtest(cfg, data, signals, best_plan, weights, DEFAULT_BUDGET, "val")
        if res is None:
            weight_rows.append({"weights_id": grid_entry["id"], "status": "FAILED"})
            continue
        m = res["metrics"]
        weight_rows.append({"weights_id": grid_entry["id"], "status": "OK",
                            "total_return": m["total_return"], "sharpe": m["sharpe"],
                            "sortino": m["sortino"], "max_drawdown": m["max_drawdown"],
                            "n_orders": m["n_orders"],
                            "constraint_violations": m["constraint_violations"], **weights})
    weight_rows_sorted = sorted([r for r in weight_rows if r["status"] == "OK"], key=_rank_key,
                                reverse=True)
    best_weights_id = weight_rows_sorted[0]["weights_id"] if weight_rows_sorted else None
    best_weights = {k: v for k, v in next(g for g in cfg["position_weights_grid"]
                                          if g["id"] == best_weights_id).items()
                    if k.startswith("w_")}
    for row in weight_rows:
        comparison_rows.append({"stage": "weights", **row})
    log("weight selection: best=" + str(best_weights_id))

    # --- 3. risk budget ---------------------------------------------------------------
    budget_rows = []
    grid = cfg["risk_budget_grid"]
    for single in grid["max_single_position"]:
        for total in grid["max_total_position"]:
            for cash in grid["min_cash_reserve"]:
                for add in grid["max_single_add"]:
                    for dd in grid["max_portfolio_drawdown"]:
                        budget = {"max_single_position": single, "max_total_position": total,
                                  "min_cash_reserve": cash, "max_single_add": add,
                                  "max_portfolio_drawdown": dd}
                        res = _run_backtest(cfg, data, signals, best_plan, best_weights,
                                            budget, "val")
                        if res is None:
                            continue
                        m = res["metrics"]
                        budget_rows.append({"status": "OK", "total_return": m["total_return"],
                                            "sharpe": m["sharpe"], "sortino": m["sortino"],
                                            "max_drawdown": m["max_drawdown"],
                                            "n_orders": m["n_orders"],
                                            "constraint_violations": m["constraint_violations"],
                                            **budget})
    budget_rows_sorted = sorted(budget_rows, key=_rank_key, reverse=True)
    best_budget = {k: budget_rows_sorted[0][k] for k in DEFAULT_BUDGET} if budget_rows_sorted \
        else DEFAULT_BUDGET
    for row in budget_rows:
        comparison_rows.append({"stage": "risk_budget", **row})
    log("risk budget selection: best=" + json.dumps(best_budget) if False else
        "risk budget selection: best=" + str(best_budget))

    # --- benchmarks on VAL -----------------------------------------------------------
    bh = buy_and_hold(cfg, data, "val")
    cb = cash_benchmark(cfg, data, "val")
    for name, res in (("buy_and_hold", bh), ("cash", cb)):
        if res is None:
            continue
        m = res["metrics"]
        comparison_rows.append({"stage": "benchmark", "plan_id": name, "status": "OK",
                                "total_return": m["total_return"], "sharpe": m["sharpe"],
                                "sortino": m["sortino"], "max_drawdown": m["max_drawdown"],
                                "profit_factor": m["profit_factor"], "win_rate": m["win_rate"],
                                "avg_win_loss_ratio": m["avg_win_loss_ratio"],
                                "n_orders": m["n_orders"], "constraint_violations": 0})

    pd.DataFrame(comparison_rows).to_csv(os.path.join(RUN_DIR, "strategy_comparison_val.csv"),
                                         index=False, encoding="utf-8")
    selection = {
        "selected_at_utc": datetime.now(timezone.utc).isoformat(),
        "activation_thresholds": activation_choice,
        "activation_ranking": sorted(eligible, key=_rank_key, reverse=True)[:5],
        "activation_eligible_count": len(eligible),
        "selection_window": cfg["windows"],
        "best_plan": best_plan,
        "best_weights": {"id": best_weights_id, **best_weights},
        "best_risk_budget": best_budget,
        "neutral_defaults_used_during_selection": {"weights": DEFAULT_WEIGHTS,
                                                   "risk_budget": DEFAULT_BUDGET},
        "plan_ranking": plan_rows_sorted,
        "weights_ranking": weight_rows_sorted[:5],
        "risk_budget_ranking": budget_rows_sorted[:5],
        "regime_support_val": support,
    }
    write_json(SELECTION_JSON, selection)
    # The canonical pointer follows the active run; run2's own copy stays in
    # its run directory (A-12).
    write_json(CANONICAL_SELECTION_JSON, selection)
    log("stage4/5 selection written")
    return 0


if __name__ == "__main__":
    sys.exit(main())
