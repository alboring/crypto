"""Render REPORTS/audit/orthogonal_factor_probe.md from the probe verdict JSON.

The report is generated from EXPERIMENTS/results/run4/probe/verdict.json so that
every number in the prose comes from the machine-readable evidence (A-11 spirit:
no hand-typed figures).
"""
from __future__ import annotations

import json
import os
import sys

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import RESULTS  # noqa: E402

ROOT = os.path.abspath(os.path.join(SRC_ROOT, ".."))
VERDICT = os.path.join(RESULTS, "run4", "probe", "verdict.json")
REPORT = os.path.join(ROOT, "REPORTS", "audit", "orthogonal_factor_probe.md")

FACTOR_TITLE = {
    "basis_3m_annualized": "basis_3m_annualized（3 个月年化基差 / 期限结构）",
    "stablecoin_lending_rate": "stablecoin_lending_rate（USDT/USD 借贷或理财利率）",
    "btc_dominance": "btc_dominance（BTC 市值占比与 ETH/SOL 相对轮动）",
    "onchain_regime_macro": "onchain_regime_macro（Puell Multiple、MVRV）",
}


def fmt(value, digits=6):
    if value is None:
        return "—"
    if isinstance(value, float):
        return ("%." + str(digits) + "f") % value
    return str(value)


