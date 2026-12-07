"""Stage 4/5: event-driven backtest with explicit order constraints.

Timing contract
  decision day D (after D close) -> execution day D+1 at the OPEN price.
  Trigger evaluation for batch tiers uses the PREVIOUS close (known at decision
  time); the fill happens at the next open, so no same-bar lookahead.

Accounting
  buy  fill price = open * (1 + slippage);  fee = notional * fee
  sell fill price = open * (1 - slippage);  fee = notional * fee
  cash is never allowed to go negative; the minimum order is 10 USDT;
  quantities are truncated to 8 decimals; unfilled parts are logged with a reason.
"""
from __future__ import annotations

import os
import sys
from dataclasses import dataclass, field

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)
from portfolio.position import apply_constraints, position_score  # noqa: E402


@dataclass
class BacktestConfig:
    initial_capital: float = 100000.0
    fee: float = 0.0010
    slippage: float = 0.0005
    min_order_usdt: float = 10.0
    qty_decimals: int = 8
    max_single_position: float = 0.40
    max_total_position: float = 0.80
    min_cash_reserve: float = 0.20
    max_single_add: float = 0.20
    max_portfolio_drawdown: float = 0.35
    plan_validity_days: int = 30
    activate_p: float = 0.55
    activate_confidence: float = 0.50
    top_reduce_p: float = 0.55
    top_reduce_score: float = 70
    reduce_fraction: float = 0.5
    position_weights: dict = field(default_factory=dict)
    require_gate: bool = False
    min_target_weight_strong: float = 0.15
    min_target_weight_moderate: float = 0.08
    plan: dict = field(default_factory=dict)
    fixed_priority: list = field(default_factory=lambda: ["BTC", "ETH", "SOL"])


def _truncate_qty(qty: float, decimals: int) -> float:
    factor = 10 ** decimals
    return float(np.floor(qty * factor) / factor)


