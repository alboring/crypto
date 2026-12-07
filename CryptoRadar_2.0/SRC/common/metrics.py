"""Pre-registered metric implementations (see SPEC/experiment_preregistration.md sec. 14).

All portfolio metrics are daily-frequency, computed on the portfolio NAV series,
with risk-free rate 0 and annualization factor 365.
"""
from __future__ import annotations

import numpy as np
import pandas as pd

ANNUALIZATION = 365.0
EPS = 1e-12


def _clean(y, p):
    y = np.asarray(y, dtype=float)
    p = np.asarray(p, dtype=float)
    mask = np.isfinite(y) & np.isfinite(p)
    return y[mask], p[mask]


def brier_score(y, p) -> float:
    y, p = _clean(y, p)
    if len(y) == 0:
        return float("nan")
    return float(np.mean((p - y) ** 2))


def log_loss(y, p, eps: float = 1e-12) -> float:
    y, p = _clean(y, p)
    if len(y) == 0:
        return float("nan")
    p = np.clip(p, eps, 1.0 - eps)
    return float(-np.mean(y * np.log(p) + (1 - y) * np.log(1 - p)))


def expected_calibration_error(y, p, n_bins: int = 10) -> float:
    y, p = _clean(y, p)
    if len(y) == 0:
        return float("nan")
    edges = np.linspace(0.0, 1.0, n_bins + 1)
    total = 0
    for i in range(n_bins):
        lo, hi = edges[i], edges[i + 1]
        if i == n_bins - 1:
            mask = (p >= lo) & (p <= hi)
        else:
            mask = (p >= lo) & (p < hi)
        if mask.sum() == 0:
            continue
        total += mask.sum() / len(y) * abs(y[mask].mean() - p[mask].mean())
    return float(total)


def reliability_table(y, p, n_bins: int = 10) -> list:
    y, p = _clean(y, p)
    edges = np.linspace(0.0, 1.0, n_bins + 1)
    rows = []
    for i in range(n_bins):
        lo, hi = edges[i], edges[i + 1]
        if i == n_bins - 1:
            mask = (p >= lo) & (p <= hi)
        else:
            mask = (p >= lo) & (p < hi)
        n = int(mask.sum())
        rows.append({
            "bin_lo": float(lo), "bin_hi": float(hi), "n": n,
            "mean_predicted": float(p[mask].mean()) if n else None,
            "observed_rate": float(y[mask].mean()) if n else None,
            "gap": float(abs(y[mask].mean() - p[mask].mean())) if n else None,
        })
    return rows


def calibration_intercept_slope(y, p, eps: float = 1e-6) -> dict:
    """Logistic recalibration of y on logit(p): intercept and slope."""
    y, p = _clean(y, p)
    if len(y) < 20:
        return {"intercept": None, "slope": None, "n": int(len(y)), "status": "INSUFFICIENT_SAMPLES"}
    q = np.clip(p, eps, 1 - eps)
    z = np.log(q / (1 - q))
    X = np.column_stack([np.ones(len(z)), z])
    w = np.zeros(2)
    for _ in range(100):
        eta = X @ w
        p_hat = 1.0 / (1.0 + np.exp(-eta))
        W = np.clip(p_hat * (1 - p_hat), EPS, None)
        grad = X.T @ (y - p_hat)
        H = X.T @ (X * W[:, None]) + 1e-8 * np.eye(2)
        try:
            step = np.linalg.solve(H, grad)
        except np.linalg.LinAlgError:
            return {"intercept": None, "slope": None, "n": int(len(y)), "status": "SINGULAR"}
        w = w + step
        if np.max(np.abs(step)) < 1e-10:
            break
    return {"intercept": float(w[0]), "slope": float(w[1]), "n": int(len(y)), "status": "OK"}


def block_bootstrap_ci(values, block: int = 30, n_boot: int = 1000, seed: int = 20261207,
                       stat=np.mean, alpha: float = 0.05) -> dict:
    """Block bootstrap confidence interval for a statistic of a daily series."""
    v = np.asarray([x for x in values if np.isfinite(x)], dtype=float)
    if len(v) < max(block * 2, 10):
        return {"point": float(stat(v)) if len(v) else float("nan"), "lo": None, "hi": None,
                "n": int(len(v)), "status": "INSUFFICIENT_SAMPLES"}
    rng = np.random.default_rng(seed)
    n = len(v)
    n_blocks = int(np.ceil(n / block))
    starts = rng.integers(0, max(1, n - block + 1), size=(n_boot, n_blocks))
    stats = []
    for i in range(n_boot):
        sample = np.concatenate([v[s:s + block] for s in starts[i]])[:n]
        stats.append(float(stat(sample)))
    stats = np.array(stats)
    return {"point": float(stat(v)), "lo": float(np.quantile(stats, alpha / 2)),
            "hi": float(np.quantile(stats, 1 - alpha / 2)), "n": int(n),
            "status": "OK", "n_boot": n_boot, "block": block}


