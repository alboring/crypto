"""Overfitting controls (pre-registered sec. 15).

* Deflated Sharpe Ratio (Bailey & Lopez de Prado)
* White's Reality Check (block bootstrap over the strategy family)
* Probability of Backtest Overfitting via CSCV (combinatorially symmetric
  cross validation)

These are diagnostics on the research itself, not trading signals.
"""
from __future__ import annotations

import itertools
import math

import numpy as np
from scipy import stats as sps

EULER_MASCHERONI = 0.5772156649015329


def _clean_returns(r):
    return np.asarray([x for x in r if np.isfinite(x)], dtype=float)


def deflated_sharpe_ratio(returns, trials: int, annualization: float = 365.0) -> dict:
    """DSR with a normal-theory expected maximum Sharpe under the null."""
    r = _clean_returns(returns)
    n = len(r)
    if n < 20:
        return {"status": "INSUFFICIENT_SAMPLES", "n": int(n)}
    sd = r.std(ddof=1)
    if sd == 0:
        return {"status": "DEGENERATE", "n": int(n)}
    sr = r.mean() / sd * math.sqrt(annualization)
    skew = float(sps.skew(r))
    kurt = float(sps.kurtosis(r, fisher=False))
    n_trials = max(1, int(trials))
    # expected maximum of N standard normals (Euler approximation)
    if n_trials == 1:
        e_max = 0.0
    else:
        e_max = (1.0 - EULER_MASCHERONI) * sps.norm.ppf(1.0 - 1.0 / n_trials)
    # variance of the estimated Sharpe under non-normal returns
    var_sharpe = (1.0 + kurt / 4.0 - skew ** 2 / 6.0) / (n - 1.0)
    sr0 = math.sqrt(max(var_sharpe, 1e-12)) * e_max * math.sqrt(annualization)
    denom = math.sqrt(max(1e-12, 1.0 - skew * sr + (kurt - 1.0) / 4.0 * sr ** 2))
    z = (sr - sr0) * math.sqrt(n - 1.0) / denom
    p = float(1.0 - sps.norm.cdf(z))
    return {
        "status": "OK", "n": int(n), "sharpe": float(sr), "sr0_expected_max": float(sr0),
        "deflated_sharpe": float(sr), "z_score": float(z), "p_value": p,
        "skew": skew, "kurtosis": kurt, "trials": n_trials,
        "method": "Bailey_Lopez_de Prado_dsr_normal_theory",
    }


def white_reality_check(strategy_returns: dict, benchmark_returns, block: int = 30,
                        n_boot: int = 1000, seed: int = 20261207) -> dict:
    """White's Reality Check on the family of strategies vs a benchmark.

    strategy_returns: {name: daily return array}; benchmark_returns: array.
    Returns the bootstrap p-value of the hypothesis that no strategy has a
    positive mean excess return over the benchmark.
    """
    bench = _clean_returns(benchmark_returns)
    names = list(strategy_returns.keys())
    if not names or len(bench) < block * 2:
        return {"status": "INSUFFICIENT_SAMPLES"}
    length = min(len(bench), min(len(_clean_returns(strategy_returns[n])) for n in names))
    bench = bench[:length]
    diffs = np.vstack([_clean_returns(strategy_returns[n])[:length] - bench for n in names])
    observed = float(diffs.mean(axis=1).max())
    if observed <= 0:
        return {"status": "OK", "observed_max_mean": observed, "p_value": 1.0,
                "n_strategies": len(names), "n_obs": int(length),
                "note": "no strategy beats the benchmark on average"}
    rng = np.random.default_rng(seed)
    n = length
    n_blocks = int(math.ceil(n / block))
    starts = rng.integers(0, max(1, n - block + 1), size=(n_boot, n_blocks))
    counts = 0
    for i in range(n_boot):
        idx = np.concatenate([np.arange(s, s + block) for s in starts[i]])[:n]
        idx = np.clip(idx, 0, n - 1)
        boot = diffs[:, idx].mean(axis=1)
        if boot.max() >= observed:
            counts += 1
    return {"status": "OK", "observed_max_mean": observed,
            "p_value": float((counts + 1) / (n_boot + 1)), "n_strategies": len(names),
            "n_obs": int(n), "block": block, "n_boot": n_boot}


def probability_of_backtest_overfitting(strategy_returns: dict, n_splits: int = 8) -> dict:
    """CSCV estimate of PBO (probability the OOS-selected strategy underperforms)."""
    names = list(strategy_returns.keys())
    if len(names) < 2:
        return {"status": "INSUFFICIENT_STRATEGIES"}
    matrix = []
    length = None
    for n in names:
        r = _clean_returns(strategy_returns[n])
        length = len(r) if length is None else min(length, len(r))
    if length is None or length < n_splits * 2:
        return {"status": "INSUFFICIENT_SAMPLES", "n_obs": int(length or 0)}
    for n in names:
        matrix.append(_clean_returns(strategy_returns[n])[:length])
    matrix = np.vstack(matrix)
    blocks = np.array_split(np.arange(length), n_splits)
    half = n_splits // 2
    lambdas = []
    combos = 0
    for combo in itertools.combinations(range(n_splits), half):
        is_idx = np.concatenate([blocks[i] for i in combo])
        oos_idx = np.concatenate([blocks[i] for i in range(n_splits) if i not in combo])
        is_perf = matrix[:, is_idx].mean(axis=1)
        oos_perf = matrix[:, oos_idx].mean(axis=1)
        is_rank = sps.rankdata(is_perf)
        oos_rank = sps.rankdata(oos_perf)
        n = len(names)
        for i in range(n):
            w = is_rank[i] / (n + 1.0)
            w = min(max(w, 1e-9), 1 - 1e-9)
            lambda_is = math.log(w / (1 - w))
            w_o = oos_rank[i] / (n + 1.0)
            w_o = min(max(w_o, 1e-9), 1 - 1e-9)
            lambda_oos = math.log(w_o / (1 - w_o))
            lambdas.append({"combination": str(combo), "strategy": names[i],
                            "lambda_is": lambda_is, "lambda_oos": lambda_oos,
                            "logit_diff": lambda_oos - lambda_is})
        combos += 1
    worse = [x for x in lambdas if x["logit_diff"] < 0]
    pbo = len(worse) / len(lambdas) if lambdas else float("nan")
    if pbo < 0.2:
        grade = "LOW_OVERFIT"
    elif pbo < 0.5:
        grade = "MODERATE_OVERFIT"
    else:
        grade = "HIGH_OVERFIT"
    return {"status": "OK", "pbo": float(pbo), "n_combinations": combos,
            "n_splits": n_splits, "n_strategies": len(names), "n_obs": int(length),
            "degradation_grade": grade,
            "mean_logit_diff": float(np.mean([x["logit_diff"] for x in lambdas]))}
