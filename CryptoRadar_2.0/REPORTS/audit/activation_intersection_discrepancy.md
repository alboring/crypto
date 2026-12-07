# 激活交集计数矛盾排查报告（只排查 · 未改逻辑）

日期：2026-12-07 · 范围：仅复现与核对，**未修改任何模型 / 阈值 / 门控 / 校准逻辑，未重训、未重选，未删除或覆盖任何历史结果**。
复现脚本：`SRC/pipeline/run_activation_debug.py` · 产物目录：`EXPERIMENTS/results/post_p0_retrain/activation_debug/`（7 个文件）。

## 0. 结论速览

| 口径 | 事实 |
|---|---|
| OOS 上满足 p≥0.55 且 conf≥0.50 的天数 | **33**（全部为 BTC；不是 0） |
| 十窗口上满足 p≥0.55 且 conf≥0.50 的天数 | **294**（不是 0；存档逐窗 14/13/46/41/63/38/36/10/9/24） |
| 门控可开仓 ∧ 激活 的交集 | **0**（两种总体下均为 0） |
| 「激活交集为 0」是否成立 | **成立**，但指的是**三方交集**（gate ∧ p ∧ conf），不是 p∧conf 的天数 |

两条代码路径**从未互相矛盾**：在同一 OOS 总体上两者给出完全相同的计数。矛盾来自 ① 读错了 CSV 列、② 一份历史报告的措辞错误、③ 两条路径的**统计总体不同**。

## a. 两条路径的关键代码位置

| 项 | PATH A（全切分） | PATH B（逐窗口） |
|---|---|---|
| 入口 | `SRC/pipeline/run_prob_analysis.py:74-102` | `SRC/pipeline/run_post_p0_validation.py:89-131` |
| 取数 | `:80` `build_signal_frames(cfg, data, split)` → `run_strategies.py:122-123` **受 `masks["oos"]` 约束** | `:98` `build_signal_frames(cfg, data, "oos", date_range=(start,end))` → `run_strategies.py:124-127` **绕过掩码，按日期区间取全部交易日** |
| regime support | `:77-81` `_regime_support(val_signals,"val")` → `_apply_regime_support` | `:89-91`（同上，VAL 口径） |
| 判定式 | `:97` `v >= 0.55 and c >= 0.50`（硬编码同对常量） | `:110-111` `p_positive >= activate_p & confidence_overall >= activate_conf`；阈值取自 `:83-84` `CONFIG/research_config.yaml → state_machine.activate_p_positive=0.55 / activate_confidence=0.50` |
| 门控口径 | `:96` `gate_ok_days` = tier ∈ {STRONG, MODERATE}（**独立于激活判定**） | `:109` 同义；`:114` 另算 `both_days` = gate_ok ∧ activation |
| 落盘 | `prob_analysis/decision_layer_activation.csv`（`activation_met=33`、`gate_ok_days=84`） | `post_p0_retrain/post_p0_fix_windows.csv`（`activation_met_days` / `gate_ok_days` / `gate_and_activation_days`） |
| 模型批次 | 两路径同源 `run_strategies.build_signal_frames` → `EXPERIMENTS/models/<sym>_<h>_<dir>_model.pkl`；`stage3_model_summary.json` 与 `post_p0_retrain/stage3_model_summary_run2.json` 同尺寸同时间戳（19:16:59）→ **同为 run2** |

## b. 差异点清单（逐项核对）

| # | 核对项 | 结果 |
|---|---|---|
| 1 | 预测文件 / 模型批次 | 同（run2，见上表） |
| 2 | p_positive 来源 | 同：`run_strategies.py:157` `frame["p_positive"] = ppos[cfg["horizons"][0]]` → **7 天底部机会模型**校准概率（非 30 天）；共同 1296 天 p 最大绝对差 **0.0**。注：`run_prob_analysis.py:74` 注释写作 “p_positive_30”，与实际取用字段不一致（仅注释） |
| 3 | confidence 计算与字段名 | 同字段 `confidence_overall`（`run_strategies.py:242-244`）；共同 1296 天 conf 最大绝对差 **0.0** |
| 4 | 判定式 ≥ 还是 > | 两处均 `>=`（0.55 / 0.50），无差异 |
| 5 | 日期对齐 | **唯一实质差异**：A 受 OOS 掩码约束（2025-10-01..2026-12-06，432 交易日 × 3 币 = 1296 symbol-days）；B 由 `date_range` 决定（2021-12-01..2026-12-06，10 窗合计 5496 symbol-days，含 OOS 起点之前的 4200 symbol-days） |
| 6 | 是否只统计某币种 / 某 horizon | 否；两路径均 3 币、均用 7 天决策层概率 |
| 7 | 是否要求「门控可开仓之后」才判激活 | 否，两路径都**独立**统计激活；交集是第三个独立量（`both` / `gate_and_activation_days`），两路径均为 0 |
| 8 | regime support 的 as_of 来源 | 同：均取 VAL（`_regime_support(val_signals,"val")`），不含 OOS 信息 |

