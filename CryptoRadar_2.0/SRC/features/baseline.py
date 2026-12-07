"""Frozen reproduction of the original CryptoRadar four-dimension resonance model.

Mirrors, line for line, the thresholds of:
  * app/.../domain/engine/BottomScoreCalculator.kt
  * app/.../domain/engine/TopScoreCalculator.kt
  * app/.../domain/engine/BottomBatchCalculator.kt
  * app/.../domain/engine/TopBatchCalculator.kt
  * app/.../domain/engine/BottomAlertPolicy.kt

This is the BASELINE the new models must beat on identical data, timing, costs,
capital constraints and metrics.  Nothing here may be silently altered.
"""
from __future__ import annotations

import math
from typing import Optional, Sequence

MAKER_SMA_WINDOW = 200
RSI_PERIOD = 14
FUNDING_DEEP_NEGATIVE_THRESHOLD = -0.0003
FUNDING_MODERATE_NEGATIVE_THRESHOLD = -0.0001
ALERT_COOLDOWN_HOURS = 12


def wilder_rsi(closes: Sequence[float], period: int = RSI_PERIOD) -> Optional[float]:
    """Wilder RSI identical to BottomScoreCalculator.calculateWilderRsi (Kotlin L210-244)."""
    valid = [c for c in closes if c is not None and math.isfinite(c) and c > 0.0]
    if period <= 0 or len(valid) <= period:
        return None
    gain_sum = 0.0
    loss_sum = 0.0
    for i in range(1, period + 1):
        delta = valid[i] - valid[i - 1]
        if delta > 0.0:
            gain_sum += delta
        elif delta < 0.0:
            loss_sum += -delta
    avg_gain = gain_sum / period
    avg_loss = loss_sum / period
    for i in range(period + 1, len(valid)):
        delta = valid[i] - valid[i - 1]
        gain = delta if delta > 0.0 else 0.0
        loss = -delta if delta < 0.0 else 0.0
        avg_gain = (avg_gain * (period - 1) + gain) / period
        avg_loss = (avg_loss * (period - 1) + loss) / period
    if avg_gain == 0.0 and avg_loss == 0.0:
        return 50.0
    if avg_loss == 0.0:
        return 100.0
    if avg_gain == 0.0:
        return 0.0
    rs = avg_gain / avg_loss
    return 100.0 - (100.0 / (1.0 + rs))


def wilder_rsi_series(closes: Sequence[Optional[float]], period: int = RSI_PERIOD) -> list:
    """Point-in-time RSI series: each element uses only closes up to that index.

    The recursion is seeded from the first 'period' deltas exactly like the Kotlin
    implementation, so the value at index i depends only on closes[0..i].
    """
    out: list = []
    avg_gain = None
    avg_loss = None
    seed_gain = 0.0
    seed_loss = 0.0
    seeded = 0
    prev = None
    for value in closes:
        if value is None or not math.isfinite(value) or value <= 0.0:
            out.append(None)
            prev = None
            seeded = 0
            seed_gain = 0.0
            seed_loss = 0.0
            avg_gain = None
            avg_loss = None
            continue
        if prev is None:
            out.append(None)
            prev = value
            continue
        delta = value - prev
        prev = value
        if avg_gain is None:
            if delta > 0.0:
                seed_gain += delta
            elif delta < 0.0:
                seed_loss += -delta
            seeded += 1
            if seeded < period:
                out.append(None)
                continue
            avg_gain = seed_gain / period
            avg_loss = seed_loss / period
        else:
            gain = delta if delta > 0.0 else 0.0
            loss = -delta if delta < 0.0 else 0.0
            avg_gain = (avg_gain * (period - 1) + gain) / period
            avg_loss = (avg_loss * (period - 1) + loss) / period
        if avg_gain == 0.0 and avg_loss == 0.0:
            out.append(50.0)
        elif avg_loss == 0.0:
            out.append(100.0)
        elif avg_gain == 0.0:
            out.append(0.0)
        else:
            rs = avg_gain / avg_loss
            out.append(100.0 - (100.0 / (1.0 + rs)))
    return out


def sma(closes: Sequence[float], window: int = MAKER_SMA_WINDOW) -> Optional[float]:
    """SMA over the last 'window' values; None when there is no data at all."""
    valid = [c for c in closes if c is not None and math.isfinite(c) and c > 0.0]
    if not valid:
        return None
    tail = valid[-window:]
    return sum(tail) / len(tail)


def score_mayer_bottom(mayer_multiple: Optional[float]) -> int:
    if mayer_multiple is None or not math.isfinite(mayer_multiple):
        return 0
    if mayer_multiple < 0.65:
        return 30
    if mayer_multiple < 0.80:
        return 20
    if mayer_multiple < 0.90:
        return 10
    return 0


