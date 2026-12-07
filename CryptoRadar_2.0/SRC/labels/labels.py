"""Stage 2 label construction.

Time rules (master task book sec. 4.1), all in UTC:
  * signal day D uses only data completed through the close of D
  * entry  = open of day D+1
  * exit   = open of day D+1+N
  * label interval = [open(D+1), open(D+1+N))
  * R_net(N) = P_exit / P_entry - 1 - round_trip_cost_rate

Label separation (pre-registered sec. 9):
  * bottom task label  : label_up_N   (net of cost, matches the trading decision)
  * top task label     : label_down_N (PRICE only, no cost, no position input)
  * price path labels  : max_path_drawdown_N, tail_event_20_N (price only)
  * Hold Risk is a decision-layer output and is never a training label.

The label cost and the backtest execution cost are recorded separately so the
same fee is never charged twice (prediction label vs simulated fill).
"""
from __future__ import annotations

import numpy as np
import pandas as pd

HORIZONS = (7, 30, 90)


def build_labels(daily: pd.DataFrame, horizons=HORIZONS, round_trip_cost_rate: float = 0.003,
                 label_version: str = "v1.0") -> pd.DataFrame:
    """Return a frame with one block of label columns per horizon."""
    out = pd.DataFrame(index=daily.index)
    out["open"] = daily["open"].astype(float)
    out["close"] = daily["close"].astype(float)
    out["low"] = daily["low"].astype(float)
    out["high"] = daily["high"].astype(float)

    for n in horizons:
        entry = daily["open"].astype(float).shift(-1)
        exit_ = daily["open"].astype(float).shift(-(1 + n))
        gross = exit_ / entry - 1.0
        net = gross - round_trip_cost_rate
        out["entry_open_" + str(n)] = entry
        out["exit_open_" + str(n)] = exit_
        out["gross_return_" + str(n)] = gross
        out["net_return_" + str(n)] = net
        out["label_up_" + str(n)] = (net > 0).astype(float).where(np.isfinite(net))
        out["label_down_" + str(n)] = (gross < 0).astype(float).where(np.isfinite(gross))
        window_min_low = daily["low"].astype(float).rolling(n, min_periods=n).min().shift(-n)
        window_max_high = daily["high"].astype(float).rolling(n, min_periods=n).max().shift(-n)
        window_min_close = daily["close"].astype(float).rolling(n, min_periods=n).min().shift(-n)
        out["mae_" + str(n)] = window_min_low / entry - 1.0
        out["mfe_" + str(n)] = window_max_high / entry - 1.0
        out["max_path_drawdown_" + str(n)] = window_min_close / entry - 1.0
        out["tail_event_20_" + str(n)] = (out["mae_" + str(n)] <= -0.20).astype(float)
        out["tail_event_30_" + str(n)] = (out["mae_" + str(n)] <= -0.30).astype(float)
    out["label_version"] = label_version
    out["round_trip_cost_rate"] = round_trip_cost_rate
    return out


def label_availability(labels: pd.DataFrame, horizon: int) -> pd.Series:
    """True where the label is fully observable (entry and exit both present)."""
    return labels["net_return_" + str(horizon)].notna()


def effective_independent_events(binary_series: pd.Series, max_lag: int = 90) -> dict:
    """Effective independent sample size for an overlapping binary label series.

    Bartlett-weighted stationary-approximation effective sample size
    N_eff = N / (1 + 2 * sum (1 - k/(K+1)) * rho_k), rho_k = sample
    autocorrelation of the binary indicator series.  Overlapping label windows
    make rho_k > 0, so N_eff < N.
    """
    s = pd.Series(binary_series).dropna().astype(float)
    n = len(s)
    if n < 10:
        return {"n_rows": int(n), "n_eff": float(n), "method": "insufficient_data"}
    x = s.to_numpy()
    x = x - x.mean()
    denom = float(np.dot(x, x))
    k_max = min(max_lag, n - 2)
    rho_sum = 0.0
    rhos = []
    for k in range(1, k_max + 1):
        rho = float(np.dot(x[:-k], x[k:])) / denom if denom > 0 else 0.0
        rhos.append(rho)
        rho_sum += (1.0 - k / (k_max + 1.0)) * rho
    neff = n / (1.0 + 2.0 * rho_sum)
    return {
        "n_rows": int(n),
        "n_eff": float(max(1.0, neff)),
        "n_eff_ratio": float(max(1.0, neff) / n),
        "max_lag_used": int(k_max),
        "method": "bartlett_weighted_autocorrelation_ess",
        "mean_autocorr_lag1": rhos[0] if rhos else None,
    }
