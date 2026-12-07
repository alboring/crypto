# run3 验证报告：校准链修复后的隔离重跑（Amendment A-12）

日期：2026-12-07 · run_id：`run3` · 产物目录：`EXPERIMENTS/results/run3/`
预注册：`SPEC/experiment_preregistration.md` §21（Amendment A-12，登记于任何 run3 结果产生之前）
本报告全部数字直接来自 `EXPERIMENTS/results/run3/` 的 JSON/CSV。

> **口径**：本报告陈述事实与预注册判据的对照结果。模型层出现 1 个通过准入的任务，
> 但**策略层结论仍未产生**：正式准入路径 A 依然零暴露。两条路径的定位见 §6 / §7。

## 0. 结论速览

| 项 | run2（修复前） | run3（本次） |
|---|---|---|
| 18 个任务的准入判定 | PASS 0 / FAIL 10 / INSUFFICIENT_EVIDENCE 8 | **PASS 1 / FAIL 9 / INSUFFICIENT_EVIDENCE 8** |
| 通过准入的任务 | — | **ETH_7_top_risk**（预测 ETH 7 日**下跌**概率） |
| 校准协议 | VAL 样本内拟合 + VAL Brier 选型 | **TRAIN 内 5 折交叉拟合**，族别在 TRAIN 内选 |
| VAL ECE（样本外） | 多个任务 = 0（样本内） | 0.0016 ~ 0.1897，**不再恒为 0** |
| CONSTANT_BASELINE 标注 | 无 | **8 个任务**（ETH_90×2、SOL×6） |
| 正式路径 A 暴露 | 0 窗口 / 0 成交 | **0 窗口 / 0 成交**（10/10 窗口退化） |
| 快照哈希不符 / 跨界 / 前瞻 / 约束违规 | 0 / 0 / 0 / 0 | **0 / 0 / 0 / 0** |

**止损判定（§8）：两个条件都不触发** —— 既不满足「0 个任务通过」，也不满足「路径 B 在悲观成本下无法产生下界 > 0 的 alpha」。
因此**不**按止损线把系统定性为「纯描述性 Regime 观察工具」，但**也**不产生任何买入信号许可。

## 1. 本轮修了什么（全部是工程缺陷，未动任何交易阈值）

| 编号 | 缺陷 | 修复 | 证据 |
|---|---|---|---|
| CONF-01 | `Series.items()` 的 (index, value) 被解包成 (regime, row)，regime 支撑恒为 0.5，confidence 上限锁死在 0.5 | 改为遍历取值 | `SRC/pipeline/run_strategies.py:238`；`SRC/audit/check_confidence_regime_support.py`（2115 行 0 不一致） |
| CONF-02 | SOL 入选模型零特征 → `confidence_data` 整列 NaN | 特征为空时 data availability = 1.0 | `SRC/pipeline/run_strategies.py:173-186` |
| CAL-01 | 校准器在 VAL 样本内拟合并按 VAL Brier 选型，`VAL_ECE = 0` | **TRAIN 内 5 折交叉拟合**；族别在 TRAIN 内比 pooled OOF Brier | `SRC/calibration/calibration.py:fit_calibrator_crossfit`；单测 `SRC/tests/test_decision_layer_fixes.py`（8 项全绿） |
| 门禁缺陷 | `check_split_isolation.py` / `check_gate_point_in_time.py` / `run_oos.py` 用 BTC 索引掩码 SOL → 崩溃，两道泄漏门禁长期未真正运行 | 按币种各自建掩码 | 两门禁现 9/9 组合 0 泄漏、0 前瞻违规 |
| 隔离缺陷 | 全部产物共用 `RESULTS/`，新轮次会覆写旧轮次 | 新增 `SRC/pipeline/run_context.py`：一轮一目录 | run3 全部产物在 `EXPERIMENTS/results/run3/`；`run1_pre_p0/`、`post_p0_retrain/` 未被覆写 |
| 登记表 | run_id 只写进失败行；同 experiment_id 的旧行被替换 | 每一行写 run_id；**append-only**：只替换同轮同 id，旧轮 SELECTED 标 SUPERSEDED | 372 行（199 旧 + 173 新），18 SELECTED 全为 run3，20 SUPERSEDED，VOID 1 行保留 |

**未改动**：四维模型定义/阈值/权重、成本口径、激活阈值（p≥0.55 ∧ conf≥0.50）、门控 n_eff/edge 门槛、准入 PASS 门槛、随机种子（20261207）。

