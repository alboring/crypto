"""Stage 1 helper: fetch the full Alternative.me Fear and Greed history."""
from __future__ import annotations

import csv
import hashlib
import json
import os
import ssl
import sys
import time
import urllib.request
from datetime import datetime, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RAW = os.path.join(ROOT, "DATA", "raw", "alternative_me")
SNAP = os.path.join(ROOT, "DATA", "snapshot_manifest")
URL = "https://api.alternative.me/fng/?limit=0&format=json"
_ctx = ssl.create_default_context()


def now_utc():
    return datetime.now(timezone.utc)


def iso(dt):
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    os.makedirs(RAW, exist_ok=True)
    payload = None
    for attempt in range(4):
        try:
            req = urllib.request.Request(URL, headers={"User-Agent": "CryptoRadar2.0-Research/1.0"})
            with urllib.request.urlopen(req, timeout=30, context=_ctx) as resp:
                payload = json.loads(resp.read().decode("utf-8"))
            break
        except Exception as exc:
            print("retry", attempt, exc, flush=True)
            time.sleep(2 ** attempt)
    if payload is None:
        print("FAILED to fetch FNG", flush=True)
        return 1
    rows = []
    for item in payload.get("data", []):
        rows.append({"t": int(item["timestamp"]), "value": int(item["value"]),
                     "cls": item.get("value_classification", "")})
    rows.sort(key=lambda r: r["t"])
    path = os.path.join(RAW, "fear_greed_daily.csv")
    with open(path, "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["day_start_s", "day_start_utc", "fng_value", "fng_classification"])
        for r in rows:
            w.writerow([r["t"], iso(datetime.fromtimestamp(r["t"], timezone.utc)), r["value"], r["cls"]])
    cov = iso(datetime.fromtimestamp(rows[0]["t"], timezone.utc)) + " .. " + \
        iso(datetime.fromtimestamp(rows[-1]["t"], timezone.utc))
    print("fng rows", len(rows), "coverage", cov, flush=True)

    manifest_path = os.path.join(SNAP, "stage1_data_snapshot_manifest.json")
    with open(manifest_path, "r", encoding="utf-8") as fh:
        snap = json.load(fh)
    entry = {"source": "alternative_me", "dataset": "fear_greed_daily",
             "relative_path": os.path.relpath(path, ROOT).replace("\\", "/"),
             "rows": len(rows), "coverage": cov, "sha256": sha256_file(path),
             "bytes": os.path.getsize(path), "fetched_at_utc": iso(now_utc()),
             "note": "daily F&G index; value published for the UTC day it is stamped with"}
    snap["datasets"] = [d for d in snap["datasets"] if d["dataset"] != "fear_greed_daily"]
    snap["datasets"].append(entry)
    with open(manifest_path, "w", encoding="utf-8") as fh:
        json.dump(snap, fh, indent=2, ensure_ascii=False)
    csv_path = os.path.join(SNAP, "stage1_data_snapshot_manifest.csv")
    with open(csv_path, "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=["source", "dataset", "relative_path", "rows", "coverage",
                                           "sha256", "bytes", "fetched_at_utc", "note"])
        w.writeheader()
        for d in snap["datasets"]:
            w.writerow(d)
    print("manifest updated", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
