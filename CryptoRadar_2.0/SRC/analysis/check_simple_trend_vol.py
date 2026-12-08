"""Standalone read-only check: is a 10-line trend + vol-target rule actually usable?

This script is a probe, not a pipeline. It only reads the frozen daily bars in
DATA/raw/binance/*_daily.csv and writes REPORTS/audit/simple_trend_vol_check.md.
It never touches a model, the experiment registry, a configuration file or any
shipped data package.

Fixed execution convention (no tuning, no look-ahead):
  * the signal is computed on the UTC close of day D;
  * the rebalance happens at the OPEN of day D+1;
  * +/-5% deadband: a target change below 5% is not traded (turnover control);
  * costs are charged per unit of turnover at half the round-trip cost
    (0.30% round trip -> 0.15% per side; 0.60% round trip -> 0.30% per side),
    charged on the traded notional at the rebalance open;
  * returns accrue open-to-open, so the last bar only produces a signal.

Compared strategies (all four run on exactly the same dates):
  C1        100% buy and hold
  C3        pure vol target: w = min(1.0, 0.40 / RV_30)
  S1_SMA200 vol target when close > SMA200, flat (0%) otherwise
  S1_EMA    vol target when EMA20 > EMA60, flat (0%) otherwise

RV_30 = std of the last 30 daily close-to-close returns (ddof=1) * sqrt(365).
SMA200 = simple moving average of the last 200 closes.
EMA20 / EMA60 = pandas ewm(span=n, adjust=False), seeded with the first close.
"""
from __future__ import annotations

import hashlib
import os

import numpy as np
import pandas as pd

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RAW = os.path.join(ROOT, "DATA", "raw", "binance")
REPORT = os.path.join(ROOT, "REPORTS", "audit", "simple_trend_vol_check.md")

SYMBOLS = ("BTC", "ETH", "SOL")
VOL_TARGET = 0.40
RV_WINDOW = 30
SMA_WINDOW = 200
EMA_FAST = 20
EMA_SLOW = 60
DEADBAND = 0.05
COSTS = (("base", 0.0030), ("pessimistic", 0.0060))
DAYS_PER_YEAR = 365.0
STRATEGIES = ("C1", "C3", "S1_SMA200", "S1_EMA")
LABELS = {
    "C1": "C1 买入并持有",
    "C3": "C3 纯波动率目标",
    "S1_SMA200": "S1_SMA200 趋势+控波",
    "S1_EMA": "S1_EMA 趋势+控波",
}


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def load_daily(symbol):
    path = os.path.join(RAW, symbol + "USDT_daily.csv")
    df = pd.read_csv(path)
    df["date"] = df["open_time_utc"].astype(str).str.slice(0, 10)
    for col in ("open", "close"):
        df[col] = pd.to_numeric(df[col], errors="coerce")
    df = df.dropna(subset=["open", "close"])
    df = df.drop_duplicates(subset=["date"]).sort_values("date").reset_index(drop=True)
    return df[["date", "open", "close"]]


def add_indicators(df):
    out = df.copy()
    ret = out["close"].pct_change()
    out["rv30"] = ret.rolling(RV_WINDOW, min_periods=RV_WINDOW).std(ddof=1) * np.sqrt(DAYS_PER_YEAR)
    out["sma200"] = out["close"].rolling(SMA_WINDOW, min_periods=SMA_WINDOW).mean()
    out["ema20"] = out["close"].ewm(span=EMA_FAST, adjust=False).mean()
    out["ema60"] = out["close"].ewm(span=EMA_SLOW, adjust=False).mean()
    return out


def target_weights(df, name):
    """Target weight decided on the close of each bar (signal of D -> trade at D+1 open)."""
    n = len(df)
    closes = df["close"].to_numpy()
    rv = df["rv30"].to_numpy()
    sma = df["sma200"].to_numpy()
    ema_f = df["ema20"].to_numpy()
    ema_s = df["ema60"].to_numpy()
    w = np.zeros(n)
    for i in range(n):
        if name == "C1":
            w[i] = 1.0
            continue
        if not np.isfinite(rv[i]) or rv[i] <= 0.0:
            continue
        vol_w = min(1.0, VOL_TARGET / rv[i])
        if name == "C3":
            w[i] = vol_w
        elif name == "S1_SMA200":
            if np.isfinite(sma[i]) and closes[i] > sma[i]:
                w[i] = vol_w
        elif name == "S1_EMA":
            if np.isfinite(ema_f[i]) and np.isfinite(ema_s[i]) and ema_f[i] > ema_s[i]:
                w[i] = vol_w
        else:
            raise SystemExit("unknown strategy " + name)
    return w


