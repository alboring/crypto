"""Amendment A-13 - Stage 2: read-only data availability probe for orthogonal factors.

Scope
-----
This module ONLY fetches, aligns, audits and judges candidate factor data.
It never writes a model, never changes a configuration, never touches an
existing artifact. New files land in EXPERIMENTS/results/run4/probe/ only.

Factors under test
------------------
  basis_3m_annualized      3-month annualized basis / term structure (TARGET)
  stablecoin_lending_rate  USDT/USD lending or yield rate (TARGET)
  btc_dominance            BTC market share + ETH/SOL rotation (TARGET)
  onchain_regime_macro     Puell Multiple, MVRV (TARGET, regime-only use)

Judgement (A-13 S1..S5)
-----------------------
  S1 history span      S2 as-of / no backfill      S3 low collinearity
  S4 free & reproducible                             S5 symbol symmetry
A factor is PASS only when every gate passes AND its role is TARGET. PROXY
factors are reported but never admitted unless the owner names them.
"""
from __future__ import annotations

import hashlib
import io
import json
import os
import sys
import threading
import time
import zipfile
from concurrent.futures import ThreadPoolExecutor, as_completed

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import RESULTS, ensure_dir  # noqa: E402
from pipeline.pipeline_common import build_all, load_config, split_masks  # noqa: E402

ROOT = os.path.abspath(os.path.join(SRC_ROOT, ".."))
OUT = os.path.join(RESULTS, "run4", "probe")
REPORT = os.path.join(ROOT, "REPORTS", "audit", "orthogonal_factor_probe.md")

HTTP_TIMEOUT = 20
MAX_WORKERS = 8
COLLINEARITY_LIMIT = 0.70
MIN_COVERAGE_IN_SPAN = 0.95
MIN_SPAN_YEARS = 5.0
TARGET_START = {"BTC": "2017-08-17", "ETH": "2017-08-17", "SOL": "2020-08-11"}
FUNDING_MONTHS = ["%04d-%02d" % (y, m) for y in range(2020, 2027) for m in range(1, 13)
                  if (y, m) <= (2026, 12)]
DIMS = ["mayer_multiple", "rsi_daily14", "rsi_weekly14"]


PROXY_URL = os.environ.get("CRYPTO_RADAR_PROXY", "")
_PROXY_STATE = {"checked": False, "opener": None, "url": None}
_PROXY_LOCK = threading.Lock()


def _proxy_opener():
    """Use the local Clash/VPN proxy when one is configured or auto-detected.

    The proxy only changes the network path; it does not change the data source,
    its as-of properties or its revision risk. Whether it was used is recorded in
    the probe output so the evidence stays honest.
    """
    if _PROXY_STATE["checked"]:
        return _PROXY_STATE["opener"]
    with _PROXY_LOCK:
        if _PROXY_STATE["checked"]:
            return _PROXY_STATE["opener"]
        import urllib.request
        candidates = [PROXY_URL] if PROXY_URL else []
        candidates += ["http://127.0.0.1:7897", "http://127.0.0.1:7890"]
        chosen = None
        for proxy in candidates:
            if not proxy:
                continue
            opener = urllib.request.build_opener(
                urllib.request.ProxyHandler({"http": proxy, "https": proxy}))
            try:
                req = urllib.request.Request("https://api.coinpaprika.com/v1/ping",
                                             headers={"User-Agent": "CryptoRadar-probe/1.0"})
                opener.open(req, timeout=8).read(32)
                chosen = (opener, proxy)
                break
            except Exception:  # noqa: BLE001
                continue
        if chosen is None:
            _PROXY_STATE["opener"] = urllib.request.build_opener()
            _PROXY_STATE["url"] = None
        else:
            _PROXY_STATE["opener"], _PROXY_STATE["url"] = chosen
        # only mark as initialised once the opener is in place (thread safety)
        _PROXY_STATE["checked"] = True
        return _PROXY_STATE["opener"]


def http_get(url, binary=False, timeout=HTTP_TIMEOUT, retries=2):
    """Bounded GET. Retries transient failures (timeout / TLS / 5xx), never 4xx."""
    import urllib.error
    import urllib.request
    last = None
    for attempt in range(retries + 1):
        t0 = time.time()
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "CryptoRadar-probe/1.0"})
            with _proxy_opener().open(req, timeout=timeout) as resp:
                payload = resp.read()
                code = resp.status
            return {"url": url, "status": "OK", "http": code,
                    "seconds": round(time.time() - t0, 2),
                    "sha256": hashlib.sha256(payload).hexdigest(),
                    "bytes": len(payload),
                    "payload": payload if binary else payload.decode("utf-8", "replace")}
        except urllib.error.HTTPError as exc:
            last = {"url": url, "status": "FAIL", "http": exc.code,
                    "seconds": round(time.time() - t0, 2),
                    "error": "HTTPError: %s" % str(exc)[:140]}
            if exc.code < 500:      # 4xx is permanent for this probe
                return last
        except Exception as exc:  # noqa: BLE001
            last = {"url": url, "status": "FAIL", "http": None,
                    "seconds": round(time.time() - t0, 2),
                    "error": "%s: %s" % (type(exc).__name__, str(exc)[:160])}
        if attempt < retries:
            time.sleep(3.0)
    return last


