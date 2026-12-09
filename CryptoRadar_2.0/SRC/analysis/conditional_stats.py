# Stage 9 product bridge: regime-conditioned conditional statistics.
# Turns the raw four-dimension score into an interpretable, sample-size-honest
# statement: "in the current regime, a bottom score >= 50 was followed by a
# positive 30-day net return in X% of Y independent events".
# Research only; no lookahead, no admission conclusions.
from __future__ import annotations

import json
import os
import sys

import numpy as np
import pandas as pd
from scipy import stats

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
sys.path.insert(0, SRC)
from common.util import DATA, RELEASE, ensure_dir, log
from pipeline.pipeline_common import build_all, load_config

BOTTOM_BUCKETS = [(0, 49, "score<50"), (50, 74, "score 50-74"), (75, 100, "score>=75")]
TOP_BUCKETS = [(0, 49, "score<50"), (50, 69, "score 50-69"), (70, 100, "score>=70")]


def wilson_interval(k, n, z=1.96):
    if n == 0:
        return (None, None)
    p = k / n
    denom = 1.0 + z * z / n
    centre = (p + z * z / (2 * n)) / denom
    margin = z * np.sqrt(p * (1 - p) / n + z * z / (4 * n * n)) / denom
    return (float(max(0.0, centre - margin)), float(min(1.0, centre + margin)))


def effective_events(flags, max_lag=90):
    s = np.asarray([f for f in flags], dtype=float)
    n = len(s)
    if n < 10:
        return float(n)
    x = s - s.mean()
    denom = float(np.dot(x, x))
    if denom <= 0:
        return float(n)
    k_max = min(max_lag, n - 2)
    rho_sum = 0.0
    for k in range(1, k_max + 1):
        rho = float(np.dot(x[:-k], x[k:]) / denom)
        rho_sum += (1.0 - k / (k_max + 1.0)) * rho
    # Negative autocorrelation can push the estimator above n; cap at n because the
    # product surface must never claim more independent evidence than raw samples.
    return float(min(float(n), max(1.0, n / (1.0 + 2.0 * rho_sum))))


def cell_stats(frame, label_col, bucket, sign):
    sub = frame[(frame[label_col] >= bucket[0]) & (frame[label_col] <= bucket[1])]
    sub = sub[sub["_y"].notna()]
    n = int(len(sub))
    if n == 0:
        return {"n": 0, "n_eff": 0.0, "rate": None, "ci_lo": None, "ci_hi": None,
                "median_return": None, "mean_return": None}
    positive = int((sub["_y"] > 0.5).sum()) if sign > 0 else int((sub["_y"] < 0.5).sum())
    rate = positive / n
    lo, hi = wilson_interval(positive, n)
    return {
        "n": n,
        "n_eff": round(effective_events((sub["_y"] > 0.5).to_numpy() if sign > 0
                                        else (sub["_y"] < 0.5).to_numpy()), 1),
        "rate": round(rate, 4),
        "ci_lo": None if lo is None else round(lo, 4),
        "ci_hi": None if hi is None else round(hi, 4),
        "median_return": round(float(sub["_net_return"].median()), 5),
        "mean_return": round(float(sub["_net_return"].mean()), 5),
    }