def score_rsi_bottom(daily_rsi: Optional[float], weekly_rsi: Optional[float]) -> int:
    if daily_rsi is None or not math.isfinite(daily_rsi):
        return 0
    if daily_rsi < 30.0 and weekly_rsi is not None and math.isfinite(weekly_rsi) and weekly_rsi < 38.0:
        return 25
    if daily_rsi < 30.0:
        return 15
    return 0


def score_funding_bottom(funding_rate: float) -> int:
    if not math.isfinite(funding_rate):
        return 0
    if funding_rate < FUNDING_DEEP_NEGATIVE_THRESHOLD:
        return 25
    if funding_rate < FUNDING_MODERATE_NEGATIVE_THRESHOLD:
        return 15
    if funding_rate < 0.0:
        return 5
    return 0


def score_fng_bottom(index_value: Optional[int]) -> int:
    if index_value is None or not (0 <= index_value <= 100):
        return 0
    if index_value <= 12:
        return 20
    if 13 <= index_value <= 20:
        return 12
    if 21 <= index_value <= 30:
        return 5
    return 0


def bottom_zone(total_score: int) -> str:
    if total_score >= 75:
        return "HIGH_ODDS_BOTTOM"
    if total_score >= 50:
        return "LEFT_SIDE_WATCH"
    return "NORMAL_FLUCTUATION"


def bottom_score(daily_closes: Sequence[float], weekly_closes: Sequence[float],
                 funding_rate: float, fear_greed: Optional[int]) -> dict:
    """Full bottom score with per-dimension breakdown."""
    sma200 = sma(daily_closes, MAKER_SMA_WINDOW)
    valid_closes = [c for c in daily_closes if c is not None and c > 0.0]
    partial = len(valid_closes) < MAKER_SMA_WINDOW
    latest = None
    for c in reversed(list(daily_closes)):
        if c is not None and math.isfinite(c) and c > 0.0:
            latest = c
            break
    mayer = (latest / sma200) if (sma200 and latest) else None
    daily_rsi = wilder_rsi(list(daily_closes))
    weekly_rsi = wilder_rsi(list(weekly_closes)) if len(list(weekly_closes)) else None
    m_score = score_mayer_bottom(mayer)
    r_score = score_rsi_bottom(daily_rsi, weekly_rsi)
    f_score = score_funding_bottom(funding_rate if funding_rate is not None else 0.0)
    g_score = score_fng_bottom(fear_greed)
    total = min(100, m_score + r_score + f_score + g_score)
    return {
        "total_score": total, "zone": bottom_zone(total),
        "mayer_multiple": mayer, "sma200": sma200, "is_partial_sma": partial,
        "daily_rsi14": daily_rsi, "weekly_rsi14": weekly_rsi,
        "funding_rate": funding_rate, "fear_greed": fear_greed,
        "mayer_score": m_score, "rsi_score": r_score,
        "funding_score": f_score, "fear_greed_score": g_score,
    }


def score_mayer_top(mayer_multiple: Optional[float], is_partial_sma: bool = False) -> int:
    if mayer_multiple is None or not math.isfinite(mayer_multiple):
        return 0
    if mayer_multiple >= 1.80:
        full = 30
    elif mayer_multiple >= 1.55:
        full = 20
    elif mayer_multiple >= 1.35:
        full = 10
    else:
        full = 0
    return min(full, 10) if is_partial_sma else full


def score_rsi_top(daily_rsi: Optional[float], weekly_rsi: Optional[float]) -> int:
    daily_over = daily_rsi is not None and math.isfinite(daily_rsi) and daily_rsi > 75.0
    weekly_over = weekly_rsi is not None and math.isfinite(weekly_rsi) and weekly_rsi > 75.0
    if daily_over and weekly_rsi is not None and math.isfinite(weekly_rsi) and weekly_rsi > 78.0:
        return 25
    if daily_over or weekly_over:
        return 15
    return 0


def score_funding_top(funding_rate: float) -> int:
    if not math.isfinite(funding_rate):
        return 0
    if funding_rate >= 0.0005:
        return 25
    if funding_rate >= 0.0002:
        return 15
    if funding_rate >= 0.0001:
        return 5
    return 0


def score_fng_top(index_value: Optional[int]) -> int:
    if index_value is None or not (0 <= index_value <= 100):
        return 0
    if index_value >= 85:
        return 20
    if index_value >= 75:
        return 12
    if index_value >= 68:
        return 5
    return 0


def top_zone(total_score: int) -> str:
    if total_score >= 70:
        return "HIGH_RISK_DISTRIBUTION"
    if total_score >= 50:
        return "DISTRIBUTION_WATCH"
    return "NORMAL_FLUCTUATION"


