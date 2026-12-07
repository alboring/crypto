"""Stage 1 helper: bounded fetch of the Gate.io cross-check price source.

The full-history Gate.io walk stalled on a network read, so this helper uses a
bounded window, a per-request socket timeout, a hard wall-clock deadline and
partial-coverage tolerance.  Whatever is collected is recorded with its real
coverage in the manifest - never padded or faked.
"""
from __future__ import annotations

import csv
import hashlib
import json
import os
import ssl
import sys
import time
import urllib.request
from datetime import datetime, timedelta, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RAW = os.path.join(ROOT, "DATA", "raw", "gateio")
SNAP = os.path.join(ROOT, "DATA", "snapshot_manifest")
GATE = "https://api.gateio.ws"
WINDOW = 29 * 86400
TIMEOUT = 20
DEADLINE = 420  # seconds per symbol
SYMBOLS = ["ETH", "SOL"]
_ctx = ssl.create_default_context()


def now_utc():
    return datetime.now(timezone.utc)


def iso(dt):
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def get(url, tries=2):
    for _ in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "CryptoRadar2.0-Research/1.0"})
            with urllib.request.urlopen(req, timeout=TIMEOUT, context=_ctx) as resp:
                return json.loads(resp.read().decode("utf-8"))
        except Exception:
            time.sleep(1.0)
    return None


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    os.makedirs(RAW, exist_ok=True)
    server = get(GATE + "/api/v4/spot/tickers", tries=1)
    end = int(time.time())
    start = end - 400 * 86400  # bounded cross-check window (400 days)
    rows_meta = []
    for symbol in SYMBOLS:
        deadline = time.time() + DEADLINE
        pair = symbol + "_USDT"
        cur = start
        rows = {}
        while cur < end and time.time() < deadline:
            to = min(cur + WINDOW, end)
            payload = get(f"{GATE}/api/v4/spot/candlesticks?currency_pair={pair}"
                          f"&interval=1d&from={cur}&to={to}&limit=1000")
            if not payload or not isinstance(payload, list) or not payload:
                break
            for r in payload:
                rows[int(r[0])] = r
            cur = to + 1
            time.sleep(0.2)
        ordered = [rows[k] for k in sorted(rows)]
        path = os.path.join(RAW, pair + "_spot_daily.csv")
        with open(path, "w", newline="", encoding="utf-8") as fh:
            w = csv.writer(fh)
            w.writerow(["open_time_s", "open_time_utc", "close", "high", "low", "open",
                        "base_volume", "is_closed"])
            for r in ordered:
                w.writerow([r[0], iso(datetime.fromtimestamp(int(r[0]), timezone.utc)),
                            r[2], r[3], r[4], r[5], r[6], r[7]])
        cov = (iso(datetime.fromtimestamp(int(ordered[0][0]), timezone.utc)) + " .. "
               + iso(datetime.fromtimestamp(int(ordered[-1][0]), timezone.utc))) if ordered else "EMPTY"
        rows_meta.append({"source": "gateio_spot", "dataset": pair + "_spot_daily",
                          "relative_path": os.path.relpath(path, ROOT).replace("\\", "/"),
                          "rows": len(ordered), "coverage": cov, "sha256": sha256_file(path),
                          "bytes": os.path.getsize(path), "fetched_at_utc": iso(now_utc()),
                          "note": "independent price source for cross-source consistency audit "
                                  "(bounded 400-day window; partial coverage is recorded, not padded)"})
        print(f"{symbol}: rows={len(ordered)} coverage={cov}", flush=True)

    manifest_path = os.path.join(SNAP, "stage1_data_snapshot_manifest.json")
    with open(manifest_path, "r", encoding="utf-8") as fh:
        snap = json.load(fh)
    datasets = [d for d in snap["datasets"]
                if d["dataset"] not in [m["dataset"] for m in rows_meta]]
    datasets.extend(rows_meta)
    snap["datasets"] = datasets
    snap["gateio_crosscheck_window_days"] = 400
    with open(manifest_path, "w", encoding="utf-8") as fh:
        json.dump(snap, fh, indent=2, ensure_ascii=False)
    csv_path = os.path.join(SNAP, "stage1_data_snapshot_manifest.csv")
    with open(csv_path, "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=["source", "dataset", "relative_path", "rows", "coverage",
                                           "sha256", "bytes", "fetched_at_utc", "note"])
        w.writeheader()
        for d in datasets:
            w.writerow(d)
    print("manifest updated", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
