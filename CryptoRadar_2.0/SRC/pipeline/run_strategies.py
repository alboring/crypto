"""Stage 4/5/6: decision layer - batch plans, dynamic position, portfolio allocation.

Sequence (pre-registered amendment A-01):
  1. build per-symbol signal frames from the frozen Stage 3 models
  2. select the batch plan on VAL
  3. select the position weight grid on VAL
  4. select the risk budget grid on VAL
  5. freeze everything, then run OOS exactly once (run_oos.py)

Hold Risk is computed here, in the decision layer only, from price risk plus
user position inputs.  It never enters a training label.
"""
from __future__ import annotations

import os
import pickle
import sys
from datetime import datetime, timezone

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from backtest.engine import BacktestConfig, Backtester  # noqa: E402
from common import metrics as M  # noqa: E402
from common.util import RESULTS, ensure_dir, log, write_json  # noqa: E402
from pipeline.pipeline_common import build_all, load_config, split_masks  # noqa: E402
from pipeline.run_context import MODEL_DIR, SUMMARY_JSON  # noqa: E402
from strategies.regime_gate import (MIN_TARGET_WEIGHT, MIN_TARGET_WEIGHT_MODERATE,  # noqa: E402
                                    PointInTimeGate, load_gate, lookup)

GATE_TABLE_PATH = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(
    os.path.abspath(__file__)))), "DATA", "conditional_statistics.csv")
_GATE_CACHE = {}


def descriptive_gate_lookup(symbol, horizon, regime, score):
    # Whole-window table. DESCRIPTIVE ONLY - never used for a trading decision.
    if "descriptive_gate" not in _GATE_CACHE:
        _GATE_CACHE["descriptive_gate"] = load_gate(GATE_TABLE_PATH)
    return lookup(_GATE_CACHE["descriptive_gate"], symbol, horizon, regime, score)


def point_in_time_gate(data):
    # Audit fix LEAK-01: the decision gate is rebuilt from samples whose label
    # exit date is on or before the decision day, so no future label or return
    # can enter a trading decision.
    signature = tuple((symbol, len(data[symbol]["factors"])) for symbol in sorted(data))
    if _GATE_CACHE.get("signature") != signature:
        from analysis.sample_records import build_sample_records
        records = build_sample_records(load_config(), data)
        _GATE_CACHE["pit_gate"] = PointInTimeGate(records)
        _GATE_CACHE["signature"] = signature
    return _GATE_CACHE["pit_gate"]

# MODEL_DIR comes from pipeline.run_context (A-12): the decision layer always
# loads the models of the active run, never those of an earlier one.


def _load_model(tag: str):
    path = os.path.join(MODEL_DIR, tag + "_model.pkl")
    if not os.path.exists(path):
        return None
    with open(path, "rb") as fh:
        return pickle.load(fh)


def _binary_entropy(p):
    p = np.clip(np.asarray(p, dtype=float), 1e-9, 1 - 1e-9)
    return float(-(p * np.log(p) + (1 - p) * np.log(1 - p)) / np.log(2.0))


def _apply_conditional(table, p):
    p = np.asarray(p, dtype=float)
    out = np.full(len(p), table["global_mean"], dtype=float)
    rows = table["table"]
    for i, row in enumerate(rows):
        if i == len(rows) - 1:
            sel = (p >= row["lo"]) & (p <= row["hi"])
        else:
            sel = (p >= row["lo"]) & (p < row["hi"])
        out[sel] = row["shrunk_mean"]
    return out


def _calibration_confidence(cfg: dict, symbol: str):
    """Calibration confidence and unconditional base rate from the Stage 3 summary.

    Both are VAL/TRAIN artefacts - no OOS information is used.
    Under A-12 the calibrator is fitted on TRAIN-only out-of-fold scores, so
    the VAL ECE read here is an OUT-OF-SAMPLE ECE (the previous protocol fitted
    the calibrator on VAL itself and produced VAL_ECE = 0).
    """
    path = SUMMARY_JSON
    summary = {}
    if os.path.exists(path):
        import json as _json
        with open(path, "r", encoding="utf-8") as fh:
            summary = _json.load(fh)
    tag = symbol + "_30_bottom_opportunity"
    entry = summary.get(tag, {})
    ece = entry.get("metrics_val", {}).get("ece")
    if ece is None or not np.isfinite(ece):
        ece = 0.5
    cal_conf = float(np.clip(1.0 - ece, 0.0, 1.0))
    base_rate = entry.get("positive_rate_train")
    if base_rate is None or not np.isfinite(base_rate):
        base_rate = 0.5
    return cal_conf, float(base_rate)


