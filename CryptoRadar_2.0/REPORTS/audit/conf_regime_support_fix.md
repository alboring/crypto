# CONF-01 修复报告：confidence 的 regime 项此前恒为 0.5（决策层解包缺陷）

日期：2026-12-07 · 范围：修复一个**实现缺陷**，**未改动任何阈值、权重、模型、门控阈值、成本或仓位参数，未重训、未重选模型，未删除或覆盖任何历史结果**（修复前产物已完整归档）。
触发来源：`REPORTS/audit/activation_intersection_discrepancy.md` 附带发现 B。
归档：`EXPERIMENTS/results/post_p0_retrain/pre_conf_support_fix/`（修复前的 `post_p0_fix/`、`prob_analysis/`、`activation_debug/` 全量副本）。

> **本报告不是准入结论，也不主张任何有效性。** 修复后出现的暴露与成交只是「冻结激活条件在正确的 confidence 计算下终于可以被满足」的机械结果；底层 18 个任务仍然 **0 个通过准入**，其预测能力未因此改变。

## 1. 缺陷

`SRC/pipeline/run_strategies.py:238`（修复前）：

```python
for regime, row in frame["market_regime"].items():
    info = support.get(symbol, {}).get(regime)
    vals.append(info["hit_rate"] if info else 0.5)
```

`Series.items()` 产出的是 **(index, value)**，因此时间戳被绑定到 `regime`，regime 名被绑定到 `row`。随后的 `support.get(symbol, {}).get(regime)` 用**时间戳**去查 per-(symbol, regime) 支撑表，恒为 `None`，于是每一次都落到 `else` 分支取默认值 **0.5**。

后果：`confidence_overall = confidence_data × confidence_calibration × confidence_model_uncertainty × confidence_regime_support` 中的 regime 项**恒等于 0.5**，整个 confidence 维度被钉死在上限 **0.5**。这同时意味着 `conf ≥ 0.50` 这一条件在修复前等价于「其余三项全为 1.0」，且对 `confidence_calibration < 1.0` 的币种（ETH：1 − ECE = 0.909693）**在任何日期都不可能成立**。

修复前实测（`check_confidence_regime_support.py` 口径）：VAL/OOS × 3 币共 6 个 frame 的 `confidence_regime_support` 唯一值均为 0.5（nunique = 1）。

## 2. 修复

`SRC/pipeline/run_strategies.py:238-245` 改为遍历**取值**而非 `items()`：

```python
for regime in frame["market_regime"].to_numpy():
    info = support.get(symbol, {}).get(regime)
    vals.append(info["hit_rate"] if info else 0.5)
```

语义与原设计一致（`_regime_support` 的 VAL 口径 per-(symbol, regime) 命中率；该 regime 在 VAL 中不存在或样本 < 30 时仍取 0.5）。**未改动任何阈值、权重或模型。**

新增回归门禁 `SRC/audit/check_confidence_regime_support.py`（只读）：逐行比对「实际施加的 regime 支撑」与「支撑表取值」，不一致即非零退出；已接入 `.github/workflows/research-verify.yml`。

## 3. 修复前后对照（全部为事实，不含解读）

**表 1 · 十窗口（`conf_support_fix/before_after_by_window.csv`、`before_after_totals.csv`）**

| 窗口 | 激活日（前→后） | 门控∧激活（前→后） | 成交笔数（前→后） | 平均暴露（前→后） | 窗口收益（前→后） |
|---|---|---|---|---|---|
| W1 | 14 → 15 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 |
| W2 | 13 → 47 | 0 → **14** | 0 → **7** | 0 → 0.0856 | 0 → +0.0384 |
| W3 | 46 → 48 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 |
| W4 | 41 → 41 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 |
| W5 | 63 → 65 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 |
| W6 | 38 → 45 | 0 → **1** | 0 → **15** | 0 → 0.0014 | 0 → +0.0019 |
| W7 | 36 → 64 | 0 → **2** | 0 → **2** | 0 → 0.0208 | 0 → +0.0349 |
| W8 | 10 → 10 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 |
| W9 | 9 → 11 | 0 → 0 | 0 → 0 | 0 → 0 | 0 → 0 |
| W10 | 24 → 25 | 0 → **1** | 0 → **1** | 0 → 0.00007 | 0 → +0.0009 |
| **合计** | **294 → 371** | **0 → 18** | **0 → 25** | 0 → 4 个窗口有暴露 | — |

**表 2 · 决策层（`before_after_decision_layer.csv`）**

| split | 激活日 | conf 上限 | conf 均值 | conf ≥ 0.50 占比 | p ≥ 0.55 天数 | 门控可开仓日 |
|---|---|---|---|---|---|---|
| VAL | 65 → 96 | 0.5 → 0.90323 | 0.22819 → 0.30179 | 0% → 21.61% | 265 → 265（不变） | 5 → 5（不变） |
| OOS | 33 → 36 | 0.5 → 0.90323 | 0.30133 → 0.34809 | 0% → 10.30% | 276 → 276（不变） | 84 → 84（不变） |

**表 3 · 激活口径（`before_after_activation_scope.csv`）**

| 口径 | symbol-days | 激活日（前→后） |
|---|---|---|
| PATH A 全 OOS 切分 | 1296 → 1296 | 33 → **36** |
| PATH B 十窗口 | 5496 → 5496 | 294 → **371** |

