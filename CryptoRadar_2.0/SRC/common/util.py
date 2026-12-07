"""Shared paths, config loading and helpers (CryptoRadar 2.0)."""
from __future__ import annotations

import hashlib
import json
import os
import re
from datetime import datetime, timezone

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
DATA = os.path.join(ROOT, "DATA")
RAW = os.path.join(DATA, "raw")
SNAP = os.path.join(DATA, "snapshot_manifest")
SPEC = os.path.join(ROOT, "SPEC")
CONFIG = os.path.join(ROOT, "CONFIG")
EXPERIMENTS = os.path.join(ROOT, "EXPERIMENTS")
RESULTS = os.path.join(EXPERIMENTS, "results")
LOGS = os.path.join(EXPERIMENTS, "logs")
REPORTS = os.path.join(ROOT, "REPORTS")
RELEASE = os.path.join(ROOT, "RELEASE")
SRC = os.path.join(ROOT, "SRC")

SEED = 20261207


def _coerce(token: str):
    text = token.strip()
    if text in ("", "null", "~"):
        return None
    if text in ("true", "True"):
        return True
    if text in ("false", "False"):
        return False
    if len(text) >= 2 and text[0] == text[-1] and text[0] in "'\"":
        return text[1:-1]
    if text.startswith("[") and text.endswith("]"):
        inner = text[1:-1].strip()
        if not inner:
            return []
        return [_coerce(p) for p in inner.split(",")]
    if re.fullmatch(r"-?\d+", text):
        return int(text)
    if re.fullmatch(r"-?\d*\.\d+([eE][-+]?\d+)?", text):
        return float(text)
    return text


def _parse_block(lines, pos, indent):
    if pos >= len(lines):
        return None, pos
    if lines[pos][1].startswith("- "):
        items = []
        while pos < len(lines):
            ind, content = lines[pos]
            if ind != indent or not content.startswith("- "):
                break
            rest = content[2:].strip()
            pos += 1
            if ":" in rest and not rest.startswith("["):
                sub_lines = [(indent + 2, rest)]
                while pos < len(lines) and lines[pos][0] > indent:
                    sub_lines.append(lines[pos])
                    pos += 1
                value, _ = _parse_block(sub_lines, 0, sub_lines[0][0])
                items.append(value)
            else:
                items.append(_coerce(rest))
        return items, pos
    mapping: dict = {}
    while pos < len(lines):
        ind, content = lines[pos]
        if ind < indent or content.startswith("- "):
            break
        if ind > indent:
            pos += 1
            continue
        key, _, val = content.partition(":")
        key, val = key.strip(), val.strip()
        pos += 1
        if val == "":
            if pos < len(lines) and lines[pos][0] > ind:
                child, pos = _parse_block(lines, pos, lines[pos][0])
                mapping[key] = child
            elif pos < len(lines) and lines[pos][0] == ind and lines[pos][1].startswith("- "):
                child, pos = _parse_block(lines, pos, ind)
                mapping[key] = child
            else:
                mapping[key] = None
        else:
            mapping[key] = _coerce(val)
    return mapping, pos


def load_yaml(path: str):
    """Parse the restricted YAML subset used by this project (maps, lists, scalars)."""
    lines = []
    with open(path, "r", encoding="utf-8") as fh:
        for raw in fh:
            stripped = raw.rstrip("\n")
            if not stripped.strip() or stripped.strip().startswith("#"):
                continue
            indent = len(stripped) - len(stripped.lstrip(" "))
            lines.append((indent, stripped.strip()))
    if not lines:
        return {}
    value, _ = _parse_block(lines, 0, lines[0][0])
    return value


def ensure_dir(path: str) -> str:
    os.makedirs(path, exist_ok=True)
    return path


def write_json(path: str, payload) -> str:
    ensure_dir(os.path.dirname(path))
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(payload, fh, indent=2, ensure_ascii=False, default=str)
    return path


def sanitize_nonfinite(value):
    """Recursively replace every non-finite float (NaN / Infinity) with None.

    Python's json module writes bare ``NaN`` / ``Infinity`` tokens by default.
    Those tokens are not valid RFC 8259 JSON and Android's org.json parser
    rejects the whole document, which silently killed the research page.
    """
    import math
    import numbers

    if isinstance(value, dict):
        return {str(key): sanitize_nonfinite(item) for key, item in value.items()}
    if isinstance(value, (list, tuple)):
        return [sanitize_nonfinite(item) for item in value]
    if isinstance(value, bool):
        return value
    if isinstance(value, numbers.Integral):
        return int(value)
    if isinstance(value, numbers.Real):
        as_float = float(value)
        return as_float if math.isfinite(as_float) else None
    return value


def write_json_strict(path: str, payload) -> str:
    """Write RFC 8259 JSON: non-finite floats become null and NaN is rejected."""
    ensure_dir(os.path.dirname(path))
    cleaned = sanitize_nonfinite(payload)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(cleaned, fh, indent=2, ensure_ascii=False, default=str, allow_nan=False)
    return path


def load_json_strict(path: str):
    """Load JSON and fail loudly on the NaN / Infinity / -Infinity tokens."""

    def _reject(name):
        raise ValueError("non-RFC 8259 constant in JSON: " + name)

    with open(path, "r", encoding="utf-8") as fh:
        return json.load(fh, parse_constant=_reject)


def sha256_text(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()


def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def now_utc() -> datetime:
    return datetime.now(timezone.utc)


def iso(dt: datetime) -> str:
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")


def log(msg: str, logfile: str = "pipeline.log") -> None:
    line = f"[{iso(now_utc())}] {msg}"
    print(line, flush=True)
    ensure_dir(LOGS)
    with open(os.path.join(LOGS, logfile), "a", encoding="utf-8") as fh:
        fh.write(line + "\n")