def simulate(df, targets, one_way_cost):
    """Open-to-open simulation with a deadband on position changes."""
    n = len(df)
    opens = df["open"].to_numpy()
    dates = df["date"].to_numpy()
    rows = []
    equity = 1.0
    held = 0.0
    # The first executable bar is SMA_WINDOW: the 200th close is the first bar
    # with a defined SMA200, so every strategy starts on exactly the same date.
    for k in range(SMA_WINDOW, n - 1):
        tgt = float(targets[k - 1])
        new = tgt if abs(tgt - held) >= DEADBAND else held
        delta = abs(new - held)
        cost_rate = delta * one_way_cost
        r = opens[k + 1] / opens[k] - 1.0
        prev = equity
        equity = prev * (1.0 - cost_rate) * (1.0 + new * r)
        rows.append({
            "date": dates[k],
            "weight": new,
            "ret": equity / prev - 1.0,
            "equity": equity,
            "trade": delta > 0.0,
            "turnover": delta,
            "cost": prev * cost_rate,
        })
        held = new
    return pd.DataFrame(rows)


def max_drawdown(equity):
    if len(equity) == 0:
        return 0.0
    peak = np.maximum.accumulate(equity)
    return float(np.max(1.0 - equity / peak))


def sharpe(rets):
    if len(rets) < 2:
        return float("nan")
    sd = float(np.std(rets, ddof=1))
    if sd <= 0.0:
        return float("nan")
    return float(np.mean(rets) / sd * np.sqrt(DAYS_PER_YEAR))


def metrics(frame, gross=None, base=1.0):
    """base is the equity level at the START of the period (1.0 for a full run)."""
    if frame.empty:
        return None
    rets = frame["ret"].to_numpy()
    equity = frame["equity"].to_numpy()
    n = len(frame)
    years = n / DAYS_PER_YEAR
    cagr = float((equity[-1] / base) ** (1.0 / years) - 1.0) if years > 0 else float("nan")
    dd = max_drawdown(equity)
    sh = sharpe(rets)
    trades = int(frame["trade"].sum())
    turnover = float(frame["turnover"].sum())
    cost = float(frame["cost"].sum())
    m = {
        "days": n,
        "years": years,
        "total": float(equity[-1] / base) - 1.0,
        "cagr": cagr,
        "maxdd": dd,
        "sharpe": sh,
        "calmar": (cagr / dd) if dd > 0 else float("nan"),
        "exposure": float(frame["weight"].mean()),
        "trades": trades,
        "trades_per_year": float(trades / years) if years > 0 else float("nan"),
        "turnover": turnover,
        "turnover_per_year": float(turnover / years) if years > 0 else float("nan"),
        "cost": cost,
        "cost_per_year": float(cost / years) if years > 0 else float("nan"),
        "gross_cagr": None,
        "cost_drag_final": None,
    }
    if gross is not None and not gross.empty:
        g_eq = gross["equity"].to_numpy()
        m["gross_cagr"] = float((g_eq[-1] / base) ** (1.0 / years) - 1.0) if years > 0 else float("nan")
        if g_eq[-1] > 0:
            m["cost_drag_final"] = float(1.0 - equity[-1] / g_eq[-1])
    return m


def yearly_metrics(frame):
    out = []
    if frame.empty:
        return out
    years = pd.to_datetime(frame["date"].astype(str)).dt.year.to_numpy()
    equity = frame["equity"].to_numpy()
    for y in sorted(set(years.tolist())):
        where = np.where(years == y)[0]
        sub = frame.iloc[where]
        # The year opens at the equity level of the last row before it.
        base = 1.0 if where[0] == 0 else float(equity[where[0] - 1])
        m = metrics(sub, base=base)
        if m is None:
            continue
        m["year"] = int(y)
        out.append(m)
    return out


