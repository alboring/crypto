"""
CryptoRadar 2.0 - Stage 1: raw data acquisition (v2).

Stdlib only (urllib/csv/hashlib/zipfile) so acquisition never depends on the
scientific stack.  Every payload is written to DATA/raw/<source>/ and registered
in DATA/snapshot_manifest/ with a SHA-256 content hash.

Sources actually reachable from this host (see DATA/environment_manifest.md):
  * data-api.binance.vision   -> spot klines (daily + weekly)   [PRIMARY PRICE]
  * data.binance.vision        -> monthly USD-M funding archives [PRIMARY FUNDING]
  * api.gateio.ws              -> spot klines + settled funding [CROSS-CHECK / TAIL]
  * api.alternative.me         -> Fear & Greed index
  * www.okx.com                -> UNREACHABLE (original app source) -> documented deviation

Point-in-time discipline (master task book sec. 4.2):
  * Binance daily kline: open 00:00:00 UTC of day D, close 23:59:59.999 UTC of D.
    A daily bar is only observable after its close.
  * Binance weekly kline: opens Monday 00:00:00 UTC, closes Sunday 23:59:59.999 UTC.
    Only fully closed weekly bars may enter features.
  * Binance funding rows are SETTLED rates stamped with calc_time; a row is
    observable from calc_time onward.  The live app shows OKX *predicted* rates -
    the research uses settled-as-of values and says so explicitly.
  * Fear & Greed rows are stamped with the UTC day they describe.

Run:  python SRC/data/fetch_market.py
"""
from __future__ import annotations

import csv
import hashlib
import io
import json
import os
import ssl
import sys
import time
import urllib.error
import urllib.request
import zipfile
from datetime import datetime, timedelta, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
RAW = os.path.join(ROOT, "DATA", "raw")
SNAP = os.path.join(ROOT, "DATA", "snapshot_manifest")
LOGS = os.path.join(ROOT, "EXPERIMENTS", "logs")

SYMBOLS = ["BTC", "ETH", "SOL"]
BINANCE_PAIR = {s: f"{s}USDT" for s in SYMBOLS}
GATE_PAIR = {s: f"{s}_USDT" for s in SYMBOLS}

WARMUP_START = "2020-09-01"      # warm-up buffer (200d SMA + weekly RSI)
RESEARCH_START = "2021-12-01"    # 5-year target research window
FUNDING_MONTH_START = "2020-09"

BINANCE_API = "https://data-api.binance.vision"
BINANCE_BULK = "https://data.binance.vision"
GATE_API = "https://api.gateio.ws"
FNG_URL = "https://api.alternative.me/fng/?limit=0&format=json"

TIMEOUT = 60
UA = "CryptoRadar2.0-Research/1.0 (local quantitative research)"
GATE_WINDOW_SECONDS = 29 * 86400  # Gate.io rejects windows > 30 days

_ssl_ctx = ssl.create_default_context()


def now_utc():
    return datetime.now(timezone.utc)


def iso(dt):
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def to_ms(dt):
    return int(dt.timestamp() * 1000)


def parse_date(s):
    return datetime.strptime(s, "%Y-%m-%d").replace(tzinfo=timezone.utc)


def log(msg):
    line = f"[{iso(now_utc())}] {msg}"
    print(line, flush=True)
    os.makedirs(LOGS, exist_ok=True)
    with open(os.path.join(LOGS, "01_data_acquisition.log"), "a", encoding="utf-8") as fh:
        fh.write(line + "\n")


def http_get(url, retries=4, expect="json"):
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=TIMEOUT, context=_ssl_ctx) as resp:
                blob = resp.read()
            if expect == "json":
                return blob.decode("utf-8")
            return blob
        except urllib.error.HTTPError as exc:
            if exc.code == 404:
                raise
            last = exc
            log(f"WARN  http_get HTTP {exc.code} attempt={attempt + 1}/{retries} url={url}")
            time.sleep(1.5 * (attempt + 1))
        except Exception as exc:  # noqa: BLE001
            last = exc
            log(f"WARN  http_get failed ({exc}) attempt={attempt + 1}/{retries} url={url}")
            time.sleep(1.5 * (attempt + 1))
    raise RuntimeError(f"GET failed after {retries} attempts: {url} -> {last}")


def sha256_file(path):
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def month_range(start_yyyymm, end_yyyymm):
    y, m = int(start_yyyymm[:4]), int(start_yyyymm[5:7])
    ey, em = int(end_yyyymm[:4]), int(end_yyyymm[5:7])
    out = []
    while (y, m) <= (ey, em):
        out.append(f"{y:04d}-{m:02d}")
        m += 1
        if m == 13:
            y, m = y + 1, 1
    return out


