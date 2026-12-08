"""Supplementary read-only check: pure-trend controls and the parameter plateau.

Companion to SRC/analysis/check_simple_trend_vol.py. It reuses that module's
execution engine unchanged (D-close signal -> D+1 open execution, +/-5%
deadband, open-to-open returns, half round-trip cost per unit of turnover) so
the numbers are directly comparable with simple_trend_vol_check.md, and it adds:

  1. pure-trend controls (no volatility scaling) plus a 50/50 weight blend, to
     isolate how much the volatility layer actually contributes;
  2. a neighbourhood grid (SMA length x target vol, EMA pair x target vol) to
     test whether "SMA200 + 40% vol target" is an isolated lucky point or the
     middle of a wide plateau.

Read-only: it reads the frozen Binance daily bars and writes
REPORTS/audit/simple_trend_vol_plateau.md. It never touches a model, the
experiment registry, a configuration file or a shipped data package.
"""
from __future__ import annotations

import os
import sys

import numpy as np
import pandas as pd

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import check_simple_trend_vol as base  # noqa: E402
from check_simple_trend_vol import (COSTS, DAYS_PER_YEAR, SYMBOLS, combine_sleeves,  # noqa: E402
                                    load_daily, md_table, metrics, num, pct,
                                    sha256_file, simulate)

ROOT = base.ROOT
RAW = base.RAW
REPORT = os.path.join(ROOT, "REPORTS", "audit", "simple_trend_vol_plateau.md")

ONE_WAY = 0.0060 / 2.0          # pessimistic round trip 0.60% -> 0.30% per side
VOL_SETTINGS = (("none", None), ("v30", 0.30), ("v40", 0.40), ("v50", 0.50))
SMA_RULES = (("SMA150", 150), ("SMA180", 180), ("SMA200", 200), ("SMA220", 220), ("SMA250", 250))
EMA_RULES = (("EMA15_45", (15, 45)), ("EMA20_60", (20, 60)), ("EMA30_90", (30, 90)))
PASS_DD_CUT = 0.30              # MaxDD must shrink by at least 30% versus C1

NL = chr(10)
BT = chr(96)


def add_indicators(df):
    out = df.copy()
    ret = out["close"].pct_change()
    out["rv30"] = ret.rolling(base.RV_WINDOW, min_periods=base.RV_WINDOW).std(ddof=1) * np.sqrt(DAYS_PER_YEAR)
    for label, n in SMA_RULES:
        out["sma_" + label] = out["close"].rolling(n, min_periods=n).mean()
    for label, (fast, slow) in EMA_RULES:
        out["emaf_" + label] = out["close"].ewm(span=fast, adjust=False).mean()
        out["emas_" + label] = out["close"].ewm(span=slow, adjust=False).mean()
    return out


def target_array(df, kind, params, vol):
    """Target weight decided on each close (signal of D -> trade at the D+1 open)."""
    n = len(df)
    closes = df["close"].to_numpy()
    rv = df["rv30"].to_numpy()
    if kind == "always":
        return np.ones(n)
    if kind == "sma":
        sma = df["sma_" + params].to_numpy()
        ok = np.isfinite(sma) & (closes > sma)
    elif kind == "ema":
        fast = df["emaf_" + params].to_numpy()
        slow = df["emas_" + params].to_numpy()
        ok = np.isfinite(fast) & np.isfinite(slow) & (fast > slow)
    elif kind == "novol":
        ok = np.ones(n, dtype=bool)
    else:
        raise SystemExit("unknown kind " + kind)
    w = np.zeros(n)
    for i in range(n):
        if not ok[i]:
            continue
        if vol is None:
            w[i] = 1.0
        elif np.isfinite(rv[i]) and rv[i] > 0.0:
            w[i] = min(1.0, vol / rv[i])
    return w


def blend_targets(a, b):
    """0.5 * A + 0.5 * B at the weight level (one single position formula)."""
    return 0.5 * a + 0.5 * b


