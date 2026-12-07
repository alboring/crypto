"""Read-only maintenance entry point: refresh the conditional probability table,
the drift expectations and the app research bundle (A-06.2 / A-13).

This script NEVER touches models, parameters, thresholds, the feature set or the
experiment registry. It refreshes derived read-only artifacts only and verifies
that the protected files are byte-identical before and after.

Usage:
    python SRC/pipeline/refresh_research_bundle.py --dry-run   # show what would run
    python SRC/pipeline/refresh_research_bundle.py             # refresh and verify
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import subprocess
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
REPO_ROOT = os.path.abspath(os.path.join(ROOT, ".."))
SRC = os.path.join(ROOT, "SRC")
PY = sys.executable

STEPS = [
    ("conditional probability table", [PY, os.path.join(SRC, "analysis", "conditional_stats.py")]),
    ("drift expectations (A-06.2)", [PY, os.path.join(SRC, "analysis", "build_drift_expectations.py")]),
    ("app research bundle", [PY, os.path.join(SRC, "pipeline", "run_app_bundle.py")]),
]

# Derived artifacts this entry point may rewrite.
OUTPUTS = [
    os.path.join(ROOT, "DATA", "conditional_statistics.csv"),
    os.path.join(ROOT, "RELEASE", "conditional_statistics.json"),
    os.path.join(ROOT, "RELEASE", "drift_expectations.json"),
    os.path.join(ROOT, "RELEASE", "app_research_bundle.json"),
    os.path.join(REPO_ROOT, "app", "src", "main", "assets", "research_bundle.json"),
]

# Strict JSON gate: the bundle must stay valid RFC 8259.  Python writes bare NaN
# tokens by default and Android's org.json rejects the whole document, which
# made the research page unreadable on a real device.
STRICT_JSON = [
    os.path.join(ROOT, "RELEASE", "app_research_bundle.json"),
    os.path.join(REPO_ROOT, "app", "src", "main", "assets", "research_bundle.json"),
]


def assert_strict_json(path: str) -> None:
    def _reject(name):
        raise ValueError("non-RFC 8259 constant in " + os.path.basename(path) + ": " + name)

    with open(path, "r", encoding="utf-8") as fh:
        json.load(fh, parse_constant=_reject)

# Protected files: a maintenance refresh must leave them byte-identical.
PROTECTED = [
    os.path.join(ROOT, "CONFIG", "research_config.yaml"),
    os.path.join(ROOT, "CONFIG", "production_config.yaml"),
    os.path.join(ROOT, "EXPERIMENTS", "experiment_registry.csv"),
    os.path.join(ROOT, "DATA", "snapshot_manifest", "stage1_data_snapshot_manifest.json"),
    os.path.join(ROOT, "SPEC", "experiment_preregistration.md"),
]


def sha256(path):
    if not os.path.exists(path):
        return None
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser(description="read-only research bundle refresh")
    parser.add_argument("--dry-run", action="store_true", help="only list the steps")
    args = parser.parse_args()

    print("run-scoped read-only refresh (A-06.2 / A-13)")
    for name, command in STEPS:
        print("  step:", name, "->", " ".join(os.path.basename(c) for c in command))
    if args.dry_run:
        print("\ndry run: nothing was executed.")
        return 0

    before = {path: sha256(path) for path in PROTECTED}
    for name, command in STEPS:
        print("\n==>", name)
        result = subprocess.run(command, cwd=ROOT)
        if result.returncode != 0:
            print("FAILED:", name, "exit", result.returncode)
            return result.returncode
    print("\n==>", "strict JSON gate (no NaN / Infinity)")
    for path in STRICT_JSON:
        assert_strict_json(path)
        print("   strict RFC 8259 JSON OK:", os.path.relpath(path, REPO_ROOT))
    after = {path: sha256(path) for path in PROTECTED}
    changed = [path for path in PROTECTED if before[path] != after[path]]
    if changed:
        print("\nERROR: the maintenance entry point modified protected files:")
        for path in changed:
            print("  ", path)
        return 1
    print("\nprotected files unchanged (hash verified):")
    for path in PROTECTED:
        print("  ", os.path.relpath(path, ROOT), (after[path] or "")[:16])
    print("\nrefreshed derived artifacts:")
    for path in OUTPUTS:
        digest = sha256(path)
        print("  ", os.path.relpath(path, ROOT), (digest[:16] if digest else "missing"))
    print("\nNOTE: app/src/main/assets/research_bundle.json is rewritten as well;")
    print("      rebuild the release APK afterwards if the app is to ship the new payload.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
