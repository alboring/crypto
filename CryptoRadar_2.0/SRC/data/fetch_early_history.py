#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""Fetch additional ISOLATED early-history sources for the read-only early-cycle check.

Sources (public, keyless, no account):
  bitfinex : api-pub.bitfinex.com v2 daily candles   -> BTC/USD, ETH/USD
  cmc      : api.coinmarketcap.com data-api v3 quotes -> ETH
  kraken   : api.kraken.com public trades, aggregated into UTC daily bars -> ETH

Everything lands in DATA/raw/early_spot/ (an isolated directory that is never
read by the four dimension model, the experiment registry or a shipped package).
The main series starts 2017-08-17, so these files only cover the pre-2017 gap.
"""
from __future__ import annotations

import argparse
import csv
import json
import os
import socket
import ssl
import sys
import time
import urllib.request
from datetime import datetime, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "SRC"))
from common.util import log  # noqa: E402

OUT = os.path.join(ROOT, "DATA", "raw", "early_spot")
PROXY = "http://127.0.0.1:7897"
TIMEOUT = 45
HEADERS = {"User-Agent": "CryptoRadar2.0-Research/1.0", "Accept": "application/json"}
HEADER = ["open_time_s", "open_time_utc", "close", "high", "low", "open",
          "base_volume", "is_closed", "volume_unit"]

START_2014 = datetime(2014, 1, 1, tzinfo=timezone.utc)
START_2015 = datetime(2015, 8, 7, tzinfo=timezone.utc)
END_EXCL = datetime(2017, 8, 18, tzinfo=timezone.utc)


def ts(dt):
    return int(dt.timestamp())


def iso(day_ts):
    return datetime.fromtimestamp(int(day_ts), timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def proxy_open():
    sock = socket.socket()
    sock.settimeout(1.5)
    try:
        sock.connect(("127.0.0.1", 7897))
        return True
    except OSError:
        return False
    finally:
        sock.close()


def build_opener():
    ctx = ssl.create_default_context()
    if proxy_open():
        return urllib.request.build_opener(
            urllib.request.ProxyHandler({"http": PROXY, "https": PROXY}),
            urllib.request.HTTPSHandler(context=ctx))
    return urllib.request.build_opener(urllib.request.HTTPSHandler(context=ctx))


def http_json(url, tries=4):
    opener = build_opener()
    last = "unknown"
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers=HEADERS)
            with opener.open(req, timeout=TIMEOUT) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except Exception as exc:
            last = "%s: %s" % (type(exc).__name__, exc)
            time.sleep(1.5 * (attempt + 1))
    log("request failed " + url + " -> " + str(last)[:160])
    return None


BFX_URL = "https://api-pub.bitfinex.com/v2/candles/trade:1D:t%sUSD/hist?start=%d&end=%d&limit=10000&sort=1"


def fetch_bitfinex(symbol, start, end):
    rows = {}
    cur = ts(start)
    end_ts = ts(end)
    pages = 0
    while cur < end_ts:
        payload = http_json(BFX_URL % (symbol, cur * 1000, end_ts * 1000))
        pages += 1
        if not payload or not isinstance(payload, list) or not payload:
            break
        newest = cur
        for row in payload:
            if not isinstance(row, list) or len(row) < 6:
                continue
            day = int(row[0]) // 1000
            if day < cur or day >= end_ts:
                continue
            try:
                rows[day] = {"open": float(row[1]), "close": float(row[2]),
                             "high": float(row[3]), "low": float(row[4]),
                             "volume": float(row[5])}
            except (TypeError, ValueError):
                continue
            if day + 1 > newest:
                newest = day + 1
        if newest <= cur:
            break
        cur = newest
        time.sleep(0.2)
    return rows, pages


CMC_URL = ("https://api.coinmarketcap.com/data-api/v3/cryptocurrency/historical"
           "?id=%d&convertId=2781&timeStart=%d&timeEnd=%d")
CMC_ID = {"BTC": 1, "ETH": 1027, "SOL": 5426}


def fetch_cmc(symbol, start, end):
    rows = {}
    cur = ts(start)
    end_ts = ts(end)
    pages = 0
    while cur < end_ts:
        payload = http_json(CMC_URL % (CMC_ID[symbol], cur, end_ts - 1))
        pages += 1
        if not payload:
            break
        quotes = ((payload.get("data") or {}).get("quotes")) or []
        if not quotes:
            break
        newest = cur
        for quote in quotes:
            day_txt = str(quote.get("timeOpen", ""))[:10]
            if len(day_txt) != 10:
                continue
            try:
                day = ts(datetime.strptime(day_txt, "%Y-%m-%d").replace(tzinfo=timezone.utc))
            except ValueError:
                continue
            if day < ts(start) or day >= end_ts:
                continue
            body = quote.get("quote") or {}
            try:
                rows[day] = {"open": float(body["open"]), "close": float(body["close"]),
                             "high": float(body["high"]), "low": float(body["low"]),
                             "volume": float(body.get("volume") or 0.0)}
            except (KeyError, TypeError, ValueError):
                continue
            if day + 86400 > newest:
                newest = day + 86400
        if newest <= cur:
            break
        cur = newest
        time.sleep(0.2)
    return rows, pages


KR_URL = "https://api.kraken.com/0/public/Trades?pair=%s&since=%d"


def fetch_kraken(pair, start, end, max_pages=900):
    daily = {}
    cur = ts(start)
    end_ts = ts(end)
    last_id = 0
    pages = 0
    trades_total = 0
    while cur < end_ts and pages < max_pages:
        payload = http_json(KR_URL % (pair, cur))
        pages += 1
        if not payload:
            break
        result = payload.get("result") or {}
        trades = []
        for key, value in result.items():
            if key == "last":
                continue
            trades = value
        if not trades:
            break
        newest = cur
        added = 0
        for trade in trades:
            if len(trade) < 7:
                continue
            try:
                trade_id = int(trade[6])
            except (TypeError, ValueError):
                trade_id = 0
            if trade_id and trade_id <= last_id:
                continue
            try:
                price = float(trade[0])
                volume = float(trade[1])
                stamp = float(trade[2])
            except (TypeError, ValueError):
                continue
            if stamp >= end_ts:
                continue
            if trade_id:
                last_id = max(last_id, trade_id)
            day = int(stamp // 86400) * 86400
            bar = daily.get(day)
            if bar is None:
                bar = {"open": price, "high": price, "low": price, "close": price, "volume": 0.0}
                daily[day] = bar
            if price > bar["high"]:
                bar["high"] = price
            if price < bar["low"]:
                bar["low"] = price
            bar["close"] = price
            bar["volume"] += volume
            if int(stamp) > newest:
                newest = int(stamp)
            added += 1
        trades_total += added
        if newest <= cur:
            break
        cur = newest + 1
        time.sleep(0.25)
    return daily, pages, trades_total


def write_csv(name, rows, volume_unit):
    path = os.path.join(OUT, name)
    days = sorted(rows)
    with open(path, "w", newline="", encoding="utf-8") as fh:
        writer = csv.writer(fh)
        writer.writerow(HEADER)
        for day in days:
            bar = rows[day]
            writer.writerow([day, iso(day), bar["close"], bar["high"], bar["low"],
                             bar["open"], bar["volume"], "true", volume_unit])
    return path, len(days)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--source", default="all",
                        choices=["all", "bitfinex", "cmc", "kraken"])
    args = parser.parse_args()
    os.makedirs(OUT, exist_ok=True)
    if args.source in ("all", "bitfinex"):
        for symbol, start in (("BTC", START_2014), ("ETH", START_2015)):
            rows, pages = fetch_bitfinex(symbol, start, END_EXCL)
            name = "%s_USD_daily_bitfinex.csv" % symbol
            path, count = write_csv(name, rows, "base")
            log("bitfinex %s pages=%d rows=%d -> %s" % (symbol, pages, count, name))
    if args.source in ("all", "cmc"):
        rows, pages = fetch_cmc("ETH", START_2015, END_EXCL)
        name = "ETH_USD_daily_cmc.csv"
        path, count = write_csv(name, rows, "usd_24h")
        log("cmc ETH pages=%d rows=%d -> %s" % (pages, count, name))
    if args.source in ("all", "kraken"):
        rows, pages, trades = fetch_kraken("ETHUSD", START_2015, END_EXCL)
        name = "ETH_USD_daily_kraken.csv"
        path, count = write_csv(name, rows, "base")
        log("kraken ETH pages=%d trades=%d rows=%d -> %s" % (pages, trades, count, name))
    return 0


if __name__ == "__main__":
    sys.exit(main())
