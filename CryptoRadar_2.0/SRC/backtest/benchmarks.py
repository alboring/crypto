# Evaluation framework v2 (amendment A-04): risk-matched benchmarks and
# alpha attribution. The v1 framework compared a near-cash strategy against a
# fully invested benchmark, which made "hold cash" look like skill.
from __future__ import annotations

import numpy as np
import pandas as pd

EXPOSURE_FLOOR = 0.02      # average exposure below this -> degenerate, not comparable
MIN_TRADES = 3            # fewer than this many fills -> degenerate


def equal_exposure_benchmark(cfg, data, start, end, target_exposure: float):
    # Buy-and-hold scaled to the exposure the strategy actually took.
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
        nav.append(value * target_exposure)
    series = pd.Series(nav, index=days)
    returns = series.pct_change().fillna(0.0)
    return {"nav": series, "returns": returns, "exposure": float(target_exposure)}


def vol_target_benchmark(cfg, data, start, end, target_vol: float = 0.40):
    # Buy-and-hold with exposure scaled to a target volatility.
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
    vol_series = data[cfg["symbols"][0]]["factors"]["vol_30d_annualized"]
    for day in days:
        value = 0.0
        for symbol in cfg["symbols"]:
            px = data[symbol]["prices"]
            value += shares[symbol] * float(px.loc[day, "close"])
        vol = vol_series.loc[day] if day in vol_series.index else np.nan
        exposure = 1.0
        if np.isfinite(vol) and vol > 0:
            exposure = float(min(1.0, target_vol / vol))
        nav.append(value * exposure)
        exposures.append(exposure)
    series = pd.Series(nav, index=days)
    returns = series.pct_change().fillna(0.0)
    return {"nav": series, "returns": returns, "exposure": float(np.mean(exposures))}


def newey_west_ols(x, y, lags: int = 10):
    # Returns (alpha, beta, se_alpha, t_alpha) with a Newey-West corrected error.
    x = np.asarray(x, dtype=float)
    y = np.asarray(y, dtype=float)
    mask = np.isfinite(x) & np.isfinite(y)
    x, y = x[mask], y[mask]
    n = len(x)
    if n < 30:
        return {"alpha": None, "beta": None, "se_alpha": None, "t_alpha": None,
                "alpha_ci_lo": None, "alpha_ci_hi": None, "alpha_annualized": None,
                "n": int(n), "status": "INSUFFICIENT_SAMPLES"}
    if float(np.std(x)) < 1e-12:
        # The benchmark has no variation (for example an equal-exposure benchmark at
        # zero exposure). Attribution is undefined, so it is reported as such.
        return {"alpha": None, "beta": None, "se_alpha": None, "t_alpha": None,
                "alpha_ci_lo": None, "alpha_ci_hi": None, "alpha_annualized": None,
                "n": int(n), "status": "DEGENERATE_BENCHMARK"}
    X = np.column_stack([np.ones(n), x])
    beta, *_ = np.linalg.lstsq(X, y, rcond=None)
    resid = y - X @ beta
    xtx_inv = np.linalg.pinv(X.T @ X)
    S = (X * resid[:, None]).T @ (X * resid[:, None])
    for lag in range(1, lags + 1):
        w = 1.0 - lag / (lags + 1.0)
        gamma = (X[lag:] * resid[lag:, None]).T @ (X[:-lag] * resid[:-lag, None])
        S += w * (gamma + gamma.T)
    var = xtx_inv @ S @ xtx_inv
    se = float(np.sqrt(max(var[0, 0], 1e-18)))
    return {
        "alpha": float(beta[0]), "beta": float(beta[1]), "se_alpha": se,
        "t_alpha": float(beta[0] / se) if se > 0 else None,
        "alpha_ci_lo": float(beta[0] - 1.96 * se), "alpha_ci_hi": float(beta[0] + 1.96 * se),
        "alpha_annualized": float(beta[0] * 365), "n": int(n), "status": "OK",
    }


def exposure_check(strategy_nav, n_orders: int):
    # Average exposure of the strategy inside the evaluation window.
    if strategy_nav is None or len(strategy_nav) == 0:
        return {"avg_exposure": 0.0, "n_orders": int(n_orders), "degenerate": True,
                "reason": "NO_DATA"}
    equity = strategy_nav["equity"]
    position = strategy_nav["position_value"]
    avg = float((position / equity.replace(0, np.nan)).mean())
    degenerate = (avg < EXPOSURE_FLOOR) or (n_orders < MIN_TRADES)
    reason = ""
    if avg < EXPOSURE_FLOOR:
        reason = "EXPOSURE_BELOW_FLOOR"
    elif n_orders < MIN_TRADES:
        reason = "TRADES_BELOW_FLOOR"
    return {"avg_exposure": avg, "n_orders": int(n_orders), "degenerate": bool(degenerate),
            "reason": reason}
