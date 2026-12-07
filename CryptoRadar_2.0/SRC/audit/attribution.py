# Evaluation framework v2: alpha attribution against risk-matched benchmarks.
from __future__ import annotations

import numpy as np
import pandas as pd

from backtest.benchmarks import newey_west_ols


def attribute(strategy_returns, benchmark_returns, label: str) -> dict:
    result = newey_west_ols(benchmark_returns, strategy_returns)
    result["benchmark"] = label
    return result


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
