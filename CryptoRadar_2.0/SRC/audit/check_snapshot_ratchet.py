"""CI ratchet for the snapshot manifest (audit issue SNAP-01).

The known backlog of snapshot mismatches is recorded in snapshot_baseline.json.
CI fails only when the current mismatch count is HIGHER than that baseline, so
new drift is blocked immediately while the known backlog is worked down.
"""
import json
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
baseline = json.loads((ROOT / "SRC/audit/snapshot_baseline.json").read_text(encoding="utf-8"))
known = int(baseline["known_mismatches"])
proc = subprocess.run([sys.executable, str(ROOT / "SRC/audit/audit_probe.py")],
                      capture_output=True, text=True, encoding="utf-8", errors="replace")
m = re.search(r"MISMATCH_COUNT=(\d+)", proc.stdout or "")
if not m:
    print("could not read MISMATCH_COUNT from the probe output")
    sys.exit(1)
current = int(m.group(1))
print("snapshot mismatches: current=%d known_baseline=%d" % (current, known))
if current > known:
    print("SNAPSHOT DRIFT: new mismatches appeared (issue SNAP-01)")
    sys.exit(1)
if current < known:
    print("note: fewer mismatches than the baseline - update snapshot_baseline.json")
print("ratchet OK")
