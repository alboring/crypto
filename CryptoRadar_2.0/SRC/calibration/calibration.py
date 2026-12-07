"""Probability calibration (pre-registered sec. 7).

Primary: isotonic regression fitted on the VALIDATION window only.
Fallback: Platt scaling, used when the pre-registered rule selects it
(isotonic validation Brier worse than Platt validation Brier).
Outputs that were not calibrated are labelled 'raw_model_score'.
"""
from __future__ import annotations

import numpy as np
from sklearn.isotonic import IsotonicRegression
from sklearn.linear_model import LogisticRegression

import sys, os
SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)
from common import metrics as M  # noqa: E402

EPS = 1e-6


class IdentityCalibrator:
    name = "identity_raw_model_score"

    def apply(self, p):
        return np.asarray(p, dtype=float)

    def to_dict(self):
        return {"name": self.name}


class IsotonicCalibrator:
    name = "isotonic"

    def __init__(self):
        self.model = IsotonicRegression(out_of_bounds="clip", y_min=0.0, y_max=1.0)

    def fit(self, p_val, y_val):
        p = np.asarray(p_val, dtype=float)
        y = np.asarray(y_val, dtype=float)
        mask = np.isfinite(p) & np.isfinite(y)
        self.model.fit(p[mask], y[mask])
        return self

    def apply(self, p):
        p = np.asarray(p, dtype=float)
        out = self.model.predict(np.clip(p, 0.0, 1.0))
        return np.clip(out, 0.0, 1.0)

    def to_dict(self):
        return {"name": self.name, "n_thresholds": len(getattr(self.model, "X_thresholds_", []))}


class PlattCalibrator:
    name = "platt"

    def __init__(self, seed: int = 20261207):
        self.model = LogisticRegression(C=1e6, solver="lbfgs", max_iter=1000, random_state=seed)

    @staticmethod
    def _logit(p):
        q = np.clip(np.asarray(p, dtype=float), EPS, 1 - EPS)
        return np.log(q / (1 - q))

    def fit(self, p_val, y_val):
        p = np.asarray(p_val, dtype=float)
        y = np.asarray(y_val, dtype=float)
        mask = np.isfinite(p) & np.isfinite(y)
        if mask.sum() < 20 or y[mask].std() == 0:
            return IdentityCalibrator()
        self.model.fit(self._logit(p[mask]).reshape(-1, 1), y[mask])
        return self

    def apply(self, p):
        z = self._logit(p).reshape(-1, 1)
        return np.clip(self.model.predict_proba(z)[:, 1], 0.0, 1.0)

    def to_dict(self):
        coef = None
        intercept = None
        try:
            coef = float(self.model.coef_[0][0])
            intercept = float(self.model.intercept_[0])
        except Exception:
            pass
        return {"name": self.name, "slope": coef, "intercept": intercept}


def fit_calibrator(p_val, y_val, min_neff: float = 15.0, neff: float = None):
    """Fit the pre-registered calibrator; refuse to calibrate on thin evidence."""
    if neff is not None and neff < min_neff:
        return IdentityCalibrator(), {"status": "INSUFFICIENT_EVIDENCE",
                                     "reason": "val_n_eff_below_" + str(min_neff)}
    iso = IsotonicCalibrator().fit(p_val, y_val)
    platt = PlattCalibrator().fit(p_val, y_val)
    b_iso = M.brier_score(y_val, iso.apply(p_val))
    b_platt = M.brier_score(y_val, platt.apply(p_val))
    if not np.isfinite(b_iso):
        chosen, name = IdentityCalibrator(), "identity_raw_model_score"
    elif np.isfinite(b_platt) and b_platt < b_iso:
        chosen, name = platt, "platt"
    else:
        chosen, name = iso, "isotonic"
    info = {
        "status": "OK",
        "chosen": name,
        "val_brier_isotonic": b_iso,
        "val_brier_platt": b_platt,
        "val_brier_raw": M.brier_score(y_val, p_val),
        "val_neff": neff,
        "min_neff_required": min_neff,
    }
    return chosen, info


# ---------------------------------------------------------------------------
# Amendment A-12: TRAIN-internal cross-fitted calibration.
#
# The pre-registered (A-03) protocol fitted the calibrator on the VAL window
# and picked the family by VAL Brier. That is an in-sample fit: it produced
# VAL_ECE = 0 for several tasks and made confidence_calibration meaningless.
# Under A-12 the calibrator is fitted on TRAIN-only out-of-fold raw scores and
# the family is selected inside TRAIN, so VAL and OOS labels never enter the
# calibration fit or its selection. The VAL ECE computed downstream is then an
# out-of-sample ECE.
# ---------------------------------------------------------------------------


def _take(values, idx):
    """Positional take that works for both pandas Series and numpy arrays."""
    if hasattr(values, "iloc"):
        return values.iloc[idx]
    return values[idx]


def _fold_bounds(n: int, k: int):
    """Time-contiguous folds (no shuffle): the label horizon is never crossed."""
    edges = np.linspace(0, n, k + 1)
    return [(int(edges[i]), int(edges[i + 1])) for i in range(k)]