# --------------------------------------------------------------------------------------
# Binance spot klines
# --------------------------------------------------------------------------------------
def fetch_binance_klines(symbol, interval, start_ms, end_ms):
    rows = []
    cursor = start_ms
    while cursor < end_ms:
        url = (f"{BINANCE_API}/api/v3/klines?symbol={symbol}&interval={interval}"
               f"&startTime={cursor}&endTime={end_ms}&limit=1000")
        payload = json.loads(http_get(url))
        if not payload:
            break
        rows.extend(payload)
        cursor = int(payload[-1][0]) + 1
        time.sleep(0.25)
    uniq = {}
    for r in rows:
        uniq[int(r[0])] = r
    return [uniq[k] for k in sorted(uniq)]


def write_binance_csv(path, rows):
    with open(path, "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["open_time_ms", "open_time_utc", "open", "high", "low", "close", "volume",
                    "close_time_ms", "close_time_utc", "quote_volume", "trades",
                    "taker_buy_base", "taker_buy_quote"])
        for r in rows:
            ot, ct = int(r[0]), int(r[6])
            w.writerow([ot, iso(datetime.fromtimestamp(ot / 1000, timezone.utc)),
                        r[1], r[2], r[3], r[4], r[5], ct,
                        iso(datetime.fromtimestamp(ct / 1000, timezone.utc)),
                        r[7], r[8], r[9], r[10]])


# --------------------------------------------------------------------------------------
# Binance USD-M settled funding rate (monthly bulk archives)
# --------------------------------------------------------------------------------------
def fetch_binance_monthly_funding(symbol, months):
    rows = []
    missing = []
    for ym in months:
        url = (f"{BINANCE_BULK}/data/futures/um/monthly/fundingRate/{symbol}/"
               f"{symbol}-fundingRate-{ym}.zip")
        try:
            blob = http_get(url, retries=3, expect="bin")
        except urllib.error.HTTPError as exc:
            if exc.code == 404:
                missing.append(ym)
                continue
            raise
        try:
            with zipfile.ZipFile(io.BytesIO(blob)) as zf:
                name = zf.namelist()[0]
                text = zf.read(name).decode("utf-8")
        except Exception as exc:  # noqa: BLE001
            log(f"WARN  cannot read zip {ym} for {symbol}: {exc}")
            missing.append(ym)
            continue
        reader = csv.DictReader(io.StringIO(text))
        for rec in reader:
            t_raw = rec.get("calc_time") or rec.get("funding_time") or rec.get("timestamp")
            rate = rec.get("last_funding_rate")
            if rate in (None, ""):
                rate = rec.get("funding_rate")
            if t_raw in (None, "") or rate in (None, ""):
                continue
            rows.append({"t": int(t_raw), "r": float(rate), "src": "binance_bulk"})
        time.sleep(0.2)
    uniq = {}
    for r in rows:
        uniq[int(r["t"])] = r
    return [uniq[k] for k in sorted(uniq)], missing


# --------------------------------------------------------------------------------------
# Gate.io (cross-check price source + settled funding tail)
# --------------------------------------------------------------------------------------
def fetch_gate_funding(contract, start_s, end_s):
    out = []
    cur_from = start_s
    while cur_from <= end_s:
        cur_to = min(cur_from + GATE_WINDOW_SECONDS, end_s)
        url = (f"{GATE_API}/api/v4/futures/usdt/funding_rate?contract={contract}"
               f"&from={cur_from}&to={cur_to}&limit=1000")
        try:
            payload = json.loads(http_get(url))
        except Exception as exc:  # noqa: BLE001
            log(f"WARN  gate funding window {contract} {cur_from}-{cur_to} failed: {exc}")
            break
        if not payload:
            break
        for item in payload:
            out.append({"t": int(item["t"]), "r": float(item["r"]), "src": "gateio_rest"})
        cur_from = cur_to + 1
        time.sleep(0.3)
    uniq = {}
    for r in out:
        uniq[int(r["t"])] = r
    return [uniq[k] for k in sorted(uniq)]


