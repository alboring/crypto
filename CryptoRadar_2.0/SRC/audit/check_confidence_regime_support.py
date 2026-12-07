"""Regression guard: the regime term of confidence_overall must follow the
per-(symbol, regime) VAL support table instead of silently collapsing to 0.5.

Background: run_strategies._apply_regime_support used to unpack
`frame["market_regime"].items()` as (regime, row). Series.items() yields
(index, value), so the lookup key was the timestamp, every lookup missed and
every row fell back to the 0.5 default. The defect made confidence_overall
capped at exactly 0.5 for all symbols and all splits, and made the activation
condition (conf >= 0.50) unreachable for any symbol whose calibration
confidence was below 1.0.

This check is read-only: it rebuilds the decision-layer frames and compares the
applied regime support against the support table. It never writes results.
"""
import os
import sys

os.environ["PYTHONIOENCODING"] = "utf-8"
SRC = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, SRC)

import numpy as np  # noqa: E402
import pandas as pd  # noqa: E402

from pipeline.pipeline_common import build_all, load_config  # noqa: E402
from pipeline.run_strategies import (  # noqa: E402
    _apply_regime_support,
    _regime_support,
    build_signal_frames,
)

TOL = 1e-12


def main() -> int:
    cfg = load_config()
    data = build_all(cfg)
    val_signals = build_signal_frames(cfg, data, "val")
    support = _regime_support(val_signals, "val")
    _apply_regime_support(val_signals, support)

    violations = []
    checked = 0
    for split in ("val", "oos"):
        signals = val_signals if split == "val" else build_signal_frames(cfg, data, "oos")
        _apply_regime_support(signals, support)
        for symbol, frame in signals.items():
            if frame is None or len(frame) == 0:
                continue
            applied = frame["confidence_regime_support"].to_numpy(dtype=float)
            regimes = frame["market_regime"].to_numpy()
            for i, regime in enumerate(regimes):
                info = support.get(symbol, {}).get(regime)
                expect = float(info["hit_rate"]) if info else 0.5
                checked += 1
                if not np.isfinite(applied[i]) or abs(applied[i] - expect) > TOL:
                    violations.append({
                        "split": split, "symbol": symbol, "regime": str(regime),
                        "applied": applied[i], "expected": expect,
                    })
            uniq = np.unique(applied[np.isfinite(applied)])
            print("%-4s %-4s rows=%-5d distinct_regime_support=%d  conf_max=%.6f"
                  % (split, symbol, len(frame), len(uniq),
                     float(np.nanmax(frame["confidence_overall"].to_numpy(dtype=float)))))

    pd.DataFrame(violations, columns=["split", "symbol", "regime", "applied", "expected"])
    print()
    print("checked rows: %d | mismatches: %d" % (checked, len(violations)))
    if violations:
        for row in violations[:10]:
            print("  MISMATCH", row)
        print("FAIL: confidence_regime_support does not follow the VAL support table")
        return 1
    if checked == 0:
        print("FAIL: nothing was checked")
        return 1
    print("OK: confidence_regime_support follows the per-(symbol, regime) VAL support table")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
