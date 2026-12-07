"""Stage 3: independent prediction models, calibration and evaluation.

For every (symbol x horizon x task) the pipeline
  1. screens factors on TRAIN only,
  2. fits every pre-registered candidate on TRAIN,
  3. selects the winner on VAL (Brier -> log loss -> ECE -> complexity + stability),
  4. fits the pre-registered calibrator on VAL,
  5. evaluates once on OOS,
  6. writes an experiment-registry row for EVERY candidate (including failures).
"""
from __future__ import annotations

import os
import pickle
import sys
from datetime import datetime, timezone

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from calibration.calibration import calibration_report, fit_calibrator  # noqa: E402
from common import metrics as M  # noqa: E402
from common.util import EXPERIMENTS, RESULTS, ensure_dir, log, write_json  # noqa: E402
from features.screening import screen_factors  # noqa: E402
from models import models as MD  # noqa: E402
from pipeline.pipeline_common import (build_all, build_task_frame, factor_names,  # noqa: E402
                                      load_config, neff, split_masks, split_task_frame)

RUN_ID = "run2"   # run after the ISO-01 / LEAK-01 fixes; see REPORTS/audit/
REGISTRY = os.path.join(EXPERIMENTS, "experiment_registry.csv")
MODEL_DIR = os.path.join(RESULTS, "models")
SCREEN_DIR = os.path.join(RESULTS, "screening")
PRED_DIR = os.path.join(RESULTS, "predictions")


def estimate_conditional(p_ref, y_ref, value_ref, n_bins: int = 10, shrink: float = 25.0):
    """Bucket table mapping predicted probability to a conditional mean (VAL fitted)."""
    p = np.asarray(p_ref, dtype=float)
    v = np.asarray(value_ref, dtype=float)
    mask = np.isfinite(p) & np.isfinite(v)
    p, v = p[mask], v[mask]
    edges = np.linspace(0.0, 1.0, n_bins + 1)
    table = []
    global_mean = float(v.mean()) if len(v) else 0.0
    for i in range(n_bins):
        lo, hi = edges[i], edges[i + 1]
        sel = (p >= lo) & (p < hi) if i < n_bins - 1 else (p >= lo) & (p <= hi)
        n = int(sel.sum())
        raw = float(v[sel].mean()) if n else global_mean
        shrunk = (n * raw + shrink * global_mean) / (n + shrink) if n else global_mean
        table.append({"lo": float(lo), "hi": float(hi), "n": n,
                      "raw_mean": raw, "shrunk_mean": float(shrunk)})
    return {"table": table, "global_mean": global_mean, "shrink": shrink, "n_bins": n_bins}


def apply_conditional(table, p_values):
    p = np.asarray(p_values, dtype=float)
    out = np.full(len(p), table["global_mean"], dtype=float)
    rows = table["table"]
    for i, row in enumerate(rows):
        if i == len(rows) - 1:
            sel = (p >= row["lo"]) & (p <= row["hi"])
        else:
            sel = (p >= row["lo"]) & (p < row["hi"])
        out[sel] = row["shrunk_mean"]
    return out