def combine_sleeves(frames):
    """Equal-weight combination of the three coin sleeves (1/3 capital each)."""
    common = None
    for f in frames:
        s = set(f["date"].tolist())
        common = s if common is None else (common & s)
    idx = sorted(common)
    aligned = [f.set_index("date").reindex(idx) for f in frames]
    ret = np.mean([g["ret"].to_numpy() for g in aligned], axis=0)
    weight = np.mean([g["weight"].to_numpy() for g in aligned], axis=0)
    turnover = np.mean([g["turnover"].to_numpy() for g in aligned], axis=0)
    trade = np.any([g["trade"].to_numpy() for g in aligned], axis=0)
    cost = np.mean([g["cost"].to_numpy() for g in aligned], axis=0)
    equity = np.cumprod(1.0 + ret)
    return pd.DataFrame({
        "date": idx,
        "weight": weight,
        "ret": ret,
        "equity": equity,
        "trade": trade,
        "turnover": turnover,
        "cost": cost,
    })


def md_table(headers, rows):
    out = ["| " + " | ".join(headers) + " |", "|" + "|".join(["---"] * len(headers)) + "|"]
    for r in rows:
        out.append("| " + " | ".join(str(c) for c in r) + " |")
    return chr(10).join(out)


def pct(x, digits=2):
    if x is None or (isinstance(x, float) and not np.isfinite(x)):
        return "n/a"
    return ("%." + str(digits) + "f%%") % (x * 100.0)


def num(x, digits=2):
    if x is None or (isinstance(x, float) and not np.isfinite(x)):
        return "n/a"
    return ("%." + str(digits) + "f") % x


def verdict_vs_bh(m_c1, m_s):
    """Is the trend filter worth using against buy and hold?"""
    if not m_c1 or not m_s or m_c1["maxdd"] <= 0:
        return "无法判定"
    cut = (m_c1["maxdd"] - m_s["maxdd"]) / m_c1["maxdd"]
    dcagr = m_s["cagr"] - m_c1["cagr"]
    if cut >= 0.30:
        head = "值得：回撤削减 " + pct(cut) + "（>=30%）"
    elif cut >= 0.15:
        head = "部分值得：回撤削减 " + pct(cut) + "（15%~30%）"
    else:
        head = "不值得：回撤仅削减 " + pct(cut) + "（<15%）"
    tail = "，年化收益差 " + ("+" if dcagr >= 0 else "") + pct(dcagr, 2) + "（相对 C1）"
    return head + tail


def verdict_vs_c3(m_c3, m_s):
    """Does the trend filter add anything over the pure vol target?"""
    if not m_c3 or not m_s:
        return "无法判定"
    dcagr = m_s["cagr"] - m_c3["cagr"]
    dsharpe = m_s["sharpe"] - m_c3["sharpe"]
    ddd = m_s["maxdd"] - m_c3["maxdd"]
    if dcagr > 0 and dsharpe >= 0:
        head = "有增量：收益更高且风险调整后不劣于 C3"
    elif dcagr > 0 and dsharpe < 0:
        head = "多赚但更不稳：收益更高，Sharpe 更低"
    elif dcagr <= 0 and ddd < -0.05:
        head = "无增量、以收益换回撤：收益更低但回撤更小"
    else:
        head = "无增量：收益更低且并不更稳"
    return (head + "（年化收益差 " + ("+" if dcagr >= 0 else "") + pct(dcagr, 2)
            + "，Sharpe 差 " + num(dsharpe) + "，最大回撤差 "
            + ("+" if ddd >= 0 else "") + pct(ddd, 2) + "）")


