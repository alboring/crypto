# Point-in-time sample records for the regime gate.

# Audit fix LEAK-01: the gate must only use information that was already
# observable at the decision time. Every sample therefore carries the date on
# which its label EXITED, and the gate may only use samples whose exit date is
# on or before the decision day.
from __future__ import annotations

import numpy as np
import pandas as pd

from strategies.regime_gate import BOTTOM_BUCKETS, bucket_for_score


def build_sample_records(cfg: dict, data: dict) -> pd.DataFrame:
    # One row per (symbol, horizon, sample) with the label exit date.
    rows = []
    for symbol in cfg["symbols"]:
        factors = data[symbol]["factors"]
        labels = data[symbol]["labels"]
        joined = factors.join(labels, how="inner", suffixes=("", "_l"))
        calendar = factors.index
        position = {stamp: i for i, stamp in enumerate(calendar)}
        for horizon in cfg["horizons"]:
            target = "label_up_" + str(horizon)
            net = "net_return_" + str(horizon)
            for stamp, row in joined.iterrows():
                value = row.get(target)
                if value is None or not np.isfinite(value):
                    continue
                index = position.get(stamp)
                if index is None:
                    continue
                exit_index = index + 1 + int(horizon)
                if exit_index >= len(calendar):
                    # the label window has not closed yet: not observable, never used
                    continue
                score = row.get("baseline_bottom_score")
                bucket = bucket_for_score(score, BOTTOM_BUCKETS)
                if bucket is None:
                    continue
                regime = str(row.get("market_regime_v2", ""))
                if not regime:
                    continue
                net_value = row.get(net)
                rows.append({
                    "symbol": symbol,
                    "horizon": int(horizon),
                    "regime": regime,
                    "bucket": bucket,
                    "exit_date": calendar[exit_index],
                    "y": float(value),
                    "net_return": float(net_value) if net_value is not None and np.isfinite(net_value) else np.nan,
                })
    frame = pd.DataFrame(rows)
    if len(frame):
        frame = frame.sort_values(["symbol", "horizon", "regime", "bucket", "exit_date"])
        frame = frame.reset_index(drop=True)
    return frame
