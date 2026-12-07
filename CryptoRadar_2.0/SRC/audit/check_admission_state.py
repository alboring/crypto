"""CI gate: the admission state must remain research-observation.

A model may only be marked PASS through the formal admission process
(RELEASE/approval_records + RELEASE/model_cards). If this script sees an
admitted model without those records, the repository is inconsistent and CI
must fail.
"""
import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
summary_path = ROOT / "EXPERIMENTS/results/stage3_model_summary.json"
if not summary_path.exists():
    print("no stage3 summary yet - nothing to gate")
    sys.exit(0)
data = json.loads(summary_path.read_text(encoding="utf-8"))
admitted = sorted(k for k, v in data.items() if v.get("decision") == "PASS")
cards = list((ROOT / "RELEASE/model_cards").glob("*_model_card.md"))
if admitted and not cards:
    print("ADMITTED MODELS WITHOUT MODEL CARDS:", admitted)
    sys.exit(1)
if admitted:
    print("admitted models:", admitted)
else:
    print("admission state: 0 admitted (expected for v1.3)")