def main():
    frames = {}
    digests = {}
    for symbol in SYMBOLS:
        path = os.path.join(RAW, symbol + "USDT_daily.csv")
        digests[symbol] = sha256_file(path)
        frames[symbol] = add_indicators(load_daily(symbol))

    results = {}
    gross_results = {}
    windows = {}
    for cost_name, round_trip in COSTS:
        one_way = round_trip / 2.0
        for entity, df in frames.items():
            for strat in STRATEGIES:
                targets = target_weights(df, strat)
                sleeve = simulate(df, targets, one_way)
                results[(cost_name, entity, strat)] = sleeve
                gross_results[(cost_name, entity, strat)] = simulate(df, targets, 0.0)
                if cost_name == "pessimistic":
                    windows[entity] = (sleeve["date"].iloc[0], sleeve["date"].iloc[-1])
        for strat in STRATEGIES:
            legs = [results[(cost_name, s, strat)] for s in SYMBOLS]
            combo = combine_sleeves(legs)
            results[(cost_name, "PORTFOLIO", strat)] = combo
            gross_legs = [gross_results[(cost_name, s, strat)] for s in SYMBOLS]
            gross_results[(cost_name, "PORTFOLIO", strat)] = combine_sleeves(gross_legs)
            if cost_name == "pessimistic":
                windows["PORTFOLIO"] = (combo["date"].iloc[0], combo["date"].iloc[-1])

    NL = chr(10)
    BT = chr(96)
    lines = []
    add = lines.append
    add("# 极简验证：10 行「趋势 + 控波」规则是否真有效")
    add("")
    add("> 只读探针：@@SRC/analysis/check_simple_trend_vol.py@@ 生成，数字全部由脚本计算，无手抄。")
    add("> 数据源：@@CryptoRadar_2.0/DATA/raw/binance/{BTC,ETH,SOL}USDT_daily.csv@@（冻结快照，未修改）。")
    add("> 本文件不改动任何模型、登记表、配置或已发布数据包。")
    add("")
    add("## 1. 口径（固定，无调参）")
    add("")
    add("| 项 | 设定 |")
    add("|---|---|")
    add("| 信号时点 | D 日 UTC 收盘计算 |")
    add("| 调仓时点 | D+1 日**开盘** |")
    add("| 收益计费 | 开盘到开盘（open-to-open），最后一根日线只产生信号 |")
    add("| 死区 | 目标仓位变化 < 5% 不调仓 |")
    add("| 成本 | 每单位换手计往返成本的一半（0.30% 往返 -> 0.15%/边；0.60% 往返 -> 0.30%/边），在调仓开盘按成交名义额扣除 |")
    add("| 波动率目标 | w = min(1.0, 0.40 / RV_30)，RV_30 = 近 30 日收盘-收盘收益标准差(ddof=1) x sqrt(365) |")
    add("| 趋势条件 | S1_SMA200：close > SMA200；S1_EMA：EMA20 > EMA60；不满足则空仓 0% |")
    add("| EMA | ewm(span=n, adjust=False)，以首个收盘价起步 |")
    add("| 预热 | 200 个交易日（SMA200）后才开始评估，四个策略共用同一窗口 |")
    add("")
    add("## 2. 评估窗口")
    add("")
    add(md_table(["标的", "起", "止", "交易日", "年"], [
        [entity, windows[entity][0], windows[entity][1],
         len(results[("pessimistic", entity, "C1")]),
         num(len(results[("pessimistic", entity, "C1")]) / DAYS_PER_YEAR, 2)]
        for entity in list(SYMBOLS) + ["PORTFOLIO"]
    ]))
    add("")
    add("> 单币使用各自完整可用历史（四个策略在该币内部同窗口，均自 200 日预热完成后开始）；等权组合使用三币日期交集（三 sleeve 各占 1/3 资金）。")
    add(">")
    add("> **重要口径提示**：等权组合的起点被 SOL 的历史长度（及其 200 日预热）卡住，因此组合窗口明显短于 BTC/ETH 的单币窗口，且落在 SOL 的强势区间；组合数字**不可**与单币全历史数字直接横向比较。")
    add("")
    section = 3
    for cost_name, round_trip in COSTS:
        add("## " + str(section) + ". 全周期对比 · 往返成本 " + pct(round_trip, 2))
        add("")
        headers = ["标的", "策略", "年化收益", "无成本年化", "成本拖累最终净值", "累计收益", "最大回撤", "Sharpe", "Calmar",
                   "平均暴露", "调仓次数/年", "年化换手率", "累计手续费损耗(占初始本金)"]
        rows = []
        for entity in list(SYMBOLS) + ["PORTFOLIO"]:
            for strat in STRATEGIES:
                m = metrics(results[(cost_name, entity, strat)], gross_results[(cost_name, entity, strat)])
                rows.append([
                    entity, LABELS[strat], pct(m["cagr"]), pct(m["gross_cagr"]), pct(m["cost_drag_final"]),
                    pct(m["total"]), pct(m["maxdd"]),
                    num(m["sharpe"]), num(m["calmar"]), pct(m["exposure"]),
                    num(m["trades_per_year"], 1), num(m["turnover_per_year"], 2),
                    pct(m["cost"], 2),
                ])
        add(md_table(headers, rows))
        add("")
        section += 1
    add("## " + str(section) + ". 按自然年拆分（悲观成本 0.60% 往返）")
    add("")
    add("> 逐年口径：当年收益以**该年起点净值**为基准（不是绝对净值水平）；回撤与 Sharpe 只在年内路径内计算（不跨年接续前一年的高点）；2026 为数据截止当年的部分年度。")
    add("")
    section += 1
    for entity in list(SYMBOLS) + ["PORTFOLIO"]:
        add("### " + entity)
        add("")
        headers = ["年份", "策略", "当年年化收益", "年内最大回撤", "年内Sharpe", "年内Calmar",
                   "平均暴露", "调仓次数", "当年手续费损耗(占初始本金)"]
        rows = []
        for strat in STRATEGIES:
            for m in yearly_metrics(results[("pessimistic", entity, strat)]):
                rows.append([
                    m["year"], LABELS[strat], pct(m["cagr"]), pct(m["maxdd"]), num(m["sharpe"]),
                    num(m["calmar"]), pct(m["exposure"]), m["trades"], pct(m["cost"], 2),
                ])
        add(md_table(headers, rows))
        add("")
    add("## " + str(section) + ". 关键对比与自动判定（悲观成本 0.60% 往返）")
    add("")
    section += 1
    headers = ["标的", "策略", "对 C1（能否砍回撤）", "对 C3（是否多赚/更稳）"]
    rows = []
    for entity in list(SYMBOLS) + ["PORTFOLIO"]:
        m_c1 = metrics(results[("pessimistic", entity, "C1")])
        m_c3 = metrics(results[("pessimistic", entity, "C3")])
        for strat in ("S1_SMA200", "S1_EMA"):
            m_s = metrics(results[("pessimistic", entity, strat)])
            rows.append([entity, LABELS[strat],
                         verdict_vs_bh(m_c1, m_s), verdict_vs_c3(m_c3, m_s)])
    add(md_table(headers, rows))
    add("")
    add("### 判定规则（阈值写死，便于复核）")
    add("")
    add("- 对 C1：回撤相对削减 >=30% 记「值得」，15%~30% 记「部分值得」，<15% 记「不值得」。")
    add("- 对 C3：收益更高且 Sharpe 不劣 -> 「有增量」；收益更高但 Sharpe 更低 -> 「多赚但更不稳」；")
    add("  收益更低但最大回撤低 5 个百分点以上 -> 「以收益换回撤」；其余 -> 「无增量」。")
    add("")
    add("## " + str(section) + ". 数据指纹")
    add("")
    section += 1
    add(md_table(["文件", "SHA-256", "字节"], [
        [symbol + "USDT_daily.csv", digests[symbol],
         os.path.getsize(os.path.join(RAW, symbol + "USDT_daily.csv"))]
        for symbol in SYMBOLS
    ]))
    add("")
    add("## " + str(section) + ". 复现")
    add("")
    add("@@@")
    add("cd D:/crypto/CryptoRadar_2.0")
    add("python SRC/analysis/check_simple_trend_vol.py")
    add("@@@")
    add("")
    add("> 注：本脚本是纯只读探针。`RELEASE/frozen_versions/code_manifest.json` 记录的是研究代码清单，")
    add("> 本次**刻意不重新生成**（避免改动已发布数据包）；因此该清单暂未包含这个新脚本。")
    add("")

    text = NL.join(lines).replace("@@@", BT * 3).replace("@@", BT)
    os.makedirs(os.path.dirname(REPORT), exist_ok=True)
    with open(REPORT, "w", encoding="utf-8", newline=NL) as fh:
        fh.write(text)

    for entity in list(SYMBOLS) + ["PORTFOLIO"]:
        print("==", entity, "window", windows[entity][0], "->", windows[entity][1])
        for strat in STRATEGIES:
            m = metrics(results[("pessimistic", entity, strat)], gross_results[("pessimistic", entity, strat)])
            print("  %-11s CAGR=%7.2f%% gross=%7.2f%% drag=%6.2f%% MaxDD=%7.2f%% Sharpe=%5.2f Calmar=%5.2f exp=%5.1f%% trades/y=%6.1f turn/y=%6.2f cost=%6.2f%%" % (
                strat, m["cagr"] * 100, m["gross_cagr"] * 100, m["cost_drag_final"] * 100,
                m["maxdd"] * 100, m["sharpe"], m["calmar"],
                m["exposure"] * 100, m["trades_per_year"], m["turnover_per_year"], m["cost"] * 100))
    print("report written:", REPORT)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