SOURCE_REGISTRY = [
    {"id": "binance_vision_cm_delivery_futures", "factor": "basis_3m_annualized",
     "role": "TARGET", "auth": "none", "evidence": "ARCHIVE_IMMUTABLE",
     "revision_risk": "LOW",
     "probe_url": ("https://data.binance.vision/data/futures/cm/daily/klines/"
                   "BTCUSD_240628/BTCUSD_240628-1d-2024-06-28.zip"),
     "url_template": ("https://data.binance.vision/data/futures/cm/daily/klines/"
                      "{contract}/{contract}-1d-{date}.zip"),
     "note": "交割合约（季度）结算价 -> 3M 真实基差。本机需先确认归档路径是否仍存在。"},
    {"id": "binance_vision_um_funding_rate", "factor": "basis_3m_annualized",
     "role": "PROXY", "auth": "none", "evidence": "ARCHIVE_IMMUTABLE",
     "revision_risk": "LOW",
     "probe_url": ("https://data.binance.vision/data/futures/um/monthly/fundingRate/"
                   "BTCUSDT/BTCUSDT-fundingRate-2024-01.zip"),
     "url_template": ("https://data.binance.vision/data/futures/um/monthly/fundingRate/"
                      "{sym}/{sym}-fundingRate-{ym}.zip"),
     "note": "归档 zip 不可变，但只含永续 8h 资金费率，不是 3M 交割基差；"
             "项目数据层已用同一归档（research_config.funding_source_primary），"
             "因子池已含 funding_rate / funding_z_90d -> 不是新增信息。"},
    {"id": "gateio_futures_funding_rate", "factor": "basis_3m_annualized",
     "role": "PROXY", "auth": "none", "evidence": "PUBLISH_TIMESTAMP",
     "revision_risk": "LOW",
     "probe_url": ("https://api.gateio.ws/api/v4/futures/usdt/funding_rate"
                   "?contract=BTC_USDT&limit=10"),
     "url_template": ("https://api.gateio.ws/api/v4/futures/usdt/funding_rate"
                      "?contract={sym}_USDT&limit=1000&to={to}"),
     "note": "永续资金费率历史（结算值），同样不是 3M 基差；用作交叉校验。"},
    {"id": "deribit_dated_futures", "factor": "basis_3m_annualized",
     "role": "TARGET", "auth": "none", "evidence": "PUBLISH_TIMESTAMP",
     "revision_risk": "LOW",
     "probe_url": ("https://www.deribit.com/api/v2/public/get_instruments"
                   "?currency=BTC&kind=future&expired=true"),
     "url_template": ("https://www.deribit.com/api/v2/public/get_instruments"
                      "?currency={sym}&kind=future&expired=true"),
     "note": "交割合约（季度）结算/收盘价 -> 真实 3M 年化基差；仅 BTC/ETH，无 SOL。"},
    {"id": "okx_public_futures", "factor": "basis_3m_annualized",
     "role": "TARGET", "auth": "none", "evidence": "PUBLISH_TIMESTAMP",
     "revision_risk": "LOW",
     "probe_url": "https://www.okx.com/api/v5/public/instruments?instType=FUTURES",
     "url_template": "https://www.okx.com/api/v5/public/instruments?instType=FUTURES",
     "note": "OKX 交割合约清单（需含 Dated 类）。"},
    {"id": "aave_lending_rates", "factor": "stablecoin_lending_rate",
     "role": "TARGET", "auth": "none", "evidence": "PUBLISH_TIMESTAMP",
     "revision_risk": "MEDIUM",
     "probe_url": "https://aave-api-v2.aave.com/data/lending-pools/",
     "url_template": "https://aave-api-v2.aave.com/data/lending-pools/",
     "note": "Aave 公开池子当前利率；需逐日历史与发布时戳才能过 S1/S2。"},
    {"id": "compound_rates_source", "factor": "stablecoin_lending_rate",
     "role": "TARGET", "auth": "none", "evidence": "PUBLISH_TIMESTAMP",
     "revision_risk": "MEDIUM",
     "probe_url": ("https://raw.githubusercontent.com/compound-finance/"
                   "compound-asset-ratios/master/README.md"),
     "url_template": ("https://raw.githubusercontent.com/compound-finance/"
                      "compound-asset-ratios/master/README.md"),
     "note": "Compound 历史利率（仓库/图节点），需证明逐日可得。"},
    {"id": "coingecko_global", "factor": "btc_dominance", "role": "TARGET",
     "auth": "none", "evidence": "PUBLISH_TIMESTAMP", "revision_risk": "LOW",
     "probe_url": "https://api.coingecko.com/api/v3/global",
     "url_template": "https://api.coingecko.com/api/v3/global",
     "note": "全球市值 -> BTC 占比（需 ETH/SOL 各自市值可按 UTC 日对齐）。"},
    {"id": "coinpaprika_global", "factor": "btc_dominance", "role": "TARGET",
     "auth": "none", "evidence": "PUBLISH_TIMESTAMP", "revision_risk": "LOW",
     "probe_url": "https://api.coinpaprika.com/v1/global",
     "url_template": "https://api.coinpaprika.com/v1/global",
     "note": "同上，替代源。"},
    {"id": "coinmetrics_community", "factor": "btc_dominance", "role": "TARGET",
     "auth": "none (may require key)", "evidence": "PUBLISH_TIMESTAMP",
     "revision_risk": "LOW",
     "probe_url": ("https://community-api.coinmetrics.io/v4/timeseries/asset-metrics"
                   "?assets=btc&metrics=CapMrktCurUSD&frequency=1d&page_size=1"),
     "url_template": ("https://community-api.coinmetrics.io/v4/timeseries/asset-metrics"
                      "?assets=btc&metrics=CapMrktCurUSD&frequency=1d&page_size=1"),
     "note": "市值 CapMrktCurUSD；本机实测 403（需密钥或封禁）。"},
    {"id": "blockchain_info_market_cap", "factor": "btc_dominance",
     "role": "PARTIAL", "auth": "none", "evidence": "PUBLISH_TIMESTAMP",
     "revision_risk": "LOW",
     "probe_url": ("https://api.blockchain.info/charts/market-cap"
                   "?timespan=5years&format=json&sampled=false"),
     "url_template": ("https://api.blockchain.info/charts/market-cap"
                      "?timespan=5years&format=json&sampled=false"),
     "note": "仅 BTC 市值；缺 ETH/SOL 市值 -> 分母缺失，禁止用价格占比冒充。"},
    {"id": "coinmetrics_puell_mvrv", "factor": "onchain_regime_macro",
     "role": "TARGET", "auth": "none (may require key)",
     "evidence": "PUBLISH_TIMESTAMP", "revision_risk": "HIGH",
     "probe_url": ("https://community-api.coinmetrics.io/v4/timeseries/asset-metrics"
                   "?assets=btc&metrics=AdrActCnt,TxTfrValAdjUSD,CapMrktCurUSD"
                   "&frequency=1d&page_size=1"),
     "url_template": ("https://community-api.coinmetrics.io/v4/timeseries/asset-metrics"
                      "?assets=btc&metrics=AdrActCnt,TxTfrValAdjUSD,CapMrktCurUSD"
                      "&frequency=1d&page_size=1"),
     "note": "Puell 需日活跃地址+转账价值+市值；MVRV 需已实现市值。"
             "链上活跃地址存在事后实体聚类修订风险（与 A-13 S2 直接冲突）。"},
    {"id": "blockchain_info_btc_charts", "factor": "onchain_regime_macro",
     "role": "PARTIAL", "auth": "none", "evidence": "PUBLISH_TIMESTAMP",
     "revision_risk": "HIGH",
     "probe_url": ("https://api.blockchain.info/charts/market-cap"
                   "?timespan=5years&format=json&sampled=false"),
     "url_template": ("https://api.blockchain.info/charts/{chart}"
                      "?timespan=5years&format=json&sampled=false"),
     "note": "仅 BTC：market-cap / transaction-fees-usd -> Puell 近似；ETH/SOL 无源。"},
]