def max_drawdown(nav) -> dict:
    nav = np.asarray([x for x in nav if np.isfinite(x)], dtype=float)
    if len(nav) < 2:
        return {"max_drawdown": float("nan"), "peak_index": None, "trough_index": None}
    running_max = np.maximum.accumulate(nav)
    dd = nav / running_max - 1.0
    trough = int(np.argmin(dd))
    peak = int(np.argmax(nav[:trough + 1])) if trough > 0 else 0
    return {"max_drawdown": float(dd[trough]), "peak_index": peak, "trough_index": trough,
            "peak_nav": float(nav[peak]), "trough_nav": float(nav[trough])}


def sharpe_ratio(daily_returns, annualization: float = ANNUALIZATION) -> float:
    r = np.asarray([x for x in daily_returns if np.isfinite(x)], dtype=float)
    if len(r) < 2 or r.std(ddof=1) == 0:
        return float("nan")
    return float(r.mean() / r.std(ddof=1) * np.sqrt(annualization))


def sortino_ratio(daily_returns, annualization: float = ANNUALIZATION) -> float:
    r = np.asarray([x for x in daily_returns if np.isfinite(x)], dtype=float)
    if len(r) < 2:
        return float("nan")
    downside = r[r < 0]
    dd = np.sqrt(np.mean(np.square(downside))) if len(downside) else 0.0
    if dd == 0:
        return float("nan")
    return float(r.mean() / dd * np.sqrt(annualization))


def profit_factor(daily_returns) -> float:
    r = np.asarray([x for x in daily_returns if np.isfinite(x)], dtype=float)
    pos = r[r > 0].sum()
    neg = -r[r < 0].sum()
    if neg <= 0:
        return float("nan")
    return float(pos / neg)


def win_rate(daily_returns) -> float:
    r = np.asarray([x for x in daily_returns if np.isfinite(x)], dtype=float)
    if len(r) == 0:
        return float("nan")
    return float((r > 0).mean())


def avg_win_loss_ratio(daily_returns) -> float:
    r = np.asarray([x for x in daily_returns if np.isfinite(x)], dtype=float)
    wins = r[r > 0]
    losses = r[r < 0]
    if len(wins) == 0 or len(losses) == 0:
        return float("nan")
    return float(wins.mean() / abs(losses.mean()))


def total_return(nav) -> float:
    nav = np.asarray([x for x in nav if np.isfinite(x)], dtype=float)
    if len(nav) < 2 or nav[0] <= 0:
        return float("nan")
    return float(nav[-1] / nav[0] - 1.0)


def annualized_return(nav, annualization: float = ANNUALIZATION) -> float:
    nav = np.asarray([x for x in nav if np.isfinite(x)], dtype=float)
    if len(nav) < 2 or nav[0] <= 0:
        return float("nan")
    days = len(nav) - 1
    if days <= 0:
        return float("nan")
    return float((nav[-1] / nav[0]) ** (annualization / days) - 1.0)


def turnover_ratio(daily_turnover, nav) -> float:
    t = np.asarray([x for x in daily_turnover if np.isfinite(x)], dtype=float)
    n = np.asarray([x for x in nav if np.isfinite(x)], dtype=float)
    if len(t) == 0 or len(n) == 0 or n.mean() == 0:
        return float("nan")
    return float(t.sum() / n.mean())


def capital_utilization(position_values, nav) -> float:
    p = np.asarray([x for x in position_values if np.isfinite(x)], dtype=float)
    n = np.asarray([x for x in nav if np.isfinite(x)], dtype=float)
    if len(p) == 0 or len(n) == 0 or n.mean() == 0:
        return float("nan")
    return float(p.mean() / n.mean())


def rmse(pred, actual) -> float:
    p = np.asarray(pred, dtype=float)
    a = np.asarray(actual, dtype=float)
    mask = np.isfinite(p) & np.isfinite(a)
    if mask.sum() == 0:
        return float("nan")
    return float(np.sqrt(np.mean((p[mask] - a[mask]) ** 2)))


def portfolio_metrics(nav_series, daily_returns, turnover=None, position_values=None,
                      annualization: float = ANNUALIZATION) -> dict:
    nav = list(nav_series)
    md = max_drawdown(nav)
    out = {
        "total_return": total_return(nav),
        "annualized_return": annualized_return(nav, annualization),
        "max_drawdown": md["max_drawdown"],
        "max_drawdown_peak_index": md["peak_index"],
        "max_drawdown_trough_index": md["trough_index"],
        "sharpe": sharpe_ratio(daily_returns, annualization),
        "sortino": sortino_ratio(daily_returns, annualization),
        "profit_factor": profit_factor(daily_returns),
        "win_rate": win_rate(daily_returns),
        "avg_win_loss_ratio": avg_win_loss_ratio(daily_returns),
        "days": len(nav),
    }
    if turnover is not None:
        out["turnover_annualized"] = turnover_ratio(turnover, nav) * annualization / max(1, len(nav) - 1)
    if position_values is not None:
        out["capital_utilization"] = capital_utilization(position_values, nav)
    return out