**附带发现 A（tier 差异 64 天，不影响 act 与 gate_ok）**：`PointInTimeGate.lookup`（`SRC/strategies/regime_gate.py:149-157`）仅在 `decision_date − 上次重建日 ≥ REBUILD_DAYS(=7)`（`:107-108`）时重建，重建样本集为 `exit_date ≤ as_of`（`:127`）→ tier 取决于**重建锚点**。A 的锚点是 OOS 起点（2025-10-01），B 的锚点是每个窗口首日。共同 1296 天中 64 天 tier 不同（INACTIVE→WEAK 30、MODERATE→STRONG 11、STRONG→MODERATE 23），但 **gate_ok 翻转 0 天、act 不一致 0 天**。

**附带发现 B（confidence 的 regime 项恒为 0.5，两路径相同）**：`run_strategies.py:238` 写作 `for regime, row in frame["market_regime"].items():`，而 `Series.items()` 产出的是 **(index, value)**，因此时间戳被绑定到 `regime`、regime 名被绑定到 `row`；`:239` 的 `support.get(symbol, {}).get(regime)` 用时间戳查表，恒为 `None`，于是 `:240` 恒取默认 **0.5**。实测：VAL/OOS × 3 币共 6 个 frame 的 `confidence_regime_support` 唯一值均为 0.5（nunique = 1）。
后果：`confidence_overall = confidence_data × confidence_calibration × confidence_model_uncertainty × 0.5`，**上限恰为 0.5**（这与 `decision_layer_activation.csv` 中 conf_max = 0.5 一致）；ETH 的 `confidence_calibration` = 1 − ECE = 0.909693 → conf 上限 0.454846 < 0.50，**ETH 在任何日期都不可能满足 conf ≥ 0.50**；SOL 的 `confidence_model_uncertainty` 最大仅 0.0569 → conf 远低于 0.5；BTC 上限恰为 0.500000 → 33 个激活日全部落在 BTC。该项**不解释 33 与 294 的差异**（对两路径影响相同），只解释激活集合的形状。

## c. 复现后两边的计数

**表 1 · 按总体**（`activation_debug/reproduction_by_scope.csv`）

| 口径 | 日期范围 | symbol-days | act (p∧conf) | gate_ok | **gate ∧ act** |
|---|---|---|---|---|---|
| PATH A 全 OOS 切分 | 2025-10-01..2026-12-06 | 1296 | **33** | 84 | **0** |
| PATH B 十窗口合计 | 2021-12-01..2026-12-06 | 5496 | **294** | 190 | **0** |
| PATH B ∩ OOS 区间 | 2025-10-01..2026-12-06 | 1296 | **33** | 84 | **0** |
| PATH B ∖ OOS 区间 | 2021-12-01..2025-09-30 | 4200 | 261 | 106 | **0** |

PATH B 中落在 OOS 区间的 (symbol, date) 键集与 PATH A **完全相同**（A-only 0 / B-only 0，1296 = 1296）。

**表 2 · 逐窗对照存档**（`activation_debug/reproduction_by_window.csv`，10/10 窗口一致）