## 2. 校准协议 v3 与样本外 ECE

- 每折用 TRAIN\fold_k 之外的数据拟合基模型 → 得到 TRAIN 全量 out-of-fold 原始概率；校准器只在这组分数上拟合。
- 等渗与 Platt 各自做同样的嵌套交叉拟合，比较 pooled OOF Brier（Brier 更低者胜，持平取 Platt）—— **VAL/OOS 标签不参与校准器的拟合或选择**。
- 证据门禁取 `min(train_n_eff, val_n_eff) ≥ 15`（比原 VAL-only 门禁**更严**，未放松任何样本门禁）。

| 任务 | 校准器 | isotonic OOF Brier | platt OOF Brier | VAL ECE（样本外） | OOS ECE |
|---|---|---|---|---|---|
| BTC_7_bottom | platt | — | — | 0.0742 | 0.0943 |
| BTC_7_top | platt | — | — | 0.0956 | 0.0978 |
| BTC_30_bottom | platt | — | — | 0.1082 | 0.1130 |
| BTC_30_top | platt | — | — | 0.1168 | 0.1066 |
| BTC_90_bottom / top | 未校准（证据不足） | — | — | 0.1523 / 0.1897 | 0.2190 / 0.2774 |
| ETH_7_bottom | platt | — | — | 0.0732 | 0.0856 |
| **ETH_7_top** | **platt** | **0.25522** | **0.25190** | **0.0692** | **0.0726** |
| ETH_30_bottom / top | 未校准（证据不足） | — | — | 0.0903 / 0.0730 | 0.0931 / 0.0765 |
| ETH_90_bottom / top | 未校准（证据不足） | — | — | 0.0321 / 0.0334 | 0.2314 / 0.2337 |
| SOL_7_bottom / top | platt | — | — | 0.0101 / 0.0016 | 0.0862 / 0.0782 |
| SOL_30_bottom / top | platt | — | — | 0.0493 / 0.0484 | 0.0968 / 0.0989 |
| SOL_90_bottom / top | 未校准（证据不足） | — | — | 0.0863 / 0.0837 | 0.1941 / 0.1966 |

> 「未校准」= `min(train_n_eff, val_n_eff) < 15`，按 A-03 规则拒绝校准（输出为原始模型分数），与 run2 口径一致。

## 3. 逐任务结果（来源：`run3/stage3_model_summary.json`）

| 任务 | 最优模型 | 判定 | VAL ECE | OOS ECE | OOS Brier | M0 OOS Brier | CONSTANT_BASELINE |
|---|---|---|---|---|---|---|---|
| BTC_7_bottom_opportunity | M3_logistic_subset_k3 | FAIL | 0.0742 | 0.0943 | 0.24855 | 0.24871 | 否 |
| BTC_7_top_risk | M3_logistic_subset_k3 | FAIL | 0.0956 | 0.0978 | 0.25241 | 0.25234 | 否 |
| BTC_30_bottom_opportunity | M4_hgb_depth2 | FAIL | 0.1082 | 0.1130 | 0.26554 | 0.25154 | 否 |
| BTC_30_top_risk | M4_hgb_depth2 | FAIL | 0.1168 | 0.1066 | 0.26546 | 0.25221 | 否 |
| BTC_90_bottom_opportunity | M1_four_dimension | INSUFFICIENT_EVIDENCE | 0.1523 | 0.2190 | 0.27208 | 0.26015 | 否 |
| BTC_90_top_risk | M4_hgb_depth2 | INSUFFICIENT_EVIDENCE | 0.1897 | 0.2774 | 0.29182 | 0.26270 | 否 |
| ETH_7_bottom_opportunity | M2_logistic_full_C0.1 | FAIL | 0.0732 | 0.0856 | 0.24656 | 0.25180 | 否 |
| **ETH_7_top_risk** | **M2_logistic_full_C0.1** | **PASS** | **0.0692** | **0.0726** | **0.24952** | **0.25468** | 否 |
| ETH_30_bottom_opportunity | M3_logistic_subset_k5 | INSUFFICIENT_EVIDENCE | 0.0903 | 0.0931 | 0.23730 | 0.25411 | 否 |
| ETH_30_top_risk | M3_logistic_subset_k3 | INSUFFICIENT_EVIDENCE | 0.0730 | 0.0765 | 0.24698 | 0.25455 | 否 |
| ETH_90_bottom_opportunity | M0_unconditional | INSUFFICIENT_EVIDENCE | 0.0321 | 0.2314 | 0.27706 | 0.27706 | **是** |
| ETH_90_top_risk | M0_unconditional | INSUFFICIENT_EVIDENCE | 0.0334 | 0.2337 | 0.27815 | 0.27815 | **是** |
| SOL_7_bottom_opportunity | M0_unconditional | FAIL | 0.0101 | 0.0862 | 0.24514 | 0.24531 | **是** |
| SOL_7_top_risk | M0_unconditional | FAIL | 0.0016 | 0.0782 | 0.24676 | 0.24690 | **是** |
| SOL_30_bottom_opportunity | M0_unconditional | FAIL | 0.0493 | 0.0968 | 0.24350 | 0.24407 | **是** |
| SOL_30_top_risk | M0_unconditional | FAIL | 0.0484 | 0.0989 | 0.24454 | 0.24506 | **是** |
| SOL_90_bottom_opportunity | M0_unconditional | INSUFFICIENT_EVIDENCE | 0.0863 | 0.1941 | 0.25406 | 0.25406 | **是** |
| SOL_90_top_risk | M0_unconditional | INSUFFICIENT_EVIDENCE | 0.0837 | 0.1966 | 0.25507 | 0.25507 | **是** |

