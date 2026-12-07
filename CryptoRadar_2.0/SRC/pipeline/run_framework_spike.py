# Feasibility spike for the P0 evaluation-framework rebuild.
# Runs the FROZEN decision layer over multiple windows against risk-matched
# benchmarks. This is a METHODOLOGY test, not a new OOS evaluation: it produces
# no admission conclusion and does not modify any frozen research artifact.
from __future__ import annotations

import json
import os
import sys
import time

import numpy as np
import pandas as pd
from scipy import stats

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
sys.path.insert(0, SRC)
from common import metrics as M
from common.util import RESULTS, ensure_dir, log
from pipeline.pipeline_common import build_all, load_config, split_masks
from pipeline.run_strategies import (_apply_regime_support, _regime_support,
                                     _run_backtest, build_signal_frames)

ROOT = "D:/crypto/CryptoRadar_2.0"
WINDOWS = [
    ("W1", "2021-12-01", "2022-05-31"),
    ("W2", "2022-06-01", "2022-11-30"),
    ("W3", "2022-12-01", "2023-05-31"),
    ("W4", "2023-06-01", "2023-11-30"),
    ("W5", "2023-12-01", "2024-05-31"),
    ("W6", "2024-06-01", "2024-11-30"),
    ("W7", "2024-12-01", "2025-05-31"),
    ("W8", "2025-06-01", "2025-11-30"),
    ("W9", "2025-12-01", "2026-05-31"),
    ("W10", "2026-06-01", "2026-12-06"),
]
TARGET_VOL = 0.40


def newey_west_alpha(x, y, lags=10):
    n = len(x)
    if n < 30:
        return None, None
    X = np.column_stack([np.ones(n), x])
    beta, *_ = np.linalg.lstsq(X, y, rcond=None)
    resid = y - X @ beta
    xtx_inv = np.linalg.inv(X.T @ X)
    S = (X * resid[:, None]).T @ (X * resid[:, None])
    for lag in range(1, lags + 1):
        w = 1.0 - lag / (lags + 1.0)
        gamma = (X[lag:] * resid[lag:, None]).T @ (X[:-lag] * resid[:-lag, None])
        S += w * (gamma + gamma.T)
    var = xtx_inv @ S @ xtx_inv
    se = float(np.sqrt(max(var[0, 0], 1e-18)))
    return float(beta[0]), se


def vol_target_benchmark(cfg, data, start, end):
    # Equal-weight crypto basket, exposure scaled to a target volatility.
    index = data[cfg["symbols"][0]]["factors"].index
    days = index[(index >= start) & (index <= end)]
    if len(days) == 0:
        return None
    capital = float(cfg["account"]["initial_capital_usdt"])
    per = capital / len(cfg["symbols"])
    shares = {}
    for symbol in cfg["symbols"]:
        px = data[symbol]["prices"]
        shares[symbol] = per / float(px.loc[days[0], "open"])
    nav = []
    exposures = []
    for day in days:
        value = 0.0
        for symbol in cfg["symbols"]:
            px = data[symbol]["prices"]
            value += shares[symbol] * float(px.loc[day, "close"])
        vol = data[cfg["symbols"][0]]["factors"]["vol_30d_annualized"].loc[day]
        exposure = 1.0
        if np.isfinite(vol) and vol > 0:
            exposure = float(min(1.0, TARGET_VOL / vol))
        nav.append(value * exposure)
        exposures.append(exposure)
    series = pd.Series(nav, index=days)
    returns = series.pct_change().fillna(0.0)
    m = M.portfolio_metrics(series, returns)
    m["avg_exposure"] = float(np.mean(exposures))
    return {"metrics": m, "nav": series, "exposure": float(np.mean(exposures))}


def buy_hold(cfg, data, start, end):
    index = data[cfg["symbols"][0]]["factors"].index
    days = index[(index >= start) & (index <= end)]
    if len(days) == 0:
        return None
    capital = float(cfg["account"]["initial_capital_usdt"])
    per = capital / len(cfg["symbols"])
    shares = {}
    for symbol in cfg["symbols"]:
        px = data[symbol]["prices"]
        shares[symbol] = per / float(px.loc[days[0], "open"])
    nav = []
    for day in days:
        value = 0.0
        for symbol in cfg["symbols"]:
            px = data[symbol]["prices"]
            value += shares[symbol] * float(px.loc[day, "close"])
        nav.append(value)
    series = pd.Series(nav, index=days)
    returns = series.pct_change().fillna(0.0)
    m = M.portfolio_metrics(series, returns)
    m["avg_exposure"] = 1.0
    return {"metrics": m, "nav": series, "exposure": 1.0}


