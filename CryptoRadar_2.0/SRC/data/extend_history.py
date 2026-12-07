"""Stage 2+ : extend the research history backwards (unlocks the 90-day tasks).

Binance publishes monthly bulk archives for spot klines and USD-M funding rate.
We pull every month before the current window start, merge them into the existing
raw files, and rebuild the snapshot manifest.  Coverage actually obtained is
recorded, never assumed.
"""
from __future__ import annotations

import csv
import io
import json
import os
import ssl
import sys
import time
import urllib.request
import zipfile
from datetime import datetime, timezone

ROOT = "D:/crypto/CryptoRadar_2.0"
RAW = os.path.join(ROOT, "DATA", "raw", "binance")
BULK = "https://data.binance.vision"
SYMBOLS = sys.argv[1:] if len(sys.argv) > 1 else ["BTC", "ETH", "SOL"]
MONTHS = [(y, m) for y in range(2017, 2021) for m in range(1, 13)]
_ctx = ssl.create_default_context()


def iso(dt):
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def log(msg):
    line = "[%s] %s" % (datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"), msg)
    print(line, flush=True)


def fetch_zip(url):
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "CryptoRadar2.0-Research/1.0"})
            with urllib.request.urlopen(req, timeout=45, context=_ctx) as resp:
                return resp.read()
        except urllib.error.HTTPError as exc:
            if exc.code == 404:
                return None
            time.sleep(1.5 * (attempt + 1))
        except Exception:
            time.sleep(1.5 * (attempt + 1))
    return None


def month_list(y, m):
    return "%04d-%02d" % (y, m)


def parse_klines(blob):
    rows = []
    with zipfile.ZipFile(io.BytesIO(blob)) as zf:
        name = zf.namelist()[0]
        text = zf.read(name).decode("utf-8")
    for rec in csv.reader(io.StringIO(text)):
        if len(rec) < 11:
            continue
        try:
            ot = int(rec[0])
            ct = int(rec[6])
        except ValueError:
            continue
        # target schema: open_time_ms, open_time_utc, open, high, low, close, volume,
        #                 close_time_ms, close_time_utc, quote_volume, trades,
        #                 taker_buy_base, taker_buy_quote
        rows.append([ot, iso(datetime.fromtimestamp(ot / 1000, timezone.utc)),
                     rec[1], rec[2], rec[3], rec[4], rec[5], ct,
                     iso(datetime.fromtimestamp(ct / 1000, timezone.utc)),
                     rec[7], rec[8], rec[9], rec[10]])
    return rows


def parse_funding(blob):
    rows = []
    with zipfile.ZipFile(io.BytesIO(blob)) as zf:
        name = zf.namelist()[0]
        text = zf.read(name).decode("utf-8")
    reader = csv.DictReader(io.StringIO(text))
    for rec in reader:
        t = rec.get("calc_time")
        rate = rec.get("last_funding_rate") or rec.get("funding_rate")
        if not t or not rate:
            continue
        try:
            rows.append([int(t), float(rate)])
        except ValueError:
            continue
    return rows


def merge_csv(path, new_rows, key_index, header):
    existing = []
    if os.path.exists(path):
        with open(path, "r", encoding="utf-8", newline="") as fh:
            existing = list(csv.reader(fh))
    head = existing[0] if existing else header
    body = existing[1:] if existing else []
    seen = {}
    for row in body:
        seen[row[key_index]] = row
    added = 0
    for row in new_rows:
        if row[key_index] not in seen:
            seen[row[key_index]] = row
            added += 1
    out = [head] + [seen[k] for k in sorted(seen, key=lambda v: int(v))]
    with open(path, "w", encoding="utf-8", newline="") as fh:
        csv.writer(fh).writerows(out)
    return len(out) - 1, added


def main():
    os.makedirs(RAW, exist_ok=True)
    coverage = {}
    for symbol in SYMBOLS:
        pair = symbol + "USDT"
        kline_rows = []
        funding_rows = []
        got_k = 0
        got_f = 0
        for (y, m) in MONTHS:
            ym = month_list(y, m)
            blob = fetch_zip("%s/data/spot/monthly/klines/%s/1d/%s-1d-%s.zip" % (BULK, pair, pair, ym))
            if blob is not None:
                kline_rows.extend(parse_klines(blob))
                got_k += 1
            blob = fetch_zip("%s/data/futures/um/monthly/fundingRate/%s/%s-fundingRate-%s.zip" % (BULK, pair, pair, ym))
            if blob is not None:
                funding_rows.extend(parse_funding(blob))
                got_f += 1
            time.sleep(0.12)
        log("%s: kline months=%d rows=%d | funding months=%d rows=%d" % (
            symbol, got_k, len(kline_rows), got_f, len(funding_rows)))
        coverage[symbol] = {"kline_months": got_k, "kline_rows": len(kline_rows),
                            "funding_months": got_f, "funding_rows": len(funding_rows)}
        if kline_rows:
            total, added = merge_csv(
                os.path.join(RAW, pair + "_daily.csv"), kline_rows, 0,
                ["open_time_ms", "open_time_utc", "open", "high", "low", "close", "volume",
                 "close_time_ms", "close_time_utc", "quote_volume", "trades",
                 "taker_buy_base", "taker_buy_quote"])
            log("%s daily merged: rows=%d added=%d" % (symbol, total, added))
        if funding_rows:
            rows = []
            for t, rate in funding_rows:
                rows.append([t, iso(datetime.fromtimestamp(t / 1000, timezone.utc)),
                             repr(rate), rate * 100.0, "binance_bulk"])
            total, added = merge_csv(
                os.path.join(RAW, pair + "_funding_rate.csv"), rows, 0,
                ["settle_time_ms", "settle_time_utc", "funding_rate", "funding_rate_pct", "source"])
            log("%s funding merged: rows=%d added=%d" % (symbol, total, added))
    with open(os.path.join(ROOT, "EXPERIMENTS", "results", "history_extension.json"), "w",
              encoding="utf-8") as fh:
        json.dump({"generated_at_utc": datetime.now(timezone.utc).isoformat(),
                   "coverage": coverage}, fh, indent=2, ensure_ascii=False)
    log("history extension done")
    return 0


if __name__ == "__main__":
    sys.exit(main())
