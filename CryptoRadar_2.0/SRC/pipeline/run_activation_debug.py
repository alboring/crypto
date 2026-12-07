# Activation-intersection discrepancy debug (read-only; no logic, threshold or model change).
import json, os, sys
os.environ["PYTHONIOENCODING"] = "utf-8"
import numpy as np
import pandas as pd

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
sys.path.insert(0, SRC)
from pipeline.pipeline_common import build_all, load_config
from pipeline.run_context import ACTIVATION_DEBUG_DIR  # noqa: E402
from pipeline.run_strategies import (_apply_regime_support, _regime_support,
                                     build_signal_frames)

ROOT = "D:/crypto/CryptoRadar_2.0"
# Optional output directory: python run_activation_debug.py [out_dir]
# The default keeps the original (pre confidence-regime-fix) evidence intact.
OUT = sys.argv[1] if len(sys.argv) > 1 else ACTIVATION_DEBUG_DIR
os.makedirs(OUT, exist_ok=True)

cfg = load_config()
data = build_all(cfg)
ACT_P = float(cfg["state_machine"]["activate_p_positive"])
ACT_C = float(cfg["state_machine"]["activate_confidence"])
WINDOWS = [
    ("W1", "2021-12-01", "2022-05-31"), ("W2", "2022-06-01", "2022-11-30"),
    ("W3", "2022-12-01", "2023-05-31"), ("W4", "2023-06-01", "2023-11-30"),
    ("W5", "2023-12-01", "2024-05-31"), ("W6", "2024-06-01", "2024-11-30"),
    ("W7", "2024-12-01", "2025-05-31"), ("W8", "2025-06-01", "2025-11-30"),
    ("W9", "2025-12-01", "2026-05-31"), ("W10", "2026-06-01", "2026-12-06"),
]

def day_rows(frame, symbol, path):
    out = []
    if frame is None:
        return out
    for stamp, r in frame.iterrows():
        out.append({"path": path, "symbol": symbol, "date": str(stamp.date()),
                    "p": float(r["p_positive"]),
                    "conf": float(r["confidence_overall"]) if np.isfinite(r["confidence_overall"]) else None,
                    "tier": r.get("gate_tier"),
                    "act": bool(r["p_positive"] >= ACT_P and r["confidence_overall"] >= ACT_C)})
    return out

# ---- path A: full split -------------------------------------------------------------
val_signals_a = build_signal_frames(cfg, data, "val")
support_a = _regime_support(val_signals_a, "val")
_apply_regime_support(val_signals_a, support_a)
oos_signals_a = build_signal_frames(cfg, data, "oos")
_apply_regime_support(oos_signals_a, support_a)
rows_a = []
for symbol, frame in oos_signals_a.items():
    rows_a.extend(day_rows(frame, symbol, "A_full_split"))
print("PATH A (full OOS split): rows=%d  act=%d" % (len(rows_a), sum(r["act"] for r in rows_a)))

# ---- path B: per window -------------------------------------------------------------
val_signals_b = build_signal_frames(cfg, data, "val")
support_b = _regime_support(val_signals_b, "val")
rows_b = []
for tag, s, e in WINDOWS:
    signals = build_signal_frames(cfg, data, "oos", date_range=(pd.Timestamp(s), pd.Timestamp(e)))
    _apply_regime_support(signals, support_b)
    for symbol, frame in signals.items():
        rows_b.extend(day_rows(frame, symbol, "B_window_" + tag))
print("PATH B (per window): rows=%d  act=%d" % (len(rows_b), sum(r["act"] for r in rows_b)))

# ---- diff ---------------------------------------------------------------------------
a_map = {(r["symbol"], r["date"]): r for r in rows_a}
b_map = {(r["symbol"], r["date"]): r for r in rows_b}
common = sorted(set(a_map) & set(b_map))
diffs = []
for key in common:
    a, b = a_map[key], b_map[key]
    if abs((a["p"] or 0) - (b["p"] or 0)) > 1e-12 or        abs((a["conf"] or 0) - (b["conf"] or 0)) > 1e-12 or a["tier"] != b["tier"]:
        diffs.append({"symbol": key[0], "date": key[1],
                      "p_A": a["p"], "p_B": b["p"], "conf_A": a["conf"], "conf_B": b["conf"],
                      "tier_A": a["tier"], "tier_B": b["tier"],
                      "act_A": a["act"], "act_B": b["act"]})
print("common days=%d  differing=%d" % (len(common), len(diffs)))
only_a = sorted(set(a_map) - set(b_map))
only_b = sorted(set(b_map) - set(a_map))
print("only in A: %d | only in B: %d" % (len(only_a), len(only_b)))

pd.DataFrame(diffs).to_csv(OUT + "/day_level_diffs.csv", index=False, encoding="utf-8")
pd.DataFrame(rows_a).to_csv(OUT + "/path_A_full_split_days.csv", index=False, encoding="utf-8")
pd.DataFrame(rows_b).to_csv(OUT + "/path_B_window_days.csv", index=False, encoding="utf-8")

print()
print("=== PATH A 的 act=True 样本（前 20）===")
act_a = [r for r in rows_a if r["act"]][:20]
for r in act_a:
    print("  ", r["date"], r["symbol"], "p=%.5f conf=%.5f tier=%s" % (r["p"], r["conf"], r["tier"]))
print()
print("=== PATH B 中同样这些日期的值 ===")
for r in act_a[:20]:
    b = b_map.get((r["symbol"], r["date"]))
    if b:
        print("  ", b["date"], b["symbol"], "p=%.5f conf=%.5f tier=%s act=%s" % (
            b["p"], b["conf"], b["tier"], b["act"]))
    else:
        print("  ", r["date"], r["symbol"], "NOT IN PATH B")

summary = {"path_A_rows": len(rows_a), "path_A_act": sum(r["act"] for r in rows_a),
           "path_B_rows": len(rows_b), "path_B_act": sum(r["act"] for r in rows_b),
           "common_days": len(common), "differing_days": len(diffs),
           "only_in_A": len(only_a), "only_in_B": len(only_b),
           "activation_threshold_p": ACT_P, "activation_threshold_conf": ACT_C}
with open(OUT + "/summary.json", "w", encoding="utf-8") as fh:
    json.dump(summary, fh, ensure_ascii=False, indent=2)
print()
print(json.dumps(summary, ensure_ascii=False, indent=2))