# ------------------------------------------------------------------- fetchers
def fetch_binance_vision_funding(symbol, months):
    """Monthly funding-rate archives -> daily annualized funding rate (APR %, 30d mean)."""
    rows, errors = [], []
    for ym in months:
        archive_symbol = symbol + "USDT"   # the archive uses USDT pairs
        url = ("https://data.binance.vision/data/futures/um/monthly/fundingRate/"
               "%s/%s-fundingRate-%s.zip" % (archive_symbol, archive_symbol, ym))
        res = http_get(url, binary=True)
        if res["status"] != "OK":
            errors.append({"month": ym, "error": res.get("error")})
            continue
        try:
            with zipfile.ZipFile(io.BytesIO(res["payload"])) as zf:
                raw = zf.read(zf.namelist()[0]).decode("utf-8", "replace")
            frame = pd.read_csv(io.StringIO(raw), header=None)
            if frame.shape[1] < 3:
                continue
            # the archive CSV carries a header row; keep it only if it is a header
            first = str(frame.iloc[0, 0]).strip()
            if not first.lstrip("-").replace(".", "", 1).isdigit():
                frame = frame.iloc[1:].reset_index(drop=True)
            out = pd.DataFrame({
                "ts_ms": pd.to_numeric(frame.iloc[:, 0], errors="coerce"),
                "interval_h": pd.to_numeric(frame.iloc[:, 1], errors="coerce"),
                "rate": pd.to_numeric(frame.iloc[:, 2], errors="coerce"),
            }).dropna()
            out = out[out["ts_ms"] > 0]
            out["date"] = pd.to_datetime(out["ts_ms"], unit="ms", utc=True).dt.date.astype(str)
            # normalise every settlement to a daily rate (intervals differ 4h/8h)
            out["daily_rate"] = out["rate"] * (24.0 / out["interval_h"].replace(0, np.nan))
            rows.append(out[["date", "daily_rate"]])
        except Exception as exc:  # noqa: BLE001
            errors.append({"month": ym, "error": "%s: %s" % (type(exc).__name__, str(exc)[:120])})
    if not rows:
        return pd.DataFrame(columns=["date", "value"]), errors
    allrows = pd.concat(rows, ignore_index=True)
    daily = allrows.groupby("date", as_index=False)["daily_rate"].sum()
    daily["value"] = daily["daily_rate"].rolling(30, min_periods=10).mean() * 365.0 * 100.0
    return daily[["date", "value"]].dropna(), errors


def fetch_gateio_funding(symbol, pages=20):
    """Gate.io settled funding-rate history -> daily annualized funding rate (APR %)."""
    rows, errors = [], []
    to_ts = int(time.time())
    for _ in range(pages):
        url = ("https://api.gateio.ws/api/v4/futures/usdt/funding_rate"
               "?contract=%s_USDT&limit=1000&to=%d" % (symbol, to_ts))
        res = http_get(url)
        if res["status"] != "OK":
            errors.append({"error": res.get("error")})
            break
        try:
            payload = json.loads(res["payload"])
        except Exception as exc:  # noqa: BLE001
            errors.append({"error": str(exc)[:120]})
            break
        if not payload:
            break
        frame = pd.DataFrame(payload)
        frame["t"] = pd.to_numeric(frame["t"], errors="coerce")
        frame["r"] = pd.to_numeric(frame["r"], errors="coerce")
        frame = frame.dropna(subset=["t", "r"])
        rows.append(frame[["t", "r"]])
        to_ts = int(frame["t"].min()) - 1
        if to_ts < 1400000000:
            break
    if not rows:
        return pd.DataFrame(columns=["date", "value"]), errors
    out = pd.concat(rows, ignore_index=True)
    out["date"] = pd.to_datetime(out["t"], unit="s", utc=True).dt.date.astype(str)
    out["rate"] = out["r"] * 3.0
    daily = out.groupby("date", as_index=False)["rate"].sum()
    daily["value"] = daily["rate"].rolling(30, min_periods=10).mean() * 365.0 * 100.0
    return daily[["date", "value"]].dropna().sort_values("date"), errors


def probe_source(source):
    # one bounded attempt: the probe must not spend its budget on retries
    res = http_get(source["probe_url"], retries=0)
    return {
        "source_id": source["id"], "factor": source["factor"], "role": source["role"],
        "probe_url": source["probe_url"], "result": res["status"],
        "http_status": res.get("http"), "error": res.get("error"),
        "bytes": res.get("bytes"), "sha256": res.get("sha256"),
        "auth": source["auth"], "asof_evidence": source["evidence"],
        "revision_risk": source["revision_risk"], "note": source["note"],
        "probed_at_utc": pd.Timestamp.utcnow().isoformat(),
    }


