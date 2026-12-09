# -*- coding: utf-8 -*-
"""Extend the Binance weekly snapshot backwards (BTC/ETH, 2017-08 -> 2020-09).

Binance publishes monthly bulk archives for spot klines.  We pull every
monthly weekly archive before the current weekly window start, keep only
FULLY CLOSED weekly bars (close_time - open_time == 7d - 1ms, so a week that
was cut by the month boundary is dropped), merge them into the existing raw
file keyed by open_time_ms, and verify every merged bar against the daily
bars already on disk.

Coverage actually obtained is recorded, never assumed.  Nothing is padded.
"""
from __future__ import annotations

import csv
import io
import os
import ssl
import sys
import time
import urllib.request
import zipfile
from datetime import datetime, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
sys.path.insert(0, os.path.join(ROOT, "SRC"))
from common.util import log  # noqa: E402

RAW = os.path.join(ROOT, "DATA", "raw", "binance")
BULK = "https://data.binance.vision"
PAIRS = ["BTCUSDT", "ETHUSDT", "SOLUSDT"]
MONTHS = [(y, m) for y in range(2017, 2021) for m in range(1, 13)]
WEEK_MS = 7 * 24 * 60 * 60 * 1000 - 1
_ctx = ssl.create_default_context()


def iso(dt):
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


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


def parse_weekly(blob):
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
        if ct - ot != WEEK_MS:
            continue  # not a fully closed week -> dropped, never padded
        rows.append([ot, iso(datetime.fromtimestamp(ot / 1000, timezone.utc)),
                     rec[1], rec[2], rec[3], rec[4], rec[5], ct,
                     iso(datetime.fromtimestamp(ct / 1000, timezone.utc)),
                     rec[7], rec[8], rec[9], rec[10]])
    return rows


def read_daily(path):
    out = {}
    with open(path, "r", encoding="utf-8", newline="") as fh:
        for row in csv.DictReader(fh):
            out[row["open_time_utc"][:10]] = row
    return out


def weekly_from_daily(daily, open_day):
    days = []
    d = open_day
    for _ in range(7):
        days.append(daily.get(d))
        dt = datetime.fromisoformat(d + "T00:00:00+00:00")
        d = (dt.replace(hour=0) + __import__("datetime").timedelta(days=1)).strftime("%Y-%m-%d")
    return days


def main():
    os.makedirs(RAW, exist_ok=True)
    for pair in PAIRS:
        weekly_path = os.path.join(RAW, pair + "_weekly.csv")
        daily_path = os.path.join(RAW, pair + "_daily.csv")
        rows = []
        months = 0
        for (y, m) in MONTHS:
            ym = "%04d-%02d" % (y, m)
            blob = fetch_zip("%s/data/spot/monthly/klines/%s/1w/%s-1w-%s.zip" % (BULK, pair, pair, ym))
            if blob is not None:
                months += 1
                rows.extend(parse_weekly(blob))
            time.sleep(0.12)
        log("weekly %s: archive months=%d closed weekly bars=%d" % (pair, months, len(rows)))
        if not rows:
            continue
        # merge into the existing file, keyed by open_time_ms
        with open(weekly_path, "r", encoding="utf-8", newline="") as fh:
            existing = list(csv.reader(fh))
        head = existing[0]
        # The CSV key is a string; the freshly parsed key is an int. Normalise both
        # sides to str, otherwise every re-run would append the same week twice.
        seen = {}
        for row in existing[1:]:
            seen[str(row[0])] = row
        added = 0
        for row in rows:
            key = str(row[0])
            if key not in seen:
                seen[key] = row
                added += 1
        ordered = [seen[k] for k in sorted(seen, key=lambda v: int(v))]
        if len({r[0] for r in ordered}) != len(ordered):
            raise SystemExit("duplicate weekly open_time_ms after merge")
        with open(weekly_path, "w", encoding="utf-8", newline="") as fh:
            csv.writer(fh).writerows([head] + ordered)
        log("weekly %s merged: rows=%d added=%d first=%s last=%s" % (
            pair, len(ordered), added, ordered[1][1], ordered[-1][1]))
        # cross-check every weekly bar against the daily bars on disk
        daily = read_daily(daily_path)
        checked = 0
        mismatched = 0
        for row in ordered:
            day = row[1][:10]
            days = weekly_from_daily(daily, day)
            if any(x is None for x in days):
                continue
            checked += 1
            o = float(row[2]); h = float(row[3]); l = float(row[4]); c = float(row[5])
            do = float(days[0]["open"]); dh = max(float(x["high"]) for x in days)
            dl = min(float(x["low"]) for x in days); dc = float(days[-1]["close"])
            if abs(do - o) > 1e-6 or abs(dh - h) > 1e-6 or abs(dl - l) > 1e-6 or abs(dc - c) > 1e-6:
                mismatched += 1
        log("weekly %s daily cross-check: checked=%d mismatched=%d" % (pair, checked, mismatched))
    return 0


if __name__ == "__main__":
    sys.exit(main())