class Backtester:
    def __init__(self, config: BacktestConfig, symbols, prices: dict, signals: dict):
        self.cfg = config
        self.symbols = list(symbols)
        self.prices = prices
        self.signals = signals
        self.cash = float(config.initial_capital)
        self.positions = {s: 0.0 for s in self.symbols}
        self.plans = {}
        self.orders = []
        self.nav_rows = []
        self.equity_peak = float(config.initial_capital)
        self.constraint_violations = 0

    # ---------------------------------------------------------------- helpers
    def _signal_row(self, symbol, day):
        frame = self.signals.get(symbol)
        if frame is None or day is None:
            return None
        if day not in frame.index:
            return None
        row = frame.loc[day]
        if isinstance(row, pd.DataFrame):
            row = row.iloc[-1]
        return row

    def _exec(self, day, symbol, side, qty, price_raw, reason, plan_id=None, tier=None):
        cfg = self.cfg
        if qty <= 0:
            return None
        qty = _truncate_qty(qty, cfg.qty_decimals)
        if qty <= 0:
            self.orders.append({"date": str(day.date()), "symbol": symbol, "side": side,
                                "status": "REJECTED_ZERO_QTY", "reason": reason,
                                "requested_qty": qty, "filled_qty": 0.0, "price": None,
                                "notional": 0.0, "fee": 0.0, "plan_id": plan_id, "tier": tier})
            return None
        price = price_raw * (1.0 + cfg.slippage) if side == "BUY" else price_raw * (1.0 - cfg.slippage)
        notional = qty * price
        if side == "BUY":
            if notional < cfg.min_order_usdt:
                self.orders.append({"date": str(day.date()), "symbol": symbol, "side": side,
                                    "status": "REJECTED_MIN_ORDER", "reason": reason,
                                    "requested_qty": qty, "filled_qty": 0.0, "price": float(price),
                                    "notional": float(notional), "fee": 0.0,
                                    "plan_id": plan_id, "tier": tier})
                return None
            if notional > self.cash:
                affordable = _truncate_qty(self.cash / price, cfg.qty_decimals)
                if affordable * price < cfg.min_order_usdt:
                    self.orders.append({"date": str(day.date()), "symbol": symbol, "side": side,
                                        "status": "REJECTED_INSUFFICIENT_CASH", "reason": reason,
                                        "requested_qty": qty, "filled_qty": 0.0,
                                        "price": float(price), "notional": float(notional),
                                        "fee": 0.0, "plan_id": plan_id, "tier": tier})
                    return None
                qty = affordable
                notional = qty * price
                status = "PARTIAL_FILL_CASH"
            else:
                status = "FILLED"
            fee = notional * cfg.fee
            self.cash -= notional + fee
            self.positions[symbol] += qty
        else:
            held = self.positions[symbol]
            if qty > held:
                qty = held
                notional = qty * price
                status = "PARTIAL_FILL_QTY"
            else:
                status = "FILLED"
            if notional < cfg.min_order_usdt:
                self.orders.append({"date": str(day.date()), "symbol": symbol, "side": side,
                                    "status": "REJECTED_MIN_ORDER", "reason": reason,
                                    "requested_qty": qty, "filled_qty": 0.0, "price": float(price),
                                    "notional": float(notional), "fee": 0.0,
                                    "plan_id": plan_id, "tier": tier})
                return None
            fee = notional * cfg.fee
            self.cash += notional - fee
            self.positions[symbol] -= qty
        self.orders.append({"date": str(day.date()), "symbol": symbol, "side": side,
                            "status": status, "reason": reason, "requested_qty": qty,
                            "filled_qty": qty, "price": float(price), "notional": float(notional),
                            "fee": float(fee), "plan_id": plan_id, "tier": tier})
        return {"qty": qty, "price": float(price), "fee": float(fee), "status": status}

    # ---------------------------------------------------------------- main loop
    def run(self, start, end):
        cfg = self.cfg
        days = sorted(set().union(*[set(p.loc[start:end].index) for p in self.prices.values()]))
        days = [d for d in days if start <= d <= end]
        prev_day = None
        for day in days:
            open_px = {s: float(self.prices[s].loc[day, "open"]) for s in self.symbols
                       if day in self.prices[s].index}
            close_px = {s: float(self.prices[s].loc[day, "close"]) for s in self.symbols
                        if day in self.prices[s].index}
            equity_open = self.cash + sum(self.positions[s] * open_px.get(s, 0.0) for s in self.symbols)
            self.equity_peak = max(self.equity_peak, equity_open)
            drawdown = (equity_open / self.equity_peak - 1.0) if self.equity_peak > 0 else 0.0
            force_reduce = drawdown <= -abs(cfg.max_portfolio_drawdown)

            prev_close = {}
            if prev_day is not None:
                for s in self.symbols:
                    if prev_day in self.prices[s].index:
                        prev_close[s] = float(self.prices[s].loc[prev_day, "close"])

            # --- 1) risk-driven reduction (portfolio drawdown / top risk) ----------
            for symbol in cfg.fixed_priority:
                sig = self._signal_row(symbol, prev_day)
                if sig is None:
                    continue
                p_neg = float(sig.get("p_negative", 0.0) or 0.0)
                top_score = float(sig.get("baseline_top_score", 0.0) or 0.0)
                if p_neg >= cfg.top_reduce_p or top_score >= cfg.top_reduce_score or force_reduce:
                    frac = cfg.reduce_fraction if not force_reduce else 1.0
                    qty = self.positions[symbol] * frac
                    if qty > 0 and symbol in open_px:
                        reason = ("portfolio_drawdown_guard" if force_reduce else
                                  "top_risk_signal")
                        self._exec(day, symbol, "SELL", qty, open_px[symbol], reason)
                    plan = self.plans.get(symbol)
                    if plan is not None:
                        plan["state"] = "PAUSED"

            # --- 2) desired targets and batch plans ------------------------------
            desired_value = {}
            for symbol in cfg.fixed_priority:
                sig = self._signal_row(symbol, prev_day)
                if sig is None:
                    continue
                if not bool(sig.get("data_quality_ok", True)):
                    continue
                price = open_px.get(symbol)
                if price is None or price <= 0:
                    continue
                current_value = self.positions[symbol] * price
                other_weights = {s: (self.positions[s] * price) / equity_open
                                 for s in self.symbols if s != symbol}
                current_weight = current_value / equity_open if equity_open > 0 else 0.0
                e = float(sig.get("expected_return", 0.0) or 0.0)
                r = float(sig.get("risk_drawdown_prob", 0.0) or 0.0)
                q = float(sig.get("confidence_overall", 0.0) or 0.0)
                v = float(sig.get("vol_penalty", 0.0) or 0.0)
                h = float(sig.get("horizon_agreement", 0.0) or 0.0)
                score = position_score(e, r, q, v, h, cfg.position_weights)
                cons = apply_constraints(score, current_weight, cfg.max_single_position,
                                         cfg.max_total_position, other_weights,
                                         cfg.max_single_add,
                                         self.cash / equity_open if equity_open > 0 else 0.0,
                                         cfg.min_cash_reserve)
                # Exposure floor: a triggered position must be a real position, otherwise
                # the strategy degenerates into a cash position and no alpha claim is
                # even possible (framework v2 finding).
                tier = str(sig.get("gate_tier", "") or "")
                floor = 0.0
                if tier == "STRONG":
                    floor = cfg.min_target_weight_strong
                elif tier == "MODERATE":
                    floor = cfg.min_target_weight_moderate
                if floor > 0.0:
                    cons["desired_weight"] = float(min(floor, cfg.max_single_position))
                    cons["add_gap"] = float(cons["desired_weight"] - current_weight)
                desired_value[symbol] = cons["desired_weight"] * equity_open
                sig["_score"] = score
                sig["_constraints"] = cons

                p_pos = float(sig.get("p_positive", 0.0) or 0.0)
                conf = float(sig.get("confidence_overall", 0.0) or 0.0)
                gate_ok = (not cfg.require_gate) or (
                    str(sig.get("gate_tier", "") or "") in ("STRONG", "MODERATE"))
                wants_entry = (p_pos >= cfg.activate_p and conf >= cfg.activate_confidence
                               and cons["add_gap"] > 0 and gate_ok)
                plan = self.plans.get(symbol)
                if plan is not None:
                    age = (day - plan["activation_day"]).days
                    if age > cfg.plan_validity_days:
                        plan["state"] = "EXPIRED"
                        self.plans.pop(symbol, None)
                        plan = None
                    elif plan["state"] == "PAUSED" and force_reduce is False:
                        plan["state"] = "ACTIVE"
                if plan is None and wants_entry:
                    budget = max(0.0, cons["desired_weight"] * equity_open - current_value)
                    budget = min(budget, max(0.0, self.cash - cfg.min_cash_reserve * equity_open))
                    if budget >= cfg.min_order_usdt:
                        self.plans[symbol] = {
                            "symbol": symbol, "plan_id": cfg.plan.get("id", "B0"),
                            "activation_day": day, "activation_price": price,
                            "budget_usdt": budget, "state": "ACTIVE",
                            "tiers": [{"level": i + 1, "weight": w, "drawdown": dd, "triggered": False}
                                      for i, (w, dd) in enumerate(
                                          zip(cfg.plan.get("weights", [15, 20, 30, 35]),
                                              cfg.plan.get("drawdowns", [0, 5, 10, 15])))],
                        }

            # --- 3) trigger and execute batch tiers -------------------------------
            for symbol, plan in list(self.plans.items()):
                if plan["state"] != "ACTIVE" or symbol not in open_px:
                    continue
                ref_price = prev_close.get(symbol)
                if ref_price is None:
                    continue
                p0 = plan["activation_price"]
                age = (day - plan["activation_day"]).days
                for tier in plan["tiers"]:
                    if tier["triggered"]:
                        continue
                    trigger_kind = cfg.plan.get("trigger", "price_drawdown")
                    fired = False
                    if trigger_kind == "time_interval_7d":
                        fired = age >= 7 * tier["level"]
                    else:
                        fired = ref_price <= p0 * (1.0 - tier["drawdown"] / 100.0)
                        if fired and trigger_kind == "price_drawdown_and_p_positive_0.55":
                            sig = self._signal_row(symbol, prev_day)
                            if sig is None or float(sig.get("p_positive", 0.0) or 0.0) < 0.55:
                                fired = False
                    if not fired:
                        continue
                    tier["triggered"] = True
                    budget = plan["budget_usdt"] * tier["weight"] / 100.0
                    fill = self._exec(day, symbol, "BUY", budget / open_px[symbol],
                                      open_px[symbol], "batch_tier_" + str(tier["level"]),
                                      plan["plan_id"], tier["level"])
                    if fill is None:
                        tier["triggered"] = False
                if all(t["triggered"] for t in plan["tiers"]):
                    plan["state"] = "EXITED"

            # --- 4) mark to market ------------------------------------------------
            equity_close = self.cash + sum(self.positions[s] * close_px.get(s, 0.0)
                                           for s in self.symbols)
            position_value = sum(self.positions[s] * close_px.get(s, 0.0) for s in self.symbols)
            self.nav_rows.append({
                "date": day, "cash": self.cash, "position_value": position_value,
                "equity": equity_close, "drawdown": (equity_close / self.equity_peak - 1.0)
                if self.equity_peak > 0 else 0.0,
                "btc_qty": self.positions.get("BTC", 0.0),
                "eth_qty": self.positions.get("ETH", 0.0),
                "sol_qty": self.positions.get("SOL", 0.0),
            })
            if self.cash < -1e-6:
                self.constraint_violations += 1
            prev_day = day

        nav = pd.DataFrame(self.nav_rows)
        if len(nav) == 0:
            return {"nav": nav, "orders": pd.DataFrame(self.orders), "plans": {},
                    "constraint_violations": self.constraint_violations}
        nav["daily_return"] = nav["equity"].pct_change().fillna(0.0)
        turnover = []
        for i, row in nav.iterrows():
            turnover.append(0.0 if i == 0 else nav.loc[i, "position_value"] - nav.loc[i - 1, "position_value"])
        nav["turnover_proxy"] = turnover
        return {"nav": nav, "orders": pd.DataFrame(self.orders), "plans": self.plans,
                "constraint_violations": self.constraint_violations,
                "final_cash": self.cash, "final_positions": dict(self.positions)}
