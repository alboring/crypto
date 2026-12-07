# Probability-distribution analysis for run2 (read-only; no parameter, model or gate change).
import json, os, csv, pickle, sys
os.environ["PYTHONIOENCODING"] = "utf-8"
import numpy as np
import pandas as pd

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
sys.path.insert(0, SRC)
from pipeline.pipeline_common import build_all, build_task_frame, load_config, split_masks
from pipeline.run_strategies import (_apply_regime_support, _regime_support,
                                     build_signal_frames)
from pipeline.run_context import (MODEL_DIR, PRED_DIR, PROB_ANALYSIS_DIR,  # noqa: E402
                                  RUN_ID)

ROOT = "D:/crypto/CryptoRadar_2.0"
RES = ROOT + "/EXPERIMENTS/results"
OUT = PROB_ANALYSIS_DIR
os.makedirs(OUT, exist_ok=True)

cfg = load_config()
data = build_all(cfg)

def quantile_block(values, prefix=""):
    v = np.asarray([x for x in values if x is not None and np.isfinite(x)], dtype=float)
    if len(v) == 0:
        return None
    q = np.quantile(v, [0, .25, .5, .75, .90, .95, 1.0])
    return {
        prefix + "n": int(len(v)),
        prefix + "min": round(float(q[0]), 5), prefix + "p25": round(float(q[1]), 5),
        prefix + "p50": round(float(q[2]), 5), prefix + "p75": round(float(q[3]), 5),
        prefix + "p90": round(float(q[4]), 5), prefix + "p95": round(float(q[5]), 5),
        prefix + "max": round(float(q[6]), 5),
        prefix + "mean": round(float(v.mean()), 5),
        prefix + "std": round(float(v.std(ddof=1)) if len(v) > 1 else 0.0, 5),
        prefix + "share_gt_050": round(float((v > 0.50).mean()), 5),
        prefix + "share_gt_055": round(float((v > 0.55).mean()), 5),
        prefix + "share_gt_060": round(float((v > 0.60).mean()), 5),
        prefix + "share_gt_070": round(float((v > 0.70).mean()), 5),
    }

rows = []
raw_cal = []
for symbol in cfg["symbols"]:
    for horizon in cfg["horizons"]:
        for task in cfg["tasks"]:
            tag = "%s_%s_%s" % (symbol, horizon, task)
            pkl = os.path.join(MODEL_DIR, tag + "_model.pkl")
            if not os.path.exists(pkl):
                continue
            blob = pickle.load(open(pkl, "rb"))
            frame, _ = build_task_frame(data, symbol, int(horizon), task, cfg)
            masks = split_masks(frame.index, cfg)
            for split in ("val", "oos"):
                sub = frame[masks[split]]
                if len(sub) == 0:
                    continue
                X = sub[blob["features"]]
                p_raw = blob["model"].predict_proba(X)
                p_cal = blob["calibrator"].apply(p_raw)
                block = {"task": tag, "symbol": symbol, "horizon": int(horizon),
                         "direction": task, "split": split}
                block.update(quantile_block(p_cal, "p_"))
                raw_cal.append({"task": tag, "split": split,
                                "p_raw_std": round(float(np.std(p_raw, ddof=1)), 5),
                                "p_cal_std": round(float(np.std(p_cal, ddof=1)), 5),
                                "p_raw_share_gt_055": round(float((p_raw > 0.55).mean()), 5),
                                "p_cal_share_gt_055": round(float((p_cal > 0.55).mean()), 5),
                                "p_raw_p90": round(float(np.quantile(p_raw, 0.9)), 5),
                                "p_cal_p90": round(float(np.quantile(p_cal, 0.9)), 5)})
                rows.append(block)

pd.DataFrame(rows).to_csv(OUT + "/prob_quantiles.csv", index=False, encoding="utf-8")
pd.DataFrame(raw_cal).to_csv(OUT + "/calibration_spread.csv", index=False, encoding="utf-8")

# decision-layer view: p_positive_30 and confidence_overall as the engine sees them
conf_rows = []
decision = {}
val_signals = build_signal_frames(cfg, data, "val")
support = _regime_support(val_signals, "val")
for split in ("val", "oos"):
    signals = build_signal_frames(cfg, data, split)
    _apply_regime_support(signals, support)
    vals, confs, tiers = [], [], []
    for symbol, frame in signals.items():
        if frame is None or len(frame) == 0:
            continue
        vals.extend(frame["p_positive"].tolist())
        confs.extend(frame["confidence_overall"].tolist())
        tiers.extend(frame["gate_tier"].tolist())
        for _, r in frame.iterrows():
            decision.setdefault(symbol, []).append({
                "date": str(r.name.date()), "p": float(r["p_positive"]),
                "conf": float(r["confidence_overall"]), "tier": r["gate_tier"]})
    block = {"split": split}
    block.update(quantile_block(vals, "p_"))
    block.update(quantile_block(confs, "conf_"))
    block["gate_ok_days"] = int(sum(1 for t in tiers if t in ("STRONG", "MODERATE")))
    block["activation_met"] = int(sum(1 for v, c in zip(vals, confs) if v >= 0.55 and c >= 0.50))
    block["p_ge_055_only"] = int(sum(1 for v in vals if v >= 0.55))
    block["conf_ge_050_only"] = int(sum(1 for c in confs if c >= 0.50))
    conf_rows.append(block)
