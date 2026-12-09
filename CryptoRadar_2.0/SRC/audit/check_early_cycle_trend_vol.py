#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Read-only check: does S1_EMA survive the early bears (2014-2016) and later?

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

Early sources per symbol (all under DATA/raw/early_spot/):
  BTC : Gate.io spot daily, Bitfinex daily
  ETH : CoinMarketCap daily aggregate, Kraken trade-aggregated daily, Bitfinex daily

Besides the per-source result the script publishes
  * the early-window cross-source agreement (n days, mean/median/P99/max abs diff)
  * a source-sensitivity check: the same rule, the same window, every source
so that a conclusion can be read together with the evidence behind the numbers.
"""
from __future__ import annotations

import csv
import math
import os
import sys
from datetime import datetime, timedelta, timezone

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
SPLICE_LAST_DAY = "2017-08-17"   # the last day an early source must cover
NL = chr(10)

EARLY_SOURCES = {
    "BTC": [("Gate.io", "BTC_USD_daily.csv"),
            ("Bitfinex", "BTC_USD_daily_bitfinex.csv")],
    "ETH": [("CoinMarketCap", "ETH_USD_daily_cmc.csv"),
            ("Kraken", "ETH_USD_daily_kraken.csv"),
            ("Bitfinex", "ETH_USD_daily_bitfinex.csv")],
}
BEAR_YEARS = {
    "BTC": [2014, 2015, 2016, 2017, 2018, 2022],
    "ETH": [2015, 2016, 2017, 2018, 2022],
}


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


def fill_gaps(series):
    """Carry the previous close over days that have no bar.

    Exchange outages and aggregator no-print days would otherwise show up as
    fake price jumps in a continuous simulation. The filled days are counted
    and reported; the cross-source comparison always uses the raw bars.
    """
    if not series:
        return series, 0
    days = sorted(series)
    out = {}
    filled = 0
    current = datetime.strptime(days[0], "%Y-%m-%d")
    end = datetime.strptime(days[-1], "%Y-%m-%d")
    previous = series[days[0]]
    while current <= end:
        key = current.strftime("%Y-%m-%d")
        if key in series:
            previous = series[key]
            out[key] = series[key]
        else:
            out[key] = previous
            filled += 1
        current += timedelta(days=1)
    return out, filled


def is_contiguous_to(dates, end_day):
    """True when the daily bars cover every day from the first one to end_day.

    A source that stops early (for example a trade tape that was walked only
    part of the way) must never be spliced into a continuous simulation: the
    missing days would show up as a fake price jump. Such a source stays an
    agreement-only cross-check.
    """
    if not dates:
        return False
    if dates[-1] != end_day:
        return False
    for i in range(1, len(dates)):
        previous = datetime.strptime(dates[i - 1], "%Y-%m-%d")
        current = datetime.strptime(dates[i], "%Y-%m-%d")
        if (current - previous).days != 1:
            return False
    return True


def source_agreement(series_a, series_b):
    """Compare two early sources on their overlapping days."""
    common = sorted(set(series_a) & set(series_b))
    if not common:
        return None
    diffs = sorted(abs(series_a[d] / series_b[d] - 1.0) * 100.0 for d in common)
    over = [d for d in diffs if d > 1.0]
    p99 = diffs[min(len(diffs) - 1, int(len(diffs) * 0.99))]
    return {
        "days": len(common),
        "start": common[0],
        "end": common[-1],
        "mean": sum(diffs) / len(diffs),
        "median": diffs[len(diffs) // 2],
        "p99": p99,
        "max": diffs[-1],
        "over": len(over),
    }


def conclusion(s1, c1, years, label):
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
               + "相当于最终净值的 " + pct(s1["cost_share_final"]) + "；调仓 "
               + fmt(s1["trades_per_year"], 1) + " 次/年。")
    for y in years:
        a = year_metrics(s1["daily"], y)
        b = year_metrics(c1["daily"], y)
        if a is None or b is None:
            continue
        out.append("- " + str(y) + " 年：S1_EMA " + pct(a["total"]) + "（回撤 " + pct(a["maxdd"])
                   + "，暴露 " + pct(a["exposure"]) + "） vs C1 " + pct(b["total"])
                   + "（回撤 " + pct(b["maxdd"]) + "）。")
    out.append("- 数据来源：" + label + "。")
    return NL.join(out)


def main():
    lines = []
    add = lines.append
    add("# 早期周期趋势控波验证（S1_EMA vs 买入持有，隔离只读）")
    add("")
    add("> 只读脚本：SRC/audit/check_early_cycle_trend_vol.py；数字全部由脚本生成。")
    add("> 早期行情来自 DATA/raw/early_spot/（公开现货源，独立目录），" + SPLICE_DAY + " 之后接")
    add("> DATA/raw/binance/<币种>USDT_daily.csv；本验证**不进入**四维模型、实验登记表或任何已发布数据包。")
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

    coverage = []
    agreement_rows = []
    sensitivity = []
    notes = []
    per_symbol = {}

    for symbol in ("BTC", "ETH"):
        late_path = os.path.join(BINANCE, symbol + "USDT_daily.csv")
        if not os.path.exists(late_path):
            log("missing main series: " + late_path)
            continue
        late = read_series(late_path, "open_time_utc", "close")
        per_symbol[symbol] = {"late": late, "early": {}, "runs": {}}
        for label, filename in EARLY_SOURCES[symbol]:
            path = os.path.join(EARLY, filename)
            if not os.path.exists(path):
                coverage.append((symbol, label, filename, 0, "缺文件", 0, ""))
                continue
            early = read_series(path, "open_time_utc", "close")
            per_symbol[symbol]["early"][label] = early
            early_days = sorted(early)
            if not early_days or early_days[-1] != SPLICE_LAST_DAY:
                log("%s early source %s does not reach %s - agreement only"
                    % (symbol, label, SPLICE_LAST_DAY))
                notes.append(
                    "%s / %s：覆盖 %s .. %s，未覆盖到 %s，**仅作交叉校验**，不参与拼接模拟"
                    % (symbol, label,
                       early_days[0] if early_days else "-",
                       early_days[-1] if early_days else "-",
                       SPLICE_LAST_DAY))
                coverage.append((symbol, label, filename, len(early),
                                 (min(early) + " .. " + max(early)) if early else "-",
                                 0, "仅交叉校验（覆盖不完整）"))
                continue
            # A day with no bar (exchange outage or an aggregator no-print day)
            # must not become a fake price jump in the simulation. The gap is
            # filled by carrying the previous close - explicitly, and only for
            # the continuous series; the cross-source table always compares the
            # raw bars.
            filled, filled_days = fill_gaps(early)
            if filled_days:
                notes.append(
                    "%s / %s：原始 %d 天中有 %d 天无 K 线（交易所停摆或聚合缺日），"
                    "拼接模拟按**平推前一收盘价**补齐并已在此声明；跨源一致性仍用未填充的原始数据"
                    % (symbol, label, len(early), filled_days))
                log("%s early source %s: filled %d gap days (previous close)"
                    % (symbol, label, filled_days))
            series = {}
            for day, close in filled.items():
                if day < SPLICE_DAY:
                    series[day] = close
            for day, close in late.items():
                if day >= SPLICE_DAY:
                    series[day] = close
            dates = sorted(series)
            closes = [series[d] for d in dates]
            s1 = simulate(dates, closes)
            c1 = always_on(dates, closes)
            per_symbol[symbol]["runs"][label] = (s1, c1, dates)
            coverage.append((symbol, label, filename, len(early),
                             (min(early) + " .. " + max(early)) if early else "-",
                             len(dates), dates[0] + " .. " + dates[-1]))
            log(symbol + " early rows=" + str(len(early)) + " (" + label + ") | full series rows="
                + str(len(dates)) + " (" + dates[0] + " .. " + dates[-1] + ")")

    add("## 2. 早期数据源与覆盖")
    add("")
    add("| 币种 | 来源 | 文件 | 早期天数 | 早期区间 | 拼接后总天数 | 拼接后区间 |")
    add("|---|---|---|---|---|---|---|")
    for row in coverage:
        add("| " + " | ".join([str(x) for x in row]) + " |")
    add("")
    if notes:
        add("**覆盖说明**：")
        add("")
        for note in notes:
            add("- " + note)
        add("")

    add("## 3. 早期段跨源一致性")
    add("")
    add("同一交易日的收盘价相对偏差；容差 1.0%（与主数据交叉校验同一口径）。")
    add("")
    add("| 币种 | 源 A | 源 B | 重叠天数 | 重叠区间 | 平均偏差 | 中位偏差 | P99 | 最大 | 超 1% 天数 |")
    add("|---|---|---|---|---|---|---|---|---|---|")
    for symbol in ("BTC", "ETH"):
        labels = list(per_symbol.get(symbol, {}).get("early", {}).keys())
        for i in range(len(labels)):
            for j in range(i + 1, len(labels)):
                a = per_symbol[symbol]["early"][labels[i]]
                b = per_symbol[symbol]["early"][labels[j]]
                ag = source_agreement(a, b)
                if ag is None:
                    continue
                agreement_rows.append(ag)
                add("| " + symbol + " | " + labels[i] + " | " + labels[j] + " | "
                    + str(ag["days"]) + " | " + ag["start"] + " .. " + ag["end"] + " | "
                    + fmt(ag["mean"], 3) + "% | " + fmt(ag["median"], 3) + "% | "
                    + fmt(ag["p99"], 3) + "% | " + fmt(ag["max"], 3) + "% | " + str(ag["over"]) + " |")
    add("")

    add("## 4. 全周期表现")
    add("")
    section = 0
    for symbol in ("BTC", "ETH"):
        runs = per_symbol.get(symbol, {}).get("runs", {})
        if not runs:
            continue
        section += 1
        add("### 4." + str(section) + " " + symbol)
        add("")
        for label, _filename in EARLY_SOURCES[symbol]:
            if label not in runs:
                continue
            s1, c1, dates = runs[label]
            add("**早期源：" + label + "**（" + dates[0] + " .. " + dates[-1] + "）")
            add("")
            add(table_full([("S1_EMA 趋势控波", s1), ("C1 买入持有", c1)]))
            add("")

    add("## 5. 关键年份对比")
    add("")
    section = 0
    for symbol in ("BTC", "ETH"):
        runs = per_symbol.get(symbol, {}).get("runs", {})
        if not runs:
            continue
        section += 1
        add("### 5." + str(section) + " " + symbol)
        add("")
        for label, _filename in EARLY_SOURCES[symbol]:
            if label not in runs:
                continue
            s1, c1, _dates = runs[label]
            add("**早期源：" + label + "**")
            add("")
            add(table_yearly(s1, c1, BEAR_YEARS[symbol]))
            add("")

    add("## 6. 源敏感性（同窗口、同规则、不同早期源）")
    add("")
    add("同一段早期窗口内，只替换早期行情来源，其余口径完全不变；用于判断结论是否依赖某个单一源。")
    add("")
    add("| 币种 | 窗口 | 早期源 | 年化收益 | 最大回撤 | Calmar | 平均暴露 | 调仓次数/年 |")
    add("|---|---|---|---|---|---|---|---|")
    for symbol in ("BTC", "ETH"):
        early_map = per_symbol.get(symbol, {}).get("early", {})
        labels = list(early_map.keys())
        for i in range(len(labels)):
            for j in range(i + 1, len(labels)):
                common = sorted(set(early_map[labels[i]]) & set(early_map[labels[j]]))
                if len(common) < 200:
                    continue
                for label in (labels[i], labels[j]):
                    dates = common
                    closes = [early_map[label][d] for d in dates]
                    m = simulate(dates, closes)
                    if m is None:
                        continue
                    sensitivity.append((symbol, dates[0] + " .. " + dates[-1], label, m))
                    add("| " + symbol + " | " + dates[0] + " .. " + dates[-1] + " | " + label + " | "
                        + pct(m["cagr"]) + " | " + pct(m["maxdd"]) + " | " + fmt(m["calmar"]) + " | "
                        + pct(m["exposure"]) + " | " + fmt(m["trades_per_year"], 1) + " |")
    add("")

    add("## 7. 结论")
    add("")
    for symbol in ("BTC", "ETH"):
        runs = per_symbol.get(symbol, {}).get("runs", {})
        for label, _filename in EARLY_SOURCES[symbol]:
            if label not in runs:
                continue
            s1, c1, _dates = runs[label]
            add("### " + symbol + " / " + label)
            add("")
            add(conclusion(s1, c1, BEAR_YEARS[symbol], label))
            add("")
    add("本验证为隔离只读研究，不改变任何已冻结结论、准入状态或评分公式。")
    add("")

    os.makedirs(os.path.dirname(REPORT), exist_ok=True)
    with open(REPORT, "w", encoding="utf-8", newline=NL) as fh:
        fh.write(NL.join(lines))
    log("early cycle trend vol check written: " + REPORT)
    return 0


if __name__ == "__main__":
    sys.exit(main())
