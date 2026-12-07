"""Build the drift-monitor expectation payload from the conditional statistics table.

Shipped to the app so the live signal history can be compared against the
research expectation (amendment A-06).  Thresholds are fixed by the amendment
and are NOT re-tuned from observed data.
"""
from __future__ import annotations

import json
import os
import sys

import pandas as pd

ROOT = "D:/crypto/CryptoRadar_2.0"
TABLE = os.path.join(ROOT, "DATA", "conditional_statistics.csv")
OUT = os.path.join(ROOT, "RELEASE", "drift_expectations.json")

NORMAL_MIN_SAMPLES = 8
PAUSE_MIN_SAMPLES = 20
PAUSE_SHORTFALL = 0.10


def main():
    if not os.path.exists(TABLE):
        print("conditional table missing")
        return 1
    table = pd.read_csv(TABLE)
    base = {}
    for _, row in table.iterrows():
        if row["bucket"] == "ALL":
            base[(row["symbol"], int(row["horizon_days"]), row["scope"], row["scope_value"])] = row["rate"]
    expectations = []
    for _, row in table.iterrows():
        if row["bucket"] != "score>=50":
            continue
        if row["symbol"] != "ALL":
            continue
        key = (row["symbol"], int(row["horizon_days"]), row["scope"], row["scope_value"])
        rate = None if pd.isna(row["rate"]) else float(row["rate"])
        base_rate = base.get(key)
        expectations.append({
            "scope": row["scope"], "scope_value": row["scope_value"],
            "horizon_days": int(row["horizon_days"]), "bucket": row["bucket"],
            "rate": rate,
            "ci_lo": None if pd.isna(row["ci_lo"]) else float(row["ci_lo"]),
            "ci_hi": None if pd.isna(row["ci_hi"]) else float(row["ci_hi"]),
            "base_rate": None if base_rate is None or pd.isna(base_rate) else float(base_rate),
            "n_eff": 0.0 if pd.isna(row["n_eff"]) else float(row["n_eff"]),
            "n": int(row["n"]),
        })
    payload = {
        "generated_at_utc": pd.Timestamp.now("UTC").isoformat(),
        "source": "CryptoRadar 2.0 conditional statistics (research window)",
        "bucket": "score>=50",
        "note": "期望值用于实盘漂移监控；实测值来自 App 自身的 Room 信号快照。",
        "thresholds": {
            "normal_min_samples": NORMAL_MIN_SAMPLES,
            "pause_min_samples": PAUSE_MIN_SAMPLES,
            "pause_shortfall": PAUSE_SHORTFALL,
        },
        "expectations": expectations,
    }
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as fh:
        json.dump(payload, fh, ensure_ascii=False, indent=1)
    print("drift expectations:", len(expectations))
    for e in expectations:
        if e["scope"] == "pooled" and e["scope_value"] in ("ALL", "bear_high"):
            print(" ", e["scope_value"], e["horizon_days"], "rate", e["rate"],
                  "ci", e["ci_lo"], e["ci_hi"], "base", e["base_rate"], "n_eff", e["n_eff"])
    return 0


if __name__ == "__main__":
    sys.exit(main())