| 窗口 | 复现 act | 存档 `activation_met_days` | 复现 gate_ok | 存档 `gate_ok_days` | 复现 gate∧act | 存档 `gate_and_activation_days` |
|---|---|---|---|---|---|---|
| W1 / W2 / W3 | 14 / 13 / 46 | 14 / 13 / 46 | 21 / 56 / 21 | 21 / 56 / 21 | 0 / 0 / 0 | 0 / 0 / 0 |
| W4 / W5 / W6 | 41 / 63 / 38 | 41 / 63 / 38 | 2 / 0 / 1 | 2 / 0 / 1 | 0 / 0 / 0 | 0 / 0 / 0 |
| W7 / W8 / W9 | 36 / 10 / 9 | 36 / 10 / 9 | 5 / 3 / 51 | 5 / 3 / 51 | 0 / 0 / 0 | 0 / 0 / 0 |
| W10 | 24 | 24 | 30 | 30 | 0 | 0 |
| **合计** | **294** | **294** | **190** | **190** | **0** | **0** |

→ **33 与 294 的差额 261 全部落在 OOS 起点之前**（W1 14 / W2 13 / W3 46 / W4 41 / W5 63 / W6 38 / W7 36 / W8 10），不是判定差异；十窗口互不重叠，无重复计入（同一 symbol-date 最多出现 1 次）。

**表 3 · 分币种**（`activation_debug/activation_by_symbol.csv`）

| 币种 | OOS act 天 | OOS gate_ok | OOS gate∧act | 十窗口 act | conf 上限 | `confidence_calibration` | 能否达到 conf 0.50 |
|---|---|---|---|---|---|---|---|
| BTC | **33** | 12 | **0** | **294** | 0.500000 | 1.000000 | 能（恰好等于） |
| ETH | 0 | 39 | **0** | 0 | 0.454846 | 0.909693 | **不能**（结构上限 < 0.5） |
| SOL | 0 | 33 | **0** | 0 | NaN | 1.000000 | 实际不能（cert ≤ 0.0569） |

**表 4 · tier 差异样本（共同 1296 天内共 64 天；节选 12）**（`activation_debug/day_level_diffs.csv`、`tier_diff_transitions.csv`）

| 日期 | 币种 | p | conf | tier A → tier B |
|---|---|---|---|---|
| 2025-11-22 | ETH | 0.00000 | 0.45485 | STRONG → MODERATE |
| 2025-11-23 | ETH | 0.00000 | 0.45485 | STRONG → MODERATE |
| 2026-01-31 | ETH | 0.56000 | 0.09372 | STRONG → MODERATE |
| 2026-01-31 | SOL | 0.46520 | NaN | INACTIVE → WEAK |
| 2026-02-01 | BTC | 0.55469 | 0.13962 | STRONG → MODERATE |
| 2026-02-01 | ETH | 0.56000 | 0.09372 | STRONG → MODERATE |
| 2026-02-01 | SOL | 0.46520 | NaN | STRONG → MODERATE |
| 2026-02-02 | BTC | 0.55469 | 0.13962 | STRONG → MODERATE |
| 2026-02-03 | BTC | 0.55469 | 0.13962 | STRONG → MODERATE |
| 2026-02-03 | ETH | 0.56000 | 0.09372 | STRONG → MODERATE |
| 2026-02-03 | SOL | 0.46520 | NaN | INACTIVE → WEAK |
| 2026-02-04 | BTC | 0.55469 | 0.13962 | STRONG → MODERATE |

**表 5 · PATH B 独有（OOS 起点之前）的激活日，共 261 天；节选 12**（`activation_debug/path_B_window_days.csv`）

| 日期 | 币种 | 窗口 | p | conf | tier |
|---|---|---|---|---|---|
| 2022-02-20 | BTC | W1 | 0.71429 | 0.50000 | INACTIVE |
| 2022-02-21 | BTC | W1 | 0.78571 | 0.50000 | INACTIVE |
| 2022-02-22 | BTC | W1 | 0.78571 | 0.50000 | INACTIVE |
| 2022-02-23 | BTC | W1 | 0.71429 | 0.50000 | INACTIVE |
| 2022-04-03 | BTC | W1 | 0.71429 | 0.50000 | WEAK |
| 2022-04-04 | BTC | W1 | 0.71429 | 0.50000 | WEAK |
| 2022-04-05 | BTC | W1 | 0.78571 | 0.50000 | WEAK |
| 2022-04-06 | BTC | W1 | 0.78571 | 0.50000 | WEAK |
| 2022-04-07 | BTC | W1 | 0.71429 | 0.50000 | WEAK |
| 2022-04-09 | BTC | W1 | 0.71429 | 0.50000 | WEAK |
| 2022-04-10 | BTC | W1 | 0.71429 | 0.50000 | WEAK |
| 2022-04-11 | BTC | W1 | 0.71429 | 0.50000 | WEAK |