**ETH_7_top_risk 的逐项门禁**（`admission_checks`）：样本门禁 ✓ · OOS 样本门禁 ✓ · OOS Brier 优于 M0 ✓（0.24952 < 0.25468）·
优于四维基线 M1 ✓（0.24952 < 0.25064）· 对数损失相对 M0 改善 ≥0.01 ✓ · OOS ECE ≤ 0.10 ✓（0.0726）· VAL 三子块稳定性 ✓ · 概率已校准 ✓（Platt）。

**读法（必须同时说明的限制）**：
1. 该任务是 `top_risk`，标签为 `label_down_7`（**下跌**概率），属**风险侧**模型，不是买入方向模型；
2. OOS Brier 的改善幅度很小（0.24952 vs 0.25468，约 0.5 个百分点），单窗口 OOS 已被多次使用（A-06）；
3. 模型选择在 VAL 上完成，VAL 指标因此是「选择后」指标；
4. **一个任务通过准入不改变系统状态**：系统仍处于研究观察，不产生任何买入信号。

## 4. CONSTANT_BASELINE 标注（A-12 §21.2）

最优模型即无条件基准（raw 概率标准差 = 0）的任务共 **8 个**：ETH_90_bottom / ETH_90_top / SOL_7_bottom / SOL_7_top /
SOL_30_bottom / SOL_30_top / SOL_90_bottom / SOL_90_top。它们的「概率」等于基准率而非模型判断，
已在 stage3 汇总、18 张模型卡与 run3 产物中显式标注，**不计入概率阈值触发统计**。

run3 决策层的触发统计（`run3/decision_layer/prob_analysis/decision_layer_activation.csv`）：

| split | p 中位 | p 最大 | p ≥ 0.55 天数 | conf 上限 | conf ≥ 0.50 天数 | 门控可开仓日 | **激活（p∧conf）** |
|---|---|---|---|---|---|---|---|
| VAL | 0.49261 | 0.53484 | **0** | 0.22522 | **0** | 5 | **0** |
| OOS | 0.47816 | 0.52761 | **0** | 0.29794 | **0** | 84 | **0** |

→ run3 的校准概率**整体低于 0.55**（OOS 最大 0.52761），且 confidence 没有任何一天达到 0.50：
冻结激活条件在 run3 上同样不可达。逐窗复现见 `run3/validation/post_p0_fix_windows.csv`（10/10 窗口 activation_met_days = 0）。

## 5. 勘误（来自 activation_intersection_discrepancy.md 的已核实结论）

- run2 的 `post_p0_fix_windows.csv` 中 **`activation_met_days` 实为 294**（逐窗 14/13/46/41/63/38/36/10/9/24），
  **为 0 的是三方交集 `gate_and_activation_days`**；此前「逐窗口 activation_met_days = 0」的表述是读错列，
  出自 `REPORTS/audit/post_p0_retrain_report.md` §5 的一句措辞错误（该历史文件保持原样，勘误以本节为准）。
