# -*- coding: utf-8 -*-
"""Extend the Gate.io second-source cross-check history for ETH and SOL.

The bounded 400-day window that shipped with stage 1 only covered the most
recent year.  This helper walks the full 2020-08 -> 2025-11 window with the
same public REST endpoint, merges the new rows into the existing raw files
(keyed by the UTC day) and records the real coverage.

Nothing is padded: a day that the exchange does not return simply stays
missing, and the coverage is written to the log and the manifest.
"""
from __future__ import annotations

import csv
import os
import ssl
import sys
import time
import urllib.request
from datetime import datetime, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "SRC"))
from common.util import log  # noqa: E402

RAW = os.path.join(ROOT, "DATA", "raw", "gateio")
GATE = "https://api.gateio.ws"
WINDOW = 29 * 86400
TIMEOUT = 25
PAIRS = ["ETH", "SOL"]
START = int(datetime(2020, 8, 1, tzinfo=timezone.utc).timestamp())
END = int(datetime(2025, 11, 2, tzinfo=timezone.utc).timestamp())
_ctx = ssl.create_default_context()


def iso(dt):
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def get(url, tries=3):
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "CryptoRadar2.0-Research/1.0"})
            with urllib.request.urlopen(req, timeout=TIMEOUT, context=_ctx) as resp:
                import json
                return json.loads(resp.read().decode("utf-8"))
        except Exception:
            time.sleep(1.5 * (attempt + 1))
    return None


def main():
    os.makedirs(RAW, exist_ok=True)
    for symbol in PAIRS:
        pair = symbol + "_USDT"
        path = os.path.join(RAW, pair + "_spot_daily.csv")
        rows = {}
        # keep whatever the bounded window already produced
        if os.path.exists(path):
            with open(path, "r", encoding="utf-8", newline="") as fh:
                for rec in csv.DictReader(fh):
                    rows[int(rec["open_time_s"])] = [
                        rec["open_time_s"], rec["open_time_utc"], rec["close"], rec["high"],
                        rec["low"], rec["open"], rec["base_volume"], rec["is_closed"]]
        kept_before = len(rows)
        cur = START
        requests = 0
        while cur < END:
            to = min(cur + WINDOW, END)
            payload = get("%s/api/v4/spot/candlesticks?currency_pair=%s&interval=1d&from=%d&to=%d&limit=1000"
                          % (GATE, pair, cur, to))
            requests += 1
            if not payload or not isinstance(payload, list) or not payload:
                log("gate %s: window %d..%d returned no candles" % (pair, cur, to))
                break
            for r in payload:
                rows[int(r[0])] = r
            cur = to + 1
            time.sleep(0.15)
        ordered = [rows[k] for k in sorted(rows)]
        with open(path, "w", newline="", encoding="utf-8") as fh:
            w = csv.writer(fh)
            w.writerow(["open_time_s", "open_time_utc", "close", "high", "low", "open",
                        "base_volume", "is_closed"])
            for r in ordered:
                w.writerow([r[0], iso(datetime.fromtimestamp(int(r[0]), timezone.utc)),
                            r[2], r[3], r[4], r[5], r[6], r[7]])
        cov = (iso(datetime.fromtimestamp(int(ordered[0][0]), timezone.utc)) + " .. "
               + iso(datetime.fromtimestamp(int(ordered[-1][0]), timezone.utc))) if ordered else "EMPTY"
        log("gate %s: rows=%d (was %d) requests=%d coverage=%s" % (pair, len(ordered), kept_before, requests, cov))
    return 0


if __name__ == "__main__":
    sys.exit(main())
