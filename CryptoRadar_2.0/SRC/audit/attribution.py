# Evaluation framework v2: alpha attribution against risk-matched benchmarks.
from __future__ import annotations

import numpy as np
import pandas as pd

from backtest.benchmarks import newey_west_ols


def attribute(strategy_returns, benchmark_returns, label: str) -> dict:
    result = newey_west_ols(benchmark_returns, strategy_returns)
    result["benchmark"] = label
    return result


def block_bootstrap_alpha(benchmark_returns, strategy_returns, block: int = 10,
                           n_boot: int = 1000, seed: int = 20261207) -> dict:
    """Moving-block bootstrap CI for the OLS alpha of the strategy on the benchmark.

    The block length matches the Newey-West lag (10) so the two intervals are
    built on the same dependence assumption. Blocks are drawn with replacement
    from the paired (benchmark, strategy) return series.
    """
    import numpy as np

    x = np.asarray(benchmark_returns, dtype=float)
    y = np.asarray(strategy_returns, dtype=float)
    mask = np.isfinite(x) & np.isfinite(y)
    x, y = x[mask], y[mask]
    n = len(x)
    out = {"alpha_ci_lo": None, "alpha_ci_hi": None, "alpha_boot_median": None,
           "n_boot": 0, "block": int(block), "status": "OK"}
    if n < 30:
        out["status"] = "INSUFFICIENT_SAMPLES"
        return out
    if float(np.std(x)) < 1e-12:
        out["status"] = "DEGENERATE_BENCHMARK"
        return out
    rng = np.random.default_rng(seed)
    n_blocks = int(np.ceil(n / float(block)))
    alphas = []
    for _ in range(int(n_boot)):
        starts = rng.integers(0, max(1, n - block + 1), size=n_blocks)
        idx = np.concatenate([np.arange(s, min(s + block, n)) for s in starts])[:n]
        xb, yb = x[idx], y[idx]
        if len(xb) < 30 or float(np.std(xb)) < 1e-12:
            continue
        design = np.column_stack([np.ones(len(xb)), xb])
        beta, *_ = np.linalg.lstsq(design, yb, rcond=None)
        alphas.append(float(beta[0]))
    if len(alphas) < 100:
        out["status"] = "INSUFFICIENT_BOOTSTRAP_SAMPLES"
        return out
    arr = np.asarray(alphas, dtype=float)
    out["alpha_ci_lo"] = float(np.percentile(arr, 2.5))
    out["alpha_ci_hi"] = float(np.percentile(arr, 97.5))
    out["alpha_boot_median"] = float(np.median(arr))
    out["n_boot"] = int(len(arr))
    return out


def attribute_all(strategy_returns, benchmarks: dict) -> dict:
    out = {}
    for label, series in benchmarks.items():
        out[label] = attribute(strategy_returns, series, label)
    return out


def regime_of_window(factors, start, end) -> str:
    slice_ = factors["market_regime_v2"].loc[start:end]
    if len(slice_) == 0:
        return "unknown"
    modes = slice_.value_counts()
    return str(modes.index[0])


def base_rate_of_window(labels, horizon: int, start, end) -> float:
    column = "label_up_" + str(horizon)
    series = labels[column].loc[start:end].dropna()
    return float(series.mean()) if len(series) else float("nan")