conf_df = pd.DataFrame(conf_rows)
conf_df.to_csv(OUT + "/decision_layer_activation.csv", index=False, encoding="utf-8")

# counterfactual: threshold at the VAL p90 -> how many days would pass gate AND confidence
val_p = np.array([d["p"] for s in ("BTC", "ETH", "SOL") for d in decision.get(s, [])], dtype=float)
counter = {}
for symbol, rows_ in decision.items():
    p_all = np.array([d["p"] for d in rows_], dtype=float)
    counter[symbol] = {"p90": round(float(np.quantile(p_all, 0.9)), 5),
                        "share_ge_p90": round(float((p_all >= np.quantile(p_all, 0.9)).mean()), 5)}
all_p = np.concatenate([np.array([d["p"] for d in rows_], dtype=float) for rows_ in decision.values()]) if decision else np.array([])
p90 = float(np.quantile(all_p, 0.9)) if len(all_p) else None
counter["ALL"] = {"p90": round(p90, 5) if p90 else None,
                  "share_ge_p90": 0.1 if p90 else None}

# run1 vs run2 on the OOS window (archived run1 predictions)
cmp_rows = []
for symbol in cfg["symbols"]:
    for horizon in cfg["horizons"]:
        for task in cfg["tasks"]:
            tag = "%s_%s_%s" % (symbol, horizon, task)
            old = "%s/run1_pre_p0/predictions/%s_oos_predictions.csv" % (RES, tag)
            new = os.path.join(PRED_DIR, tag + "_oos_predictions.csv")
            if not (os.path.exists(old) and os.path.exists(new)):
                continue
            o = pd.read_csv(old); n = pd.read_csv(new)
            cmp_rows.append({
                "task": tag,
                "run1_p50": round(float(o["p_calibrated"].median()), 5),
                "run1_p90": round(float(o["p_calibrated"].quantile(0.9)), 5),
                "run1_max": round(float(o["p_calibrated"].max()), 5),
                "run1_share_gt_055": round(float((o["p_calibrated"] > 0.55).mean()), 5),
                "run1_std": round(float(o["p_calibrated"].std(ddof=1)), 5),
                "run2_p50": round(float(n["p_calibrated"].median()), 5),
                "run2_p90": round(float(n["p_calibrated"].quantile(0.9)), 5),
                "run2_max": round(float(n["p_calibrated"].max()), 5),
                "run2_share_gt_055": round(float((n["p_calibrated"] > 0.55).mean()), 5),
                "run2_std": round(float(n["p_calibrated"].std(ddof=1)), 5),
            })
pd.DataFrame(cmp_rows).to_csv(OUT + "/run1_vs_%s_oos.csv" % RUN_ID, index=False, encoding="utf-8")

summary = {"decision_layer": conf_rows, "counterfactual_p90": counter,
           "quantiles_rows": len(rows), "calibration_rows": len(raw_cal),
           "comparison_rows": len(cmp_rows)}
with open(OUT + "/summary.json", "w", encoding="utf-8") as fh:
    json.dump(summary, fh, ensure_ascii=False, indent=2)

q = pd.DataFrame(rows)
print("=== 各任务 OOS 校准概率分位与占比（底部）===")
bot = q[(q["split"] == "oos") & (q["direction"] == "bottom_opportunity")]
print(bot[["task", "p_n", "p_min", "p_p25", "p_p50", "p_p75", "p_p90", "p_p95", "p_max",
            "p_share_gt_050", "p_share_gt_055", "p_share_gt_060", "p_share_gt_070",
            "p_std"]].to_string(index=False))
print()
print("=== 顶部 ===")
top = q[(q["split"] == "oos") & (q["direction"] == "top_risk")]
print(top[["task", "p_p50", "p_p90", "p_max", "p_share_gt_055", "p_std"]].to_string(index=False))
print()
print("=== 决策层（引擎看到的 p_positive_30 与 confidence）===")
print(conf_df.to_string(index=False))
print()
print("=== 校准压缩（raw -> calibrated）===")
cal = pd.DataFrame(raw_cal)
print(cal[cal["split"] == "oos"][["task", "p_raw_std", "p_cal_std", "p_raw_share_gt_055",
                                   "p_cal_share_gt_055", "p_raw_p90", "p_cal_p90"]].to_string(index=False))
print()
print("=== run1 vs run2（OOS）===")
print(pd.DataFrame(cmp_rows)[["task", "run1_p50", "run2_p50", "run1_p90", "run2_p90",
                               "run1_max", "run2_max", "run1_share_gt_055", "run2_share_gt_055"]].to_string(index=False))
print()
print("counterfactual:", json.dumps(counter))
