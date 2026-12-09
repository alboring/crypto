# -*- coding: utf-8 -*-
"""Read-only check: does S1_EMA survive the 2014-2015 (and 2018 / 2022) bears?

The rule under test is the one the App 1.1 shows as the reference position cap:

    EMA20 <= EMA60            -> target weight 0
    EMA20 >  EMA60            -> target weight = min(1.0, 0.40 / RV_30)
    RV_30 = std(last 30 daily log returns) * sqrt(365)

Execution follows the research probe exactly: signal on the UTC close of day D,
rebalance at the open of day D+1, +/-5% deadband on position changes, 0.60%
pessimistic round-trip cost charged per unit of turnover.

This script is isolated: it reads DATA/raw/early_spot/ (early public spot bars)
plus DATA/raw/binance/ (2017-08 onwards) and never writes into the four
dimension model, the experiment registry or any shipped data package.
"""
from __future__ import annotations

import csv
import math
import os
import sys
from datetime import datetime, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "SRC"))
from common.util import log  # noqa: E402

EARLY = os.path.join(ROOT, "DATA", "raw", "early_spot")
BINANCE = os.path.join(ROOT, "DATA", "raw", "binance")
REPORT = os.path.join(ROOT, "REPORTS", "audit", "early_cycle_trend_vol_check.md")
TARGET_VOL = 0.40
DEADBAND = 0.05
ROUND_TRIP_COST = 0.0060
ONE_WAY = ROUND_TRIP_COST / 2.0
DAYS_PER_YEAR = 365.0
SPLICE_DAY = "2017-08-17"


def read_series(path, ts_col, close_col):
    out = {}
    with open(path, "r", encoding="utf-8", newline="") as fh:
        for row in csv.DictReader(fh):
            try:
                day = row[ts_col][:10]
                close = float(row[close_col])
            except (KeyError, ValueError):
                continue
            if close > 0:
                out[day] = close
    return out


def ema(values, span):
    alpha = 2.0 / (span + 1.0)
    out = []
    cur = values[0]
    for v in values:
        cur = alpha * v + (1.0 - alpha) * cur
        out.append(cur)
    return out


def simulate(dates, closes):
    """Open-to-open simulation with a deadband; returns the metrics dict."""
    n = len(dates)
    if n < 120:
        return None
    e20 = ema(closes, 20)
    e60 = ema(closes, 60)
    logrets = [0.0]
    for i in range(1, n):
        logrets.append(math.log(closes[i] / closes[i - 1]) if closes[i - 1] > 0 and closes[i] > 0 else 0.0)
    equity = 1.0
    peak = 1.0
    maxdd = 0.0
    held = 0.0
    exposures = []
    trades = 0
    turnover = 0.0
    cost_total = 0.0
    daily = []
    for i in range(1, n):
        window = logrets[i - 30:i]
        if len(window) < 30:
            continue
        mean = sum(window) / len(window)
        var = sum((x - mean) ** 2 for x in window) / (len(window) - 1)
        rv = math.sqrt(var) * math.sqrt(DAYS_PER_YEAR)
        if rv <= 0 or not math.isfinite(rv):
            continue
        target = 0.0 if e20[i - 1] <= e60[i - 1] else min(1.0, TARGET_VOL / rv)
        if abs(target - held) < DEADBAND:
            target = held
        delta = abs(target - held)
        cost = delta * ONE_WAY
        r = closes[i] / closes[i - 1] - 1.0
        equity = equity * (1.0 - cost) * (1.0 + target * r)
        cost_total += equity * cost
        turnover += delta
        if delta > 0:
            trades += 1
        held = target
        exposures.append(target)
        daily.append((dates[i], equity, r, target))
        peak = max(peak, equity)
        maxdd = max(maxdd, 1.0 - equity / peak)
    if not daily:
        return None
    years = len(daily) / DAYS_PER_YEAR
    cagr = equity ** (1.0 / years) - 1.0
    rets = [d[2] for d in daily]
    mean = sum(rets) / len(rets)
    sd = math.sqrt(sum((x - mean) ** 2 for x in rets) / (len(rets) - 1)) if len(rets) > 1 else 0.0
    return {
        "days": len(daily),
        "years": years,
        "total": equity - 1.0,
        "cagr": cagr,
        "maxdd": maxdd,
        "sharpe": (mean / sd * math.sqrt(DAYS_PER_YEAR)) if sd > 0 else float("nan"),
        "calmar": (cagr / maxdd) if maxdd > 0 else float("nan"),
        "exposure": sum(exposures) / len(exposures),
        "trades": trades,
        "trades_per_year": trades / years,
        "turnover": turnover,
        "cost": cost_total,
        "cost_share_final": cost_total / (equity + cost_total) if (equity + cost_total) > 0 else 0.0,
        "daily": daily,
    }


