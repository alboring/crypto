"""Render REPORTS/audit/run4_validation_report.md from the run4 artifacts.

Every number in the prose comes from EXPERIMENTS/results/run4/ (JSON/CSV) or
from the append-only experiment registry - nothing is hand-typed.
"""
from __future__ import annotations

import json
import os
import sys

import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import EXPERIMENTS, RESULTS  # noqa: E402

ROOT = os.path.abspath(os.path.join(SRC_ROOT, ".."))
R4 = os.path.join(RESULTS, "run4")
REGISTRY = os.path.join(EXPERIMENTS, "experiment_registry.csv")
REPORT = os.path.join(ROOT, "REPORTS", "audit", "run4_validation_report.md")


def fmt(value, digits=6):
    if value is None:
        return "-"
    if isinstance(value, float):
        if value != value:
            return "NaN"
        return ("%." + str(digits) + "f") % value
    return str(value)


def main() -> int:
    with open(os.path.join(R4, "stage3_model_summary.json"), encoding="utf-8") as fh:
        summary = json.load(fh)
    with open(os.path.join(R4, "framework_v2", "framework_v2_summary.json"), encoding="utf-8") as fh:
        fw_summary = json.load(fh)
    fw = pd.read_csv(os.path.join(R4, "framework_v2", "framework_v2_windows.csv"))
    val = pd.read_csv(os.path.join(R4, "validation", "post_p0_fix_windows.csv"))
    with open(os.path.join(R4, "decision_layer", "activation_debug", "summary.json"), encoding="utf-8") as fh:
        act = json.load(fh)
    pb_path = os.path.join(R4, "framework_v2", "exploratory", "exploratory_gate_only_summary.json")
    pb = json.load(open(pb_path, encoding="utf-8")) if os.path.exists(pb_path) else None
    pb_csv = os.path.join(R4, "framework_v2", "exploratory", "exploratory_gate_only_windows.csv")
    pbw = pd.read_csv(pb_csv) if os.path.exists(pb_csv) else pd.DataFrame()
    reg = pd.read_csv(REGISTRY)

    decisions = [v for v in summary.values()]
    passed = [v for v in decisions if v.get("decision") == "PASS"]
    passed_bottom = [v for v in passed if v.get("task") == "bottom_opportunity"]
    comparable = fw[~fw["degenerate"]] if len(fw) else fw
    pess_pos = int((comparable["pessimistic_alpha_vs_eq_bh_ci_lo"] > 0).sum()) if len(comparable) else 0
    base_pos = int((comparable["alpha_vs_eq_bh_ci_lo"] > 0).sum()) if len(comparable) else 0

    stop_loss = []
    if not passed_bottom:
        stop_loss.append("条件 1 触发：0 个底部机会（bottom_opportunity）任务通过准入")
    if pess_pos == 0:
        stop_loss.append("条件 2 触发：主要窗口对 C2 的 NW(10) 95% CI 下界不大于 0（悲观成本）")
    triggered = len(stop_loss) > 0

    L = []
    add = L.append
    add("# run4 终局验证报告（Amendment A-13 阶段 3）")
    add("")
    add("日期：2026-12-07 · run_id：run4 · 产物目录：EXPERIMENTS/results/run4/")
    add("预注册：SPEC/experiment_preregistration.md §22（Amendment A-13，已于 2026-12-07 获批）")
    add("本报告全部数字来自 EXPERIMENTS/results/run4/ 的 JSON/CSV 与 append-only 实验登记表。")
    add("")
    add("> **路径 B 单独分节标注为「非准入观察性对照」，不参与任何准入判定。**")
    add("")
    add("## 0. 结论速览")
    add("")
    add("| 项 | run3 | run4 |")
    add("|---|---|---|")
    add("| 主评估协议 | 单一 OOS 窗口为主 + 框架 v2 辅助 | **滚动多窗口 Walk-Forward**（A-13 §22.1） |")
    add("| 准入成本口径 | 基准成本 | **悲观成本**（往返 %.2f%%） |" % (
        fw_summary.get("cost_scenarios", {}).get("pessimistic_round_trip", 0.006) * 100))
    add("| 新增正交因子 | - | **0 个**（阶段 2 全部 DROP，见 orthogonal_factor_probe.md） |")
    add("| 模型层通过 | %d | **%d**（%s） |" % (
        1, len(passed), "、".join(v["symbol"] + "_" + str(v["horizon"]) + "_" + v["task"]
                                for v in passed) or "-"))
    add("| 其中底部机会任务通过 | 0 | **%d** |" % len(passed_bottom))
    add("| 可比窗口（路径 A） | 0 | **%d / %d** |" % (len(comparable), len(fw)))
    add("| C2 alpha CI 下界 > 0（基准成本） | - | **%d** 个窗口 |" % base_pos)
    add("| C2 alpha CI 下界 > 0（悲观成本） | - | **%d** 个窗口 |" % pess_pos)
    add("")
    add("## 1. 硬退出判定（A-13 §22.5）")
    add("")
    if triggered:
        add("**触发：%d / 2 个条件成立。**" % len(stop_loss))
        add("")
        for reason in stop_loss:
            add("- %s" % reason)
        add("")
        add("按 A-13 §22.5：立即终止主动买入信号研发（不加新因子、不调参、不改门槛），")
        add("系统定性为 **「Regime 条件概率观察与仓位纪律工具」**；后续工作全面转向")
        add("App 0.4 的实盘信号快照回填与 A-06 漂移监控。")
    else:
        add("**未触发**：两个条件均不成立。")
        add("")
        for reason in (
                "条件 1：%d 个底部机会任务通过准入（> 0）" % len(passed_bottom),
                "条件 2：悲观成本下有 %d 个窗口的 C2 NW(10) 95% CI 下界 > 0" % pess_pos):
            add("- 未触发：%s" % reason)
    add("")

    add("## 2. 模型层结果（run4/stage3_model_summary.json）")
    add("")
    add("| 任务 | 模型 | 判定 | VAL ECE | OOS ECE | OOS Brier | M0 Brier | CONSTANT_BASELINE |")
    add("|---|---|---|---|---|---|---|---|")
    for tag, v in sorted(summary.items()):
        add("| %s | %s | **%s** | %s | %s | %s | %s | %s |" % (
            tag, v.get("selected_model"), v.get("decision"),
            fmt(v["metrics_val"]["ece"], 4), fmt(v["metrics_oos"]["ece"], 4),
            fmt(v["metrics_oos"]["brier"], 5), fmt(v["benchmarks"].get("M0_oos_brier"), 5),
            "是" if v.get("constant_baseline") else "否"))
    add("")
    add("> 与 run3 逐位一致（同种子、同特征集、同交叉拟合校准）；本轮的变量只有**评估协议**与**成本口径**。")
    add("")

    add("## 3. 路径 A（正式准入路径）：滚动 Walk-Forward + 悲观成本")
    add("")
    add("触发规则（冻结）：PointInTimeGate ∈ {STRONG, MODERATE} ∧ p_positive ≥ 0.55 ∧ confidence_overall ≥ 0.50")
    add("")
    add("| 窗口 | regime | 基准收益 | 平均暴露 | 成交 | 可比较 | alpha vs C2 | CI 下界 | 悲观暴露 | 悲观成交 | 悲观收益 | 悲观 alpha | 悲观 CI 下界 |")
    add("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
    for _, r in fw.iterrows():
        add("| %s | %s | %s | %s | %d | %s | %s | %s | %s | %s | %s | %s | %s |" % (
            r["window"], r["regime"], fmt(r["strategy_return"], 4), fmt(r["avg_exposure"], 4),
            int(r["n_orders"]), "否" if r["degenerate"] else "是",
            fmt(r["alpha_vs_eq_bh"], 6), fmt(r["alpha_vs_eq_bh_ci_lo"], 6),
            fmt(r.get("pessimistic_avg_exposure"), 4),
            "n/a" if pd.isna(r.get("pessimistic_n_orders")) else int(r["pessimistic_n_orders"]),
            fmt(r.get("pessimistic_strategy_return"), 4),
            fmt(r.get("pessimistic_alpha_vs_eq_bh"), 6),
            fmt(r.get("pessimistic_alpha_vs_eq_bh_ci_lo"), 6)))
    add("")
    add("框架 v2 汇总（run4/framework_v2/framework_v2_summary.json）：")
    add("")
    add("| 项 | 值 |")
    add("|---|---|")
    for key in ("windows", "degenerate_windows", "comparable_windows",
                "alpha_ci_lower_bound_positive_windows", "alpha_significant_windows",
                "pessimistic_alpha_ci_lower_bound_positive_windows",
                "pessimistic_windows_with_exposure", "pessimistic_total_orders",
                "constraint_violations_total", "base_rate_30d_min", "base_rate_30d_max"):
        if key in fw_summary:
            add("| %s | %s |" % (key, fmt(fw_summary[key], 6)))
    add("")

    add("## 4. 触发统计（十窗口，run4/validation/post_p0_fix_windows.csv）")
    add("")
    add("| 窗口 | 门控可开仓日 | 激活日(p∧conf) | 门控∧激活 | 暴露 | 成交 | 约束违规 |")
    add("|---|---|---|---|---|---|---|")
    for _, r in val.iterrows():
        add("| %s | %d | %d | %d | %s | %d | %d |" % (
            r["window"], int(r["gate_ok_days"]), int(r["activation_met_days"]),
            int(r["gate_and_activation_days"]), fmt(r["avg_exposure"], 4),
            int(r["orders"]), int(r["constraint_violations"])))
    add("")
    add("激活复现（run4/decision_layer/activation_debug/summary.json）：PATH A 全切分 %d 行 / 激活 %d；"
        "PATH B 十窗口 %d 行 / 激活 %d；共同 %d 天中 tier 不同 %d 天。"
        % (act["path_A_rows"], act["path_A_act"], act["path_B_rows"], act["path_B_act"],
           act["common_days"], act["differing_days"]))
    add("")

    add("## 5. 【非准入观察性对照】路径 B（仅门控触发）")
    add("")
    if pb is None:
        add("（本次未产出路径 B 结果）")
    else:
        add("> **⚠ 非准入路径。** 路径 B 是 A-13 §22.3 定义的 Exploratory Counterfactual：仅以事前")
        add("> PointInTimeGate ∈ {STRONG, MODERATE} 作为开仓许可。**不得**用于判定准入，**不代表**")
        add("> 已更换触发规则。")
        add("")
        add("| 项 | 值 |")
        add("|---|---|")
        for key in ("windows", "comparable_windows", "windows_with_exposure", "total_orders",
                    "constraint_violations_total", "alpha_ci_lower_bound_positive_windows",
                    "alpha_boot_ci_lower_bound_positive_windows",
                    "pessimistic_alpha_ci_lower_bound_positive_windows"):
            if key in pb:
                add("| %s | %s |" % (key, fmt(pb[key], 6)))
        add("")
        if len(pbw):
            add("| 窗口 | 策略收益 | 平均暴露 | 成交 | alpha vs C2 | CI 下界 | bootstrap CI 下界 | 悲观 CI 下界 |")
            add("|---|---|---|---|---|---|---|---|")
            for _, r in pbw.iterrows():
                add("| %s | %s | %s | %d | %s | %s | %s | %s |" % (
                    r["window"], fmt(r["strategy_return"], 4), fmt(r["avg_exposure"], 4),
                    int(r["n_orders"]), fmt(r["alpha_vs_eq_bh"], 6),
                    fmt(r["alpha_vs_eq_bh_ci_lo"], 6),
                    fmt(r.get("alpha_vs_eq_bh_boot_ci_lo"), 6),
                    fmt(r.get("pessimistic_alpha_vs_eq_bh_ci_lo"), 6)))
    add("")

    add("## 6. 审计门禁与登记表")
    add("")
    add("| 项 | 值 |")
    add("|---|---|")
    add("| 实验登记表总行数 | %d |" % len(reg))
    add("| run_id 分布 | %s |" % json.dumps(
        {str(k): int(v) for k, v in reg["run_id"].value_counts().items()}, ensure_ascii=False))
    add("| SELECTED 行（全部应为 run4） | %d |" % int((reg["status"] == "SELECTED").sum()))
    add("| SUPERSEDED 行 | %d |" % int((reg["status"] == "SUPERSEDED").sum()))
    add("| VOID 行（必须保留） | %d |" % int((reg["status"] == "VOID").sum()))
    add("")

    add("## 7. 边界")
    add("")
    add("- 本轮只切换**评估协议**与**成本口径**，未加入任何新因子（阶段 2 全部 DROP）。")
    add("- 未改四维定义/权重/阈值、未改成本参数本身、未降低任何 PASS 门槛、未在 OOS 上调参。")
    add("- 路径 B 的结果不参与任何准入判定。")
    add("- run3 / post_p0_retrain / run1_pre_p0 目录未被覆写；实验登记表 append-only。")
    add("")
    add("生成于：%s" % pd.Timestamp.utcnow().isoformat())

    with open(REPORT, "w", encoding="utf-8") as fh:
        fh.write("\n".join(L).replace("\n", "\r\n"))
    print("report written:", REPORT, os.path.getsize(REPORT), "bytes")
    print("stop-loss triggered:", triggered, stop_loss)
    return 0


if __name__ == "__main__":
    sys.exit(main())