- 两条计算路径（全切分 / 逐窗口）在同一 OOS 总体上给出完全相同的计数，差异来自统计总体与门控重建锚点，
  **不是**两条路径互相矛盾。

## 6. 正式准入路径 A（冻结触发规则：gate ∧ p≥0.55 ∧ conf≥0.50）

来源：`run3/framework_v2/framework_v2_windows.csv`、`run3/framework_v2/framework_v2_summary.json`

| 窗口 | regime | 策略收益 | 平均暴露 | 成交 | 可比较 | alpha vs C2 | CI 下界 |
|---|---|---|---|---|---|---|---|
| W1 | range_normal | 0 | 0 | 0 | 否 | — | — |
| W2 | bear_normal | 0 | 0 | 0 | 否 | — | — |
| W3 | bull_normal | 0 | 0 | 0 | 否 | — | — |
| W4 | bull_normal | 0 | 0 | 0 | 否 | — | — |
| W5 | bull_high | 0 | 0 | 0 | 否 | — | — |
| W6 | bull_normal | 0 | 0 | 0 | 否 | — | — |
| W7 | bull_normal | 0 | 0 | 0 | 否 | — | — |
| W8 | bull_low | 0 | 0 | 0 | 否 | — | — |
| W9 | bear_high | 0 | 0 | 0 | 否 | — | — |
| W10 | bear_low | 0 | 0 | 0 | 否 | — | — |

汇总：`windows=10` · `degenerate_windows=10` · `comparable_windows=0` · `alpha_ci_lower_bound_positive_windows=0` ·
`constraint_violations_total=0`。

**路径 A 的事实结论：正式准入路径在 run3 上依然零暴露、零成交、0 个可比窗口**，
因此**不存在任何策略层的 alpha 陈述**（无论正负）。

## 7. 【非准入观察性对照】路径 B（仅门控触发）

> **⚠ 本节不是准入路径。** 路径 B 是 Amendment A-12 §21.3 定义的 **Exploratory Counterfactual**：
> 仅以事前 `PointInTimeGate ∈ {STRONG, MODERATE}` 作为开仓许可（概率与置信度阈值不约束）。
> 它的结果 **不得** 用于判定策略通过准入，**不代表**已更换触发规则，**不得**写入任何准入结论。
> 来源：`run3/framework_v2/exploratory/exploratory_gate_only_windows.csv` / `_summary.json`
> （文件内 `status` 字段逐行标注 `EXPLORATORY_COUNTERFACTUAL_NOT_AN_ADMISSION_PATH`）。

| 窗口 | 策略收益 | 平均暴露 | 成交 | alpha vs C2 | NW(10) CI 下界 | block bootstrap CI 下界 | 悲观成本 alpha CI 下界 |
|---|---|---|---|---|---|---|---|
| W1 | −0.0628 | 9.76% | 13 | +0.000229 | −0.000321 | −0.000362 | −0.000324 |
| W2 | −0.0921 | 31.83% | 19 | +0.000176 | −0.000387 | −0.000335 | −0.000389 |
| W3 | +0.1091 | 20.58% | 4 | −0.000290 | −0.000774 | −0.000829 | −0.000775 |
| W4 | +0.1564 | 7.35% | 4 | +0.000350 | **+0.000049** | **+0.000069** | **+0.000048** |
| W5 | 0 | 0 | 0 | — | — | — | — |
| W6 | +0.0113 | 1.55% | 1 | +0.000034 | −0.000037 | −0.000041 | −0.000037 |
| W7 | +0.0756 | 8.50% | 8 | +0.000471 | −0.000052 | **+0.000067** | −0.000053 |
| W8 | +0.0020 | 0.28% | 3 | +0.000011 | −0.000023 | −0.000006 | −0.000023 |
| W9 | +0.0132 | 29.58% | 15 | +0.000447 | −0.000536 | −0.000301 | −0.000535 |
| W10 | −0.0244 | 19.08% | 12 | +0.000190 | −0.000252 | −0.000263 | −0.000253 |

汇总（探索性）：9/10 窗口有暴露 · 79 笔成交 · 0 约束违规 · 7 个可比窗口 ·
NW(10) CI 下界 > 0 的窗口 **1 个**（W4）· block bootstrap CI 下界 > 0 的窗口 **2 个**（W4、W7）·
悲观成本 CI 下界 > 0 的窗口 **1 个**（W4）。