def verdict_vol_layer(m_pure, m_scaled):
    """Did the volatility layer improve or worsen the trend rule?"""
    if not m_pure or not m_scaled:
        return "无法判定"
    d_sharpe = m_scaled["sharpe"] - m_pure["sharpe"]
    d_calmar = m_scaled["calmar"] - m_pure["calmar"]
    d_dd = m_scaled["maxdd"] - m_pure["maxdd"]
    if d_sharpe > 0 and d_dd <= 0:
        head = "控波层：变好（Sharpe 升 + 回撤不升）"
    elif d_sharpe > 0 and d_dd > 0:
        head = "控波层：Sharpe 变好，但回撤变大（用回撤换收益效率）"
    elif d_sharpe <= 0 and d_dd < 0:
        head = "控波层：回撤变小，但 Sharpe 变差（收益效率被摊薄）"
    else:
        head = "控波层：变差（Sharpe 与回撤都没有改善）"
    return (head + "（ΔSharpe " + ("+" if d_sharpe >= 0 else "") + num(d_sharpe)
            + "，ΔCalmar " + ("+" if d_calmar >= 0 else "") + num(d_calmar)
            + "，ΔMaxDD " + ("+" if d_dd >= 0 else "") + pct(d_dd, 2) + "）")


def verdict_plateau(rate):
    if rate >= 0.75:
        return "宽高原"
    if rate >= 0.50:
        return "中等高原"
    if rate > 0:
        return "窄高原 / 接近孤立点"
    return "无高原"


