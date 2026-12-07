# CONF-01 / CONF-02 修复报告：决策层 confidence 链的两个实现缺陷

日期：2026-12-07 · 范围：修复**实现缺陷**，**未改动任何阈值、权重、模型、门控阈值、成本或仓位参数，未重训、未重选模型，未删除或覆盖任何历史结果**（修复前产物已完整归档）。
触发来源：`REPORTS/audit/activation_intersection_discrepancy.md` 附带发现 B。
归档：`EXPERIMENTS/results/post_p0_retrain/pre_conf_support_fix/`（修复前的 `post_p0_fix/`、`prob_analysis/`、`activation_debug/`、`framework_v2_*.csv` 全量副本）。

> **本报告不是准入结论，也不主张任何有效性。** 修复后出现的暴露与成交只是「冻结激活条件在正确的 confidence 计算下终于可以被满足」的机械结果；底层 18 个任务仍然 **0 个通过准入**，其预测能力未因此改变。

## 1. CONF-01：confidence 的 regime 项恒为 0.5

`SRC/pipeline/run_strategies.py:238`（修复前）：

```python
for regime, row in frame["market_regime"].items():
    info = support.get(symbol, {}).get(regime)
    vals.append(info["hit_rate"] if info else 0.5)
```

`Series.items()` 产出的是 **(index, value)**，因此时间戳被绑定到 `regime`，regime 名被绑定到 `row`。随后的 `support.get(symbol, {}).get(regime)` 用**时间戳**去查 per-(symbol, regime) 支撑表，恒为 `None`，于是每一次都落到默认分支取 **0.5**。

后果：`confidence_overall = confidence_data × confidence_calibration × confidence_model_uncertainty × confidence_regime_support` 的 regime 项**恒等于 0.5**，confidence 维度被钉死在上限 **0.5**。于是 `conf ≥ 0.50` 等价于「其余三项全为 1.0」，且对 `confidence_calibration < 1.0` 的币种（ETH：1 − ECE = 0.909693）**在任何日期都不可能成立**。修复前实测：VAL/OOS × 3 币共 6 个 frame 的 `confidence_regime_support` 唯一值均为 0.5（nunique = 1）。

修复（`run_strategies.py:238-246`）：改为遍历**取值**：

```python
for regime in frame["market_regime"].to_numpy():
    info = support.get(symbol, {}).get(regime)
    vals.append(info["hit_rate"] if info else 0.5)
```

语义与原设计一致（VAL 口径 per-(symbol, regime) 命中率；该 regime 在 VAL 中不存在或样本 < 30 时仍取 0.5）。**未改动任何阈值、权重或模型。**

## 2. CONF-02：SOL 的零特征模型让 confidence 整列为 NaN

SOL 的入选模型是**零特征**的 M0 常数基准（`SOL_*_model.pkl` 的 `features == []`）。原写法：

```python
present = factors.loc[days, feats].notna().mean(axis=1)
```

在空列集合上取按行均值 → **NaN** → `confidence_data`、`confidence_overall` 整列为 NaN。

修复：特征为空时，data availability 按定义取 1.0（因子集平凡完整），并附注释说明该分支的来由。

**影响范围实测**：修复后**激活判定逐日不变**（OOS 激活日仍为 36，十窗口仍为 371）—— 因为 SOL 的 `confidence_model_uncertainty` 最大仅 0.0569，即使 data = 1.0，conf 也远低于 0.50。该修复的实际收益是：决策层不再输出 NaN，App 数据包中 SOL 的 confidence 变为有限值（`model_certainty 0.056854 / regime_support 0.0 / combined 0.0`），NaN 不再向下游传播。

## 3. 新增门禁与顺带修复的审计脚本

`SRC/audit/check_confidence_regime_support.py`（只读）：逐行比对「实际施加的 regime 支撑」与「支撑表取值」，不一致即非零退出。已接入 `.github/workflows/research-verify.yml`。实测：2115 行全部一致。

顺带修复的审计脚本缺陷：`check_split_isolation.py`、`check_gate_point_in_time.py`、`run_oos.py` 都用 **BTC 的索引**（3399 行）去掩码 **SOL**（2309 行），历史延长后必然崩溃（`Boolean index has wrong length: 3399 instead of 2309`）—— 即这两道泄漏门禁实际上长期处于「跑不起来」的状态。改为按币种各自建掩码后：