def main():
    t0 = time.time()
    cfg = load_config()
    data = build_all(cfg)
    with open(os.path.join(RESULTS, "stage45_selection.json"), encoding="utf-8") as fh:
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
        bh = buy_hold(cfg, data, start, end)
        vt = vol_target_benchmark(cfg, data, start, end)
        if strat is None or bh is None or vt is None:
            continue
        sr = strat["nav"]["daily_return"].to_numpy()
        br = bh["nav"].pct_change().fillna(0.0).to_numpy()
        vr = vt["nav"].pct_change().fillna(0.0).to_numpy()
        alpha_bh, se_bh = newey_west_alpha(br, sr)
        alpha_vt, se_vt = newey_west_alpha(vr, sr)
        sm = strat["metrics"]
        bm = bh["metrics"]
        vm = vt["metrics"]
        fac = data["BTC"]["factors"]
        regime = fac["market_regime"].loc[start:end].mode()
        regime = regime[0] if len(regime) else "?"
        labels = data["BTC"]["labels"]
        joined = fac.join(labels, how="inner", suffixes=("", "_l"))
        win = joined.loc[start:end]
        y30 = pd.to_numeric(win["label_up_30"], errors="coerce")
        score = pd.to_numeric(win["baseline_bottom_score"], errors="coerce")
        ok = y30.notna() & score.notna()
        rho = float(stats.spearmanr(score[ok], y30[ok]).statistic) if ok.sum() > 30 else float("nan")
        rows.append({
            "window": tag, "start": start_s, "end": end_s, "days": int(len(bh["nav"])),
            "regime": regime,
            "strategy_return": sm["total_return"], "strategy_sharpe": sm["sharpe"],
            "strategy_maxdd": sm["max_drawdown"], "strategy_exposure": float(
                (strat["nav"]["position_value"] / strat["nav"]["equity"]).mean()),
            "strategy_orders": sm["n_orders"], "strategy_violations": sm["constraint_violations"],
            "bh_return": bm["total_return"], "bh_sharpe": bm["sharpe"], "bh_maxdd": bm["max_drawdown"],
            "vt_return": vm["total_return"], "vt_sharpe": vm["sharpe"],
            "vt_exposure": vt["exposure"],
            "alpha_vs_bh": alpha_bh, "alpha_vs_bh_t": (alpha_bh / se_bh) if se_bh else None,
            "alpha_vs_vt": alpha_vt, "alpha_vs_vt_t": (alpha_vt / se_vt) if se_vt else None,
            "base_rate_30d": float(y30.mean()) if y30.notna().any() else None,
            "fourdim_rho_30d": rho,
        })
        log(tag + " " + str(start_s) + ".." + str(end_s) + " regime=" + regime
            + " strat=" + ("%.3f" % sm["total_return"]) + " bh=" + ("%.3f" % bm["total_return"])
            + " vt=" + ("%.3f" % vm["total_return"]) + " alpha_bh_t="
            + (("%.2f" % rows[-1]["alpha_vs_bh_t"]) if rows[-1]["alpha_vs_bh_t"] is not None else "-"))

    df = pd.DataFrame(rows)
    ensure_dir(RESULTS)
    df.to_csv(os.path.join(RESULTS, "framework_spike_windows.csv"), index=False, encoding="utf-8")
    summary = {
        "windows": len(df),
        "elapsed_seconds": round(time.time() - t0, 1),
        "alpha_vs_bh_positive_windows": int((df["alpha_vs_bh"] > 0).sum()),
        "alpha_vs_vt_positive_windows": int((df["alpha_vs_vt"] > 0).sum()),
        "alpha_vs_bh_t_significant_windows": int((df["alpha_vs_bh_t"].abs() > 1.96).sum()),
        "strategy_beats_bh_windows": int((df["strategy_return"] > df["bh_return"]).sum()),
        "strategy_beats_vt_windows": int((df["strategy_return"] > df["vt_return"]).sum()),
        "base_rate_30d_min": float(df["base_rate_30d"].min()),
        "base_rate_30d_max": float(df["base_rate_30d"].max()),
        "fourdim_rho_sign_flips": int(((df["fourdim_rho_30d"].shift(1) * df["fourdim_rho_30d"]) < 0).sum()),
        "total_constraint_violations": int(df["strategy_violations"].sum()),
    }
    with open(os.path.join(RESULTS, "framework_spike_summary.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)
    print(json.dumps(summary, ensure_ascii=False, indent=1))
    print(df[["window", "regime", "strategy_return", "bh_return", "vt_return",
              "alpha_vs_bh", "alpha_vs_bh_t", "strategy_exposure", "base_rate_30d",
              "fourdim_rho_30d"]].to_string(index=False))


if __name__ == "__main__":
    sys.exit(main())
