"""Before/after comparison for the confidence regime-support defect fix (CONF-01).

Reads the archived pre-fix decision-layer artifacts and the current post-fix
artifacts and writes a compact comparison into
EXPERIMENTS/results/post_p0_retrain/conf_support_fix/.

Read-only with respect to every other artifact: it never rewrites results.
"""
import json
import os

import pandas as pd

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RES = os.path.join(ROOT, "EXPERIMENTS", "results")
PRE = os.path.join(RES, "post_p0_retrain", "pre_conf_support_fix")
POST = os.path.join(RES, "post_p0_retrain", "conf_support_fix")
OUT = os.path.join(RES, "post_p0_retrain", "conf_support_fix")
os.makedirs(OUT, exist_ok=True)

PRE_WIN = os.path.join(PRE, "post_p0_fix", "post_p0_fix_windows.csv")
POST_WIN = os.path.join(RES, "post_p0_fix", "post_p0_fix_windows.csv")
PRE_ACT = os.path.join(PRE, "prob_analysis", "decision_layer_activation.csv")
POST_ACT = os.path.join(RES, "post_p0_retrain", "prob_analysis", "decision_layer_activation.csv")


def read(path):
    return pd.read_csv(path)


def main():
    rows = []

    # --- per window ---------------------------------------------------------------
    pre = read(PRE_WIN).set_index("window")
    post = read(POST_WIN).set_index("window")
    win_rows = []
    for w in post.index:
        a, b = pre.loc[w], post.loc[w]
        win_rows.append({
            "window": w,
            "pre_activation_met_days": int(a["activation_met_days"]),
            "post_activation_met_days": int(b["activation_met_days"]),
            "pre_gate_and_activation_days": int(a["gate_and_activation_days"]),
            "post_gate_and_activation_days": int(b["gate_and_activation_days"]),
            "pre_gate_ok_days": int(a["gate_ok_days"]),
            "post_gate_ok_days": int(b["gate_ok_days"]),
            "pre_orders": int(a["orders"]),
            "post_orders": int(b["orders"]),
            "pre_avg_exposure": float(a["avg_exposure"]),
            "post_avg_exposure": float(b["avg_exposure"]),
            "pre_total_return": float(a["total_return"]),
            "post_total_return": float(b["total_return"]),
            "post_constraint_violations": int(b["constraint_violations"]),
            "post_degenerate": bool(b["degenerate"]),
        })
    win = pd.DataFrame(win_rows)
    win.to_csv(os.path.join(OUT, "before_after_by_window.csv"), index=False, encoding="utf-8")

    totals = {
        "metric": ["activation_met_days", "gate_and_activation_days", "gate_ok_days",
                   "orders", "windows_with_exposure"],
        "pre": [
            int(pre["activation_met_days"].sum()),
            int(pre["gate_and_activation_days"].sum()),
            int(pre["gate_ok_days"].sum()),
            int(pre["orders"].sum()),
            int((pre["avg_exposure"] > 0).sum()),
        ],
        "post": [
            int(post["activation_met_days"].sum()),
            int(post["gate_and_activation_days"].sum()),
            int(post["gate_ok_days"].sum()),
            int(post["orders"].sum()),
            int((post["avg_exposure"] > 0).sum()),
        ],
    }
    tot = pd.DataFrame(totals)
    tot["delta"] = tot["post"] - tot["pre"]
    tot.to_csv(os.path.join(OUT, "before_after_totals.csv"), index=False, encoding="utf-8")

    # --- decision layer (split level) ---------------------------------------------
    pa = read(PRE_ACT).set_index("split")
    qa = read(POST_ACT).set_index("split")
    split_rows = []
    for s in qa.index:
        a, b = pa.loc[s], qa.loc[s]
        split_rows.append({
            "split": s,
            "pre_activation_met": int(a["activation_met"]),
            "post_activation_met": int(b["activation_met"]),
            "pre_gate_ok_days": int(a["gate_ok_days"]),
            "post_gate_ok_days": int(b["gate_ok_days"]),
            "pre_conf_max": float(a["conf_max"]),
            "post_conf_max": float(b["conf_max"]),
            "pre_conf_mean": float(a["conf_mean"]),
            "post_conf_mean": float(b["conf_mean"]),
            "pre_conf_share_gt_050": float(a["conf_share_gt_050"]),
            "post_conf_share_gt_050": float(b["conf_share_gt_050"]),
            "pre_p_ge_055_only": int(a["p_ge_055_only"]),
            "post_p_ge_055_only": int(b["p_ge_055_only"]),
        })
    sp = pd.DataFrame(split_rows)
    sp.to_csv(os.path.join(OUT, "before_after_decision_layer.csv"), index=False, encoding="utf-8")

    # --- activation scope (path A / path B) ---------------------------------------
    pre_sum = json.load(open(os.path.join(PRE, "activation_debug", "summary.json"), encoding="utf-8"))
    post_sum = json.load(open(os.path.join(POST, "summary.json"), encoding="utf-8"))
    scope = pd.DataFrame([
        {"scope": "PATH_A_full_OOS_split", "metric": "symbol_days",
         "pre": pre_sum["path_A_rows"], "post": post_sum["path_A_rows"]},
        {"scope": "PATH_A_full_OOS_split", "metric": "activation_met",
         "pre": pre_sum["path_A_act"], "post": post_sum["path_A_act"]},
        {"scope": "PATH_B_all_10_windows", "metric": "symbol_days",
         "pre": pre_sum["path_B_rows"], "post": post_sum["path_B_rows"]},
        {"scope": "PATH_B_all_10_windows", "metric": "activation_met",
         "pre": pre_sum["path_B_act"], "post": post_sum["path_B_act"]},
    ])
    scope.to_csv(os.path.join(OUT, "before_after_activation_scope.csv"), index=False, encoding="utf-8")

    # --- framework v2 (risk-matched benchmarks) ---------------------------------------
    pre_fw = os.path.join(PRE, "framework_v2_windows.csv")
    post_fw = os.path.join(RES, "framework_v2_windows.csv")
    if os.path.exists(pre_fw) and os.path.exists(post_fw):
        fw_pre = read(pre_fw)
        fw_post = read(post_fw)
        keep = ["window", "regime", "strategy_return", "eq_bh_return", "vt_bh_return",
                "avg_exposure", "n_orders", "degenerate", "alpha_vs_eq_bh",
                "alpha_vs_eq_bh_t", "alpha_vs_eq_bh_ci_lo", "base_rate_30d"]
        left = fw_pre[[c for c in keep if c in fw_pre.columns]].copy()
        right = fw_post[[c for c in keep if c in fw_post.columns]].copy()
        left.columns = [c + "_pre" for c in left.columns]
        right.columns = [c + "_post" for c in right.columns]
        merged = left.merge(right, left_on="window_pre", right_on="window_post", how="outer")
        merged = merged.rename(columns={"window_pre": "window"})
        merged.to_csv(os.path.join(OUT, "before_after_framework_v2.csv"), index=False, encoding="utf-8")
        print()
        print("framework v2 windows:")
        print("  pre : comparable=%d orders=%d"
              % (int((~fw_pre["degenerate"]).sum()), int(fw_pre["n_orders"].sum())))
        print("  post: comparable=%d orders=%d"
              % (int((~fw_post["degenerate"]).sum()), int(fw_post["n_orders"].sum())))

    print()
    print(tot.to_string())
    print()
    print(sp.to_string())
    print()
    print(scope.to_string())
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