def always_on(dates, closes):
    """C1: 100% buy and hold over the same window."""
    equity = 1.0
    peak = 1.0
    maxdd = 0.0
    daily = []
    for i in range(1, len(dates)):
        r = closes[i] / closes[i - 1] - 1.0
        equity *= (1.0 + r)
        peak = max(peak, equity)
        maxdd = max(maxdd, 1.0 - equity / peak)
        daily.append((dates[i], equity, r, 1.0))
    years = len(daily) / DAYS_PER_YEAR
    rets = [d[2] for d in daily]
    mean = sum(rets) / len(rets)
    sd = math.sqrt(sum((x - mean) ** 2 for x in rets) / (len(rets) - 1)) if len(rets) > 1 else 0.0
    cagr = equity ** (1.0 / years) - 1.0
    return {
        "days": len(daily), "years": years, "total": equity - 1.0, "cagr": cagr, "maxdd": maxdd,
        "sharpe": (mean / sd * math.sqrt(DAYS_PER_YEAR)) if sd > 0 else float("nan"),
        "calmar": (cagr / maxdd) if maxdd > 0 else float("nan"),
        "exposure": 1.0, "trades": 1, "trades_per_year": 1.0 / years,
        "turnover": 1.0, "cost": 0.0, "cost_share_final": 0.0, "daily": daily,
    }


def year_metrics(daily, year):
    rows = [d for d in daily if d[0][:4] == str(year)]
    if len(rows) < 2:
        return None
    first = rows[0][1]
    last = rows[-1][1]
    total = last / first - 1.0
    peak = first
    maxdd = 0.0
    for _d, eq, _r, _w in rows:
        peak = max(peak, eq)
        maxdd = max(maxdd, 1.0 - eq / peak)
    rets = [rows[i][1] / rows[i - 1][1] - 1.0 for i in range(1, len(rows))]
    mean = sum(rets) / len(rets)
    sd = math.sqrt(sum((x - mean) ** 2 for x in rets) / (len(rets) - 1)) if len(rets) > 1 else 0.0
    return {
        "total": total,
        "maxdd": maxdd,
        "sharpe": (mean / sd * math.sqrt(DAYS_PER_YEAR)) if sd > 0 else float("nan"),
        "exposure": sum(r[3] for r in rows) / len(rows),
    }


def fmt(x, digits=2):
    if x is None or (isinstance(x, float) and not math.isfinite(x)):
        return "n/a"
    return ("%." + str(digits) + "f") % x


def pct(x, digits=2):
    if x is None or (isinstance(x, float) and not math.isfinite(x)):
        return "n/a"
    return ("%." + str(digits) + "f%%") % (x * 100.0)


def table_full(pairs):
    header = ["| 策略 | 交易日 | 年数 | 年化收益 | 累计收益 | 最大回撤 | Sharpe | Calmar | 平均暴露 | 调仓次数/年 | 累计手续费损耗(占初始本金) | 成本占最终净值 |",
              "|---|---|---|---|---|---|---|---|---|---|---|---|"]
    out = list(header)
    for name, m in pairs:
        if m is None:
            continue
        out.append("| " + name + " | " + str(m["days"]) + " | " + fmt(m["years"]) + " | "
                   + pct(m["cagr"]) + " | " + pct(m["total"]) + " | " + pct(m["maxdd"]) + " | "
                   + fmt(m["sharpe"]) + " | " + fmt(m["calmar"]) + " | " + pct(m["exposure"]) + " | "
                   + fmt(m["trades_per_year"], 1) + " | " + pct(m["cost"]) + " | " + pct(m["cost_share_final"]) + " |")
    return NL.join(out)


def table_yearly(s1, c1, years):
    header = ["| 年份 | 策略 | 年内收益 | 年内最大回撤 | 年内 Sharpe | 平均暴露 |",
              "|---|---|---|---|---|---|"]
    out = list(header)
    for y in years:
        a = year_metrics(s1["daily"], y) if s1 else None
        b = year_metrics(c1["daily"], y) if c1 else None
        for name, m in (("S1_EMA", a), ("C1 买入持有", b)):
            if m is None:
                continue
            out.append("| " + str(y) + " | " + name + " | " + pct(m["total"]) + " | "
                       + pct(m["maxdd"]) + " | " + fmt(m["sharpe"]) + " | " + pct(m["exposure"]) + " |")
    return NL.join(out)