def cached_series(source_id, symbol):
    """Reuse a previously fetched series so re-probing does not re-download."""
    path = os.path.join(OUT, "coverage_%s_%s.csv" % (source_id, symbol))
    if not os.path.exists(path):
        return None
    try:
        frame = pd.read_csv(path)
    except Exception:  # noqa: BLE001
        return None
    if "date" not in frame.columns or "value" not in frame.columns or len(frame) == 0:
        return None
    return frame[["date", "value"]]


def fetch_coinmetrics_market_cap(assets, metric="CapMrktCurUSD", page=10000):
    """Daily market cap per asset from the CoinMetrics community API (paginated)."""
    rows, errors = [], []
    for asset in assets:
        url = ("https://community-api.coinmetrics.io/v4/timeseries/asset-metrics"
               "?assets=%s&metrics=%s&frequency=1d&page_size=%d" % (asset, metric, page))
        res = http_get(url)
        if res["status"] != "OK":
            errors.append({"asset": asset, "error": res.get("error")})
            continue
        try:
            payload = json.loads(res["payload"])
        except Exception as exc:  # noqa: BLE001
            errors.append({"asset": asset, "error": str(exc)[:140]})
            continue
        data = payload.get("data") or []
        if not data:
            errors.append({"asset": asset, "error": "empty payload"})
            continue
        frame = pd.DataFrame(data)
        frame["time"] = pd.to_datetime(frame["time"], unit="s", utc=True, errors="coerce")
        frame["value"] = pd.to_numeric(frame[metric], errors="coerce")
        frame = frame.dropna(subset=["time", "value"])
        frame["date"] = frame["time"].dt.date.astype(str)
        rows.append(frame[["date", "value"]].sort_values("date"))
    if not rows:
        return pd.DataFrame(columns=["date", "value"]), errors
    return pd.concat(rows, ignore_index=True), errors


def fetch_coinmetrics_asset_metrics(asset, metrics, page=10000, max_pages=1):
    """Daily asset metrics from the CoinMetrics community API (paginated)."""
    rows, errors = [], []
    for _ in range(max_pages):
        url = ("https://community-api.coinmetrics.io/v4/timeseries/asset-metrics"
               "?assets=%s&metrics=%s&frequency=1d&page_size=%d" % (asset, ",".join(metrics), page))
        res = http_get(url, retries=0)
        if res["status"] != "OK":
            errors.append({"asset": asset, "error": res.get("error")})
            break
        try:
            payload = json.loads(res["payload"])
        except Exception as exc:  # noqa: BLE001
            errors.append({"asset": asset, "error": str(exc)[:140]})
            break
        data = payload.get("data") or []
        if not data:
            break
        frame = pd.DataFrame(data)
        frame["time"] = pd.to_datetime(frame["time"], unit="s", utc=True, errors="coerce")
        frame["date"] = frame["time"].dt.date.astype(str)
        keep = ["date"]
        for metric in metrics:
            frame[metric] = pd.to_numeric(frame.get(metric), errors="coerce")
            keep.append(metric)
        rows.append(frame[keep])
        next_page = payload.get("next_page_url")
        if not next_page:
            break
    if not rows:
        return pd.DataFrame(columns=["date"] + list(metrics)), errors
    out = pd.concat(rows, ignore_index=True)
    return out.sort_values("date").drop_duplicates(subset=["date"]), errors


def fetch_deribit_futures_curve(symbol, spot_close, workers=6):
    """3-month annualized basis from Deribit DATED futures (real term structure).

    For every calendar day we pick the dated future whose expiry is closest to
    (day + 90d) and annualize (F/S - 1) by 365 / days_to_expiry. Spot is the
    project's own daily close (same price source as the research pipeline).
    """
    import concurrent.futures as cf
    currency = symbol.upper()
    listing = http_get("https://www.deribit.com/api/v2/public/get_instruments"
                        "?currency=%s&kind=future&expired=true" % currency, retries=0)
    if listing["status"] != "OK":
        return pd.DataFrame(columns=["date", "value"]), [{"error": listing.get("error")}]
    try:
        instruments = (json.loads(listing["payload"]).get("result") or [])
    except Exception as exc:  # noqa: BLE001
        return pd.DataFrame(columns=["date", "value"]), [{"error": str(exc)[:120]}]
    now_ms = int(time.time() * 1000)
    dated = []
    for inst in instruments:
        name = inst.get("instrument_name") or ""
        expiry = inst.get("expiration_timestamp")
        if not expiry or expiry >= now_ms:
            continue
        if name.count("-") < 1 or name.startswith(currency + "-PERP"):
            continue
        dated.append((name, int(expiry)))
    dated.sort(key=lambda x: x[1])
    if not dated:
        return pd.DataFrame(columns=["date", "value"]), [{"error": "no dated futures listed"}]

    def _one(item):
        name, expiry = item
        res = http_get("https://www.deribit.com/api/v2/public/get_tradingview_chart_history"
                       "?instrument_name=%s&start_timestamp=0&end_timestamp=%d&resolution=1D"
                       % (name, now_ms))
        if res["status"] != "OK":
            return None
        try:
            payload = json.loads(res["payload"])
        except Exception:  # noqa: BLE001
            return None
        rows = payload.get("result") or []
        if not rows:
            return None
        frame = pd.DataFrame(rows)
        frame["ts"] = pd.to_numeric(frame["t"], errors="coerce")
        frame["close"] = pd.to_numeric(frame["close"], errors="coerce")
        frame = frame.dropna(subset=["ts", "close"])
        if len(frame) == 0:
            return None
        frame["date"] = pd.to_datetime(frame["ts"], unit="ms", utc=True).dt.date.astype(str)
        frame["expiry_ms"] = expiry
        return frame[["date", "close", "expiry_ms"]].drop_duplicates(subset=["date"])

    panels = []
    with cf.ThreadPoolExecutor(max_workers=workers) as pool:
        for result in pool.map(_one, dated):
            if result is not None and len(result):
                panels.append(result)
    if not panels:
        return pd.DataFrame(columns=["date", "value"]), [{"error": "no chart history"}]
    curve = pd.concat(panels, ignore_index=True).drop_duplicates(subset=["date"])
    curve["expiry_day"] = pd.to_datetime(curve["expiry_ms"], unit="ms", utc=True).dt.date.astype(str)
    curve = curve.sort_values(["date", "expiry_day"])
    spot = spot_close.copy()
    merged = curve.merge(spot, on="date", how="inner")
    if len(merged) == 0:
        return pd.DataFrame(columns=["date", "value"]), [{"error": "no spot overlap"}]
    merged["target_ms"] = (pd.to_datetime(merged["date"]) +
                           pd.Timedelta(days=90)).dt.tz_localize("UTC")
    merged["expiry_dt"] = pd.to_datetime(merged["expiry_day"]).dt.tz_localize("UTC")
    merged["days_to_expiry"] = (merged["expiry_dt"] - merged["target_ms"]).dt.days
    merged = merged[merged["days_to_expiry"] >= 0]
    if len(merged) == 0:
        return pd.DataFrame(columns=["date", "value"]), [{"error": "no contract near +90d"}]
    merged = merged.sort_values(["date", "days_to_expiry"]).drop_duplicates(subset=["date"])
    merged["basis"] = merged["close"] / merged["spot"] - 1.0
    merged["value"] = merged["basis"] * 365.0 / merged["days_to_expiry"].replace(0, np.nan) * 100.0
    out = merged[["date", "value"]].dropna().sort_values("date")
    return out, [{"dated_futures": len(dated)}]


