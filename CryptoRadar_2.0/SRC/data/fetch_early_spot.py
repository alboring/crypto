# -*- coding: utf-8 -*-
"""Stage 1 helper: fetch the isolated early public spot history (2014-2017).

The early BTC/USD daily bars are pulled from the same public Gate.io spot
candlestick endpoint that already serves as the second price source, and they
are stored in a SEPARATE directory (DATA/raw/early_spot/) so that they can
never leak into the four dimension model, the experiment registry or any
shipped data package.

Only the coverage that the exchange actually returns is stored; missing days
stay missing and the real coverage is written to the log.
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

OUT = os.path.join(ROOT, "DATA", "raw", "early_spot")
GATE = "https://api.gateio.ws"
WINDOW = 29 * 86400
TIMEOUT = 25
PAIRS = [("BTC", "BTC_USDT"), ("ETH", "ETH_USDT")]
START = int(datetime(2014, 1, 1, tzinfo=timezone.utc).timestamp())
END = int(datetime(2017, 8, 17, tzinfo=timezone.utc).timestamp())
_ctx = ssl.create_default_context()


def iso(dt):
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def get(url, tries=3):
    import json
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "CryptoRadar2.0-Research/1.0"})
            with urllib.request.urlopen(req, timeout=TIMEOUT, context=_ctx) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except Exception:
            time.sleep(1.5 * (attempt + 1))
    return None


def main():
    os.makedirs(OUT, exist_ok=True)
    for symbol, pair in PAIRS:
        rows = {}
        cur = START
        requests = 0
        while cur < END:
            to = min(cur + WINDOW, END)
            payload = get("%s/api/v4/spot/candlesticks?currency_pair=%s&interval=1d&from=%d&to=%d&limit=1000"
                          % (GATE, pair, cur, to))
            requests += 1
            if not payload or not isinstance(payload, list) or not payload:
                break
            for r in payload:
                rows[int(r[0])] = r
            cur = to + 1
            time.sleep(0.15)
        ordered = [rows[k] for k in sorted(rows)]
        path = os.path.join(OUT, symbol + "_USD_daily.csv")
        with open(path, "w", newline="", encoding="utf-8") as fh:
            w = csv.writer(fh)
            w.writerow(["open_time_s", "open_time_utc", "close", "high", "low", "open",
                        "base_volume", "is_closed"])
            for r in ordered:
                w.writerow([r[0], iso(datetime.fromtimestamp(int(r[0]), timezone.utc)),
                            r[2], r[3], r[4], r[5], r[6], r[7]])
        cov = (iso(datetime.fromtimestamp(int(ordered[0][0]), timezone.utc)) + " .. "
               + iso(datetime.fromtimestamp(int(ordered[-1][0]), timezone.utc))) if ordered else "EMPTY"
        log("early %s: rows=%d requests=%d coverage=%s" % (symbol, len(ordered), requests, cov))
    return 0


if __name__ == "__main__":
    sys.exit(main())
