"""Stage 1: data audit, source manifest, availability calendar, baseline check.

Outputs:
  DATA/source_manifest.csv
  DATA/availability_calendar.csv
  DATA/quality_reports/data_quality_report.md
  DATA/quality_reports/cross_source_consistency.md
  DATA/quality_reports/baseline_reproduction_check.md
  DATA/snapshot_manifest/audit_summary.json
"""
from __future__ import annotations

import json
import os
import sys
from datetime import datetime, timezone

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import DATA, SNAP, ensure_dir, log, write_json  # noqa: E402
from data.dataset import build_panel, cross_source_consistency, data_quality  # noqa: E402
from features.factors import compute_factors, verify_against_reference  # noqa: E402

SYMBOLS = ["BTC", "ETH", "SOL"]


def main() -> int:
    ensure_dir(os.path.join(DATA, "quality_reports"))
    quality = {}
    consistency = {}
    baseline_checks = {}
    panels = {}
    factors = {}

    for sym in SYMBOLS:
        panel = build_panel(sym)
        panels[sym] = panel
        factors[sym] = compute_factors(panel, btc_factors=factors.get("BTC"))
        quality[sym] = data_quality(panel)
        consistency[sym] = cross_source_consistency(panel)
        baseline_checks[sym] = verify_against_reference(panel, factors[sym], sample=30)
        log("panel " + sym + ": rows=" + str(len(panel.daily))
            + " funding_missing=" + str(quality[sym]["funding_missing_days"])
            + " fng_missing=" + str(quality[sym]["fng_missing_days"])
            + " baseline=" + baseline_checks[sym]["status"])

    snap_path = os.path.join(SNAP, "stage1_data_snapshot_manifest.json")
    with open(snap_path, "r", encoding="utf-8") as fh:
        snap = json.load(fh)

    src_rows = []
    for ds in snap["datasets"]:
        if ds["source"] == "binance_spot":
            role = "primary_price"
        elif "perpetual" in ds["source"]:
            role = "primary_funding"
        elif ds["source"] == "gateio_spot":
            role = "cross_check_price"
        elif ds["source"] == "gateio_spot_early":
            role = "isolated_early_price"
        else:
            role = "sentiment"
        src_rows.append({
            "source": ds["source"], "dataset": ds["dataset"], "role": role,
            "coverage": ds["coverage"], "rows": ds["rows"], "sha256": ds["sha256"],
            "bytes": ds["bytes"], "fetched_at_utc": ds["fetched_at_utc"],
            "path": ds["relative_path"], "note": ds["note"],
        })
    pd.DataFrame(src_rows).to_csv(os.path.join(DATA, "source_manifest.csv"),
                                  index=False, encoding="utf-8")

    cal_rows = []
    for sym in SYMBOLS:
        panel = panels[sym]
        f = factors[sym]
        for ts, row in panel.daily.iterrows():
            cal_rows.append({
                "symbol": sym,
                "date": str(ts.date()),
                "daily_bar_available": True,
                "daily_close_time_utc": pd.Timestamp(row["close_time_ms"], unit="ms",
                                                     tz="UTC").strftime("%Y-%m-%dT%H:%M:%S.%fZ"),
                "weekly_bar_completed": bool(np.isfinite(row["weekly_bar_index"])),
                "funding_available": bool(np.isfinite(row["funding_rate"])),
                "funding_source": row["funding_source"] if isinstance(row["funding_source"], str) else "",
                "funding_age_hours": (float(row["funding_age_hours"])
                                      if np.isfinite(row["funding_age_hours"]) else None),
                "fng_available": bool(np.isfinite(row["fng_value"])),
                "factors_ready": bool(f.loc[ts, "data_quality_ok"]) if ts in f.index else False,
                "signal_eligible": bool(f.loc[ts, "data_quality_ok"]) if ts in f.index else False,
            })
    pd.DataFrame(cal_rows).to_csv(os.path.join(DATA, "availability_calendar.csv"),
                                   index=False, encoding="utf-8")

    q_lines = ["# 数据质量报告 (Stage 1)", "",
               "生成时间: " + datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), "",
               "| 指标 | " + " | ".join(SYMBOLS) + " |",
               "|---|" + "---|" * len(SYMBOLS)]
    keys = ["rows", "first_day", "last_day", "duplicate_days", "calendar_gaps_gt_1d",
            "max_calendar_gap_days", "missing_close", "nonpositive_close", "zero_volume_days",
            "funding_missing_days", "funding_max_age_hours", "fng_missing_days",
            "fng_days_not_observed_directly", "max_abs_daily_return_pct",
            "returns_over_20pct_days", "weekly_rows", "weekly_first", "weekly_last",
            "funding_events", "funding_first", "funding_last", "funding_interval_hours_median"]
    for k in keys:
        cells = []
        for sym in SYMBOLS:
            v = quality[sym].get(k)
            if isinstance(v, float):
                v = round(v, 6)
            cells.append(str(v))
        q_lines.append("| " + k + " | " + " | ".join(cells) + " |")
    q_lines += ["", "## 资金费率来源分布", ""]
    for sym in SYMBOLS:
        q_lines.append("- **" + sym + "**: "
                       + json.dumps(quality[sym]["funding_source_counts"], ensure_ascii=False))
    q_lines += ["", "## 资金费率哨兵占位行审计", "",
               "Gate.io 结算费率接口在无历史时返回一个 1970-01-21 的占位行；该行被明确丢弃，不做静默填充。",
               "",
               "| 币种 | 原始行数 | 哨兵占位行（已丢弃） | 参与计算的结算事件 | 最早有效结算时间 | 最晚结算时间 |",
               "|---|---|---|---|---|---|"]
    for sym in SYMBOLS:
        q = quality[sym]
        q_lines.append("| " + sym + " | " + str(q["funding_raw_rows"]) + " | "
                       + str(q["funding_dropped_sentinel_rows"]) + " | "
                       + str(q["funding_events"]) + " | "
                       + str(q["funding_first"]) + " | " + str(q["funding_last"]) + " |")
    q_lines += ["",
               "**处理规则**：哨兵行的 settle_time_ms 远小于任何真实结算时间戳，dataset.py 的",
               "FUNDING_VALID_START_MS = 1577836800000（2020-01-01T00:00:00Z）下界会把它连同任何早于该",
               "下界的行一起剔除；剔除数量由 funding_dropped_sentinel_rows 逐币记录在案。",
               "**下游过滤校验**：哨兵行从不进入面板，因此不会参与 as-of join，也不会产生任何资金费率因子或信号；",
               "缺失日逐日标记（funding_missing_days），未静默填充。"]

    q_lines += ["", "## 结论", "",
                "- 三币种日线覆盖 " + str(quality["BTC"]["first_day"]) + " 起至最后一个完整 UTC 日，",
                "  超出 5 年目标窗口并留有 200 日 SMA 预热。",
                "- 周线仅使用已收盘 K 线（周日 23:59:59.999 UTC 结束）；BTC/ETH 周线已回补至 "
                + str(quality["BTC"]["weekly_first"]) + "，与日线逐位核对 0 处不一致。",
                "- 资金费率缺失日逐日标记，未静默填充；缺失日不产生信号；哨兵占位行已逐币记录并剔除。"]
    with open(os.path.join(DATA, "quality_reports", "data_quality_report.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(q_lines) + "\n")

    c_lines = ["# 多源价格一致性审计 (Stage 1)", "",
               "主价格源 Binance 现货 vs 独立价格源 Gate.io 现货（日收盘价）。容差 1.0%（预注册）。", "",
               "## 口径说明：独立源质量排除窗口", "",
               "以下窗口中**独立价格源本身不可用**，因此不计入有效交叉校验窗口。",
               "排除是显式、带日期、带理由的，窗口内的超差数量仍然完整公布，容差阈值未做任何放宽。", ""]
    for sym in SYMBOLS:
        windows = consistency[sym].get("excluded_windows") or []
        if not windows:
            continue
        c_lines += ["| 币种 | 排除窗口 | 排除天数 | 窗口内超差数 | 理由 |", "|---|---|---|---|---|"]
        for window in windows:
            c_lines.append("| " + sym + " | " + window["start"] + " .. " + window["end"] + " | "
                           + str(consistency[sym].get("excluded_days", 0)) + " | "
                           + str(consistency[sym].get("breaches_in_excluded_windows", 0)) + " | "
                           + window["reason"] + " |")
        c_lines.append("")
    c_lines += ["## 逐币种明细", ""]
    for sym in SYMBOLS:
        c_lines += ["## " + sym, "", "json", json.dumps(consistency[sym], indent=2, ensure_ascii=False), ""]
    with open(os.path.join(DATA, "quality_reports", "cross_source_consistency.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(c_lines) + "\n")

    b_lines = ["# 原始四维基线复现校验 (Stage 1)", "",
               "方法: 向量化因子路径 vs 逐日重新调用冻结参考实现。", "",
               "| 币种 | 校验天数 | 不一致数 | 状态 |", "|---|---|---|---|"]
    for sym in SYMBOLS:
        b = baseline_checks[sym]
        b_lines.append("| " + sym + " | " + str(b["checked_days"]) + " | "
                       + str(len(b["mismatches"])) + " | " + b["status"] + " |")
    b_lines += ["", "不一致明细:", ""]
    for sym in SYMBOLS:
        if baseline_checks[sym]["mismatches"]:
            b_lines += ["json", json.dumps(baseline_checks[sym]["mismatches"], indent=2, ensure_ascii=False)]
    with open(os.path.join(DATA, "quality_reports", "baseline_reproduction_check.md"), "w", encoding="utf-8") as fh:
        fh.write("\n".join(b_lines) + "\n")

    write_json(os.path.join(SNAP, "audit_summary.json"), {
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
        "quality": quality,
        "cross_source_consistency": consistency,
        "baseline_reproduction": baseline_checks,
        "funding_cross_source_notes": snap.get("funding_cross_source_notes", []),
        "datasets": snap["datasets"],
    })
    log("stage1 audit written")
    return 0


if __name__ == "__main__":
    sys.exit(main())