| 门禁 | 修复前 | 修复后 |
|---|---|---|
| `check_split_isolation.py` | 崩溃（IndexError） | PASS：9 组 symbol×horizon 的 TRAIN→VAL / VAL→OOS 标签出口跨界 **全 0** |
| `check_gate_point_in_time.py` | 崩溃（IndexError） | PASS：前瞻违规 **0**，使用未来样本的重建 **0**（186 次重建），tier 与整窗表差异 61.8%/65.3%/66.7% |

## 4. 修复前后对照（全部为事实，不含解读）

**表 1 · 决策层**（`conf_support_fix/before_after_decision_layer.csv`）

| split | 激活日 | conf 上限 | conf 均值 | conf ≥ 0.50 占比 | p ≥ 0.55 天数 | 门控可开仓日 |
|---|---|---|---|---|---|---|
| VAL | 65 → 96 | 0.5 → 0.90323 | 0.22819 → 0.20487 | 0% → 14.41% | 265 → 265（不变） | 5 → 5（不变） |
| OOS | 33 → 36 | 0.5 → 0.90323 | 0.30133 → 0.23634 | 0% → 6.87% | 276 → 276（不变） | 84 → 84（不变） |

> conf 均值与占比下降**不是** confidence 变差：修复前 SOL 的 NaN 被统计口径排除，修复后成为有限小值（≈0.0285）进入均值与分母。激活判定逐日不变。

**表 2 · 十窗口（`before_after_by_window.csv`、`before_after_totals.csv`）**

| 窗口 | 激活日（前→后） | 门控∧激活（前→后） | 成交笔数 | 平均暴露 | 窗口收益 |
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

**表 3 · 框架 v2：首次拿到基准对照**（`before_after_framework_v2.csv`、`EXPERIMENTS/results/framework_v2_windows.csv`）

预注册门槛：**alpha vs 等暴露 B&H 的 95% CI 下界 > 0**，且 **平均暴露 ≥ 2% 且成交 ≥ 3 笔**（否则该窗口不可比较）。

| 窗口 | regime | 策略收益 | 等暴露 B&H | 全仓 B&H | 平均暴露 | 成交 | 可比较 | alpha | t | CI 下界 |
|---|---|---|---|---|---|---|---|---|---|---|
| W1 | range_normal | 0 | NaN | −0.6983 | 0 | 0 | 否 | — | — | — |
| W2 | bear_normal | **+0.0384** | −0.4488 | −0.4376 | 8.56% | 7 | **是** | +0.000370 | 1.91 | **−0.000010** |
| W3 | bull_normal | 0 | NaN | +2.1723 | 0 | 0 | 否 | — | — | — |
| W4 | bull_normal | 0 | NaN | +0.7002 | 0 | 0 | 否 | — | — | — |
| W5 | bull_high | 0 | NaN | +0.7144 | 0 | 0 | 否 | — | — | — |
| W6 | bull_normal | +0.0019 | +0.2733 | +0.1092 | 0.14% | 15 | 否（暴露 < 2%） | +0.000005 | 0.46 | −0.000015 |
| W7 | bull_normal | +0.0349 | −0.1929 | +0.1959 | 2.08% | 2 | 否（成交 < 3） | +0.000203 | 1.77 | −0.000022 |
| W8 | bull_low | 0 | NaN | −0.1385 | 0 | 0 | 否 | — | — | — |
| W9 | bear_high | 0 | NaN | −0.1395 | 0 | 0 | 否 | — | — | — |
| W10 | bear_low | +0.0009 | −0.2941 | −0.6397 | 0.0068% | 1 | 否 | +0.000005 | 0.95 | −0.000006 |

**修复前**：10/10 窗口零暴露、零成交、**0 个可比窗口**。
**修复后**：**1 个可比窗口（W2）**，其 alpha 的 95% CI 下界为 **−0.000010 < 0** → **未通过预注册的 alpha 门槛**；其余 9 个窗口仍因暴露或成交不足而不可比较。

## 5. 事实解读（不含有效性主张）

