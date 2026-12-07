"""Write the model cards of the active run into its own directory (A-12).

The release script (run_release.py) keeps producing the v1.3 release cards in
RELEASE/model_cards; the per-run cards live next to the run that produced them
(EXPERIMENTS/results/<run_id>/model_cards), so a new run never overwrites the
cards of an earlier one.
"""
from __future__ import annotations

import json
import os
import sys

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import ensure_dir, log  # noqa: E402
from pipeline.run_context import MODEL_CARDS_DIR, RUN_ID, SUMMARY_JSON  # noqa: E402
from pipeline.run_release import build_model_card  # noqa: E402


def main() -> int:
    with open(SUMMARY_JSON, encoding="utf-8") as fh:
        models = json.load(fh)
    ensure_dir(MODEL_CARDS_DIR)
    for tag, v in sorted(models.items()):
        with open(os.path.join(MODEL_CARDS_DIR, tag + "_model_card.md"), "w",
                  encoding="utf-8") as fh:
            fh.write(build_model_card(tag, v))
    log("model cards written: " + str(len(models)) + " -> " + MODEL_CARDS_DIR)
    print("model cards:", len(models), "->", MODEL_CARDS_DIR, "| run:", RUN_ID)
    return 0


if __name__ == "__main__":
    sys.exit(main())