def fetch_blockchain_info_chart(chart, timeout=HTTP_TIMEOUT):
    """Daily series from blockchain.info charts (BTC-only coverage)."""
    res = http_get("https://api.blockchain.info/charts/%s?timespan=5years&format=json&sampled=false"
                   % chart, timeout=timeout, retries=0)
    if res["status"] != "OK":
        return pd.DataFrame(columns=["date", "value"]), {"error": res.get("error")}
    try:
        payload = json.loads(res["payload"])
    except Exception as exc:  # noqa: BLE001
        return pd.DataFrame(columns=["date", "value"]), {"error": str(exc)[:120]}
    values = (payload.get("values") or [])
    if not values:
        return pd.DataFrame(columns=["date", "value"]), {"error": "empty chart"}
    if isinstance(values, dict):
        pairs = sorted((int(k), float(v)) for k, v in values.items())
    else:
        pairs = sorted((int(row["x"]), float(row["y"])) for row in values
                       if isinstance(row, dict) and "x" in row and "y" in row)
    if not pairs:
        return pd.DataFrame(columns=["date", "value"]), {"error": "unparsable chart values"}
    frame = pd.DataFrame(pairs, columns=["ts", "value"])
    frame["date"] = pd.to_datetime(frame["ts"], unit="s", utc=True).dt.date.astype(str)
    return frame[["date", "value"]], {"error": None}


# ------------------------------------------------------------------- coverage + gates
def coverage_report(series_by_symbol, expected_dates_by_symbol):
    rows = []
    for symbol, expected in expected_dates_by_symbol.items():
        series = series_by_symbol.get(symbol)
        exp = pd.DatetimeIndex(expected)
        if series is None or len(series) == 0:
            rows.append({"symbol": symbol, "has_data": False, "expected_days": len(exp),
                         "actual_days": 0, "coverage_in_span": 0.0, "missing_rate": 1.0,
                         "span_years": 0.0, "target_start_met": False,
                         "first_date": None, "last_date": None, "longest_gap_days": None})
            continue
        got = pd.DatetimeIndex(sorted(set(pd.to_datetime(series["date"].unique()))))
        inside = got[(got >= exp[0]) & (got <= exp[-1])]
        span_years = 0.0
        if len(inside) >= 2:
            span_years = round((inside[-1] - inside[0]).days / 365.25, 3)
        span_days = exp[(exp >= inside[0]) & (exp <= inside[-1])] if len(inside) else exp[:0]
        missing = len(span_days.difference(inside))
        longest_gap = 0
        if len(span_days) and len(inside):
            positions = span_days.get_indexer(span_days.difference(inside))
            if len(positions):
                longest_gap = int(positions.max() - positions.min() + 1)
        rows.append({
            "symbol": symbol, "has_data": True, "expected_days": len(exp),
            "actual_days": len(inside),
            "coverage_in_span": round(len(inside) / len(span_days), 6) if len(span_days) else 0.0,
            "missing_rate": round(missing / len(span_days), 6) if len(span_days) else 1.0,
            "span_years": span_years,
            "target_start_met": bool(str(inside[0].date()) <= TARGET_START[symbol]) if len(inside) else False,
            "first_date": str(inside[0].date()) if len(inside) else None,
            "last_date": str(inside[-1].date()) if len(inside) else None,
            "longest_gap_days": longest_gap,
        })
    return rows


def orthogonality_matrix(factor_by_symbol, factors_by_symbol, train_masks):
    rows = []
    for symbol, series in factor_by_symbol.items():
        if series is None or len(series) == 0:
            continue
        fac = series.set_index(pd.to_datetime(series["date"]))["value"].astype(float)
        frame = factors_by_symbol[symbol]
        idx = frame.index.intersection(train_masks[symbol])
        block = frame.loc[idx, DIMS].copy()
        block["candidate"] = fac.reindex(idx)
        for dim in DIMS:
            pair = block[[dim, "candidate"]].dropna()
            if len(pair) < 60:
                rows.append({"symbol": symbol, "dimension": dim, "n": int(len(pair)),
                             "rho": None, "abs_rho": None, "status": "INSUFFICIENT_PAIRS"})
                continue
            rho = float(pair[dim].corr(pair["candidate"], method="spearman"))
            rows.append({"symbol": symbol, "dimension": dim, "n": int(len(pair)),
                         "rho": round(rho, 6), "abs_rho": round(abs(rho), 6), "status": "OK"})
    return rows