def main() -> int:
    if not os.path.exists(VERDICT):
        print("missing verdict json:", VERDICT)
        return 1
    with open(VERDICT, encoding="utf-8") as fh:
        data = json.load(fh)

    lines = []
    add = lines.append
    add("# 正交因子只读数据探针结论（Amendment A-13 阶段 2）")
    add("")
    add("日期：2026-12-07 · run_id：run4 · 探针脚本：SRC/data/probe_orthogonal_factors.py")
    add("机器可读证据：EXPERIMENTS/results/run4/probe/（verdict.json / source_matrix.csv /")
    add("coverage.csv / orthogonality.csv / fetch_log.csv / coverage_<source>_<symbol>.csv）")
    add("")
    add("> **本报告只陈述数据可得性与筛选判定，不构成任何模型有效性或准入结论。**")
    add("> 探针为**只读**：未写入模型、未改配置、未触碰任何既有产物。")
    add("")
    add("- 网络路径：%s（代理只改变网络出口，不改变数据源本身的 as-of 性质与修订风险）"
        % data.get("network_path", "未知"))
    add("")

    add("## 0. 总结论")
    add("")
    add("| 因子 | 角色 | 判定 | 主要原因 |")
    add("|---|---|---|---|")
    for v in data["verdicts"]:
        add("| %s | %s | **%s** | %s |" % (
            FACTOR_TITLE.get(v["factor"], v["factor"]), v["role"], v["verdict"],
            "、".join(v["reason_codes"]) if v["reason_codes"] else "—"))
    add("")
    passed = [v for v in data["verdicts"] if v["verdict"] == "PASS"]
    add("**通过 S1–S5 且为 TARGET 角色的因子数：%d。**" % len(passed))
    add("")
    add("代理政策（A-13 §22.3）：代理因子即使门槛全过也**不进入阶段 3**，除非项目负责人逐条点名批准。")
    add("本次批准口径为「按现有口径执行探针」，**未批准任何代理**。")
    add("")

    add("## 1. 判定口径")
    add("")
    t = data["thresholds"]
    add("| 门槛 | 口径 |")
    add("|---|---|")
    add("| S1 历史跨度 | 跨度 ≥ %.1f 年 且 跨度内覆盖率 ≥ %.0f%%（目标起点：BTC/ETH %s，SOL %s；"
        "目标起点是否达成单独列出） |" % (
            t["min_span_years"], t["min_coverage_in_span"] * 100,
            t["target_start"]["BTC"], t["target_start"]["SOL"]))
    add("| S2 As-Of / 防回填 | 来源须为归档不可变或带发布时戳；链上活跃地址类（事后实体聚类修订）判 REVISION_RISK |")
    add("| S3 低共线 | TRAIN 期与 Mayer Multiple、日 RSI(14)、周 RSI(14) 的 Spearman 最大绝对相关 < %.2f |" % t["collinearity_abs_rho"])
    add("| S4 免费可复现 | 无需付费账号或私有密钥（需密钥 → REQUIRES_CREDENTIAL） |")
    add("| S5 币种对称性 | 三币均有覆盖，否则只能降级为分层变量或整体 DROP |")
    add("")

    add("## 2. 数据源可达性与证据（逐一）")
    add("")
    add("| 源 | 因子 | 角色 | 结果 | HTTP | as-of 证据 | 修订风险 | 说明 |")
    add("|---|---|---|---|---|---|---|---|")
    for s in data["source_matrix"]:
        add("| %s | %s | %s | %s | %s | %s | %s | %s |" % (
            s["source_id"], s["factor"], s["role"], s["result"], fmt(s["http_status"]),
            s["asof_evidence"], s["revision_risk"], s["note"]))
    add("")
    add("失败源只记录 HTTP 状态/超时证据，不做「数据不存在」的断言。")
    add("")

    add("## 3. 实际抓取与覆盖")
    add("")
    add("| 源 | 币种 | 行数 | 首个日期 | 末个日期 | 错误数 |")
    add("|---|---|---|---|---|---|")
    for f in data["fetch_log"]:
        add("| %s | %s | %d | %s | %s | %d |" % (
            f["source_id"], f["symbol"], f["rows"], fmt(f["first_date"]),
            fmt(f["last_date"]), f["errors"]))
    add("")
    add("| 因子 | 币种 | 有数据 | 期望天数 | 实得天数 | 跨度内覆盖率 | 缺失率 | 跨度(年) | 目标起点达成 | 首日 | 末日 | 最长连续缺口 |")
    add("|---|---|---|---|---|---|---|---|---|---|---|---|")
    for c in data["coverage"]:
        add("| %s | %s | %s | %d | %d | %s | %s | %s | %s | %s | %s | %s |" % (
            c["factor"], c["symbol"], "是" if c["has_data"] else "否", c["expected_days"],
            c["actual_days"], fmt(c["coverage_in_span"]), fmt(c["missing_rate"]),
            fmt(c["span_years"], 2), "是" if c["target_start_met"] else "否",
            fmt(c["first_date"]), fmt(c["last_date"]), fmt(c["longest_gap_days"])))
    add("")

    add("## 4. TRAIN 期正交性（Spearman）")
    add("")
    add("| 因子 | 币种 | 对照维度 | 样本数 | rho | 判定 |")
    add("|---|---|---|---|---|---|")
    for o in data["orthogonality"]:
        add("| %s | %s | %s | %d | %s | %s |" % (
            o["factor"], o["symbol"], o["dimension"], o["n"], fmt(o["rho"], 4), o["status"]))
    add("")
    for v in data["verdicts"]:
        add("- %s：最大绝对 rho = %s（门槛 < %.2f）" % (
            v["factor"], fmt(v["max_abs_rho"], 4), t["collinearity_abs_rho"]))
    add("")

    add("## 5. 逐因子结论")
    add("")
    for v in data["verdicts"]:
        add("### %s" % FACTOR_TITLE.get(v["factor"], v["factor"]))
        add("")
        add("- 角色：**%s**（TARGET 才可能 PASS；PROXY 默认不进入阶段 3）" % v["role"])
        add("- 判定：**%s**" % v["verdict"])
        add("- 原因码：%s" % ("、".join(v["reason_codes"]) if v["reason_codes"] else "—"))
        add("- 门槛逐项：%s" % json.dumps(v["gates"], ensure_ascii=False))
        add("- 修订风险：%s · as-of 证据：%s" % (v["revision_risk"], "、".join(v["asof_evidence"]) or "—"))
        add("")

    add("## 6. 边界")
    add("")
    add("- 本结论只覆盖**本机可达源**，不外推到全球数据可得性。")
    add("- 探针未使用任何需密钥的源，未做任何插值/回填/跨币拼接。")
    add("- 探针未产出任何模型结论；阶段 3 是否启动由项目负责人依据本报告决定。")
    add("")
    add("生成时间（UTC）：%s" % data.get("generated_at_utc", ""))

    with open(REPORT, "w", encoding="utf-8") as fh:
        fh.write("\n".join(lines).replace("\n", "\r\n"))
    print("report written:", REPORT, os.path.getsize(REPORT), "bytes")
    return 0


if __name__ == "__main__":
    sys.exit(main())