def build_signal_frames(cfg: dict, data: dict, split: str, date_range=None) -> dict:
    """Per-symbol daily decision-layer signal frame for one split window."""
    out = {}
    regime_stats = {}
    for symbol in cfg["symbols"]:
        factors = data[symbol]["factors"]
        labels = data[symbol]["labels"]
        # The split mask must be built on THIS symbol's index: the three symbols no
        # longer share the same history length (BTC/ETH go back to 2017-08, SOL to 2020-08).
        masks = split_masks(factors.index, cfg)
        if date_range is None:
            days = factors.index[masks[split]]
        else:
            start_ts, end_ts = date_range
            own = factors.index
            days = own[(own >= start_ts) & (own <= end_ts)]
        if len(days) == 0:
            continue
        frame = pd.DataFrame(index=days)
        ppos = {}
        pneg = {}
        for horizon in cfg["horizons"]:
            bottom = _load_model(symbol + "_" + str(horizon) + "_bottom_opportunity")
            top = _load_model(symbol + "_" + str(horizon) + "_top_risk")
            if bottom is None or top is None:
                continue
            Xb = factors.loc[days, bottom["features"]]
            pb_raw = bottom["model"].predict_proba(Xb)
            pb = bottom["calibrator"].apply(pb_raw)
            Xt = factors.loc[days, top["features"]]
            pt_raw = top["model"].predict_proba(Xt)
            pt = top["calibrator"].apply(pt_raw)
            ppos[horizon] = pb
            pneg[horizon] = pt
            frame["expected_return_" + str(horizon)] = _apply_conditional(
                bottom["exp_return"], pb)
            frame["expected_drawdown_" + str(horizon)] = _apply_conditional(
                bottom["exp_drawdown"], pb)
            frame["tail_risk_" + str(horizon)] = _apply_conditional(
                bottom["tail_risk"], pb)
            frame["top_expected_drawdown_" + str(horizon)] = _apply_conditional(
                top["exp_drawdown"], pt)
            frame["top_tail_risk_" + str(horizon)] = _apply_conditional(top["tail_risk"], pt)
        if not ppos:
            continue
        frame["p_positive"] = ppos[cfg["horizons"][0]]
        frame["p_negative"] = pneg[cfg["horizons"][0]]
        for h in cfg["horizons"]:
            frame["p_positive_" + str(h)] = ppos[h]
            frame["p_negative_" + str(h)] = pneg[h]
        # horizon agreement: share of horizons whose bottom probability is >= 0.5
        agree = np.mean([(ppos[h] >= 0.5).astype(float) for h in cfg["horizons"]], axis=0)
        frame["horizon_agreement"] = agree
        # E uses the 30-day conditional expected net return (amendment A-01)
        frame["expected_return"] = frame["expected_return_30"]
        frame["risk_drawdown_prob"] = frame["tail_risk_30"]
        frame["tail_risk"] = frame["top_tail_risk_30"]
        frame["expected_drawdown"] = frame["expected_drawdown_30"]
        # confidence components
        bottom = _load_model(symbol + "_30_bottom_opportunity")
        feats = bottom["features"] if bottom is not None else []
        if feats:
            present = factors.loc[days, feats].notna().mean(axis=1)
        else:
            # A zero-feature selection is the unconditional baseline (M0): the
            # factor set is trivially complete, so data availability is 1.0.
            # Taking the mean over an empty column set returned NaN and poisoned
            # confidence_overall for every row (audit issue CONF-02).
            present = 1.0
        frame["confidence_data"] = present
        cal_conf, base_rate = _calibration_confidence(cfg, symbol)
        frame["confidence_calibration"] = cal_conf
        # model certainty: distance of the predicted probability from the unconditional
        # base rate, scaled by 15 probability points (amendment A-03)
        cert = [min(1.0, abs(float(x) - base_rate) / 0.15) for x in frame["p_positive"]]
        frame["model_uncertainty"] = [1.0 - c for c in cert]
        frame["confidence_model_uncertainty"] = cert
        frame["base_rate"] = base_rate
        vol_regime = factors.loc[days, "vol_regime"]
        frame["vol_penalty"] = np.where(vol_regime.values == "high", 0.5, 0.0)
        frame["data_quality_ok"] = factors.loc[days, "data_quality_ok"].astype(bool)
        frame["bottom_score"] = factors.loc[days, "baseline_bottom_score"].astype(float)
        frame["regime_v2"] = (factors.loc[days, "market_regime_v2"].astype(str)
                              if "market_regime_v2" in factors.columns else "")
        gate = point_in_time_gate(data)
        gate_tier, gate_edge, gate_rate, gate_neff, gate_src = [], [], [], [], []
        for ts, row in frame.iterrows():
            # as_of = the signal day: only samples whose label already exited on or
            # before that day may inform the decision.
            info = gate.lookup(symbol, 30, row.get("regime_v2", ""),
                                row.get("bottom_score"), ts)
            gate_tier.append(info.get("tier", "INACTIVE"))
            gate_edge.append(info.get("edge"))
            gate_rate.append(info.get("rate"))
            gate_neff.append(info.get("n_eff"))
            gate_src.append(info.get("source"))
        frame["gate_tier"] = gate_tier
        frame["gate_edge"] = gate_edge
        frame["gate_rate"] = gate_rate
        frame["gate_n_eff"] = gate_neff
        frame["gate_source"] = gate_src
        frame["baseline_bottom_score"] = factors.loc[days, "baseline_bottom_score"]
        frame["baseline_top_score"] = factors.loc[days, "baseline_top_score"]
        frame["market_regime"] = factors.loc[days, "market_regime"]
        out[symbol] = frame
    return out