def top_score(daily_closes: Sequence[float], weekly_closes: Sequence[float],
              funding_rate: float, fear_greed: Optional[int]) -> dict:
    sma200 = sma(daily_closes, MAKER_SMA_WINDOW)
    valid_closes = [c for c in daily_closes if c is not None and c > 0.0]
    partial = len(valid_closes) < MAKER_SMA_WINDOW
    latest = None
    for c in reversed(list(daily_closes)):
        if c is not None and math.isfinite(c) and c > 0.0:
            latest = c
            break
    mayer = (latest / sma200) if (sma200 and latest) else None
    daily_rsi = wilder_rsi(list(daily_closes))
    weekly_rsi = wilder_rsi(list(weekly_closes)) if len(list(weekly_closes)) else None
    m_score = score_mayer_top(mayer, partial)
    r_score = score_rsi_top(daily_rsi, weekly_rsi)
    f_score = score_funding_top(funding_rate if funding_rate is not None else 0.0)
    g_score = score_fng_top(fear_greed)
    total = min(100, m_score + r_score + f_score + g_score)
    return {
        "total_score": total, "zone": top_zone(total),
        "mayer_multiple": mayer, "sma200": sma200, "is_partial_sma": partial,
        "daily_rsi14": daily_rsi, "weekly_rsi14": weekly_rsi,
        "funding_rate": funding_rate, "fear_greed": fear_greed,
        "mayer_score": m_score, "rsi_score": r_score,
        "funding_score": f_score, "fear_greed_score": g_score,
    }


def _allocation_percents(tier_count: int) -> list:
    default = [15, 20, 30, 35]
    if tier_count == len(default):
        return list(default)
    weights = [float(i) for i in range(1, tier_count + 1)]
    total = sum(weights)
    exact = [w * 100.0 / total for w in weights]
    result = [int(math.floor(v)) for v in exact]
    remaining = 100 - sum(result)
    order = sorted(range(len(exact)), key=lambda i: (-(exact[i] - result[i]), i))
    for index in order:
        if remaining > 0:
            result[index] += 1
            remaining -= 1
    return result


def batch_entry_plan(base_price: float, total_funds: float, first_order_discount_percent: int = 0,
                      step_decline_percent: int = 5, tier_count: int = 4) -> Optional[dict]:
    """BottomBatchCalculator.calculate (Kotlin L22-85). Fees/slippage excluded by design."""
    if not (math.isfinite(base_price) and base_price > 0.0):
        return None
    if not (math.isfinite(total_funds) and total_funds > 0.0):
        return None
    if not (0 <= first_order_discount_percent <= 10):
        return None
    if not (1 <= step_decline_percent <= 10):
        return None
    if not (2 <= tier_count <= 6):
        return None
    allocations = _allocation_percents(tier_count)
    if tier_count == 4 and first_order_discount_percent == 0 and step_decline_percent == 5:
        drawdowns = [0.0, 5.0, 10.0, 15.0]
    else:
        drawdowns = [float(first_order_discount_percent + i * step_decline_percent)
                     for i in range(tier_count)]
    tiers = []
    for i, allocation in enumerate(allocations):
        price = base_price * (1.0 - drawdowns[i] / 100.0)
        usdt = total_funds * allocation / 100.0
        if not (price > 0.0 and usdt > 0.0):
            return None
        tiers.append({"level": i + 1, "allocation_percent": allocation,
                      "drawdown_percent": drawdowns[i], "limit_price": price,
                      "allocated_usdt": usdt, "quantity": usdt / price})
    total_qty = sum(t["quantity"] for t in tiers)
    if total_qty <= 0.0:
        return None
    avg_cost = total_funds / total_qty
    return {"base_price": base_price, "total_funds_usdt": total_funds, "tiers": tiers,
            "total_quantity": total_qty, "average_cost": avg_cost,
            "safety_discount_percent": (base_price - avg_cost) / base_price * 100.0}


def distribution_plan(base_price: float, position_input: float,
                      input_is_usdt_value: bool = False) -> Optional[dict]:
    """TopBatchCalculator.calculate (Kotlin L20-72): 30pct @ P0, 40pct @ +8pct, 30pct @ +15pct."""
    if not (math.isfinite(base_price) and base_price > 0.0):
        return None
    if not (math.isfinite(position_input) and position_input > 0.0):
        return None
    total_qty = position_input / base_price if input_is_usdt_value else position_input
    if not (math.isfinite(total_qty) and total_qty > 0.0):
        return None
    weights = [30.0, 40.0, 30.0]
    rises = [0.0, 8.0, 15.0]
    tiers = []
    for i, weight in enumerate(weights):
        target = base_price * (1.0 + rises[i] / 100.0)
        qty = total_qty * weight / 100.0
        tiers.append({"level": i + 1, "allocation_percent": weight, "rise_percent": rises[i],
                      "target_price": target, "quantity": qty, "proceeds_usdt": qty * target})
    sold = sum(t["quantity"] for t in tiers)
    proceeds = sum(t["proceeds_usdt"] for t in tiers)
    if sold <= 0.0 or proceeds <= 0.0:
        return None
    return {"base_price": base_price, "total_position_quantity": total_qty,
            "current_position_value_usdt": total_qty * base_price, "tiers": tiers,
            "average_sell_price": proceeds / sold, "total_proceeds_usdt": proceeds}