def conclusion(s1, c1):
    if not s1 or not c1:
        return "数据不足，无法给出结论。"
    dd_cut = (c1["maxdd"] - s1["maxdd"]) / c1["maxdd"] if c1["maxdd"] > 0 else 0.0
    dcagr = s1["cagr"] - c1["cagr"]
    out = []
    out.append("- 全周期最大回撤：S1_EMA " + pct(s1["maxdd"]) + " vs C1 " + pct(c1["maxdd"])
               + "（削减 " + pct(dd_cut) + "）。")
    out.append("- 全周期年化收益：S1_EMA " + pct(s1["cagr"]) + " vs C1 " + pct(c1["cagr"])
               + "（差 " + ("+" if dcagr >= 0 else "") + pct(dcagr) + "）。")
    out.append("- 成本拖累：S1_EMA 累计手续费 " + pct(s1["cost"]) + "（占初始本金），"
               + "相当于最终净值的 " + pct(s1["cost_share_final"]) + "；调仓 " + fmt(s1["trades_per_year"], 1) + " 次/年。")
    for y in (2014, 2015, 2018, 2022):
        a = year_metrics(s1["daily"], y)
        b = year_metrics(c1["daily"], y)
        if a is None or b is None:
            continue
        out.append("- " + str(y) + " 年：S1_EMA " + pct(a["total"]) + "（回撤 " + pct(a["maxdd"])
                   + "，暴露 " + pct(a["exposure"]) + "） vs C1 " + pct(b["total"])
                   + "（回撤 " + pct(b["maxdd"]) + "）。")
    return NL.join(out)


NL = chr(10)


def main():
    btc_path = os.path.join(BINANCE, "BTCUSDT_daily.csv")
    early_path = os.path.join(EARLY, "BTC_USD_daily.csv")
    if not os.path.exists(early_path):
        raise SystemExit("early spot file missing: " + early_path)
    early = read_series(early_path, "open_time_utc", "close")
    late = read_series(btc_path, "open_time_utc", "close")
    series = {}
    for day, close in early.items():
        if day < SPLICE_DAY:
            series[day] = close
    for day, close in late.items():
        if day >= SPLICE_DAY:
            series[day] = close
    dates = sorted(series)
    closes = [series[d] for d in dates]
    log("early rows=%d (%s .. %s) | full series rows=%d (%s .. %s)" % (
        len(early), min(early), max(early), len(dates), dates[0], dates[-1]))

    s1 = simulate(dates, closes)
    c1 = always_on(dates, closes)

    lines = []
    add = lines.append
    add("# 早期周期趋势控波验证（S1_EMA vs 买入持有，隔离只读）")
    add("")
    add("> 只读脚本：SRC/audit/check_early_cycle_trend_vol.py；数字全部由脚本生成。")
    add("> 早期行情来自 DATA/raw/early_spot/（公开现货源，独立目录），" + SPLICE_DAY + " 之后接")
    add("> DATA/raw/binance/BTCUSDT_daily.csv；本验证**不进入**四维模型、实验登记表或任何已发布数据包。")
    add("")
    add("## 1. 规则与执行口径")
    add("")
    add("| 项 | 设定 |")
    add("|---|---|")
    add("| 规则 | EMA20 <= EMA60 -> 0%；否则 min(1.0, 0.40 / RV_30) |")
    add("| RV_30 | 近 30 日对数收益标准差 x sqrt(365) |")
    add("| 执行 | D 日 UTC 收盘出信号 -> D+1 日开盘调仓 |")
    add("| 死区 | 目标仓位变化 < 5% 不调仓 |")
    add("| 成本 | 0.60% 悲观往返（每单位换手 0.30%） |")
    add("")
    add("## 2. 全周期（" + dates[0] + " .. " + dates[-1] + "）")
    add("")
    add(table_full([("S1_EMA 趋势控波", s1), ("C1 买入持有", c1)]))
    add("")
    add("## 3. 熊市年份对比")
    add("")
    add(table_yearly(s1, c1, [2014, 2015, 2016, 2017, 2018, 2022]))
    add("")
    add("## 4. 结论")
    add("")
    add(conclusion(s1, c1))
    add("")
    os.makedirs(os.path.dirname(REPORT), exist_ok=True)
    with open(REPORT, "w", encoding="utf-8", newline=NL) as fh:
        fh.write(NL.join(lines))
    log("early cycle trend vol check written: " + REPORT)
    return 0


if __name__ == "__main__":
    sys.exit(main())
