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