def main():
    cfg = load_config()
    data = build_all(cfg)
    rows = []
    for symbol in cfg["symbols"]:
        factors = data[symbol]["factors"]
        labels = data[symbol]["labels"]
        joined = factors.join(labels, how="inner", suffixes=("", "_l"))
        for horizon in cfg["horizons"]:
            col = "label_up_" + str(horizon)
            net = "net_return_" + str(horizon)
            frame = pd.DataFrame({
                "_y": pd.to_numeric(joined[col], errors="coerce"),
                "_net_return": pd.to_numeric(joined[net], errors="coerce"),
                "bottom_score": pd.to_numeric(joined["baseline_bottom_score"], errors="coerce"),
                "top_score": pd.to_numeric(joined["baseline_top_score"], errors="coerce"),
                "regime": joined["market_regime_v2"].astype(str),
                "trend": joined["trend_regime"].astype(str),
                "vol": joined["vol_regime"].astype(str),
            })
            frame = frame[frame["_y"].notna()]
            for scope, scope_value in ([("all", "ALL")] +
                                       [("regime", r) for r in sorted(frame["regime"].unique())] +
                                       [("trend", r) for r in sorted(frame["trend"].unique())]):
                scope_frame = frame if scope == "all" else frame[frame[scope] == scope_value]
                overall = cell_stats(scope_frame, "bottom_score", (0, 100), +1)
                rows.append({
                    "symbol": symbol, "horizon_days": horizon, "side": "bottom",
                    "scope": scope, "scope_value": scope_value,
                    "bucket": "ALL", "bucket_lo": 0, "bucket_hi": 100,
                    "event": "positive_net_return", **overall,
                })
                for bucket in BOTTOM_BUCKETS:
                    stats_row = cell_stats(scope_frame, "bottom_score", bucket, +1)
                    rows.append({
                        "symbol": symbol, "horizon_days": horizon, "side": "bottom",
                        "scope": scope, "scope_value": scope_value,
                        "bucket": bucket[2], "bucket_lo": bucket[0], "bucket_hi": bucket[1],
                        "event": "positive_net_return", **stats_row,
                    })
                high = cell_stats(scope_frame, "bottom_score", (50, 100), +1)
                rows.append({
                    "symbol": symbol, "horizon_days": horizon, "side": "bottom",
                    "scope": scope, "scope_value": scope_value,
                    "bucket": "score>=50", "bucket_lo": 50, "bucket_hi": 100,
                    "event": "positive_net_return", **high,
                })
                for bucket in TOP_BUCKETS:
                    stats_row = cell_stats(scope_frame, "top_score", bucket, -1)
                    rows.append({
                        "symbol": symbol, "horizon_days": horizon, "side": "top",
                        "scope": scope, "scope_value": scope_value,
                        "bucket": bucket[2], "bucket_lo": bucket[0], "bucket_hi": bucket[1],
                        "event": "negative_net_return", **stats_row,
                    })
    # Pooled (all-symbol) rows: the same statistic computed across BTC+ETH+SOL.
    # Used ONLY as a gating statistic with an explicit sample-size label, never as
    # a training label (cross-symbol training stays forbidden by the task book).
    pooled_frames = []
    for horizon in cfg["horizons"]:
        col = "label_up_" + str(horizon)
        net = "net_return_" + str(horizon)
        frames = []
        for symbol in cfg["symbols"]:
            factors = data[symbol]["factors"]
            labels = data[symbol]["labels"]
            joined = factors.join(labels, how="inner", suffixes=("", "_l"))
            frames.append(pd.DataFrame({
                "_y": pd.to_numeric(joined[col], errors="coerce"),
                "_net_return": pd.to_numeric(joined[net], errors="coerce"),
                "bottom_score": pd.to_numeric(joined["baseline_bottom_score"], errors="coerce"),
                "top_score": pd.to_numeric(joined["baseline_top_score"], errors="coerce"),
                "regime": joined["market_regime_v2"].astype(str),
            }))
        frame = pd.concat(frames, ignore_index=True)
        frame = frame[frame["_y"].notna()]
        for regime in sorted(frame["regime"].unique()):
            scope_frame = frame[frame["regime"] == regime]
            overall = cell_stats(scope_frame, "bottom_score", (0, 100), +1)
            rows.append({
                "symbol": "ALL", "horizon_days": horizon, "side": "bottom",
                "scope": "pooled", "scope_value": regime,
                "bucket": "ALL", "bucket_lo": 0, "bucket_hi": 100,
                "event": "positive_net_return", **overall,
            })
            for bucket in BOTTOM_BUCKETS:
                st = cell_stats(scope_frame, "bottom_score", bucket, +1)
                rows.append({
                    "symbol": "ALL", "horizon_days": horizon, "side": "bottom",
                    "scope": "pooled", "scope_value": regime,
                    "bucket": bucket[2], "bucket_lo": bucket[0], "bucket_hi": bucket[1],
                    "event": "positive_net_return", **st,
                })

    for horizon in cfg["horizons"]:
        frames = []
        for symbol in cfg["symbols"]:
            factors = data[symbol]["factors"]
            labels = data[symbol]["labels"]
            joined = factors.join(labels, how="inner", suffixes=("", "_l"))
            frames.append(pd.DataFrame({
                "_y": pd.to_numeric(joined["label_up_" + str(horizon)], errors="coerce"),
                "_net_return": pd.to_numeric(joined["net_return_" + str(horizon)], errors="coerce"),
                "bottom_score": pd.to_numeric(joined["baseline_bottom_score"], errors="coerce"),
                "top_score": pd.to_numeric(joined["baseline_top_score"], errors="coerce"),
                "regime": joined["market_regime_v2"].astype(str),
            }))
        frame = pd.concat(frames, ignore_index=True)
        frame = frame[frame["_y"].notna()]
        for regime in sorted(frame["regime"].unique()):
            scope_frame = frame[frame["regime"] == regime]
            overall = cell_stats(scope_frame, "bottom_score", (0, 100), +1)
            rows.append({
                "symbol": "ALL", "horizon_days": horizon, "side": "bottom",
                "scope": "pooled", "scope_value": regime, "bucket": "ALL",
                "bucket_lo": 0, "bucket_hi": 100,
                "event": "positive_net_return", **overall,
            })
            high = cell_stats(scope_frame, "bottom_score", (50, 100), +1)
            rows.append({
                "symbol": "ALL", "horizon_days": horizon, "side": "bottom",
                "scope": "pooled", "scope_value": regime, "bucket": "score>=50",
                "bucket_lo": 50, "bucket_hi": 100,
                "event": "positive_net_return", **high,
            })
            for bucket in BOTTOM_BUCKETS:
                st = cell_stats(scope_frame, "bottom_score", bucket, +1)
                rows.append({
                    "symbol": "ALL", "horizon_days": horizon, "side": "bottom",
                    "scope": "pooled", "scope_value": regime,
                    "bucket": bucket[2], "bucket_lo": bucket[0], "bucket_hi": bucket[1],
                    "event": "positive_net_return", **st,
                })

    table = pd.DataFrame(rows)
    ensure_dir(DATA)
    table.to_csv(os.path.join(DATA, "conditional_statistics.csv"), index=False, encoding="utf-8")

    # Compact payload for the APK: only the cells that a user can actually act on.
    # The pooled (BTC+ETH+SOL, same regime) rows travel with them: they are the
    # fallback for sparse single-coin score bands, e.g. SOL in range_high.
    actionable = table[(table["scope"].isin(["regime", "pooled"])) & (table["n"] >= 10)].copy()
    payload = {
        "generated_at_utc": pd.Timestamp.utcnow().isoformat(),
        "source": "CryptoRadar_2.0 research dataset (Binance spot + Gate/Binance funding + F&G)",
        "disclaimer": "条件概率来自历史样本，不是预测保证；每格都给出独立事件数 n_eff，"
                      "样本不足时该格不可用。研究模型未准入，本表仅用于解释历史关系。"
                      "symbol=ALL 且 regime 非 ALL 的格为 BTC+ETH+SOL 同状态跨币池化格，"
                      "仅用于稀疏分数段的兜底展示，不得当作训练标签。",
        "buckets": {
            "bottom": [{"id": b[2], "lo": b[0], "hi": b[1]} for b in BOTTOM_BUCKETS],
            "top": [{"id": b[2], "lo": b[0], "hi": b[1]} for b in TOP_BUCKETS],
        },
        "cells": [
            {"symbol": r["symbol"], "horizon_days": int(r["horizon_days"]), "side": r["side"],
             "regime": r["scope_value"], "bucket": r["bucket"], "n": int(r["n"]),
             "n_eff": float(r["n_eff"]), "rate": r["rate"], "ci_lo": r["ci_lo"], "ci_hi": r["ci_hi"],
             "median_return": r["median_return"], "mean_return": r["mean_return"],
             "event": r["event"]}
            for _, r in actionable.iterrows()
        ],
    }
    ensure_dir(RELEASE)
    with open(os.path.join(RELEASE, "conditional_statistics.json"), "w", encoding="utf-8") as fh:
        json.dump(payload, fh, ensure_ascii=False, indent=1)

    log("conditional statistics rows=" + str(len(table)) + " actionable=" + str(len(actionable)))
    print(table[table["scope"] == "regime"][
        ["symbol", "horizon_days", "side", "scope_value", "bucket", "n", "n_eff", "rate",
         "ci_lo", "ci_hi", "median_return"]].head(30).to_string(index=False))
    print("actionable cells (n>=10):", len(actionable))
    return 0


if __name__ == "__main__":
    sys.exit(main())
