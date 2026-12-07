"""Active-run context (amendment A-12): every pipeline artifact is run-scoped.

Run isolation
-------------
Each research run owns a directory under `EXPERIMENTS/results/` so that a new
run never overwrites the artifacts of an earlier one:

===== ===========================================================
run   directory / notes
===== ===========================================================
run1  `EXPERIMENTS/results/models`, `screening`, `predictions`
run2  `EXPERIMENTS/results/post_p0_retrain/` (summaries, cards)
run3  `EXPERIMENTS/results/run3/`
===== ===========================================================

The active run is selected with the environment variable
`CRYPTO_RADAR_RUN_ID` (default: `run3`). The experiment registry stays a
single append-only ledger on purpose: a run must not fork the history.

Nothing in this module writes anything; it only resolves paths.
"""
from __future__ import annotations

import os

from common.util import RESULTS

RUN_ID = (os.environ.get("CRYPTO_RADAR_RUN_ID") or "run3").strip() or "run3"

#: Directory that owns every artifact of the active run.
RUN_DIR = os.path.join(RESULTS, RUN_ID)

MODEL_DIR = os.path.join(RUN_DIR, "models")
SCREEN_DIR = os.path.join(RUN_DIR, "screening")
PRED_DIR = os.path.join(RUN_DIR, "predictions")
MODEL_CARDS_DIR = os.path.join(RUN_DIR, "model_cards")
DECISION_DIR = os.path.join(RUN_DIR, "decision_layer")
PROB_ANALYSIS_DIR = os.path.join(DECISION_DIR, "prob_analysis")
ACTIVATION_DEBUG_DIR = os.path.join(DECISION_DIR, "activation_debug")
VALIDATION_DIR = os.path.join(RUN_DIR, "validation")
FRAMEWORK_DIR = os.path.join(RUN_DIR, "framework_v2")

#: Run-scoped stage outputs.
SUMMARY_JSON = os.path.join(RUN_DIR, "stage3_model_summary.json")
SELECTION_JSON = os.path.join(RUN_DIR, "stage45_selection.json")
FRAMEWORK_WINDOWS_CSV = os.path.join(FRAMEWORK_DIR, "framework_v2_windows.csv")
FRAMEWORK_SUMMARY_JSON = os.path.join(FRAMEWORK_DIR, "framework_v2_summary.json")

#: Canonical "current run" pointers. These are overwritten on purpose (they are
#: pointers, not history); the archived copy of every earlier run stays in that
#: run's own directory (and in git history).
CANONICAL_SUMMARY_JSON = os.path.join(RESULTS, "stage3_model_summary.json")
CANONICAL_SELECTION_JSON = os.path.join(RESULTS, "stage45_selection.json")
CANONICAL_FRAMEWORK_WINDOWS_CSV = os.path.join(RESULTS, "framework_v2_windows.csv")


def describe() -> dict:
    """Machine-readable description of the active run (written into summaries)."""
    return {
        "run_id": RUN_ID,
        "run_dir": RUN_DIR,
        "model_dir": MODEL_DIR,
        "summary_json": SUMMARY_JSON,
        "selection_json": SELECTION_JSON,
        "isolation": "amendment A-12: one directory per run; earlier runs are never overwritten",
    }