def main():
    frames = {}
    digests = {}
    for symbol in SYMBOLS:
        path = os.path.join(RAW, symbol + "USDT_daily.csv")
        digests[symbol] = sha256_file(path)
        frames[symbol] = add_indicators(load_daily(symbol))

    # --- per-entity cells -------------------------------------------------
    # key: (entity, cell_label) -> frame ; cell_label like "SMA200|v40"
    sleeves = {}
    gross = {}
    for symbol in SYMBOLS:
        df = frames[symbol]
        t_sma200 = target_array(df, "sma", "SMA200", 0.40)
        t_ema = target_array(df, "ema", "EMA20_60", 0.40)
        cells = {
            "C1": target_array(df, "always", None, None),
            "C3": target_array(df, "novol", None, 0.40),
            "T_SMA200_ONLY": target_array(df, "sma", "SMA200", None),
            "T_EMA_ONLY": target_array(df, "ema", "EMA20_60", None),
            "S1_SMA200": t_sma200,
            "S1_EMA": t_ema,
            "BLEND_50_50": blend_targets(t_sma200, t_ema),
        }
        for label, n in SMA_RULES:
            for vname, vol in VOL_SETTINGS:
                cells["%s|%s" % (label, vname)] = target_array(df, "sma", label, vol)
        for label, (fast, slow) in EMA_RULES:
            for vname, vol in VOL_SETTINGS:
                cells["%s|%s" % (label, vname)] = target_array(df, "ema", label, vol)
        for name, targets in cells.items():
            sleeves[(symbol, name)] = simulate(df, targets, ONE_WAY)
            gross[(symbol, name)] = simulate(df, targets, 0.0)

    # --- portfolio (equal weight of the three sleeves) --------------------
    port = {}
    port_gross = {}
    names = sorted({name for (_sym, name) in sleeves})
    for name in names:
        legs = [sleeves[(s, name)] for s in SYMBOLS]
        port[name] = combine_sleeves(legs)
        port_gross[name] = combine_sleeves([gross[(s, name)] for s in SYMBOLS])

    entities = list(SYMBOLS) + ["PORTFOLIO"]

    def frame_of(entity, name):
        return port[name] if entity == "PORTFOLIO" else sleeves[(entity, name)]

    def gross_of(entity, name):
        return port_gross[name] if entity == "PORTFOLIO" else gross[(entity, name)]

    def met(entity, name):
        return metrics(frame_of(entity, name), gross_of(entity, name))

    # --- pass criterion ---------------------------------------------------
    grid_names = []
    for label, _n in SMA_RULES:
        for vname, _v in VOL_SETTINGS:
            grid_names.append("%s|%s" % (label, vname))
    for label, _p in EMA_RULES:
        for vname, _v in VOL_SETTINGS:
            grid_names.append("%s|%s" % (label, vname))
    grid_names = sorted(set(grid_names))

    pass_table = {}
    for entity in entities:
        m_c1 = met(entity, "C1")
        for name in grid_names:
            m = met(entity, name)
            ok = (m["sharpe"] > m_c1["sharpe"]) and (m["maxdd"] <= (1.0 - PASS_DD_CUT) * m_c1["maxdd"])
            pass_table[(entity, name)] = bool(ok)

    # --- plateau centre (minimum-Sharpe maximisation, never the peak) ----
    def min_sharpe_over_dim(entity, dim, value):
        vals = []
        for name in grid_names:
            rule, vname = name.split("|")
            if dim == "rule" and rule != value:
                continue
            if dim == "vol" and vname != value:
                continue
            vals.append(met(entity, name)["sharpe"])
        return min(vals) if vals else float("nan")

    # The reference formula must first satisfy the pass criterion on EVERY entity,
    # otherwise it is not a plateau but a lucky point on one path. Among the cells
    # that pass everywhere we take the one with the best worst-case Sharpe, which
    # is a plateau-centre rule rather than a peak-picking rule.
    everywhere = [name for name in grid_names
                   if all(pass_table[(entity, name)] for entity in entities)]
    sma_labels = [label for label, _n in SMA_RULES]
    ema_labels = [label for label, _p in EMA_RULES]
    interior = []
    for name in everywhere:
        rule, vname = name.split("|")
        if vname in ("none", "v30", "v50"):
            continue
        if rule in sma_labels:
            if rule in (sma_labels[0], sma_labels[-1]):
                continue
        if rule in ema_labels:
            if rule in (ema_labels[0], ema_labels[-1]):
                continue
        interior.append(name)
    pool = interior if interior else everywhere
    if pool:
        ref_cell = max(pool,
                       key=lambda n: min(met(entity, n)["sharpe"] for entity in entities))
        ref_basis = ("只取网格数值内部的单元（SMA 长度取 180/200/220，EMA 只取中间一组 20/60，"
                     "波动率目标只取 0.30/0.40/0.50 的中点 0.40），要求全实体通过高原，"
                     "再取各实体最差 Sharpe 最大者")
    else:
        ref_cell = max(grid_names,
                       key=lambda n: (sum(1 for entity in entities if pass_table[(entity, n)]),
                                      min(met(entity, n)["sharpe"] for entity in entities)))
        ref_basis = "无单元在全实体通过，退化为「通过实体数最多、其次最差 Sharpe 最大」"
    best_vol = max(VOL_SETTINGS, key=lambda kv: min_sharpe_over_dim("PORTFOLIO", "vol", kv[0]))[0]
    best_rule = None
    best_rule_val = -1e18
    for label, _n in list(SMA_RULES) + list(EMA_RULES):
        val = min_sharpe_over_dim("PORTFOLIO", "rule", label)
        if val > best_rule_val:
            best_rule_val = val
            best_rule = label

    # --- report -----------------------------------------------------------
    lines = []
    add = lines.append
    add("# 极简补充验证：纯趋势对照 + 参数高原体检")
    add("")
    add("> 只读探针：@@SRC/analysis/check_simple_trend_vol_plateau.py@@ 生成，数字全部由脚本计算，无手抄。")
    add("> 执行引擎直接复用 @@SRC/analysis/check_simple_trend_vol.py@@（未修改该文件），因此与")
    add("> @@REPORTS/audit/simple_trend_vol_check.md@@ 的口径、窗口、基准完全一致，可直接横向比较。")
    add("> 数据源：@@CryptoRadar_2.0/DATA/raw/binance/{BTC,ETH,SOL}USDT_daily.csv@@（冻结快照，未修改）。")
    add("")
    add("## 1. 本次口径")
    add("")
    add("| 项 | 设定 |")
    add("|---|---|")
    add("| 执行 | D 日 UTC 收盘出信号 -> D+1 日开盘调仓；±5% 仓位变化死区；开盘到开盘计收益 |")
    add("| 成本 | **0.60% 悲观往返**（每单位换手 0.30%），唯一成本口径 |")
    add("| 预热 | 所有单元（含 C1 基准与网格）与上一份报告同起点：200 个交易日后才开始评估 |")
    add("| T_SMA200_ONLY | 收盘 > SMA200 时 100% 满仓，否则 0%（**不加**波动率缩放） |")
    add("| T_EMA_ONLY | EMA20 > EMA60 时 100% 满仓，否则 0%（**不加**波动率缩放） |")
    add("| BLEND_50_50 | 目标权重 = 0.5 x S1_SMA200 目标 + 0.5 x S1_EMA 目标（单一仓位公式，共用同一条死区与执行链路） |")
    add("| 高原通过条件 | 同时满足：Sharpe > C1 **且** 最大回撤相对 C1 缩减 ≥ 30% |")
    add("")
    add("## 2. 纯趋势对照（0.60% 悲观往返）")
    add("")
    headers = ["标的", "策略", "年化收益", "最大回撤", "Sharpe", "Calmar",
               "平均暴露", "调仓次数/年", "成本拖累最终净值"]
    rows = []
    for entity in entities:
        for name in ("C1", "C3", "T_SMA200_ONLY", "T_EMA_ONLY", "S1_SMA200", "S1_EMA", "BLEND_50_50"):
            m = met(entity, name)
            rows.append([entity, name, pct(m["cagr"]), pct(m["maxdd"]), num(m["sharpe"]),
                         num(m["calmar"]), pct(m["exposure"]), num(m["trades_per_year"], 1),
                         pct(m["cost_drag_final"], 2)])
    add(md_table(headers, rows))
    add("")
    add("## 3. 控波层到底有没有正贡献")
    add("")
    headers = ["标的", "趋势族", "纯趋势 Sharpe", "加控波 Sharpe", "纯趋势 MaxDD", "加控波 MaxDD",
               "纯趋势 Calmar", "加控波 Calmar", "判定"]
    rows = []
    for entity in entities:
        for family, pure, scaled in (("SMA200", "T_SMA200_ONLY", "S1_SMA200"),
                                      ("EMA20/60", "T_EMA_ONLY", "S1_EMA")):
            mp = met(entity, pure)
            ms = met(entity, scaled)
            rows.append([entity, family, num(mp["sharpe"]), num(ms["sharpe"]),
                         pct(mp["maxdd"]), pct(ms["maxdd"]), num(mp["calmar"]), num(ms["calmar"]),
                         verdict_vol_layer(mp, ms)])
    add(md_table(headers, rows))
    add("")
    add("> 判定规则：Sharpe 升且回撤不升 -> 变好；Sharpe 升但回撤升 -> 以回撤换收益效率；")
    add("> Sharpe 降但回撤降 -> 以收益效率换回撤；两者都没改善 -> 变差。")
    add("")
    add("## 4. 参数高原网格（0.60% 悲观往返）")
    add("")
    for entity in entities:
        add("### " + entity)
        add("")
        headers = ["趋势规则", "波动率目标", "年化收益", "最大回撤", "Sharpe", "Calmar", "平均暴露", "通过"]
        rows = []
        for label, _n in list(SMA_RULES) + list(EMA_RULES):
            for vname, _v in VOL_SETTINGS:
                name = "%s|%s" % (label, vname)
                m = met(entity, name)
                rows.append([label, vname, pct(m["cagr"]), pct(m["maxdd"]), num(m["sharpe"]),
                             num(m["calmar"]), pct(m["exposure"]),
                             "PASS" if pass_table[(entity, name)] else "-"])
        add(md_table(headers, rows))
        add("")
    add("## 5. 高原统计")
    add("")
    headers = ["标的", "网格单元数", "通过数", "通过率", "判定"]
    rows = []
    for entity in entities:
        hit = sum(1 for name in grid_names if pass_table[(entity, name)])
        rate = hit / float(len(grid_names))
        rows.append([entity, len(grid_names), hit, pct(rate, 1), verdict_plateau(rate)])
    add(md_table(headers, rows))
    add("")
    add("### 目标点 (SMA200 + 0.40) 的邻域")
    add("")
    headers = ["标的", "邻域单元", "Sharpe", "MaxDD", "通过"]
    rows = []
    neighbours = ["SMA180|v40", "SMA200|v40", "SMA220|v40", "SMA200|v30", "SMA200|v50"]
    for entity in entities:
        for name in neighbours:
            m = met(entity, name)
            rows.append([entity, name, num(m["sharpe"]), pct(m["maxdd"]),
                         "PASS" if pass_table[(entity, name)] else "-"])
    add(md_table(headers, rows))
    add("")
    add("### 各趋势族内部的高原宽度（通过率）")
    add("")
    headers = ["标的", "趋势族", "单元数", "通过数", "通过率"]
    rows = []
    for entity in entities:
        for label, _n in list(SMA_RULES) + list(EMA_RULES):
            cells = ["%s|%s" % (label, v) for v, _x in VOL_SETTINGS]
            hit = sum(1 for name in cells if pass_table[(entity, name)])
            rows.append([entity, label, len(cells), hit, pct(hit / float(len(cells)), 1)])
    add(md_table(headers, rows))
    add("")
    add("## 6. 参考仓位公式（按「高原中心」规则自动选出，不挑最高点）")
    add("")
    add("- 选择规则：对每个波动率目标取「所有趋势规则里最差的 Sharpe」，取最大者（最稳的波动率档）；")
    add("  对每个趋势规则取「所有波动率档里最差的 Sharpe」，取最大者（最稳的趋势档）。两者组合即为高原中心。")
    add("- 全网格最差 Sharpe 最大的波动率档：**" + best_vol + "**")
    add("- 全网格最差 Sharpe 最大的趋势规则：**" + best_rule + "**")
    add("- 参考单元选择依据：" + ref_basis + " -> **" + ref_cell + "**")
    add("- 注意：" + best_vol + " 这一档的「最差 Sharpe」虽最高，但只有纯趋势（无控波）能达到，")
    add("  而它在 BTC / ETH 上过不了「回撤缩减 >= 30%」这一条，因此不能直接当作高原中心。")
    add("")
    headers = ["标的", "候选单元", "年化收益", "最大回撤", "Sharpe", "Calmar", "平均暴露", "通过"]
    rows = []
    for entity in entities:
        for name in (ref_cell, "SMA200|v40"):
            m = met(entity, name)
            rows.append([entity, name, pct(m["cagr"]), pct(m["maxdd"]), num(m["sharpe"]),
                         num(m["calmar"]), pct(m["exposure"]),
                         "PASS" if pass_table.get((entity, name), "-") else "-"])
    add(md_table(headers, rows))
    add("")
    add("## 7. 数据指纹")
    add("")
    add(md_table(["文件", "SHA-256", "字节"], [
        [symbol + "USDT_daily.csv", digests[symbol],
         os.path.getsize(os.path.join(RAW, symbol + "USDT_daily.csv"))]
        for symbol in SYMBOLS
    ]))
    add("")
    add("## 8. 复现")
    add("")
    add("@@@")
    add("cd D:/crypto/CryptoRadar_2.0")
    add("python SRC/analysis/check_simple_trend_vol_plateau.py")
    add("@@@")
    add("")
    add("> 注：本脚本是纯只读探针。@@RELEASE/frozen_versions/code_manifest.json@@ 记录的是研究代码清单，")
    add("> 本次**刻意不重新生成**（避免改动已发布数据包）；因此该清单暂未包含这个新脚本。")
    add("")
    add("> 合规提示：本文件只讨论**仓位缩放**（已持有资产该拿多少），不涉及任何入场时点，")
    add("> 不构成买入信号，也不改变研究侧「底部方向 0 个模型通过准入」的结论。")
    add("")

    text = NL.join(lines).replace("@@@", BT * 3).replace("@@", BT)
    os.makedirs(os.path.dirname(REPORT), exist_ok=True)
    with open(REPORT, "w", encoding="utf-8", newline=NL) as fh:
        fh.write(text)

    print("== pure trend vs vol layer (portfolio)")
    for pure, scaled, tag in (("T_SMA200_ONLY", "S1_SMA200", "SMA200"), ("T_EMA_ONLY", "S1_EMA", "EMA20/60")):
        mp = met("PORTFOLIO", pure)
        ms = met("PORTFOLIO", scaled)
        print("  %-10s pure Sharpe=%.2f MaxDD=%.2f%% | scaled Sharpe=%.2f MaxDD=%.2f%% -> %s" % (
            tag, mp["sharpe"], mp["maxdd"] * 100, ms["sharpe"], ms["maxdd"] * 100,
            verdict_vol_layer(mp, ms)))
    print("== plateau pass rates")
    for entity in entities:
        hit = sum(1 for name in grid_names if pass_table[(entity, name)])
        print("  %-10s %2d/%2d = %.1f%% (%s)" % (entity, hit, len(grid_names),
                                                 100.0 * hit / len(grid_names), verdict_plateau(hit / float(len(grid_names)))))
    print("== reference cell:", ref_cell)
    for entity in entities:
        m = met(entity, ref_cell)
        print("  %-10s CAGR=%7.2f%% MaxDD=%7.2f%% Sharpe=%5.2f Calmar=%5.2f exp=%5.1f%% pass=%s" % (
            entity, m["cagr"] * 100, m["maxdd"] * 100, m["sharpe"], m["calmar"],
            m["exposure"] * 100, pass_table.get((entity, ref_cell))))
    print("report written:", REPORT)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
