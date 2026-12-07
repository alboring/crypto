"""Unit tests for the decision-layer defect fixes (amendment A-12).

Run:  python -m unittest discover -s SRC/tests -v

These tests are pure unit tests: they do not touch the filesystem, the data
layer or any result artifact.
"""
from __future__ import annotations

import os
import sys
import unittest

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from calibration.calibration import (cross_fitted_raw_scores,  # noqa: E402
                                     fit_calibrator_crossfit)
from pipeline.run_strategies import _apply_regime_support  # noqa: E402


class RegimeSupportTest(unittest.TestCase):
    """CONF-01: the regime term must follow the support table, not a constant."""

    def _signals(self):
        index = pd.to_datetime(["2026-01-01", "2026-01-02", "2026-01-03", "2026-01-04"])
        frame = pd.DataFrame({
            "market_regime": ["bull_normal", "bull_normal", "range_normal", "bear_low"],
            "confidence_data": [1.0, 1.0, 1.0, 1.0],
            "confidence_calibration": [1.0, 1.0, 1.0, 1.0],
            "confidence_model_uncertainty": [1.0, 1.0, 1.0, 1.0],
        }, index=index)
        support = {"BTC": {
            "bull_normal": {"n": 50, "hit_rate": 0.83, "status": "OK"},
            "range_normal": {"n": 40, "hit_rate": 0.91, "status": "OK"},
        }}
        return {"BTC": frame}, support

    def test_regime_support_follows_the_support_table(self):
        signals, support = self._signals()
        _apply_regime_support(signals, support)
        applied = list(signals["BTC"]["confidence_regime_support"])
        self.assertEqual([round(v, 6) for v in applied], [0.83, 0.83, 0.91, 0.5])

    def test_regime_support_is_not_the_constant_half(self):
        signals, support = self._signals()
        _apply_regime_support(signals, support)
        applied = signals["BTC"]["confidence_regime_support"].to_numpy(dtype=float)
        self.assertTrue(np.any(np.abs(applied - 0.5) > 1e-9),
                        "the regime term collapsed to the 0.5 default again")

    def test_confidence_overall_uses_the_regime_term(self):
        signals, support = self._signals()
        _apply_regime_support(signals, support)
        overall = list(signals["BTC"]["confidence_overall"])
        self.assertEqual([round(v, 6) for v in overall], [0.83, 0.83, 0.91, 0.5])

    def test_missing_regime_falls_back_to_half(self):
        signals, support = self._signals()
        _apply_regime_support(signals, support)
        # bear_low is absent from the VAL support table -> default 0.5
        self.assertAlmostEqual(float(signals["BTC"]["confidence_regime_support"].iloc[-1]), 0.5)


class _FakeModel:
    def __init__(self, p):
        self.p = float(p)

    def predict_proba(self, X):
        return np.full(len(X), self.p)


class CrossFittedCalibrationTest(unittest.TestCase):
    """A-12 / CAL-01: the calibrator is fitted on TRAIN out-of-fold scores only."""

    def test_constant_input_is_labelled_constant_baseline(self):
        cal, info = fit_calibrator_crossfit(
            np.full(200, 0.5), np.array([0.0, 1.0] * 100), k=5, neff=50.0)
        self.assertEqual(info["status"], "CONSTANT_BASELINE")
        self.assertEqual(info["chosen"], "identity_raw_model_score")

    def test_family_is_selected_inside_train(self):
        rng = np.random.default_rng(20261207)
        p = rng.uniform(0.2, 0.8, 400)
        y = (rng.uniform(size=400) < p).astype(float)
        cal, info = fit_calibrator_crossfit(p, y, k=5, neff=100.0)
        self.assertEqual(info["method"], "cross_fitted_train_kfold")
        self.assertIn(info["chosen"], ("isotonic", "platt"))
        self.assertTrue(info["families"])
        for family in info["families"].values():
            self.assertIn("oof_brier", family)
            self.assertIn("oof_ece", family)

    def test_evidence_gate_is_not_relaxed(self):
        rng = np.random.default_rng(20261207)
        p = rng.uniform(0.2, 0.8, 400)
        y = (rng.uniform(size=400) < p).astype(float)
        cal, info = fit_calibrator_crossfit(p, y, k=5, neff=14.0)
        self.assertEqual(info["status"], "INSUFFICIENT_EVIDENCE")

    def test_cross_fitted_raw_scores_cover_every_row(self):
        X = pd.DataFrame({"f": np.arange(100.0)})
        y = pd.Series((np.arange(100) % 3 == 0).astype(float))

        def fit_fn(spec, X_train, y_train):
            return _FakeModel(float(np.mean(y_train)))

        oof = cross_fitted_raw_scores({"id": "x"}, X, y, fit_fn, k=5)
        self.assertEqual(len(oof), len(y))
        self.assertTrue(np.isfinite(oof).all())
        # every fold must be predicted by a model that did not see that fold
        self.assertLess(float(np.std(oof)), 0.2)


if __name__ == "__main__":
    unittest.main()