def _regime_support(signals: dict, split: str) -> dict:
    """Regime-level hit rate of the model direction (used for confidence support)."""
    support = {}
    for symbol, frame in signals.items():
        if frame is None or len(frame) == 0:
            continue
        per_regime = {}
        for regime, group in frame.groupby("market_regime"):
            if len(group) < 30:
                per_regime[regime] = {"n": int(len(group)), "hit_rate": 0.5,
                                      "status": "INSUFFICIENT_SAMPLES"}
                continue
            pred_up = group["p_positive"] >= 0.5
            actual_up = group["p_positive_30"] >= 0.5
            hit = float((pred_up == actual_up).mean())
            per_regime[regime] = {"n": int(len(group)), "hit_rate": hit, "status": "OK"}
        support[symbol] = per_regime
    return support


def _apply_regime_support(signals: dict, support: dict) -> None:
    for symbol, frame in signals.items():
        if frame is None:
            continue
        vals = []
        # NB: Series.items() yields (index, value). Unpacking it as (regime, row)
        # bound the *timestamp* to `regime`, so the per-regime lookup always
        # missed and every row silently fell back to 0.5 - the regime term of
        # confidence_overall was inert (see REPORTS/audit/
        # activation_intersection_discrepancy.md, finding B). Iterate the
        # values so `regime` is the regime label.
        for regime in frame["market_regime"].to_numpy():
            info = support.get(symbol, {}).get(regime)
            vals.append(info["hit_rate"] if info else 0.5)
        frame["confidence_regime_support"] = vals
        frame["confidence_overall"] = (
            frame["confidence_data"] * frame["confidence_calibration"]
            * frame["confidence_model_uncertainty"] * frame["confidence_regime_support"])


