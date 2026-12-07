"""Audit probe 2: registry two-round contamination + framework v2 gate effect."""
import csv, os
from collections import Counter, defaultdict

ROOT = "D:/crypto/CryptoRadar_2.0"
reg = list(csv.DictReader(open(os.path.join(ROOT, "EXPERIMENTS/experiment_registry.csv"), encoding="utf-8")))
print("=== 登记表 experiment_id 重复情况 ===")
ids = Counter(r["experiment_id"] for r in reg)
dups = {k: v for k, v in ids.items() if v > 1}
print("  总行数", len(reg), "| 唯一 experiment_id", len(ids), "| 重复", len(dups))
sel = [r for r in reg if r.get("status") == "SELECTED"]
print("  SELECTED 行数", len(sel))
by_task = defaultdict(list)
for r in sel:
    by_task[(r["symbol"], r["horizon"], r["task"])].append((r["experiment_id"], r.get("timestamp_utc"), r.get("val_brier")))
multi = {k: v for k, v in by_task.items() if len(v) > 1}
print("  同一任务出现多个 SELECTED 的任务数:", len(multi))
for k, v in list(multi.items())[:6]:
    print("   ", k)
    for item in v:
        print("       ", item)

print("=== SELECTED 行的时间分布 ===")
ts = Counter(r.get("timestamp_utc", "")[:16] for r in sel)
for k, v in sorted(ts.items()):
    print("   ", k, v)

print("=== framework v2 窗口结果：门控是否让策略完全无暴露 ===")
w = list(csv.DictReader(open(os.path.join(ROOT, "EXPERIMENTS/results/framework_v2_windows.csv"), encoding="utf-8")))
print("  windows", len(w))
for r in w:
    print("   %-4s %-16s exposure=%.4f orders=%s degenerate=%s alpha=%s" % (
        r["window"], r["regime"], float(r["avg_exposure"]), r["n_orders"],
        r["degenerate"], r.get("alpha_vs_eq_bh", "")))

print("=== 门控表与研究窗口的关系（泄漏风险）===")
import json
cond = list(csv.DictReader(open(os.path.join(ROOT, "DATA/conditional_statistics.csv"), encoding="utf-8")))
print("  条件统计表 scopes:", sorted(set(r["scope"] for r in cond)))
print("  含 pooled(scope=pooled, symbol=ALL) 行数:", sum(1 for r in cond if r["scope"] == "pooled"))
gp = os.path.join(ROOT, "SRC/strategies/regime_gate.py")
src = open(gp, encoding="utf-8").read().splitlines()
for i, line in enumerate(src, 1):
    if "MIN_N_EFF" in line or "STRONG_N_EFF" in line or "MODERATE" in line or "def lookup" in line or "pooled" in line:
        print("   regime_gate.py:%d: %s" % (i, line.strip()[:100]))