def verdict(factor, role, coverage_rows, ortho_rows, source_rows):
    reasons, gates = [], {}
    if role != "TARGET":
        reasons.append("ROLE_NOT_TARGET(%s)" % role)
    ok = [r for r in coverage_rows if r["has_data"]]
    if not ok:
        reasons.append("S1_NO_DATA")
    else:
        gates["S1_history_span"] = all(
            r["span_years"] >= MIN_SPAN_YEARS and r["coverage_in_span"] >= MIN_COVERAGE_IN_SPAN
            for r in ok)
        if not gates["S1_history_span"]:
            reasons.append("S1_SPAN_OR_COVERAGE")
    risk_order = {"LOW": 0, "MEDIUM": 1, "HIGH": 2}
    rev = max([s["revision_risk"] for s in source_rows if s["factor"] == factor],
              key=lambda x: risk_order.get(x, 0), default="UNKNOWN")
    evid = sorted({s["asof_evidence"] for s in source_rows if s["factor"] == factor})
    gates["S2_asof_no_backfill"] = (rev != "HIGH") and bool(evid) and "NONE" not in evid
    if not gates["S2_asof_no_backfill"]:
        reasons.append("S2_REVISION_RISK_OR_NO_EVIDENCE")
    rhos = [r["abs_rho"] for r in ortho_rows if r["abs_rho"] is not None]
    gates["S3_low_collinearity"] = bool(rhos) and max(rhos) < COLLINEARITY_LIMIT
    if not gates["S3_low_collinearity"]:
        reasons.append("S3_HIGH_COLLINEARITY" if rhos else "S3_NO_CORRELATION")
    gates["S4_free_reproducible"] = all(
        s["auth"].startswith("none") for s in source_rows if s["factor"] == factor)
    if not gates["S4_free_reproducible"]:
        reasons.append("S4_REQUIRES_CREDENTIAL")
    symbols = {r["symbol"] for r in coverage_rows if r["has_data"]}
    gates["S5_symbol_symmetry"] = len(symbols) == 3
    if not gates["S5_symbol_symmetry"]:
        reasons.append("S5_SYMBOL_COVERAGE")
    return {
        "factor": factor, "role": role,
        "verdict": "PASS" if not reasons else "DROP",
        "reason_codes": reasons, "gates": gates,
        "revision_risk": rev, "asof_evidence": evid,
        "max_abs_rho": round(max(rhos), 6) if rhos else None,
        "target_start_met_all": all(r["target_start_met"] for r in ok) if ok else False,
    }


# --------------------------------------------------------------------------- main
def _sleep(seconds):
    time.sleep(seconds)