def fetch_gate_spot_klines(pair, interval, start_s, end_s):
    rows = []
    cur_from = start_s
    while cur_from <= end_s:
        cur_to = min(cur_from + GATE_WINDOW_SECONDS, end_s)
        url = (f"{GATE_API}/api/v4/spot/candlesticks?currency_pair={pair}&interval={interval}"
               f"&from={cur_from}&to={cur_to}&limit=1000")
        try:
            payload = json.loads(http_get(url))
        except Exception as exc:  # noqa: BLE001
            log(f"WARN  gate spot window {pair} {cur_from}-{cur_to} failed: {exc}")
            break
        if not payload:
            break
        rows.extend(payload)
        cur_from = cur_to + 1
        time.sleep(0.3)
    uniq = {}
    for r in rows:
        uniq[int(r[0])] = r
    return [uniq[k] for k in sorted(uniq)]


def write_gate_spot_csv(path, rows):
    with open(path, "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["open_time_s", "open_time_utc", "close", "high", "low", "open",
                    "base_volume", "is_closed"])
        for r in rows:
            w.writerow([r[0], iso(datetime.fromtimestamp(int(r[0]), timezone.utc)),
                        r[2], r[3], r[4], r[5], r[6], r[7]])


def write_funding_csv(path, rows):
    with open(path, "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["settle_time_ms", "settle_time_utc", "funding_rate", "funding_rate_pct", "source"])
        for r in rows:
            t = int(r["t"])
            w.writerow([t, iso(datetime.fromtimestamp(t / 1000, timezone.utc)),
                        repr(r["r"]), r["r"] * 100.0, r.get("src", "")])


def fetch_fng():
    payload = json.loads(http_get(FNG_URL))
    rows = []
    for item in payload.get("data", []):
        rows.append({"t": int(item["timestamp"]), "value": int(item["value"]),
                     "cls": item.get("value_classification", "")})
    rows.sort(key=lambda r: r["t"])
    return rows


def write_fng_csv(path, rows):
    with open(path, "w", newline="", encoding="utf-8") as fh:
        w = csv.writer(fh)
        w.writerow(["day_start_s", "day_start_utc", "fng_value", "fng_classification"])
        for r in rows:
            w.writerow([r["t"], iso(datetime.fromtimestamp(r["t"], timezone.utc)),
                        r["value"], r["cls"]])


# --------------------------------------------------------------------------------------
def main():
    os.makedirs(SNAP, exist_ok=True)
    started = now_utc()
    server = json.loads(http_get(f"{BINANCE_API}/api/v3/time"))
    server_dt = datetime.fromtimestamp(int(server["serverTime"]) / 1000, timezone.utc)
    log(f"server_time={iso(server_dt)}")

    today_utc = server_dt.replace(hour=0, minute=0, second=0, microsecond=0)
    last_complete_day = today_utc - timedelta(days=1)
    log(f"last_complete_daily_bar_day={last_complete_day.date()}")

    start_dt = parse_date(WARMUP_START)
    end_dt = last_complete_day.replace(hour=23, minute=59, second=59)
    manifest = []
    notes = []

    def register(source, name, path, rows, coverage, note):
        manifest.append({
            "source": source, "dataset": name,
            "relative_path": os.path.relpath(path, ROOT).replace("\\", "/"),
            "rows": rows, "coverage": coverage, "sha256": sha256_file(path),
            "bytes": os.path.getsize(path), "fetched_at_utc": iso(now_utc()), "note": note,
        })
        log(f"saved {name}: rows={rows} coverage={coverage}")

    # --- 1) Binance spot daily + weekly --------------------------------------------
    for sym in SYMBOLS:
        for interval, tag in (("1d", "daily"), ("1w", "weekly")):
            rows = fetch_binance_klines(BINANCE_PAIR[sym], interval, to_ms(start_dt), to_ms(end_dt))
            path = os.path.join(RAW, "binance", f"{BINANCE_PAIR[sym]}_{tag}.csv")
            write_binance_csv(path, rows)
            cov = (f"{iso(datetime.fromtimestamp(int(rows[0][0]) / 1000, timezone.utc))} .. "
                   f"{iso(datetime.fromtimestamp(int(rows[-1][0]) / 1000, timezone.utc))}") if rows else "EMPTY"
            register("binance_spot", f"{BINANCE_PAIR[sym]}_{tag}", path, len(rows), cov,
                     "spot klines; open_time=00:00:00UTC; bar observable only after close")

    # --- 2) Funding rate: Binance monthly bulk (primary) + Gate.io tail -------------
    tail_start = parse_date("2026-11-01").timestamp()
    for sym in SYMBOLS:
        months = month_range(FUNDING_MONTH_START, server_dt.strftime("%Y-%m"))
        bin_rows, missing = fetch_binance_monthly_funding(BINANCE_PAIR[sym], months)
        gate_rows = fetch_gate_funding(GATE_PAIR[sym], int(tail_start), int(end_dt.timestamp()))
        merged = {int(r["t"]): r for r in bin_rows}
        gate_map = {int(r["t"]): r for r in gate_rows}
        overlap = sorted(set(merged) & set(gate_map))
        for t in gate_map:
            if t not in merged:      # tail coverage beyond the last published month
                merged[t] = gate_map[t]
        rows = [merged[k] for k in sorted(merged)]
        path = os.path.join(RAW, "binance", f"{BINANCE_PAIR[sym]}_funding_rate.csv")
        write_funding_csv(path, rows)
        cov = (f"{iso(datetime.fromtimestamp(rows[0]['t'] / 1000, timezone.utc))} .. "
               f"{iso(datetime.fromtimestamp(rows[-1]['t'] / 1000, timezone.utc))}") if rows else "EMPTY"
        note = ("SETTLED funding rate. Primary: Binance USD-M monthly bulk archives "
                f"({FUNDING_MONTH_START}..{months[-1]}, missing months={missing or 'none'}). "
                f"Gate.io REST fills the tail after the last published Binance month; "
                f"cross-source overlap rows={len(overlap)}.")
        register("binance_perpetual+gateio_perpetual", f"{BINANCE_PAIR[sym]}_funding_rate",
                 path, len(rows), cov, note)
        if overlap:
            a = [merged[t]["r"] for t in overlap]
            b = [gate_map[t]["r"] for t in overlap]
            mae = sum(abs(x - y) for x, y in zip(a, b)) / len(overlap)
            notes.append({"symbol": sym, "overlap_rows": len(overlap),
                          "overlap_from": iso(datetime.fromtimestamp(overlap[0] / 1000, timezone.utc)),
                          "mean_abs_diff_bps": round(mae * 10000, 3)})
            log(f"funding cross-check {sym}: overlap={len(overlap)} mean|diff|={mae * 10000:.3f}bps")

    # --- 3) Gate.io spot daily (independent price source) ---------------------------
    for sym in SYMBOLS:
        rows = fetch_gate_spot_klines(GATE_PAIR[sym], "1d", int(start_dt.timestamp()),
                                       int(end_dt.timestamp()))
        path = os.path.join(RAW, "gateio", f"{GATE_PAIR[sym]}_spot_daily.csv")
        write_gate_spot_csv(path, rows)
        cov = (f"{iso(datetime.fromtimestamp(int(rows[0][0]), timezone.utc))} .. "
               f"{iso(datetime.fromtimestamp(int(rows[-1][0]), timezone.utc))}") if rows else "EMPTY"
        register("gateio_spot", f"{GATE_PAIR[sym]}_spot_daily", path, len(rows), cov,
                 "independent spot price source; used only for cross-source consistency audit")

    # --- 4) Fear & Greed ------------------------------------------------------------
    rows = fetch_fng()
    path = os.path.join(RAW, "alternative_me", "fear_greed_daily.csv")
    write_fng_csv(path, rows)
    cov = (f"{iso(datetime.fromtimestamp(rows[0]['t'], timezone.utc))} .. "
           f"{iso(datetime.fromtimestamp(rows[-1]['t'], timezone.utc))}") if rows else "EMPTY"
    register("alternative_me", "fear_greed_daily", path, len(rows), cov,
             "daily F&G index; value published for the UTC day it is stamped with")

    manifest_path = os.path.join(SNAP, "stage1_data_snapshot_manifest.json")
    with open(manifest_path, "w", encoding="utf-8") as fh:
        json.dump({"generated_at_utc": iso(started), "server_time_utc": iso(server_dt),
                   "last_complete_daily_bar": last_complete_day.date().isoformat(),
                   "warmup_start": WARMUP_START, "research_start": RESEARCH_START,
                   "funding_source_switch_note":
                       "Binance bulk archives until the last published month; Gate.io settled "
                       "rates for the remaining tail days (source column marks every row).",
                   "funding_cross_source_notes": notes,
                   "datasets": manifest}, fh, indent=2, ensure_ascii=False)
    csv_path = os.path.join(SNAP, "stage1_data_snapshot_manifest.csv")
    with open(csv_path, "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=["source", "dataset", "relative_path", "rows", "coverage",
                                           "sha256", "bytes", "fetched_at_utc", "note"])
        w.writeheader()
        for m in manifest:
            w.writerow(m)
    log(f"manifest written: {manifest_path}")
    log(f"DONE datasets={len(manifest)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