1. **暴露出现的原因是机械的。** 修复前没有任何一天能同时满足「门控可开仓 ∧ p≥0.55 ∧ conf≥0.50」，因为 confidence 的上限被钉在 0.5，激活条件在机制上**不可达**。修复后 regime 项恢复为 VAL 支撑表取值，激活条件才第一次真正可判定。
2. **激活集合的形状随之改变。** 修复前 BTC 的 33 个激活日来自 `conf = 0.5`（恰好等于阈值）；修复后 BTC 在 `range_normal`（VAL 命中率 0.9032）等 regime 上 `conf = 0.90323`；ETH 因 `confidence_calibration = 0.909693` 且存在命中率 0.68 的 regime 也开始出现激活日；SOL 的 conf 仍远低于 0.5。
3. **这不构成任何有效性证据。** 底层 18 个任务仍 **0/18 准入**；修复只改变「决策层是否允许开仓」，不改变模型预测能力。唯一可比窗口 W2 的 alpha 虽为正（+0.037%，t = 1.91），但 CI 下界 −0.000010 未过门槛 —— **预注册判定仍是「不通过」**。
4. **历史结论仍然成立的部分**：0/18 准入、基准率跨窗口摆幅 40pp、四维分是 regime 依赖的反转指标 —— 这些结论与本次修复无关。

## 6. 本次未做 / 遗留

| 编号 | 事项 | 状态 |
|---|---|---|
| 设计问题 | `confidence_regime_support` 的 hit_rate 实为「7 天与 30 天模型概率方向的一致率」（VAL 口径静态值），并非标签命中率 | 未改；属校准链形式缺陷（任务 1.1–1.6 / 草案 A-07…A-11）的范围 |
| CAL-01 | `confidence_calibration` 取自样本内 ECE（BTC/ETH 在 VAL 上 ECE≈0 → cal=1.0），仍非样本外 ECE | 未改；同上 |
| 附带发现 A | 门控 tier 在两条路径下有 64 天差异（`regime_gate.py` 重建锚点随窗口首日变化） | 未改；对 act 与 gate_ok 均无影响 |
| legacy 路径 | `run_oos.py` 使用另一套决策层（`p_positive` 为 0/1 指示、`confidence_overall` 固定 1.0），不受这两个缺陷影响 | 仅修复了掩码崩溃；其产物为历史归档结果 |
| App 数据包 | 仍有 4 个字段级 NaN（`oos.strategy_table[2]` 的 sharpe/sortino/profit_factor/avg_win_loss_ratio，零成交导致除零） | 未改；**与本次两个缺陷无关**（来自 legacy OOS 策略表），属既有 APP-08 附注项 |

## 7. 产物

```
SRC/pipeline/run_strategies.py                        # CONF-01 + CONF-02 两处修复
SRC/audit/check_confidence_regime_support.py         # 新增回归门禁（只读）
SRC/pipeline/compare_conf_support_fix.py             # 前后对照脚本（含框架 v2）
SRC/audit/check_split_isolation.py                   # 掩码崩溃修复
SRC/audit/check_gate_point_in_time.py                # 掩码崩溃修复
SRC/pipeline/run_oos.py                              # 掩码崩溃修复
.github/workflows/research-verify.yml                # 接入新门禁
SRC/audit/snapshot_baseline.json                     # 棘轮基线收紧 5 → 0
EXPERIMENTS/results/post_p0_retrain/pre_conf_support_fix/   # 修复前产物归档
EXPERIMENTS/results/post_p0_retrain/conf_support_fix/       # 修复后激活复现 + 前后对照
├── summary.json / path_A_full_split_days.csv / path_B_window_days.csv / day_level_diffs.csv
├── before_after_by_window.csv / before_after_totals.csv
├── before_after_decision_layer.csv / before_after_activation_scope.csv
└── before_after_framework_v2.csv
EXPERIMENTS/results/post_p0_fix/                     # 十窗口验证（修复后）
EXPERIMENTS/results/framework_v2_windows.csv         # 框架 v2 + 基准对照（修复后）
EXPERIMENTS/results/post_p0_retrain/prob_analysis/   # 概率与决策层（修复后）
RELEASE/app_research_bundle.json + app/src/main/assets/research_bundle.json   # 数据包重出
RELEASE/apk/app-release.apk                          # release APK 重出：2251612 字节，SHA-256 17ca3cf779f6418a6ba87c82862921dce6e0b45967eac6b978a8870673261ede，v2+v3 签名通过
```

复现：

```powershell
python SRC\audit\check_confidence_regime_support.py     # 门禁：必须 OK
python SRC\pipeline\run_framework.py                    # 框架 v2 + 基准对照
python SRC\pipeline\run_post_p0_validation.py           # 十窗口验证
python SRC\pipeline\run_prob_analysis.py                # 概率与决策层
python SRC\pipeline\run_activation_debug.py <out_dir>   # 激活复现
python SRC\pipeline\compare_conf_support_fix.py        # 前后对照
python SRC\pipeline\run_app_bundle.py                  # App 数据包
```
