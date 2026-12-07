# 修复说明：ISO-01（purge 方向）与 LEAK-01（门控未来信息）

日期：2026-12-07 · 范围：**仅这两项 P0 修复**，未改动任何评分权重、阈值、准入门槛、
成本/滑点/仓位限制参数，未删除或覆盖任何历史 FAIL / VOID 记录，未做模型重训，未重发全量报告。

---

## 1. 改了哪些文件

| 文件 | 变更 | 对应问题 |
|---|---|---|
| `SRC/pipeline/pipeline_common.py` | `split_masks` 重写：purge 隔离带从"并入前区间"改为"从前一区间剔除"；新增读取 `purge_after_val_days`；新增 TRAIN→VAL / VAL→OOS 间隙校验（不足即抛错）；返回区间边界与间隙天数 | ISO-01 |
| `SRC/strategies/regime_gate.py` | 新增 `PointInTimeGate`：按重建日 **只使用标签出口日 ≤ 重建日** 的样本统计；周频重建（7 天，可配置）；原有 `load_gate`/`lookup` 保留但**降级为描述性**（整窗表），不再进入交易决策 | LEAK-01 |
| `SRC/analysis/sample_records.py`（新增） | 逐样本记录 (symbol, horizon, regime, bucket, **exit_date**, y, net_return)；exit_date = 标签出口所在交易日（index+1+N）；窗口未闭合的样本直接剔除（永不可观测） | LEAK-01 |
| `SRC/pipeline/run_strategies.py` | 决策层门控改用 `PointInTimeGate.lookup(..., as_of=信号日)`；原整窗查表函数改名 `descriptive_gate_lookup` 并标注"仅描述性" | LEAK-01 |
| `SRC/audit/check_split_isolation.py`（新增） | 验收脚本：统计 TRAIN/VAL 的标签出口跨界行数 | ISO-01 |
| `SRC/audit/check_gate_point_in_time.py`（新增） | 验收脚本：证明门控只用决策日之前的信息，并对比旧整窗表 | LEAK-01 |
| `SRC/audit/smoke_after_p0_fixes.py`（新增） | 端到端冒烟：信号→门控→回测，**不写任何结果文件** | 两项 |

**未改动**：`CONFIG/research_config.yaml`（门槛与参数）、`SPEC/experiment_preregistration.md` 的既有结论、
`SRC/features/baseline.py`（四维定义）、成本模型、任何模型/超参、任何历史结果文件。

## 2. 关键逻辑变化

### ISO-01
- 旧：`train_end = train_end + purge`、`val_end = val_end + purge` → 隔离带被**并入**前一区间，
  导致 VAL 的标签出口落入 OOS。
- 新：区间边界即配置值；purge 带是**相邻区间之间的空隙**，用开区间掩码显式剔除；
  并强制校验 TRAIN→VAL 与 VAL→OOS 的实际间隙 ≥ 对应 purge 天数，不足直接抛错（失败而非静默泄漏）。
- 现在同时**读取并使用**了此前从未被读取的 `purge_after_val_days`。

### LEAK-01
- 旧：门控表由 `conditional_stats.py` 对**全研究窗口**计算并落盘，决策层直接查表
  → 评估窗口自身的历史统计参与了同窗口的交易决策。
- 新：
  1. `build_sample_records` 为每个样本记录**标签出口日**；
  2. `PointInTimeGate` 在重建日 T 只取 `exit_date ≤ T` 的样本，重算 rate / Wilson CI / n_eff / tier；
  3. 决策日 D 使用**不晚于 D 的最近一次重建**，故任何决策所依赖的样本，其标签出口日都 ≤ D；
  4. 跨币池化（`ALL`）同样遵守时间截止（由同一批样本按时间聚合得到，而非另读整窗表）。

**阈值未动**：STRONG n_eff≥12 且 CI 下界>基准率；MODERATE n_eff≥8 且 edge≥0.08；
WEAK n_eff≥5 且 edge>0；INACTIVE 其余 —— 与 amendment A-05 完全一致。

## 3. 验证结果（实跑）

### ISO-01
```
splits: TRAIN 2017-08-17..2024-06-30 | VAL 2024-10-01..2025-06-30 | OOS 2025-10-01..2026-12-06
gaps: TRAIN->VAL 93 days (purge 90) | VAL->OOS 93 days (purge 90)
purge-band rows on the calendar: 184
sym    h       train train_leak     val_leak
BTC    7        1399          0            0
BTC    30       1399          0            0
BTC    90       1399          0            0
ETH    7        1399          0            0
ETH    30       1399          0            0
ETH    90       1399          0            0
SOL    7        1399          0            0
SOL    30       1399          0            0
SOL    90       1399          0            0
PASS: VAL->OOS leakage = 0 and TRAIN->VAL leakage = 0 for every symbol x horizon
```

### LEAK-01
```
sample records: 20202 rows | exit date range 2020-09-09 .. 2026-12-06
BTC    OOS days= 432 | tier differs from whole-window table: 258 (59.7%) | look-ahead violations: 0
ETH    OOS days= 432 | tier differs from whole-window table: 251 (58.1%) | look-ahead violations: 0
SOL    OOS days= 432 | tier differs from whole-window table: 288 (66.7%) | look-ahead violations: 0
rebuilds: 186 | 使用未来样本的重建: 0
PASS: the decision gate uses only information observable at the decision day
```

**含义**：旧的整窗门控与事前信息口径的门控在 OOS 期间有 **58%~67%** 的币种日 tier 不同
（审计当时以"仅 TRAIN 表 vs 全窗口表"两个极端比较，估计为 23.5%；point-in-time 实现按周扩展，
落在两个极端之间，因此差异更大）。这说明 LEAK-01 对既有决策层结论的影响**大于**审计的初始估计。

## 4. 尚未做（按指示）

- 未重训模型、未重跑 OOS、未重发任何报告或模型卡；
- 快照清单未重建（SNAP-01 仍开放；棘轮基线仍为 5）；
- 现有 `EXPERIMENTS/results/*` 仍是**修复前**运行的产物，**不得**与修复后的代码混用解读。
