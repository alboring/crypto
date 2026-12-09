#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Quality table for the actionable conditional-probability cells.

The App shows conditional probabilities per (symbol, horizon, side, regime,
score bucket). Every shipped cell must carry its own sample-size evidence, so
this script publishes the n / n_eff pair for each actionable cell and marks the
thin ones instead of letting a 3-sample cell look like a 300-sample cell.

Reads  DATA/conditional_statistics.csv  (SRC/analysis/conditional_stats.py)
Writes DATA/quality_reports/conditional_cell_quality.csv
       REPORTS/audit/conditional_cell_quality.md
"""
from __future__ import annotations

import json
import os
import sys

import pandas as pd

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "SRC"))
from common.util import DATA, RELEASE, ensure_dir, log  # noqa: E402

SRC_CSV = os.path.join(DATA, "conditional_statistics.csv")
OUT_CSV = os.path.join(DATA, "quality_reports", "conditional_cell_quality.csv")
BUNDLE = os.path.join(RELEASE, "conditional_statistics.json")
REPORT = os.path.join(ROOT, "REPORTS", "audit", "conditional_cell_quality.md")
NL = chr(10)

MIN_ACTIONS = 10
GRADES = [(30.0, "solid"), (10.0, "adequate"), (5.0, "thin"), (0.0, "very_thin")]
GRADE_LABEL = {
    "solid": "充足 (n_eff >= 30)",
    "adequate": "可用 (10 <= n_eff < 30)",
    "thin": "偏薄 (5 <= n_eff < 10)",
    "very_thin": "过薄 (n_eff < 5)",
}


def grade(n_eff):
    for cut, name in GRADES:
        if n_eff >= cut:
            return name
    return "very_thin"


def pct(x):
    return "n/a" if x is None or pd.isna(x) else ("%.1f%%" % (float(x) * 100.0))


def main():
    if not os.path.exists(SRC_CSV):
        raise SystemExit("conditional statistics missing: " + SRC_CSV)
    table = pd.read_csv(SRC_CSV)
    actionable = table[(table["scope"].isin(["regime", "pooled"]))
                       & (table["n"] >= MIN_ACTIONS)].copy()
    actionable["pooled"] = actionable["symbol"].astype(str) == "ALL"
    actionable["evidence_grade"] = [grade(v) for v in actionable["n_eff"].fillna(0.0)]
    actionable["thin"] = actionable["evidence_grade"].isin(["thin", "very_thin"])
    actionable["ci_width"] = (pd.to_numeric(actionable["ci_hi"], errors="coerce")
                               - pd.to_numeric(actionable["ci_lo"], errors="coerce"))
    columns = ["symbol", "horizon_days", "side", "scope", "scope_value", "bucket",
               "n", "n_eff", "rate", "ci_lo", "ci_hi", "ci_width",
               "median_return", "mean_return", "pooled", "evidence_grade", "thin"]
    actionable = actionable[columns].sort_values(
        ["symbol", "horizon_days", "side", "scope_value", "bucket"]).reset_index(drop=True)

    ensure_dir(os.path.dirname(OUT_CSV))
    actionable.to_csv(OUT_CSV, index=False, encoding="utf-8")

    bundle_cells = None
    if os.path.exists(BUNDLE):
        with open(BUNDLE, "r", encoding="utf-8") as fh:
            bundle_cells = len(json.load(fh).get("cells", []))

    lines = []
    add = lines.append
    add("# 条件概率格质量表 (只读审计)")
    add("")
    add("> 只读脚本：SRC/audit/check_conditional_cell_quality.py；数字全部由脚本生成。")
    add("> 输入：DATA/conditional_statistics.csv（SRC/analysis/conditional_stats.py 产出）。")
    add("")
    add("## 1. 口径")
    add("")
    add("- **可执行格**：与 App 数据包同口径，即 scope 属于 regime / pooled 且 n >= " + str(MIN_ACTIONS) + " 的格。")
    add("- **n**：该格内的样本日数；**n_eff**：按一阶自相关修正后的独立事件数（conditional_stats.py 的 effective_events）。")
    add("- 展示时以 n_eff 衡量证据强度，n 只说明样本厚度。")
    add("- 池化格（symbol=ALL）是 BTC+ETH+SOL 同状态的跨币合并格，只作为稀疏分数段的兜底展示，不作训练标签。")
    add("")
    add("| 证据等级 | 定义 |")
    add("|---|---|")
    for key in ("solid", "adequate", "thin", "very_thin"):
        add("| " + key + " | " + GRADE_LABEL[key] + " |")
    add("")
    add("## 2. 总量")
    add("")
    add("| 指标 | 数值 |")
    add("|---|---|")
    add("| 可执行格总数 | " + str(len(actionable)) + " |")
    if bundle_cells is not None:
        add("| App 数据包内格数 | " + str(bundle_cells) + " |")
        add("| 与审计表一致 | " + ("是" if bundle_cells == len(actionable) else "否") + " |")
    add("| 池化格（symbol=ALL） | " + str(int(actionable["pooled"].sum())) + " |")
    add("| 单币格 | " + str(int((~actionable["pooled"]).sum())) + " |")
    add("| n_eff 最小值 | " + ("%.1f" % float(actionable["n_eff"].min())) + " |")
    add("| n_eff 中位数 | " + ("%.1f" % float(actionable["n_eff"].median())) + " |")
    add("| n_eff 最大值 | " + ("%.1f" % float(actionable["n_eff"].max())) + " |")
    add("")
    add("## 3. 证据等级分布")
    add("")
    add("| 等级 | 格数 | 占比 |")
    add("|---|---|---|")
    for key in ("solid", "adequate", "thin", "very_thin"):
        count = int((actionable["evidence_grade"] == key).sum())
        share = (count / len(actionable)) if len(actionable) else 0.0
        add("| " + GRADE_LABEL[key] + " | " + str(count) + " | " + pct(share) + " |")
    add("")
    add("## 4. 逐币种")
    add("")
    add("| 币种 | 可执行格 | 池化格 | n_eff 最小 | n_eff 中位 | 偏薄+过薄 |")
    add("|---|---|---|---|---|---|")
    for symbol in sorted(actionable["symbol"].astype(str).unique()):
        block = actionable[actionable["symbol"].astype(str) == symbol]
        thin_count = int(block["thin"].sum())
        add("| " + symbol + " | " + str(len(block)) + " | " + str(int(block["pooled"].sum())) + " | "
            + ("%.1f" % float(block["n_eff"].min())) + " | "
            + ("%.1f" % float(block["n_eff"].median())) + " | " + str(thin_count) + " |")
    add("")
    add("## 5. 偏薄 / 过薄格清单")
    add("")
    thin_rows = actionable[actionable["thin"]].sort_values("n_eff")
    if thin_rows.empty:
        add("没有任何格的 n_eff 低于 10。")
    else:
        add("共 " + str(len(thin_rows)) + " 个格的 n_eff < 10（完整清单见 "
            + "DATA/quality_reports/conditional_cell_quality.csv）。")
        add("")
        add("| 币种 | 周期 | 方向 | 状态格 | 分数段 | n | n_eff | 胜率 | 95% 区间 | 等级 |")
        add("|---|---|---|---|---|---|---|---|---|---|")
        for _, row in thin_rows.iterrows():
            add("| " + str(row["symbol"]) + " | " + str(int(row["horizon_days"])) + "d | "
                + str(row["side"]) + " | " + str(row["scope_value"]) + " | " + str(row["bucket"]) + " | "
                + str(int(row["n"])) + " | " + ("%.1f" % float(row["n_eff"])) + " | "
                + pct(row["rate"]) + " | "
                + pct(row["ci_lo"]) + " - " + pct(row["ci_hi"]) + " | "
                + str(row["evidence_grade"]) + " |")
    add("")
    add("## 6. 使用约定")
    add("")
    add("- n_eff < 10 的格**不得单独作为结论展示**；若 App 使用该格，必须同屏显示 n_eff 与区间。")
    add("- 池化格只用于单币格稀疏时的兜底，且必须标注为跨币合并口径。")
    add("- 本表不改变任何准入结论、评分权重或阈值，只补充样本量证据。")
    add("")
    ensure_dir(os.path.dirname(REPORT))
    with open(REPORT, "w", encoding="utf-8", newline=NL) as fh:
        fh.write(NL.join(lines))
    log("conditional cell quality written: " + REPORT)
    print("actionable cells=%d pooled=%d thin=%d" % (len(actionable),
          int(actionable["pooled"].sum()), int(actionable["thin"].sum())))
    print(actionable["evidence_grade"].value_counts().to_string())
    return 0


if __name__ == "__main__":
    sys.exit(main())
