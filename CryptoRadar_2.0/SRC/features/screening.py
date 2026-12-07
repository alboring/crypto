"""Factor screening (pre-registered sec. 5) - TRAIN window only.

Steps: availability -> leakage audit -> univariate test -> BH-FDR -> stability.
Nothing here may look at the validation or OOS windows.
"""
from __future__ import annotations

import numpy as np
import pandas as pd
from scipy import stats


def benjamini_hochberg(pvalues) -> np.ndarray:
    """BH-FDR adjusted q-values (monotone, clipped to 1)."""
    p = np.asarray(pvalues, dtype=float)
    n = len(p)
    order = np.argsort(p)
    ranked = p[order]
    q = ranked * n / np.arange(1, n + 1)
    q = np.minimum.accumulate(q[::-1])[::-1]
    q = np.clip(q, 0.0, 1.0)
    out = np.empty(n, dtype=float)
    out[order] = q
    return out


def screen_factors(X: pd.DataFrame, y: pd.Series, max_missing_rate: float = 0.05,
                   fdr_q: float = 0.10, min_stability_ratio: float = 2.0 / 3.0,
                   n_subperiods: int = 3) -> pd.DataFrame:
    """Return one row per factor with screening diagnostics (train window only)."""
    y = pd.Series(y).astype(float)
    valid = y.notna()
    rows = []
    idx = np.flatnonzero(valid.to_numpy())
    n = len(idx)
    splits = np.array_split(idx, n_subperiods) if n >= n_subperiods else [idx]

    for name in X.columns:
        series = X[name]
        missing = float(series.isna().mean())
        mask = valid & series.notna()
        pair_x = series[mask].astype(float).to_numpy()
        pair_y = y[mask].astype(float).to_numpy()
        rho = np.nan
        p_mwu = np.nan
        if len(pair_x) > 20 and np.std(pair_x) > 0 and 0 < pair_y.sum() < len(pair_y):
            rho = float(stats.spearmanr(pair_x, pair_y).statistic)
            try:
                p_mwu = float(stats.mannwhitneyu(pair_x, pair_y, alternative="two-sided").pvalue)
            except ValueError:
                p_mwu = np.nan
        signs = []
        for block in splits:
            bmask = np.isin(idx, block) & series.notna().to_numpy()
            bx = series[bmask].astype(float).to_numpy()
            by = y[bmask].astype(float).to_numpy()
            if len(bx) > 20 and np.std(bx) > 0 and 0 < by.sum() < len(by):
                b_rho = float(stats.spearmanr(bx, by).statistic)
                if np.isfinite(b_rho):
                    signs.append(np.sign(b_rho))
        consistent = 0
        if signs:
            dominant = max(set(signs), key=signs.count)
            consistent = signs.count(dominant)
        stability = consistent / len(signs) if signs else 0.0
        rows.append({
            "factor": name,
            "missing_rate": missing,
            "n_obs": int(mask.sum()),
            "spearman": rho,
            "mwu_pvalue": p_mwu,
            "subperiod_sign_consistency": stability,
            "n_subperiods_with_data": len(signs),
            "passes_availability": missing <= max_missing_rate,
            "passes_stability": stability >= min_stability_ratio,
        })

    df = pd.DataFrame(rows)
    if df["mwu_pvalue"].notna().any():
        pvals = df["mwu_pvalue"].fillna(1.0).to_numpy()
        df["bh_qvalue"] = benjamini_hochberg(pvals)
    else:
        df["bh_qvalue"] = np.nan
    df["passes_fdr"] = df["bh_qvalue"].notna() & (df["bh_qvalue"] <= fdr_q)
    df["selected"] = (df["passes_availability"] & df["passes_stability"] & df["passes_fdr"])
    df = df.sort_values(["selected", "bh_qvalue", "factor"], ascending=[False, True, True])
    return df.reset_index(drop=True)


def ordered_selected_factors(screen_df: pd.DataFrame) -> list:
    sel = screen_df[screen_df["selected"]].copy()
    if sel.empty:
        return []
    sel = sel.sort_values(["bh_qvalue", "factor"], ascending=[True, True])
    return list(sel["factor"])
