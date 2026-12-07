"""Shared pipeline plumbing: config, cached features/labels, splits, task frames."""
from __future__ import annotations

import os
import sys
from datetime import datetime

import numpy as np
import pandas as pd

SRC_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
if SRC_ROOT not in sys.path:
    sys.path.insert(0, SRC_ROOT)

from common.util import CONFIG, ROOT, ensure_dir, load_yaml, log, sha256_file  # noqa: E402
from data.dataset import build_panel  # noqa: E402
from features.factors import compute_factors  # noqa: E402
from labels.labels import build_labels, effective_independent_events  # noqa: E402

PROCESSED = os.path.join(ROOT, "DATA", "processed")
CACHE_VERSION = "v1.6"


def load_config() -> dict:
    return load_yaml(os.path.join(CONFIG, "research_config.yaml"))


def config_hash() -> str:
    return sha256_file(os.path.join(CONFIG, "research_config.yaml"))


def _cache_path(symbol: str, kind: str) -> str:
    return os.path.join(PROCESSED, symbol + "_" + kind + "_" + CACHE_VERSION + ".csv")


def get_features_labels(symbol: str, cfg: dict, btc_features=None):
    """Return (factors, labels) for one symbol, using an on-disk cache."""
    ensure_dir(PROCESSED)
    fpath = _cache_path(symbol, "features")
    lpath = _cache_path(symbol, "labels")
    if os.path.exists(fpath) and os.path.exists(lpath):
        factors = pd.read_csv(fpath, index_col=0, parse_dates=True)
        labels = pd.read_csv(lpath, index_col=0, parse_dates=True)
        return factors, labels
    panel = build_panel(symbol)
    factors = compute_factors(panel, btc_factors=btc_features)
    labels = build_labels(panel.daily,
                          horizons=tuple(cfg["horizons"]),
                          round_trip_cost_rate=float(cfg["costs"]["round_trip_label_rate"]))
    factors.to_csv(fpath)
    labels.to_csv(lpath)
    log("cached factors/labels for " + symbol)
    return factors, labels


def build_all(cfg: dict) -> dict:
    out = {}
    btc_features = None
    for symbol in cfg["symbols"]:
        factors, labels = get_features_labels(symbol, cfg, btc_features=btc_features)
        if symbol == "BTC":
            btc_features = factors
        panel = build_panel(symbol)
        prices = panel.daily[["open", "high", "low", "close"]].copy()
        out[symbol] = {"factors": factors, "labels": labels, "prices": prices}
    return out


def split_masks(index: pd.DatetimeIndex, cfg: dict) -> dict:
    """Time-ordered split with purge gaps sized by the longest label horizon.

    Audit fix ISO-01: the purge band is EXCLUDED from both neighbouring splits.
    It is the gap BETWEEN the configured boundaries, never an extension of the
    preceding split. The previous implementation added the purge days to the
    preceding split, which let VAL labels exit inside the OOS window.
    """
    w = cfg["windows"]
    purge_train = int(w.get("purge_after_train_days", 0))
    purge_val = int(w.get("purge_after_val_days", 0))
    train_start = pd.Timestamp(w["train_start"])
    train_end = pd.Timestamp(w["train_end"])
    val_start = pd.Timestamp(w["val_start"])
    val_end = pd.Timestamp(w["val_end"])
    oos_start = pd.Timestamp(w["oos_start"])
    oos_end = pd.Timestamp(w["oos_end"])

    # The gap between consecutive splits must cover the longest label horizon.
    gap_train_val = (val_start - train_end).days
    gap_val_oos = (oos_start - val_end).days
    if gap_train_val < purge_train:
        raise ValueError(
            "TRAIN->VAL gap %d days is shorter than purge_after_train_days=%d"
            % (gap_train_val, purge_train))
    if gap_val_oos < purge_val:
        raise ValueError(
            "VAL->OOS gap %d days is shorter than purge_after_val_days=%d"
            % (gap_val_oos, purge_val))

    train_mask = (index >= train_start) & (index <= train_end)
    val_mask = (index >= val_start) & (index <= val_end)
    oos_mask = (index >= oos_start) & (index <= oos_end)

    # Defensive: remove the purge bands explicitly, independent of the boundary dates.
    purge_1 = (index > train_end) & (index < val_start)
    purge_2 = (index > val_end) & (index < oos_start)
    train_mask = train_mask & ~purge_1
    val_mask = val_mask & ~(purge_1 | purge_2)
    oos_mask = oos_mask & ~purge_2

    return {
        "train": train_mask,
        "val": val_mask,
        "oos": oos_mask,
        "train_start": train_start,
        "train_raw_end": train_end,
        "val_start": val_start,
        "val_raw_end": val_end,
        "oos_start": oos_start,
        "oos_end": oos_end,
        "purge_after_train_days": purge_train,
        "purge_after_val_days": purge_val,
        "gap_train_val_days": gap_train_val,
        "gap_val_oos_days": gap_val_oos,
    }


def factor_names(cfg: dict) -> list:
    return [f["name"] for f in cfg["factors"]]


def build_task_frame(data: dict, symbol: str, horizon: int, task: str, cfg: dict):
    """Assemble the modelling frame for one symbol x horizon x task."""
    factors = data[symbol]["factors"]
    labels = data[symbol]["labels"]
    joined = factors.join(labels, how="inner", rsuffix="_lbl")
    features = factor_names(cfg)
    features = [f for f in features if f in joined.columns]
    if task == "bottom_opportunity":
        target = "label_up_" + str(horizon)
        net_col = "net_return_" + str(horizon)
    else:
        target = "label_down_" + str(horizon)
        net_col = "gross_return_" + str(horizon)
    frame = pd.DataFrame(index=joined.index)
    for f in features:
        frame[f] = pd.to_numeric(joined[f], errors="coerce")
    frame["_y"] = pd.to_numeric(joined[target], errors="coerce")
    frame["_net_return"] = pd.to_numeric(joined[net_col], errors="coerce")
    frame["_expected_drawdown"] = pd.to_numeric(joined["max_path_drawdown_" + str(horizon)],
                                                 errors="coerce")
    frame["_tail_event"] = pd.to_numeric(joined["tail_event_20_" + str(horizon)], errors="coerce")
    frame["_mae"] = pd.to_numeric(joined["mae_" + str(horizon)], errors="coerce")
    frame["_data_quality_ok"] = joined["data_quality_ok"].astype(bool)
    frame["_market_regime"] = joined["market_regime"]
    frame["_trend_regime"] = joined["trend_regime"]
    frame["_vol_regime"] = joined["vol_regime"]
    frame["_baseline_bottom_score"] = joined["baseline_bottom_score"]
    frame["_baseline_top_score"] = joined["baseline_top_score"]
    frame = frame[frame["_y"].notna()]
    # A model may only be fitted on rows where every feature is already observable.
    # The first 200 trading days of a panel have no 200-day SMA, so they are warm-up
    # rows (pre-registration: the warm-up region does not participate in fitting).
    usable = frame[features].notna().all(axis=1) & frame["_data_quality_ok"].astype(bool)
    frame = frame[usable]
    return frame, features


def split_task_frame(frame: pd.DataFrame, masks: dict) -> dict:
    out = {}
    for split in ("train", "val", "oos"):
        out[split] = frame[masks[split]]
    return out


def neff(y: pd.Series, max_lag: int = 90) -> dict:
    return effective_independent_events(y, max_lag=max_lag)