def main() -> int:
    cfg = load_config()
    ensure_dir(MODEL_DIR)
    ensure_dir(SCREEN_DIR)
    ensure_dir(PRED_DIR)
    data = build_all(cfg)
    masks_cache = {}
    registry_rows = []
    summary = {}

    for symbol in cfg["symbols"]:
        for horizon in cfg["horizons"]:
            for task in cfg["tasks"]:
                tag = symbol + "_" + str(horizon) + "_" + task
                frame, features = build_task_frame(data, symbol, int(horizon), task, cfg)
                masks = split_masks(frame.index, cfg)
                splits = split_task_frame(frame, masks)
                train, val, oos = splits["train"], splits["val"], splits["oos"]
                y_train = train["_y"]
                y_val = val["_y"]
                y_oos = oos["_y"]
                neff_train = neff(y_train)
                neff_val = neff(y_val)
                neff_oos = neff(y_oos)

                screen = screen_factors(train[features], y_train,
                                        max_missing_rate=float(cfg["gates"]["factor_max_missing_rate"]),
                                        fdr_q=float(cfg["gates"]["factor_bh_fdr_q"]),
                                        min_stability_ratio=float(cfg["gates"]["factor_min_stability_ratio"]))
                screen.to_csv(os.path.join(SCREEN_DIR, tag + "_screening.csv"), index=False)
                selected_order = screen[screen["selected"]].sort_values(
                    ["bh_qvalue", "factor"]).factor.tolist()

                baseline_feature = ("baseline_bottom_score" if task == "bottom_opportunity"
                                    else "baseline_top_score")
                specs = MD.candidate_specs(features, baseline_feature, selected_order,
                                           c_grid=tuple(cfg["models"]["logistic_c_grid"]),
                                           k_grid=tuple(cfg["models"]["subset_k_grid"]),
                                           hgb_depth_grid=tuple(cfg["models"]["hgb_max_depth_grid"]))
                candidates = []
                for spec in specs:
                    try:
                        model = MD.fit_spec(spec, train[features], y_train)
                        p_val = model.predict_proba(val[features])
                        candidates.append({"id": spec["id"], "family": spec["family"],
                                           "spec": spec, "model": model, "p_val": p_val})
                    except Exception as exc:  # noqa: BLE001
                        registry_rows.append({
                    "run_id": RUN_ID,
                            "experiment_id": tag + "_" + spec["id"], "symbol": symbol,
                            "horizon": horizon, "task": task, "stage": "3_model",
                            "model_family": spec["family"], "model_id": spec["id"],
                            "status": "FAILED", "note": str(exc)[:200],
                            "timestamp_utc": datetime.now(timezone.utc).isoformat(),
                            "seed": cfg["seed"], "config_hash": "", "data_snapshot": "",
                        })
                if not candidates:
                    continue
                selection = MD.select_best(
                    candidates, val[features], y_val, M.brier_score, M.log_loss,
                    M.expected_calibration_error)
                best = next(c for c in candidates if c["id"] == selection["best_id"])
                for row in selection["ranking"]:
                    registry_rows.append({
                        "experiment_id": tag + "_" + row["id"], "symbol": symbol,
                        "horizon": horizon, "task": task, "stage": "3_model",
                        "model_family": row["family"], "model_id": row["id"],
                        "status": "SELECTED" if row["id"] == selection["best_id"] else "EVALUATED",
                        "val_brier": row["val_brier"], "val_log_loss": row["val_log_loss"],
                        "val_ece": row["val_ece"], "val_block_wins": row["val_block_wins"],
                        "stable": row["stable"], "n_features": row["n_params"],
                        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
                        "seed": cfg["seed"], "note": "",
                    })

                calibrator, cal_info = fit_calibrator(best["p_val"], y_val,
                                                      min_neff=float(cfg["calibration"]["min_val_neff_for_calibration"]),
                                                      neff=neff_val["n_eff"])
                p_val_cal = calibrator.apply(best["p_val"])
                p_oos_raw = best["model"].predict_proba(oos[features])
                p_oos = calibrator.apply(p_oos_raw)

                exp_return = estimate_conditional(p_val_cal, y_val,
                                                  val["_net_return"].to_numpy(dtype=float))
                exp_drawdown = estimate_conditional(p_val_cal, y_val,
                                                    val["_expected_drawdown"].to_numpy(dtype=float))
                tail_risk = estimate_conditional(p_val_cal, y_val,
                                                 val["_tail_event"].to_numpy(dtype=float))

                cal_report = calibration_report(y_oos, p_oos_raw, p_oos,
                                                n_bins=int(cfg["calibration"]["n_bins"]))
                metrics_oos = {
                    "brier": M.brier_score(y_oos, p_oos),
                    "brier_raw": M.brier_score(y_oos, p_oos_raw),
                    "log_loss": M.log_loss(y_oos, p_oos),
                    "ece": M.expected_calibration_error(y_oos, p_oos,
                                                        int(cfg["calibration"]["n_bins"])),
                    "rmse_expected_return": M.rmse(apply_conditional(exp_return, p_oos),
                                                   oos["_net_return"].to_numpy(dtype=float)),
                    "accuracy": float(((p_oos >= 0.5).astype(float) == y_oos).mean()) if len(y_oos) else None,
                }
                metrics_val = {
                    "brier": M.brier_score(y_val, p_val_cal),
                    "brier_raw": M.brier_score(y_val, best["p_val"]),
                    "log_loss": M.log_loss(y_val, p_val_cal),
                    "ece": M.expected_calibration_error(y_val, p_val_cal,
                                                        int(cfg["calibration"]["n_bins"])),
                }
                m0 = next((c for c in candidates if c["family"] == "M0"), None)
                m1 = next((c for c in candidates if c["family"] == "M1"), None)
                benchmarks = {}
                if m0 is not None:
                    benchmarks["M0_oos_brier"] = M.brier_score(y_oos, m0["model"].predict_proba(oos[features]))
                    benchmarks["M0_oos_log_loss"] = M.log_loss(y_oos, m0["model"].predict_proba(oos[features]))
                if m1 is not None:
                    benchmarks["M1_oos_brier"] = M.brier_score(y_oos, m1["model"].predict_proba(oos[features]))
                    benchmarks["M1_oos_log_loss"] = M.log_loss(y_oos, m1["model"].predict_proba(oos[features]))

                gates = cfg["gates"]
                sample_gate = (neff_train["n_eff"] >= gates["model_train_neff"]
                               and neff_val["n_eff"] >= gates["model_val_neff"])
                oos_gate = neff_oos["n_eff"] >= gates["model_oos_neff"]
                beats_m0 = benchmarks.get("M0_oos_brier") is not None and metrics_oos["brier"] < benchmarks["M0_oos_brier"]
                beats_m1 = benchmarks.get("M1_oos_brier") is not None and metrics_oos["brier"] < benchmarks["M1_oos_brier"]
                logloss_gain = (benchmarks.get("M0_oos_log_loss", np.nan) - metrics_oos["log_loss"])
                cal_ok = metrics_oos["ece"] <= gates["model_max_oos_ece"]
                stable = next((r["stable"] for r in selection["ranking"]
                               if r["id"] == selection["best_id"]), False)
                admission_checks = {
                    "sample_gate": bool(sample_gate),
                    "oos_sample_gate": bool(oos_gate),
                    "beats_M0_brier": bool(beats_m0),
                    "beats_M1_four_dimension_brier": bool(beats_m1),
                    "log_loss_gain_vs_M0": bool(logloss_gain >= gates["model_min_log_loss_gain"]),
                    "calibration_ece_ok": bool(cal_ok),
                    "stable_on_val": bool(stable),
                    "calibration_status": cal_info.get("status"),
                    "calibration_is_calibrated": cal_info.get("chosen") != "identity_raw_model_score",
                }
                if not (sample_gate and oos_gate):
                    decision = "INSUFFICIENT_EVIDENCE"
                elif all(v for k, v in admission_checks.items()
                         if k in ("sample_gate", "oos_sample_gate", "beats_M0_brier",
                                  "beats_M1_four_dimension_brier", "log_loss_gain_vs_M0",
                                  "calibration_ece_ok", "stable_on_val")):
                    decision = "PASS"
                else:
                    decision = "FAIL"

                with open(os.path.join(MODEL_DIR, tag + "_model.pkl"), "wb") as fh:
                    pickle.dump({"model": best["model"], "calibrator": calibrator,
                                 "features": best["spec"]["features"],
                                 "exp_return": exp_return, "exp_drawdown": exp_drawdown,
                                 "tail_risk": tail_risk}, fh)
                pred_frame = pd.DataFrame({
                    "y": y_oos.to_numpy(),
                    "p_raw": p_oos_raw,
                    "p_calibrated": p_oos,
                    "expected_return": apply_conditional(exp_return, p_oos),
                    "expected_drawdown": apply_conditional(exp_drawdown, p_oos),
                    "tail_risk": apply_conditional(tail_risk, p_oos),
                }, index=oos.index)
                pred_frame.to_csv(os.path.join(PRED_DIR, tag + "_oos_predictions.csv"))

                summary[tag] = {
                    "symbol": symbol, "horizon": int(horizon), "task": task,
                    "selected_model": selection["best_id"], "family": best["family"],
                    "features": best["spec"]["features"], "n_features": len(best["spec"]["features"]),
                    "params": best["model"].params(),
                    "n_train": int(len(train)), "n_val": int(len(val)), "n_oos": int(len(oos)),
                    "neff_train": neff_train, "neff_val": neff_val, "neff_oos": neff_oos,
                    "metrics_val": metrics_val, "metrics_oos": metrics_oos,
                    "benchmarks": benchmarks, "admission_checks": admission_checks,
                    "decision": decision,
                    "calibration": cal_info,
                    "calibration_report_oos": cal_report,
                    "screening_selected": selected_order,
                    "positive_rate_train": float(y_train.mean()),
                    "positive_rate_oos": float(y_oos.mean()) if len(y_oos) else None,
                    "generated_at_utc": datetime.now(timezone.utc).isoformat(),
                }
                log(tag + ": model=" + selection["best_id"] + " oos_brier="
                    + str(round(metrics_oos["brier"], 5)) + " vs M0="
                    + str(round(benchmarks.get("M0_oos_brier", float("nan")), 5))
                    + " neff_oos=" + str(round(neff_oos["n_eff"], 1)) + " -> " + decision)

    write_json(os.path.join(RESULTS, "stage3_model_summary.json"), summary)
    write_json(os.path.join(RESULTS, "stage3_model_summary_%s.json" % RUN_ID), summary)
    # The registry is APPEND-ONLY: re-running a stage must never drop rows recorded by
    # other stages (for example a voided OOS run). Rows with the same experiment_id are
    # replaced, every other row is preserved.
    new_frame = pd.DataFrame(registry_rows)
    if os.path.exists(REGISTRY):
        try:
            old_frame = pd.read_csv(REGISTRY)
            if "run_id" not in old_frame.columns:
                old_frame["run_id"] = "run1"
            # A previous run's SELECTED row stays in the table but is marked superseded
            # so the registry keeps the full history without two conflicting "current" picks.
            stale = (old_frame["status"] == "SELECTED") & (old_frame["run_id"] != RUN_ID)
            old_frame.loc[stale, "status"] = "SUPERSEDED"
            keep = old_frame[~old_frame["experiment_id"].isin(set(new_frame["experiment_id"]))]
            new_frame = pd.concat([keep, new_frame], ignore_index=True)
        except Exception as exc:  # noqa: BLE001
            log("registry merge skipped: " + str(exc))
    new_frame.to_csv(REGISTRY, index=False, encoding="utf-8")
    log("stage3 complete: " + str(len(summary)) + " tasks, "
        + str(len(registry_rows)) + " registry rows")
    return 0


if __name__ == "__main__":
    sys.exit(main())