**读法（限制）**：① 门槛值极小（W4 的 CI 下界约 +0.00005，即每笔约 0.005% 的量级）；
② W4 的策略绝对收益 +15.6% 低于同窗等暴露基准 +79.9%，正 alpha 来自 beta 调整后的残差项，不是「跑赢」；
③ W2、W9 的暴露高达 32%/30% 却出现负 alpha，说明门控单独触发会把仓位放在错误的时段；
④ **这些数字不构成任何准入证据**，只是「若只用门控会发生什么」的归因诊断。

## 8. 审计门禁（全部来自 run3 产物 / 门禁脚本输出）

| 检查 | 结果 |
|---|---|
| 快照清单哈希（audit_probe） | MISMATCH_COUNT = **0**（棘轮基线已收紧到 0） |
| TRAIN→VAL / VAL→OOS 标签出口跨界（9 组 symbol×horizon） | **0 / 0** |
| 门控前瞻违规 / 使用未来样本的重建 | **0 / 0**（186 次重建） |
| confidence regime 项一致性（2115 行） | **0 不一致** |
| 回测约束违规（路径 A / 路径 B） | **0 / 0** |
| 标签出口泄漏 | **0**（18 组） |
| 实验登记表 | 372 行；18 SELECTED（全为 run3）· 20 SUPERSEDED · 1 VOID 保留 · 173 个 experiment_id 跨轮重复（append-only 的预期结果） |
| 单测 | 8/8 通过（`python -m unittest discover -s SRC/tests`） |

## 9. 止损判定（Amendment A-12 §21.5）

| 止损条件 | 触发？ | 依据 |
|---|---|---|
| ① 0 个任务在 OOS Brier 优于 M0 且通过样本门禁与 ECE 门槛 | **否** | ETH_7_top_risk 通过全部准入门禁（OOS Brier 0.24952 < M0 0.25468，OOS ECE 0.0726 ≤ 0.10） |
| ② 正式路径 A 依然零暴露/零有效超额 **且** 路径 B 在悲观成本下亦无法对 C2 产生 CI 下界 > 0 的 alpha | **否** | 前半句成立（路径 A 0 暴露 / 0 可比窗口），但后半句不成立（路径 B 的 W4 在悲观成本下 CI 下界 +0.000048 > 0） |

**结论：止损线不触发。** 不把系统定性为「纯描述性 Regime 观察工具」，也**不**据此放宽或改动任何门槛。
系统状态维持 **研究观察（RESEARCH_OBSERVATION）**：不产生买入信号。

## 10. 本次未做

- 未改四维模型定义 / 阈值 / 权重 / 成本口径 / 激活阈值 / 门控门槛 / 准入 PASS 门槛；
- 未在 OOS 上调参；未把已用过的 OOS 窗口重新包装为独立测试集；
- 未删除任何历史 FAIL / VOID / SELECTED 记录（run2 指针文件已归档到 `post_p0_retrain/`）；
- 未使用路径 B 的结果做任何准入判断；
- 未重跑 `conditional_stats.py` 与 `DATA/processed/`：二者的输入未变，重跑只会覆写活产物。

## 11. 产物

```
EXPERIMENTS/results/run3/
├── stage3_model_summary.json          # 18 任务（PASS 1 / FAIL 9 / 证据不足 8）
├── stage45_selection.json             # VAL 选择（激活阈值仍为 0.55 / 0.50）
├── strategy_comparison_val.csv
├── models/ (18) · screening/ (18) · predictions/ (18) · model_cards/ (18)
├── decision_layer/prob_analysis/      # prob_quantiles / decision_layer_activation / calibration_spread / run1_vs_run3_oos / summary
├── decision_layer/activation_debug/   # path_A / path_B 逐日 + diffs + summary
├── validation/                        # 十窗口触发计数与门控档位
└── framework_v2/
    ├── framework_v2_windows.csv       # 路径 A（正式准入路径）
    ├── framework_v2_summary.json
    └── exploratory/                   # 路径 B（非准入观察性对照）
        ├── exploratory_gate_only_windows.csv
        └── exploratory_gate_only_summary.json
```

复现顺序：`run_models.py` → `run_selection.py` → `run_framework.py` → `run_exploratory_gate_only.py` →
`run_post_p0_validation.py` → `run_prob_analysis.py` → `run_activation_debug.py` → `run_model_cards.py` → `run_app_bundle.py`。