def _config_from(cfg: dict, plan: dict, weights: dict, budget: dict) -> BacktestConfig:
    return BacktestConfig(
        initial_capital=float(cfg["account"]["initial_capital_usdt"]),
        fee=float(cfg["costs"]["fee_per_side"]),
        slippage=float(cfg["costs"]["slippage_per_side"]),
        min_order_usdt=float(cfg["costs"]["min_order_usdt"]),
        qty_decimals=int(cfg["costs"]["quantity_decimals"]),
        max_single_position=float(budget["max_single_position"]),
        max_total_position=float(budget["max_total_position"]),
        min_cash_reserve=float(budget["min_cash_reserve"]),
        max_single_add=float(budget["max_single_add"]),
        max_portfolio_drawdown=float(budget["max_portfolio_drawdown"]),
        plan_validity_days=int(cfg["state_machine"]["plan_validity_days"]),
        activate_p=float(cfg["state_machine"]["activate_p_positive"]),
        activate_confidence=float(cfg["state_machine"]["activate_confidence"]),
        top_reduce_p=float(cfg["state_machine"]["pause_top_p_negative"]),
        top_reduce_score=float(cfg["state_machine"]["pause_top_score"]),
        position_weights=weights,
        require_gate=bool(cfg.get("decision", {}).get("require_gate", False)),
        min_target_weight_strong=float(cfg.get("decision", {}).get(
            "min_target_weight_strong", 0.15)),
        min_target_weight_moderate=float(cfg.get("decision", {}).get(
            "min_target_weight_moderate", 0.08)),
        plan=plan,
        fixed_priority=list(cfg["symbols"]),
    )


def _run_backtest(cfg, data, signals, plan, weights, budget, split, date_range=None):
    bt_cfg = _config_from(cfg, plan, weights, budget)
    prices = {s: data[symbol]["prices"] for s, symbol in enumerate(cfg["symbols"])}
    prices = {symbol: data[symbol]["prices"] for symbol in cfg["symbols"]}
    bt = Backtester(bt_cfg, cfg["symbols"], prices, signals)
    index = data[cfg["symbols"][0]]["factors"].index
    if date_range is None:
        masks = split_masks(index, cfg)
        mask = masks[split]
        days = index[mask]
    else:
        start_ts, end_ts = date_range
        days = index[(index >= start_ts) & (index <= end_ts)]
    if len(days) == 0:
        return None
    result = bt.run(days[0], days[-1])
    nav = result["nav"]
    if nav.empty:
        return None
    m = M.portfolio_metrics(nav["equity"], nav["daily_return"],
                            turnover=nav["turnover_proxy"], position_values=nav["position_value"])
    m["constraint_violations"] = result["constraint_violations"]
    m["n_orders"] = int(len(result["orders"]))
    m["final_cash"] = float(result.get("final_cash", 0.0))
    return {"metrics": m, "nav": nav, "orders": result["orders"], "plans": result["plans"]}


def buy_and_hold(cfg, data, split):
    """Benchmark B2: equal-weight buy and hold from the first day of the window."""
    masks = split_masks(data[cfg["symbols"][0]]["factors"].index, cfg)
    days = data[cfg["symbols"][0]]["factors"].index[masks[split]]
    if len(days) == 0:
        return None
    capital = float(cfg["account"]["initial_capital_usdt"])
    per = capital / len(cfg["symbols"])
    cash = 0.0
    holdings = {}
    for symbol in cfg["symbols"]:
        px = float(data[symbol]["prices"].loc[days[0], "open"])
        qty = per / px
        holdings[symbol] = qty
    nav = []
    for day in days:
        value = sum(holdings[s] * float(data[s]["prices"].loc[day, "close"]) for s in cfg["symbols"])
        nav.append(value)
    nav = pd.Series(nav, index=days)
    returns = nav.pct_change().fillna(0.0)
    m = M.portfolio_metrics(nav, returns, turnover=pd.Series(0.0, index=days),
                            position_values=nav)
    m["constraint_violations"] = 0
    m["n_orders"] = 0
    return {"metrics": m, "nav": nav.to_frame(), "orders": pd.DataFrame(), "plans": {}}


def cash_benchmark(cfg, data, split):
    masks = split_masks(data[cfg["symbols"][0]]["factors"].index, cfg)
    days = data[cfg["symbols"][0]]["factors"].index[masks[split]]
    nav = pd.Series([float(cfg["account"]["initial_capital_usdt"])] * len(days), index=days)
    returns = nav.pct_change().fillna(0.0)
    m = M.portfolio_metrics(nav, returns)
    m["constraint_violations"] = 0
    m["n_orders"] = 0
    return {"metrics": m, "nav": nav.to_frame(), "orders": pd.DataFrame(), "plans": {}}