## d. 最终结论：激活交集到底是不是 0

1. **两条路径没有矛盾。** 在同一 OOS 总体上，PATH A 与 PATH B 给出相同的 act 计数（33）、相同的 p 与 conf（最大绝对差 0.0）、相同的 gate∧act（0）。差异全部来自统计总体与门控重建锚点。
2. **「激活交集为 0」成立 —— 但它指的是三方交集。** 门控可开仓（STRONG/MODERATE）∧ p≥0.55 ∧ conf≥0.50 = **0**：OOS 口径 1296 symbol-days 为 0、十窗口口径 5496 symbol-days 为 0、逐窗 10/10 为 0、分币种 3/3 为 0。
   机制（事实层面）：OOS 的 33 个激活日 tier 全部为 WEAK（25）或 INACTIVE（8），从未落在 STRONG/MODERATE；这 33 天 `confidence_overall` 恰为 0.50000 = 1.0(data) × 1.0(calibration) × 1.0(model_uncertainty) × 0.5(regime 项，见附带发现 B)，故 conf ≥ 0.50 判定在这些日子成立、门控档位不成立。门控来自标签侧 point-in-time regime 统计，confidence 来自模型概率侧，两者彼此独立。
3. **「逐窗口 activation_met_days = 0」不成立。** 存档 `post_p0_fix_windows.csv` 的 `activation_met_days` 逐窗为 14/13/46/41/63/38/36/10/9/24（合计 294）；为 0 的是同表的 `gate_and_activation_days`。该错误表述来自 `REPORTS/audit/post_p0_retrain_report.md` §5「……（激活日 0）」一句，与同报告 §2 表格「满足激活日 294 · 交集 0」自相矛盾。**该历史文件本次未做任何改动（保持原样可追溯）**，此处以勘误形式记录。
4. 因此，对交易触发口径而言：**模型在 OOS 上确实产生过 33 个满足概率+置信度阈值的日子（全部为 BTC，2026-04-27 ~ 2026-10-11），但这些日子门控档位均未达 STRONG/MODERATE，故未形成任何可开仓暴露**；「激活交集为 0」作为触发口径成立，「p∧conf 天数为 0」不成立。
5. 本次未修改任何模型、阈值、门控、校准逻辑，未重训/重选，未删除或覆盖历史结果，**不据此给出任何准入或有效性结论**。

### 本次未覆盖（证据边界）

- 附带发现 A（tier 的 64 天路径间差异，源于重建锚点）**未评估**其对回测暴露、成交与约束违规的影响（超出「只排查」范围）。
- 附带发现 B（regime 项恒 0.5）本次**只定位、未修复、未调参**；其修复方式、影响面与是否需要重跑全部下游结果，均属未决事项，不在本报告结论内。
- 表 4 中 `conf` 为 NaN 的样本：这些日子 `confidence_overall` 非有限值（乘积含非有限因子），两路径同值，不影响任何计数。
- `p_positive_30` 与 `p_positive` 同源于模型概率（`run_strategies.py:225-227`），`confidence_regime_support` 的 hit_rate 实为 7 天与 30 天模型概率的方向一致性（VAL 口径静态值），非标签命中率；本报告仅陈述代码事实，未作评价。

### 产物清单

```
EXPERIMENTS/results/post_p0_retrain/activation_debug/
├── summary.json                    # 两路径总计数
├── day_level_diffs.csv             # 共同 1296 天中 64 天 tier 差异明细
├── path_A_full_split_days.csv      # 1296 symbol-days 明细
├── path_B_window_days.csv          # 5496 symbol-days 明细
├── reproduction_by_scope.csv       # 表 1
├── reproduction_by_window.csv      # 表 2（与存档逐列比对）
├── activation_by_symbol.csv        # 表 3
└── tier_diff_transitions.csv       # tier 转移矩阵 + gate_ok 是否翻转
```
复现命令：`python SRC/pipeline/run_activation_debug.py`（只读，不写模型与结果表）。
