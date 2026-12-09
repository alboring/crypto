"""Stage 1: rebuild the data snapshot manifest from the raw files on disk.

The manifest is the reproducible identity of the dataset: every file is hashed
(SHA-256) and its real row count and coverage window are read back from the
file itself, so the manifest can never claim coverage the file does not have.
"""
from __future__ import annotations

import csv
import hashlib
import json
import os
import sys
from datetime import datetime, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RAW = os.path.join(ROOT, "DATA", "raw")
SNAP = os.path.join(ROOT, "DATA", "snapshot_manifest")

NOTES = {
    "binance": {
        "BTCUSDT_daily": ("binance_spot", "primary_price",
                          "spot klines; open_time=00:00:00UTC; bar observable only after close"),
        "ETHUSDT_daily": ("binance_spot", "primary_price",
                          "spot klines; open_time=00:00:00UTC; bar observable only after close"),
        "SOLUSDT_daily": ("binance_spot", "primary_price",
                          "spot klines; open_time=00:00:00UTC; bar observable only after close"),
        "BTCUSDT_weekly": ("binance_spot", "primary_price",
                           "spot weekly klines; bar observable only after the Sunday close"),
        "ETHUSDT_weekly": ("binance_spot", "primary_price",
                           "spot weekly klines; bar observable only after the Sunday close"),
        "SOLUSDT_weekly": ("binance_spot", "primary_price",
                           "spot weekly klines; bar observable only after the Sunday close"),
        "BTCUSDT_funding_rate": ("binance_perpetual+gateio_perpetual", "primary_funding",
                                 "SETTLED funding rate; Binance USD-M monthly bulk archives plus "
                                 "Gate.io settled rates for the tail after the last published "
                                 "month; the source column marks every row"),
        "ETHUSDT_funding_rate": ("binance_perpetual+gateio_perpetual", "primary_funding",
                                 "SETTLED funding rate; Binance USD-M monthly bulk archives plus "
                                 "Gate.io settled rates for the tail after the last published "
                                 "month; the source column marks every row"),
        "SOLUSDT_funding_rate": ("binance_perpetual+gateio_perpetual", "primary_funding",
                                 "SETTLED funding rate; Binance USD-M monthly bulk archives plus "
                                 "Gate.io settled rates for the tail after the last published "
                                 "month; the source column marks every row"),
    },
    "gateio": {
        "BTC_USDT_spot_daily": ("gateio_spot", "cross_check_price",
                                "independent price source for the cross-source consistency audit"),
        "ETH_USDT_spot_daily": ("gateio_spot", "cross_check_price",
                                "independent price source for the cross-source consistency audit"),
        "SOL_USDT_spot_daily": ("gateio_spot", "cross_check_price",
                                "independent price source for the cross-source consistency audit"),
    },
    "early_spot": {
        "BTC_USD_daily": ("gateio_spot_early", "isolated_early_price",
                          "early public spot bars (2014-2017) kept in a separate directory; only the read-only early-cycle trend check may read them; never enters the four dimension model, the experiment registry or a shipped data package"),
        "ETH_USD_daily": ("gateio_spot_early", "isolated_early_price",
                          "early public spot bars (2014-2017) kept in a separate directory; only the read-only early-cycle trend check may read them; never enters the four dimension model, the experiment registry or a shipped data package"),
        "BTC_USD_daily_bitfinex": ("bitfinex_spot_early", "isolated_early_price",
                                   "second independent early BTC/USD source (2014-2017) used only as a cross-check against the Gate.io early bars; isolated directory; never enters the four dimension model, the experiment registry or a shipped data package"),
        "ETH_USD_daily_bitfinex": ("bitfinex_spot_early", "isolated_early_price",
                                   "independent early ETH/USD source (2016-03 onwards) used only as a cross-check against the aggregate early bars; isolated directory; never enters the four dimension model, the experiment registry or a shipped data package"),
        "ETH_USD_daily_cmc": ("coinmarketcap_early", "isolated_early_price",
                              "early ETH/USD daily aggregate from the launch day 2015-08-07 (volume column is 24h USD, not base volume); isolated directory; never enters the four dimension model, the experiment registry or a shipped data package"),
        "ETH_USD_daily_kraken": ("kraken_spot_early", "isolated_early_price",
                                 "early ETH/USD daily bars aggregated from Kraken public trades (2015-08 onwards); isolated directory; never enters the four dimension model, the experiment registry or a shipped data package"),
    },
    "alternative_me": {
        "fear_greed_daily": ("alternative_me", "sentiment",
                             "daily Fear and Greed index; value published for the UTC day it is stamped with"),
    },
}


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def read_rows(path):
    with open(path, "r", encoding="utf-8", newline="") as fh:
        return list(csv.DictReader(fh))


def main():
    os.makedirs(SNAP, exist_ok=True)
    datasets = []
    for folder in sorted(os.listdir(RAW)):
        fdir = os.path.join(RAW, folder)
        if not os.path.isdir(fdir):
            continue
        for name in sorted(os.listdir(fdir)):
            if not name.endswith(".csv"):
                continue
            stem = name[:-4]
            path = os.path.join(fdir, name)
            rows = read_rows(path)
            if not rows:
                continue
            first = rows[0].get("open_time_utc") or rows[0].get("settle_time_utc") or rows[0].get("day_start_utc")
            last = rows[-1].get("open_time_utc") or rows[-1].get("settle_time_utc") or rows[-1].get("day_start_utc")
            src, role, note = NOTES.get(folder, {}).get(stem, (folder, "unknown", ""))
            datasets.append({
                "source": src, "dataset": stem, "role": role,
                "relative_path": os.path.relpath(path, ROOT).replace("\\", "/"),
                "rows": len(rows), "coverage": f"{first} .. {last}",
                "sha256": sha256_file(path), "bytes": os.path.getsize(path),
                "fetched_at_utc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                "note": note,
            })
    payload = {
        "generated_at_utc": datetime.now(timezone.utc).isoformat(),
        "manifest_builder": "SRC/data/build_manifest.py",
        "hash_algorithm": "sha256",
        "datasets": datasets,
    }
    with open(os.path.join(SNAP, "stage1_data_snapshot_manifest.json"), "w", encoding="utf-8") as fh:
        json.dump(payload, fh, indent=2, ensure_ascii=False)
    with open(os.path.join(SNAP, "stage1_data_snapshot_manifest.csv"), "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=["source", "dataset", "role", "relative_path", "rows",
                                           "coverage", "sha256", "bytes", "fetched_at_utc", "note"])
        w.writeheader()
        for d in datasets:
            w.writerow(d)
    for d in datasets:
        print(d["dataset"], d["rows"], d["coverage"], d["sha256"][:12], flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