**未变**：p 分布、p≥0.55 天数、门控可开仓日、隔离与前瞻检查（泄漏 0 / 前瞻违规 0 / 使用未来样本重建 0）、回测约束违规 0（修复后 25 笔成交仍 0 违规）、模型与校准产物（未重训）。

## 4. 事实解读（不含有效性主张）

1. **暴露出现的原因是机械的。** 修复前没有任何一天能同时满足「门控可开仓 ∧ p≥0.55 ∧ conf≥0.50」，因为 confidence 的上限被钉在 0.5，激活条件在机制上不可达（不是「模型很弱」，而是**判定式的一端恒等于上限**）。修复后 regime 项恢复为 VAL 支撑表取值，激活条件才第一次真正可判定。
2. **激活集合的形状随之改变。** 修复前 BTC 的 33 个激活日来自 `conf = 0.5`（恰好等于阈值）的 regime；修复后 BTC 在 `range_normal`（VAL 命中率 0.9032）等 regime 上 `conf = 0.90323`，远高于阈值；ETH 因 `confidence_calibration = 0.909693` 且存在命中率 0.68 的 regime，也开始出现激活日；SOL 的 `confidence_regime_support` 有效值使 conf 仍远低于 0.5。
3. **这不构成任何有效性证据。** 底层 18 个任务仍 **0/18 准入**；修复只改变「决策层是否允许开仓」，不改变模型预测能力。修复后 4 个窗口有暴露、25 笔成交、约束违规 0；W2 窗口收益 +3.84%（平均暴露 8.56%），W7 +3.49%（暴露 2.08%），W6 +0.19%，W10 +0.09% —— **这些数字没有基准对照、没有显著性检验，本报告不据此作任何方向性主张**，也不构成准入依据。
4. **历史结论仍然成立的部分**：0/18 准入、门控阈值过严、基准率跨窗口摆幅 40pp、四维分是 regime 依赖的反转指标 —— 这些结论与本次修复无关，修复不改变它们。

## 5. 本次未做 / 遗留

| 编号 | 事项 | 状态 |
|---|---|---|
| CONF-02 | SOL 的入选模型为**零特征**（M0 常数基准），`factors.loc[days, []].notna().mean(axis=1)` 得 NaN → `confidence_data` 与 `confidence_overall` 整列为 NaN | **未修**（登记在案）。不影响激活判定：SOL 的 `confidence_model_uncertainty` 最大仅 0.0569，即使 `confidence_data` 改为 1.0，conf 仍远低于 0.5 |
| 附带发现 A | 门控 tier 在两条路径下有 64 天差异（`regime_gate.py` 重建锚点随窗口首日变化） | 未改；对 act 与 gate_ok 均无影响 |
| 设计问题 | `confidence_regime_support` 的 hit_rate 实为「7 天与 30 天模型概率方向的一致率」（VAL 口径静态值），并非标签命中率 | 未改；属校准链形式缺陷（任务 1.1–1.6 / 草案 A-07…A-11）的范围 |
| legacy 路径 | `run_oos.py` 使用另一套决策层（`p_positive` 为 0/1 指示、`confidence_overall` 固定 1.0），不受本缺陷影响 | 未改；其产物为历史归档结果 |
| App 侧 | `RELEASE/app_research_bundle.json` 与 `app/src/main/assets/research_bundle.json` 含 decision 层 confidence 字段 | **已随本次修复重新生成并重出 release APK**：数据包 199038 字节（SHA-256 `e8bad8aef2fc12c6b69ed03bae50001ded04b35dd72364ebdb1d6d0086545b05`），APK 2251616 字节（SHA-256 `0a972a77838fc58f4d840fa33ec68473047664c72bafc2c9d8f984e68e0c3f78`），apksigner 校验 v2+v3 通过，APK 内 `assets/research_bundle.json` 与两个仓库副本三方一致 |

## 6. 产物

```
SRC/pipeline/run_strategies.py                        # 修复（1 处解包）
SRC/audit/check_confidence_regime_support.py         # 新增回归门禁（只读）
SRC/pipeline/compare_conf_support_fix.py             # 新增前后对照脚本
.github/workflows/research-verify.yml                # 接入新门禁
EXPERIMENTS/results/post_p0_retrain/pre_conf_support_fix/   # 修复前产物归档（17 文件）
EXPERIMENTS/results/post_p0_retrain/conf_support_fix/       # 修复后激活复现 + 前后对照
├── summary.json / path_A_full_split_days.csv / path_B_window_days.csv / day_level_diffs.csv
├── before_after_by_window.csv
├── before_after_totals.csv
├── before_after_decision_layer.csv
└── before_after_activation_scope.csv
EXPERIMENTS/results/post_p0_fix/                     # 修复后十窗口验证（覆盖前已归档）
EXPERIMENTS/results/post_p0_retrain/prob_analysis/   # 修复后概率/决策层分析（覆盖前已归档）
```

复现：

```powershell
python SRC\audit\check_confidence_regime_support.py     # 门禁：必须 OK
python SRC\pipeline\run_post_p0_validation.py            # 十窗口验证
python SRC\pipeline\run_prob_analysis.py                 # 概率与决策层
python SRC\pipeline\run_activation_debug.py <out_dir>    # 激活复现
python SRC\pipeline\compare_conf_support_fix.py         # 前后对照
```
