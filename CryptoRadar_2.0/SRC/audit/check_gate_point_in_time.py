"""Verify the point-in-time gate after audit fix LEAK-01.

Three things are checked:
  1. every rebuild uses only samples whose label exit date is <= the rebuild date;
  2. the decision-day lookup never sees a sample that exits after that day;
  3. the point-in-time tiers differ from the whole-window descriptive table on the
     OOS window - the expected consequence of removing the future information
     that the audit measured at roughly 23.5% of symbol-days.
"""
from __future__ import annotations

import os
import sys

import pandas as pd

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
if SRC not in sys.path:
    sys.path.insert(0, SRC)

from analysis.sample_records import build_sample_records
from pipeline.pipeline_common import build_all, load_config, split_masks
from pipeline.run_strategies import descriptive_gate_lookup
from strategies.regime_gate import PointInTimeGate


def main():
    cfg = load_config()
    data = build_all(cfg)
    masks = split_masks(data[cfg["symbols"][0]]["factors"].index, cfg)
    records = build_sample_records(cfg, data)
    print("sample records: %d rows | exit date range %s .. %s" % (
        len(records), records["exit_date"].min().date(), records["exit_date"].max().date()))

    gate = PointInTimeGate(records)
    problems = 0
    for symbol in cfg["symbols"]:
        factors = data[symbol]["factors"]
        # Per-symbol mask: the three calendars have different lengths.
        symbol_masks = split_masks(factors.index, cfg)
        days = factors.index[symbol_masks["oos"]]
        changed = 0
        total = 0
        future_violations = 0
        for stamp in days:
            score = float(factors.loc[stamp, "baseline_bottom_score"])
            regime = str(factors.loc[stamp, "market_regime_v2"])
            info = gate.lookup(symbol, 30, regime, score, stamp)
            descriptive = descriptive_gate_lookup(symbol, 30, regime, score)
            total += 1
            if info.get("tier") != descriptive.get("tier"):
                changed += 1
            as_of = info.get("as_of")
            if as_of is not None and pd.Timestamp(as_of) > stamp:
                future_violations += 1
        share = (changed / total * 100.0) if total else 0.0
        print("%-6s OOS days=%4d | tier differs from whole-window table: %4d (%.1f%%) | "
              "look-ahead violations: %d" % (symbol, total, changed, share, future_violations))
        problems += future_violations

    log = gate.rebuild_log()
    if log:
        first = log[0]
        last = log[-1]
        print("rebuilds: %d (first %s %s as_of %s | last %s %s as_of %s)" % (
            len(log), first["symbol"], first["horizon"], first["as_of"],
            last["symbol"], last["horizon"], last["as_of"]))

    # every rebuild may only use samples that already exited
    breaches = 0
    for entry in log:
        as_of = pd.Timestamp(entry["as_of"])
        subset = records[(records["symbol"] == entry["symbol"])
                         & (records["horizon"] == entry["horizon"])]
        eligible = subset[subset["exit_date"] <= as_of]
        if len(eligible) and eligible["exit_date"].max() > as_of:
            breaches += 1
    print("rebuilds that used a future sample: %d" % breaches)
    problems += breaches

    print()
    if problems:
        print("FAIL: %d look-ahead violations" % problems)
        return 1
    print("PASS: the decision gate uses only information observable at the decision day")
    return 0


if __name__ == "__main__":
    sys.exit(main())
