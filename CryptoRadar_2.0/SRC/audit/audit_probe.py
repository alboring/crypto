"""Independent audit probe: data snapshot integrity + artifact currency."""
from __future__ import annotations
import csv, hashlib, json, os
from datetime import datetime, timezone

ROOT = "D:/crypto/CryptoRadar_2.0"
man = json.load(open(os.path.join(ROOT, "DATA/snapshot_manifest/stage1_data_snapshot_manifest.json"), encoding="utf-8"))
print("=== 1) 快照清单 vs 磁盘实际字节 ===")
bad, missing, ok = [], [], 0
for ds in man["datasets"]:
    p = os.path.join(ROOT, ds["relative_path"])
    if not os.path.exists(p):
        missing.append(ds["relative_path"]); continue
    h = hashlib.sha256(open(p, "rb").read()).hexdigest()
    if h != ds["sha256"]:
        bad.append((ds["dataset"], ds["sha256"][:12], h[:12], ds["rows"]))
    else:
        ok += 1
print("  匹配:", ok, "| 哈希不符:", len(bad), "| 缺失:", len(missing))
print("MISMATCH_COUNT=%d" % (len(bad) + len(missing)))  # MISMATCH_COUNT
# STRICT_EXIT: doubles as a CI gate - non-zero exit means the snapshot manifest
# no longer describes the bytes on disk (audit issue SNAP-01).
import sys
if bad or missing:
    print("SNAPSHOT MISMATCH: manifest does not match disk -> fail")
    sys.exit(1)
for b in bad: print("   !! ", b)
for m in missing: print("   ?? missing", m)

print("=== 2) 原始日线实际覆盖 ===")
for s in ("BTCUSDT", "ETHUSDT", "SOLUSDT"):
    p = os.path.join(ROOT, "DATA/raw/binance", s + "_daily.csv")
    rows = list(csv.DictReader(open(p, encoding="utf-8")))
    print("  %s rows=%d  %s .. %s" % (s, len(rows), rows[0]["open_time_utc"], rows[-1]["open_time_utc"]))

print("=== 3) 登记表 ===")
reg = list(csv.DictReader(open(os.path.join(ROOT, "EXPERIMENTS/experiment_registry.csv"), encoding="utf-8")))
from collections import Counter
print("  rows =", len(reg), dict(Counter(r.get("status", "") for r in reg)))
print("  VOID rows:", [(r["experiment_id"], r.get("timestamp_utc")) for r in reg if r.get("status") == "VOID"])
print("  stages:", dict(Counter(r.get("stage", "") for r in reg)))

print("=== 4) 当前模型结果 vs 报告表格抽样 ===")
cur = json.load(open(os.path.join(ROOT, "EXPERIMENTS/results/stage3_model_summary.json"), encoding="utf-8"))
rep = open(os.path.join(ROOT, "REPORTS/model_report.md"), encoding="utf-8").read()
for tag in ("BTC_30_bottom_opportunity", "ETH_90_bottom_opportunity", "SOL_7_bottom_opportunity"):
    v = cur[tag]
    print("  %-34s now: model=%s brier=%.5f M0=%.5f N_eff_oos=%.1f decision=%s" % (
        tag, v["selected_model"], v["metrics_oos"]["brier"],
        v["benchmarks"].get("M0_oos_brier", float("nan")), v["neff_oos"]["n_eff"], v["decision"]))
    print("       报告里出现该任务名:", tag in rep, "| 报告含 brier 值 %.5f:" % v["metrics_oos"]["brier"],
          ("%.5f" % v["metrics_oos"]["brier"]) in rep)
print("  生成时间:", cur["BTC_30_bottom_opportunity"]["generated_at_utc"])
print("  报告文件 mtime:", datetime.fromtimestamp(os.path.getmtime(os.path.join(ROOT,"REPORTS/model_report.md")), timezone.utc).isoformat())

print("=== 5) 门控表覆盖范围（未来信息风险）===")
cond = list(csv.DictReader(open(os.path.join(ROOT, "DATA/conditional_statistics.csv"), encoding="utf-8")))
print("  conditional_statistics.csv rows =", len(cond))
print("  scopes:", sorted(set(r["scope"] for r in cond)))
print("  该表由 SRC/analysis/conditional_stats.py 对全研究窗口计算 -> 供 regime_gate 在回测中决策")
