"""Stage 3 model layer (pre-registered sec. 4, 6).

Model families
  M0  unconditional base rate (no features)          - required benchmark
  M1  four-dimension score as a single feature       - original-baseline comparison
  M2  L2 logistic regression on the full factor set
  M3  L2 logistic regression on the screened subset (k in {3,5,8})
  M4  histogram gradient boosting

Every fit uses the TRAIN window only; selection uses the VAL window only.
"""
from __future__ import annotations

import numpy as np
import pandas as pd
from sklearn.ensemble import HistGradientBoostingClassifier
from sklearn.linear_model import LogisticRegression
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import StandardScaler

SEED = 20261207


class BaseRateModel:
    kind = "base_rate"

    def __init__(self, value: float):
        self.value = float(value)

    def predict_proba(self, X) -> np.ndarray:
        return np.full(len(X), self.value, dtype=float)

    def params(self) -> dict:
        return {"kind": self.kind, "base_rate": self.value}


class LogisticModel:
    kind = "logistic"

    def __init__(self, pipe: Pipeline, features: list, C: float):
        self.pipe = pipe
        self.features = features
        self.C = C

    def predict_proba(self, X: pd.DataFrame) -> np.ndarray:
        return self.pipe.predict_proba(X[self.features])[:, 1]

    def params(self) -> dict:
        coef = self.pipe.named_steps["logistic"].coef_[0]
        return {"kind": self.kind, "C": self.C, "features": self.features,
                "coefficients": {f: float(c) for f, c in zip(self.features, coef)}}


class HGBModel:
    kind = "hgb"

    def __init__(self, model, features: list, params: dict):
        self.model = model
        self.features = features
        self.params_cfg = params

    def predict_proba(self, X: pd.DataFrame) -> np.ndarray:
        return self.model.predict_proba(X[self.features])[:, 1]

    def params(self) -> dict:
        return {"kind": self.kind, "features": self.features, "params": self.params_cfg}


def fit_base_rate(y_train) -> BaseRateModel:
    y = np.asarray(y_train, dtype=float)
    y = y[np.isfinite(y)]
    value = float(y.mean()) if len(y) else 0.5
    return BaseRateModel(value)


def fit_logistic(X_train: pd.DataFrame, y_train, features: list, C: float = 1.0,
                 seed: int = SEED) -> LogisticModel:
    X = X_train[features]
    y = np.asarray(y_train, dtype=float)
    pipe = Pipeline([
        ("scaler", StandardScaler()),
        ("logistic", LogisticRegression(C=C, max_iter=2000, solver="lbfgs", random_state=seed)),
    ])
    pipe.fit(X, y)
    return LogisticModel(pipe, list(features), C)


def fit_hgb(X_train: pd.DataFrame, y_train, features: list, max_depth: int = 3,
            seed: int = SEED) -> HGBModel:
    X = X_train[features]
    y = np.asarray(y_train, dtype=float)
    params = {"max_depth": max_depth, "max_iter": 200, "learning_rate": 0.05,
              "random_state": seed, "min_samples_leaf": 30, "l2_regularization": 1.0}
    model = HistGradientBoostingClassifier(**params)
    model.fit(X, y)
    return HGBModel(model, list(features), params)


def candidate_specs(factor_names: list, baseline_feature: str, screened_order: list,
                     c_grid=(0.01, 0.1, 1.0, 10.0), k_grid=(3, 5, 8),
                     hgb_depth_grid=(2, 3)) -> list:
    """Pre-registered candidate list for one task."""
    specs = [{"id": "M0_unconditional", "family": "M0", "features": [], "params": {}},
             {"id": "M1_four_dimension", "family": "M1", "features": [baseline_feature], "params": {}}]
    for c in c_grid:
        specs.append({"id": "M2_logistic_full_C" + str(c), "family": "M2",
                      "features": list(factor_names), "params": {"C": c}})
    ordered = [f for f in screened_order if f in factor_names]
    for k in k_grid:
        if len(ordered) >= k:
            specs.append({"id": "M3_logistic_subset_k" + str(k), "family": "M3",
                          "features": ordered[:k], "params": {"C": 1.0, "k": k}})
    for depth in hgb_depth_grid:
        specs.append({"id": "M4_hgb_depth" + str(depth), "family": "M4",
                      "features": list(factor_names), "params": {"max_depth": depth}})
    return specs


def fit_spec(spec: dict, X_train: pd.DataFrame, y_train) -> object:
    family = spec["family"]
    if family == "M0":
        return fit_base_rate(y_train)
    if family == "M1":
        return fit_logistic(X_train, y_train, spec["features"], C=1.0)
    if family == "M2":
        return fit_logistic(X_train, y_train, spec["features"], C=spec["params"]["C"])
    if family == "M3":
        return fit_logistic(X_train, y_train, spec["features"], C=spec["params"]["C"])
    if family == "M4":
        return fit_hgb(X_train, y_train, spec["features"], spec["params"]["max_depth"])
    raise ValueError("unknown model family: " + str(family))


def select_best(candidates: list, X_val: pd.DataFrame, y_val, brier_fn, logloss_fn,
                ece_fn, n_blocks: int = 3) -> dict:
    """Pre-registered selection: validation Brier, then log loss, then ECE, then complexity.

    A candidate must also be the best in at least two of three validation sub-blocks
    to be considered stable.
    """
    if not candidates:
        raise ValueError("no candidate model could be fitted for this task")
    scored = []
    for cand in candidates:
        p = cand["model"].predict_proba(X_val)
        scored.append({
            "id": cand["id"],
            "family": cand["family"],
            "val_brier": brier_fn(y_val, p),
            "val_log_loss": logloss_fn(y_val, p),
            "val_ece": ece_fn(y_val, p),
            "n_params": len(cand["spec"]["features"]) + 1,
        })
    ranked = sorted(scored, key=lambda r: (r["val_brier"], r["val_log_loss"], r["val_ece"],
                                           r["n_params"]))
    yv = pd.Series(y_val).reset_index(drop=True)
    blocks = np.array_split(np.arange(len(yv)), n_blocks)
    block_rank = {c["id"]: [] for c in candidates}
    for block in blocks:
        if len(block) == 0:
            continue
        pb = []
        for cand in candidates:
            p = cand["model"].predict_proba(X_val.iloc[block])
            pb.append((cand["id"], brier_fn(yv.iloc[block], p)))
        best = sorted(pb, key=lambda t: t[1])[0][0]
        for cid, _ in pb:
            block_rank[cid].append(1 if cid == best else 0)
    for row in scored:
        row["val_block_wins"] = int(sum(block_rank[row["id"]]))
        row["stable"] = row["val_block_wins"] >= 2
    best = ranked[0]
    return {"ranking": scored, "best_id": best["id"], "best_row": best}