def main():
    cfg = load_config()
    data = build_all(cfg)
    ensure_dir(OUT)

    expected, factors, train_masks = {}, {}, {}
    for symbol in cfg["symbols"]:
        frame = data[symbol]["factors"]
        factors[symbol] = frame
        expected[symbol] = frame.index
        train_masks[symbol] = frame.index[split_masks(frame.index, cfg)["train"]]

    # --- 1) source reachability probes ------------------------------------------
    source_rows = []
    with ThreadPoolExecutor(max_workers=4) as pool:
        for fut in as_completed([pool.submit(probe_source, s) for s in SOURCE_REGISTRY]):
            source_rows.append(fut.result())
    source_rows.sort(key=lambda r: (r["factor"], r["source_id"]))
    pd.DataFrame(source_rows).to_csv(os.path.join(OUT, "source_matrix.csv"),
                                      index=False, encoding="utf-8")

    # --- 2) funding series: basis_3m proxy + cross check -------------------------
    series, fetch_log = {}, []
    jobs = []
    for symbol in cfg["symbols"]:
        for source_id, fn in (("binance_vision_um_funding_rate",
                               lambda s=symbol: fetch_binance_vision_funding(s, FUNDING_MONTHS)),
                              ("gateio_futures_funding_rate",
                               lambda s=symbol: fetch_gateio_funding(s))):
            cached = cached_series(source_id, symbol)
            if cached is not None:
                # already fetched in an earlier run -> do not spend the budget again
                fetch_log.append({"source_id": source_id, "symbol": symbol, "note": "cached",
                                  "rows": int(len(cached)),
                                  "first_date": str(cached["date"].min()) if len(cached) else None,
                                  "last_date": str(cached["date"].max()) if len(cached) else None,
                                  "errors": 0, "first_error": None})
                series.setdefault(source_id, {})[symbol] = cached
            else:
                jobs.append((source_id, symbol, fn))
    with ThreadPoolExecutor(max_workers=6) as pool:
        futures = {}
        for source_id, symbol, fn in jobs:
            futures[pool.submit(fn)] = (source_id, symbol)
        for fut in as_completed(futures):
            source_id, symbol = futures[fut]
            frame, errors = fut.result()
            note = "fetched"
            if len(frame):
                frame.to_csv(os.path.join(OUT, "coverage_%s_%s.csv" % (source_id, symbol)),
                             index=False, encoding="utf-8")
            fetch_log.append({"source_id": source_id, "symbol": symbol, "note": note,
                              "rows": int(len(frame)),
                              "first_date": str(frame["date"].min()) if len(frame) else None,
                              "last_date": str(frame["date"].max()) if len(frame) else None,
                              "errors": len(errors), "first_error": (errors[0] if errors else None)})
            series.setdefault(source_id, {})[symbol] = frame

    # --- 2c) Deribit dated futures -> real 3M annualized basis (BTC/ETH) ---------
    deribit_series = {}
    for symbol in ("BTC", "ETH"):
        cached = cached_series("deribit_dated_futures", symbol)
        if cached is not None:
            deribit_series[symbol] = cached
            fetch_log.append({"source_id": "deribit_dated_futures", "symbol": symbol,
                              "note": "cached", "rows": int(len(cached)),
                              "first_date": str(cached["date"].min()) if len(cached) else None,
                              "last_date": str(cached["date"].max()) if len(cached) else None,
                              "errors": 0, "first_error": None})
            continue
        prices = data[symbol]["prices"]["close"].dropna()
        spot = prices.copy()
        spot.index = pd.to_datetime(spot.index).date.astype(str)
        spot = spot.reset_index()
        spot.columns = ["date", "spot"]
        frame, errors = fetch_deribit_futures_curve(symbol, spot)
        if len(frame):
            frame.to_csv(os.path.join(OUT, "coverage_deribit_dated_futures_%s.csv" % symbol),
                         index=False, encoding="utf-8")
        deribit_series[symbol] = frame
        fetch_log.append({"source_id": "deribit_dated_futures", "symbol": symbol,
                          "note": "fetched", "rows": int(len(frame)),
                          "first_date": str(frame["date"].min()) if len(frame) else None,
                          "last_date": str(frame["date"].max()) if len(frame) else None,
                          "errors": len(errors), "first_error": (errors[0] if errors else None)})

    # --- 2d) blockchain.info BTC charts -> Puell approximation (BTC only) ---------
    puell = pd.DataFrame(columns=["date", "value"])
    fees, _ = fetch_blockchain_info_chart("transaction-fees-usd")
    if len(fees):
        fees = fees.set_index("date")["value"].astype(float).sort_index()
        rolling = fees.rolling(365, min_periods=120).mean()
        issuance_btc = pd.Series(12.5, index=fees.index)
        issuance_btc[pd.to_datetime(fees.index) >= pd.Timestamp("2024-04-20")] = 6.25
        price = factors["BTC"].copy()
        price["date"] = pd.to_datetime(price.index).date.astype(str)
        if "close" in price.columns:
            price = price.set_index("date")["close"].astype(float)
        else:
            price = data["BTC"]["prices"]["close"].copy()
            price.index = pd.to_datetime(price.index).date.astype(str)
        frame = pd.DataFrame({"fees": fees, "issuance": issuance_btc, "price": price})
        frame = frame.dropna()
        frame["value"] = (frame["issuance"] * frame["price"]) / frame["fees"].rolling(
            365, min_periods=120).mean()
        puell = frame[["value"]].dropna().reset_index()
        puell.columns = ["date", "value"]
        if len(puell):
            puell.to_csv(os.path.join(OUT, "coverage_blockchain_info_puell_BTC.csv"),
                         index=False, encoding="utf-8")
    fetch_log.append({"source_id": "blockchain_info_puell", "symbol": "BTC",
                      "note": "fetched", "rows": int(len(puell)),
                      "first_date": str(puell["date"].min()) if len(puell) else None,
                      "last_date": str(puell["date"].max()) if len(puell) else None,
                      "errors": 0, "first_error": None})

    # --- 3) CoinMetrics: market cap / realized cap -> dominance + MVRV -----------
    cm_metrics = ["CapMrktCurUSD"]   # CapRealUSD/AdrActCnt are gated (403) on the free tier
    cm = {}
    for symbol, asset in (("BTC", "btc"), ("ETH", "eth"), ("SOL", "sol")):
        cached = cached_series("coinmetrics_" + asset, symbol)
        if cached is not None:
            cm[asset] = cached
            fetch_log.append({"source_id": "coinmetrics_" + asset, "symbol": symbol,
                              "note": "cached", "rows": int(len(cached)),
                              "first_date": str(cached["date"].min()) if len(cached) else None,
                              "last_date": str(cached["date"].max()) if len(cached) else None,
                              "errors": 0, "first_error": None})
            continue
        _sleep(20.0)         # the community API rate-limits bursts (403 on bursts)
        frame, errors = fetch_coinmetrics_asset_metrics(asset, cm_metrics)
        if len(frame):
            merged = frame.rename(columns={"CapMrktCurUSD": "value",
                                           "CapRealUSD": "realized_cap",
                                           "AdrActCnt": "active_addresses"})
            merged.to_csv(os.path.join(OUT, "coinmetrics_%s_%s.csv" % (asset, symbol)),
                          index=False, encoding="utf-8")
            cached = merged[["date", "value"]].copy()
            cached.to_csv(os.path.join(OUT, "coverage_coinmetrics_%s_%s.csv" % (asset, symbol)),
                          index=False, encoding="utf-8")
        else:
            cached = pd.DataFrame(columns=["date", "value"])
        cm[asset] = cached
        fetch_log.append({"source_id": "coinmetrics_" + asset, "symbol": symbol,
                          "note": "fetched", "rows": int(len(cached)),
                          "first_date": str(cached["date"].min()) if len(cached) else None,
                          "last_date": str(cached["date"].max()) if len(cached) else None,
                          "errors": len(errors), "first_error": (errors[0] if errors else None)})

    # true BTC dominance needs the TOTAL market cap (assets=all) -> probe it
    total_probe = probe_source({"id": "coinmetrics_total_market_cap",
                                 "factor": "btc_dominance", "role": "TARGET",
                                 "auth": "none (may require key)",
                                 "evidence": "PUBLISH_TIMESTAMP", "revision_risk": "LOW",
                                 "probe_url": ("https://community-api.coinmetrics.io/v4/timeseries/"
                                               "asset-metrics?assets=all&metrics=CapMrktCurUSD"
                                               "&frequency=1d&page_size=1"),
                                 "url_template": "", "note": "总市值（真占比的分母）"})
    source_rows.append(total_probe)
    pd.DataFrame(source_rows).to_csv(os.path.join(OUT, "source_matrix.csv"),
                                      index=False, encoding="utf-8")

    # --- 4) derived factor series -------------------------------------------------
    def cap(asset):
        return cm.get(asset, pd.DataFrame(columns=["date", "value"]))

    # 4a) btc_dominance: true share (needs total cap) or the 3-coin share VARIANT
    dominance, dominance_role, dominance_note = {}, "PROXY", ""
    total_cap = pd.DataFrame(columns=["date", "value"])
    if total_probe["result"] == "OK":
        total_cap, _ = fetch_coinmetrics_asset_metrics("all", ["CapMrktCurUSD"])
    btc_cap = cap("btc")
    if len(total_cap) and len(btc_cap):
        merged = btc_cap.merge(total_cap, on="date", suffixes=("_btc", "_all"))
        merged["value"] = merged["value_btc"] / merged["value_all"] * 100.0
        dominance = {"BTC": merged[["date", "value"]].dropna()}
        dominance_role = "TARGET"
        dominance_note = "真口径：BTC 市值 / 全市场市值"
    else:
        eth_cap, sol_cap = cap("eth"), cap("sol")
        merged = btc_cap.merge(eth_cap, on="date", suffixes=("_btc", "_eth"))
        merged = merged.merge(sol_cap.rename(columns={"value": "value_sol"}), on="date")
        denom = merged["value_btc"] + merged["value_eth"] + merged["value_sol"]
        merged["value"] = merged["value_btc"] / denom * 100.0
        dominance = {"BTC": merged[["date", "value"]].dropna()}
        dominance_note = ("VARIANT：仅 BTC/(BTC+ETH+SOL)，不是全市场占比 -> 按 A-13 代理政策标记 PROXY")

    # 4b) onchain_regime_macro: MVRV = market cap / realized cap
    mvrv = {}
    for symbol, asset in (("BTC", "btc"), ("ETH", "eth"), ("SOL", "sol")):
        path = os.path.join(OUT, "coinmetrics_%s_%s.csv" % (asset, symbol))
        if not os.path.exists(path):
            continue
        frame = pd.read_csv(path)
        if "realized_cap" not in frame.columns:
            continue
        frame = frame.dropna(subset=["value", "realized_cap"])
        frame = frame[frame["realized_cap"] > 0]
        frame = frame.copy()
        frame["value"] = frame["value"] / frame["realized_cap"]
        mvrv[symbol] = frame[["date", "value"]]

    factor_series = {
        "basis_3m_annualized": (
            deribit_series if any(len(v) for v in deribit_series.values())
            else series.get("binance_vision_um_funding_rate", {})),
        "stablecoin_lending_rate": {},
        "btc_dominance": dominance,
        "onchain_regime_macro": ({"BTC": puell} if len(puell) else mvrv),
    }
    factor_roles = {
        "basis_3m_annualized": (
            "TARGET" if any(len(v) for v in deribit_series.values()) else "PROXY"),
        "stablecoin_lending_rate": "TARGET",
        "btc_dominance": dominance_role,
        "onchain_regime_macro": "TARGET",
    }
    factor_notes = {
        "basis_3m_annualized": (
            "真实 3M 年化基差来自 Deribit 季度交割合约（BTC/ETH，无 SOL）；"
            "另测得 Binance Vision 永续资金费率（PROXY，2020-01-10 起），项目因子池已含 funding_rate。"),
        "stablecoin_lending_rate": "无免费 + 5 年日度 + 可证明 as-of 的公开源（CoinPaprika 历史 402、Aave 公开接口已改版）。",
        "btc_dominance": dominance_note,
        "onchain_regime_macro": "Puell 近似（blockchain.info 费用 + 发行量，仅 BTC）；MVRV 需已实现市值（CoinMetrics 403）。仅允许作 Regime 分层变量。",
    }

    # --- 5) coverage + orthogonality + verdicts -----------------------------------
    coverage_all, ortho_all, verdicts = [], [], []
    for factor in ("basis_3m_annualized", "stablecoin_lending_rate",
                   "btc_dominance", "onchain_regime_macro"):
        cov = coverage_report(factor_series.get(factor, {}), expected)
        for row in cov:
            row["factor"] = factor
        coverage_all.extend(cov)
        orth = orthogonality_matrix(factor_series.get(factor, {}), factors, train_masks)
        for row in orth:
            row["factor"] = factor
        ortho_all.extend(orth)
        verdict_row = verdict(factor, factor_roles[factor], cov, orth, source_rows)
        verdict_row["note"] = factor_notes[factor]
        verdicts.append(verdict_row)

    pd.DataFrame(coverage_all).to_csv(os.path.join(OUT, "coverage.csv"),
                                       index=False, encoding="utf-8")
    pd.DataFrame(ortho_all).to_csv(os.path.join(OUT, "orthogonality.csv"),
                                    index=False, encoding="utf-8")
    pd.DataFrame(fetch_log).to_csv(os.path.join(OUT, "fetch_log.csv"),
                                   index=False, encoding="utf-8")

    summary = {
        "run_id": "run4",
        "amendment": "A-13 (approved 2026-12-07)",
        "probe_only": True,
        "proxy_admitted": False,
        "network_path": ("local proxy " + str(_PROXY_STATE.get("url"))
                         if _PROXY_STATE.get("url") else "direct (no proxy)"),
        "thresholds": {
            "min_span_years": MIN_SPAN_YEARS,
            "min_coverage_in_span": MIN_COVERAGE_IN_SPAN,
            "collinearity_abs_rho": COLLINEARITY_LIMIT,
            "target_start": TARGET_START,
        },
        "verdicts": verdicts,
        "source_matrix": source_rows,
        "fetch_log": fetch_log,
        "coverage": coverage_all,
        "orthogonality": ortho_all,
        "generated_at_utc": pd.Timestamp.utcnow().isoformat(),
    }
    with open(os.path.join(OUT, "verdict.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)

    print(json.dumps({"verdicts": verdicts, "fetch_log": fetch_log}, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