def cross_fitted_raw_scores(spec, X_train, y_train, fit_fn, k: int = 5):
    """Out-of-fold raw probabilities over TRAIN.

    Fold i is predicted by a model fitted on TRAIN minus fold i, so the score
    used to fit the calibrator never comes from a model that saw that row.
    """
    n = len(y_train)
    oof = np.full(n, np.nan)
    for lo, hi in _fold_bounds(n, k):
        if hi <= lo:
            continue
        train_idx = np.concatenate([np.arange(0, lo), np.arange(hi, n)])
        test_idx = np.arange(lo, hi)
        if len(train_idx) < 20 or len(test_idx) < 1:
            continue
        model = fit_fn(spec, X_train.iloc[train_idx], _take(y_train, train_idx))
        oof[test_idx] = model.predict_proba(X_train.iloc[test_idx])
    return oof


def _build_calibrator(family: str):
    return IsotonicCalibrator() if family == "isotonic" else PlattCalibrator()


def _cross_fitted_calibrated(p, y, k, family):
    """Pooled cross-fitted calibrated probabilities for one calibrator family."""
    n = len(p)
    out = np.full(n, np.nan)
    for lo, hi in _fold_bounds(n, k):
        if hi <= lo:
            continue
        test_idx = np.arange(lo, hi)
        train_idx = np.concatenate([np.arange(0, lo), np.arange(hi, n)])
        tr_mask = np.isfinite(p[train_idx]) & np.isfinite(y[train_idx])
        te_mask = np.isfinite(p[test_idx]) & np.isfinite(y[test_idx])
        if tr_mask.sum() < 20 or te_mask.sum() == 0:
            continue
        cal = _build_calibrator(family).fit(p[train_idx][tr_mask], y[train_idx][tr_mask])
        out[test_idx[te_mask]] = cal.apply(p[test_idx][te_mask])
    return out


def fit_calibrator_crossfit(p_oof, y_train, k: int = 5, min_neff: float = 15.0,
                            neff: float = None, n_bins: int = 10,
                            families=("isotonic", "platt")):
    """Fit and select the calibrator on TRAIN-only out-of-fold scores (A-12).

    Returns (calibrator, info). The family is chosen by the pooled
    out-of-fold Brier *inside TRAIN* (tie -> Platt); the production calibrator
    is then fitted on the pooled TRAIN out-of-fold raw scores.
    """
    p = np.asarray(p_oof, dtype=float)
    y = np.asarray(y_train, dtype=float)
    mask = np.isfinite(p) & np.isfinite(y)
    info = {
        "method": "cross_fitted_train_kfold",
        "k_folds": int(k),
        "status": "OK",
        "chosen": None,
        "families": {},
    }
    if neff is not None and neff < min_neff:
        info["status"] = "INSUFFICIENT_EVIDENCE"
        info["reason"] = "train_n_eff_below_" + str(min_neff)
        return IdentityCalibrator(), info
    if int(mask.sum()) < 40:
        info["status"] = "INSUFFICIENT_EVIDENCE"
        info["reason"] = "train_out_of_fold_rows_below_40"
        return IdentityCalibrator(), info
    if float(np.std(p[mask])) < 1e-12:
        # The selected model is the unconditional baseline: its "probability" is
        # the base rate, not a model judgement (A-12: CONSTANT_BASELINE).
        info["status"] = "CONSTANT_BASELINE"
        info["reason"] = "raw_probability_constant"
        info["chosen"] = "identity_raw_model_score"
        return IdentityCalibrator(), info
    for family in families:
        cal_oof = _cross_fitted_calibrated(p, y, k, family)
        good = np.isfinite(cal_oof) & mask
        if int(good.sum()) < 20:
            continue
        info["families"][family] = {
            "oof_brier": float(M.brier_score(y[good], cal_oof[good])),
            "oof_ece": float(M.expected_calibration_error(y[good], cal_oof[good], n_bins)),
            "n": int(good.sum()),
        }
    if not info["families"]:
        info["status"] = "INSUFFICIENT_EVIDENCE"
        info["reason"] = "no_family_produced_cross_fitted_predictions"
        return IdentityCalibrator(), info
    chosen = sorted(info["families"].items(),
                    key=lambda kv: (kv[1]["oof_brier"], 0 if kv[0] == "platt" else 1))[0][0]
    calibrator = _build_calibrator(chosen).fit(p[mask], y[mask])
    if isinstance(calibrator, IdentityCalibrator):
        info["chosen"] = "identity_raw_model_score"
        info["status"] = "IDENTITY_FALLBACK"
    else:
        info["chosen"] = chosen
    cal_applied = calibrator.apply(p[mask])
    info["train_oof_brier_production_fit"] = float(M.brier_score(y[mask], cal_applied))
    info["train_oof_ece_production_fit"] = float(
        M.expected_calibration_error(y[mask], cal_applied, n_bins))
    info["note"] = ("train_oof_*_production_fit applies the production calibrator to the "
                    "same rows it was fitted on; the honest estimate is "
                    "families[chosen].oof_brier / oof_ece (nested cross-fit).")
    info["n_train_out_of_fold"] = int(mask.sum())
    return calibrator, info


def calibration_report(y, p_raw, p_cal, n_bins: int = 10) -> dict:
    return {
        "n": int(len(y)),
        "raw": {"brier": M.brier_score(y, p_raw), "log_loss": M.log_loss(y, p_raw),
                "ece": M.expected_calibration_error(y, p_raw, n_bins)},
        "calibrated": {"brier": M.brier_score(y, p_cal), "log_loss": M.log_loss(y, p_cal),
                       "ece": M.expected_calibration_error(y, p_cal, n_bins)},
        "reliability_raw": M.reliability_table(y, p_raw, n_bins),
        "reliability_calibrated": M.reliability_table(y, p_cal, n_bins),
        "calibration_fit": M.calibration_intercept_slope(y, p_cal),
    }
