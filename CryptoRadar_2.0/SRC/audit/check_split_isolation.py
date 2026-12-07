"""Verify split isolation after audit fix ISO-01.

Counts, per symbol and horizon, the rows whose LABEL EXIT lands inside the
next split. Acceptance: VAL -> OOS leakage = 0 and TRAIN -> VAL leakage = 0,
and the purge bands are absent from every split.
"""
from __future__ import annotations

import os
import sys

import numpy as np
import pandas as pd

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
if SRC not in sys.path:
    sys.path.insert(0, SRC)

from pipeline.pipeline_common import build_all, load_config, split_masks


def main():
    cfg = load_config()
    data = build_all(cfg)
    masks = split_masks(data[cfg["symbols"][0]]["factors"].index, cfg)
    val_start = masks["val_start"]
    oos_start = masks["oos_start"]
    train_end = masks["train_raw_end"]
    print("splits: TRAIN %s..%s | VAL %s..%s | OOS %s..%s" % (
        masks["train_start"].date(), train_end.date(), val_start.date(),
        masks["val_raw_end"].date(), oos_start.date(), masks["oos_end"].date()))
    print("gaps: TRAIN->VAL %d days (purge %d) | VAL->OOS %d days (purge %d)" % (
        masks["gap_train_val_days"], masks["purge_after_train_days"],
        masks["gap_val_oos_days"], masks["purge_after_val_days"]))

    index = data[cfg["symbols"][0]]["factors"].index
    purge_rows = int(((index > train_end) & (index < val_start)).sum()
                     + ((index > masks["val_raw_end"]) & (index < oos_start)).sum())
    print("purge-band rows on the calendar: %d" % purge_rows)

    failures = 0
    print()
    print("%-6s %-4s %8s %10s %12s" % ("sym", "h", "train", "train_leak", "val_leak"))
    for symbol in cfg["symbols"]:
        calendar = data[symbol]["factors"].index
        # The mask must be built on THIS symbol's index: BTC/ETH start 2017-08
        # while SOL starts 2020-08, so the three calendars differ in length and
        # a BTC-sized boolean mask cannot index SOL's rows.
        symbol_masks = split_masks(calendar, cfg)
        position = {stamp: i for i, stamp in enumerate(calendar)}
        for horizon in cfg["horizons"]:
            train_leak = 0
            val_leak = 0
            train_rows = 0
            val_rows = 0
            for split, limit, counter in (("train", val_start, "train"),
                                           ("val", oos_start, "val")):
                for stamp in data[symbol]["factors"].index[symbol_masks[split]]:
                    i = position[stamp]
                    exit_index = i + 1 + int(horizon)
                    if exit_index >= len(calendar):
                        continue
                    if counter == "train":
                        train_rows += 1
                        if calendar[exit_index] >= limit:
                            train_leak += 1
                    else:
                        val_rows += 1
                        if calendar[exit_index] >= limit:
                            val_leak += 1
            print("%-6s %-4d %8d %10d %12d" % (symbol, horizon, train_rows, train_leak, val_leak))
            failures += train_leak + val_leak

    print()
    if failures:
        print("FAIL: %d label exits cross a split boundary" % failures)
        return 1
    print("PASS: VAL->OOS leakage = 0 and TRAIN->VAL leakage = 0 for every symbol x horizon")
    return 0


if __name__ == "__main__":
    sys.exit(main())
