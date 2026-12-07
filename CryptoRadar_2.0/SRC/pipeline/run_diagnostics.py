"""Post-study diagnostics that shape the follow-up roadmap (read-only analysis)."""
from __future__ import annotations
import json, os, sys
import numpy as np
import pandas as pd
from scipy import stats

SRC = "D:/crypto/CryptoRadar_2.0/SRC"
sys.path.insert(0, SRC)
from pipeline.pipeline_common import build_all, load_config, split_masks
from pipeline.run_strategies import build_signal_frames

ROOT = "D:/crypto/CryptoRadar_2.0"
RES = os.path.join(ROOT, "EXPERIMENTS", "results")
cfg = load_config()
data = build_all(cfg)
models = json.load(open(os.path.join(RES, "stage3_model_summary.json"), encoding="utf-8"))
masks = split_masks(data["BTC"]["factors"].index, cfg)

out = {}

# ---- 1) factor count vs OOS Brier -------------------------------------------------
rows = []
for tag, v in models.items():
    scr = pd.read_csv(os.path.join(RES, "screening", tag + "_screening.csv"))
    rows.append({"task": tag, "n_sel": int(scr["selected"].sum()),
                 "oos_brier": v["metrics_oos"]["brier"], "decision": v["decision"]})
df = pd.DataFrame(rows)
rho, pval = stats.spearmanr(df["n_sel"], df["oos_brier"])
out["factor_count_vs_brier"] = {"spearman_rho": float(rho), "p_value": float(pval),
                                "worst": df.sort_values("oos_brier", ascending=False).head(3).to_dict("records")}

# ---- 2) base-rate drift (regime change) -------------------------------------------
drift = []
for symbol in cfg["symbols"]:
    fac = data[symbol]["factors"]
    lab = data[symbol]["labels"]
    joined = fac.join(lab, how="inner", suffixes=("", "_l"))
    for h in cfg["horizons"]:
        for split, mask in (("TRAIN", masks["train"]), ("VAL", masks["val"]), ("OOS", masks["oos"])):
            sub = joined[mask]
            y = pd.to_numeric(sub["label_up_" + str(h)], errors="coerce").dropna()
            if len(y):
                drift.append({"symbol": symbol, "horizon": h, "split": split,
                              "n": int(len(y)), "pos_rate": float(y.mean())})
drift_df = pd.DataFrame(drift)
piv = drift_df.pivot_table(index=["symbol", "horizon"], columns="split", values="pos_rate")
piv["oos_minus_train"] = piv["OOS"] - piv["TRAIN"]
out["base_rate_drift"] = piv.reset_index().to_dict("records")

# ---- 3) baseline four-dimension score vs label, TRAIN vs OOS (sign flip?) ---------
flip = []
for symbol in cfg["symbols"]:
    fac = data[symbol]["factors"]
    lab = data[symbol]["labels"]
    joined = fac.join(lab, how="inner", suffixes=("", "_l"))
    for h in cfg["horizons"]:
        for split, mask in (("TRAIN", masks["train"]), ("VAL", masks["val"]), ("OOS", masks["oos"])):
            sub = joined[mask]
            score = pd.to_numeric(sub["baseline_bottom_score"], errors="coerce")
            y = pd.to_numeric(sub["label_up_" + str(h)], errors="coerce")
            ok = score.notna() & y.notna()
            if ok.sum() > 30:
                rho = float(stats.spearmanr(score[ok], y[ok]).statistic)
                flip.append({"symbol": symbol, "horizon": h, "split": split, "n": int(ok.sum()),
                             "spearman": round(rho, 4)})
out["baseline_score_label_rho"] = flip

# ---- 4) exposure decomposition of the OOS strategy -------------------------------
nav = pd.read_csv(os.path.join(RES, "oos_nav_frozen.csv"))
nav["date"] = pd.to_datetime(nav["date"])
nav = nav.set_index("date")
nav["r"] = nav["equity"].pct_change().fillna(0.0)
orders = pd.read_csv(os.path.join(RES, "oos_orders.csv"))
daily_bh = []
for day, row in nav.iterrows():
    val = 0.0
    for sym in cfg["symbols"]:
        px = data[sym]["prices"]
        if day in px.index:
            val += float(row[sym.lower() + "_qty"]) * float(px.loc[day, "close"])
    daily_bh.append(val)
nav["bh_value"] = daily_bh
nav["bh_r"] = nav["bh_value"].pct_change().fillna(0.0)
nav["bh_r"] = nav["bh_r"].replace([np.inf, -np.inf], np.nan).fillna(0.0)
nav["r"] = nav["r"].replace([np.inf, -np.inf], np.nan).fillna(0.0)
mask = (nav["bh_r"].abs() > 0) & nav["r"].notna()
x = nav.loc[mask, "bh_r"].to_numpy(dtype=float)
y = nav.loc[mask, "r"].to_numpy(dtype=float)
if len(x) < 10:
    x = nav["bh_r"].to_numpy(dtype=float)
    y = nav["r"].to_numpy(dtype=float)
beta, alpha = np.polyfit(x, y, 1)
resid = y - (alpha + beta * x)
se = np.sqrt(np.sum(resid ** 2) / (len(x) - 2) / np.sum((x - x.mean()) ** 2))
t_alpha = alpha / se
out["exposure_decomposition"] = {
    "beta_to_buy_and_hold": float(beta),
    "daily_alpha": float(alpha),
    "annualized_alpha": float(alpha * 365),
    "alpha_t_stat": float(t_alpha),
    "avg_exposure_ratio": float((nav["bh_value"] / nav["equity"]).mean()),
    "n_days": int(len(x)),
}
out["orders"] = {"n_orders": int(len(orders)),
                  "symbols": orders["symbol"].value_counts().to_dict()}

print(json.dumps(out, ensure_ascii=False, indent=1)[:6000])
