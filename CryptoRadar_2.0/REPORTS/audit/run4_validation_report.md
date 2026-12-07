# run4 终局验证报告（Amendment A-13 阶段 3）

日期：2026-12-07 · run_id：run4 · 产物目录：EXPERIMENTS/results/run4/
预注册：SPEC/experiment_preregistration.md §22（Amendment A-13，已于 2026-12-07 获批）
本报告全部数字来自 EXPERIMENTS/results/run4/ 的 JSON/CSV 与 append-only 实验登记表。

> **路径 B 单独分节标注为「非准入观察性对照」，不参与任何准入判定。**

## 0. 结论速览

| 项 | run3 | run4 |
|---|---|---|
| 主评估协议 | 单一 OOS 窗口为主 + 框架 v2 辅助 | **滚动多窗口 Walk-Forward**（A-13 §22.1） |
| 准入成本口径 | 基准成本 | **悲观成本**（往返 0.60%） |
| 新增正交因子 | - | **0 个**（阶段 2 全部 DROP，见 orthogonal_factor_probe.md） |
| 模型层通过 | 1 | **1**（ETH_7_top_risk） |
| 其中底部机会任务通过 | 0 | **0** |
| 可比窗口（路径 A） | 0 | **0 / 10** |
| C2 alpha CI 下界 > 0（基准成本） | - | **0** 个窗口 |
| C2 alpha CI 下界 > 0（悲观成本） | - | **0** 个窗口 |

## 1. 硬退出判定（A-13 §22.5）

**触发：2 / 2 个条件成立。**

- 条件 1 触发：0 个底部机会（bottom_opportunity）任务通过准入
- 条件 2 触发：主要窗口对 C2 的 NW(10) 95% CI 下界不大于 0（悲观成本）

按 A-13 §22.5：立即终止主动买入信号研发（不加新因子、不调参、不改门槛），
系统定性为 **「Regime 条件概率观察与仓位纪律工具」**；后续工作全面转向
App 0.4 的实盘信号快照回填与 A-06 漂移监控。

## 2. 模型层结果（run4/stage3_model_summary.json）

| 任务 | 模型 | 判定 | VAL ECE | OOS ECE | OOS Brier | M0 Brier | CONSTANT_BASELINE |
|---|---|---|---|---|---|---|---|
| BTC_30_bottom_opportunity | M4_hgb_depth2 | **FAIL** | 0.1082 | 0.1130 | 0.26554 | 0.25154 | 否 |
| BTC_30_top_risk | M4_hgb_depth2 | **FAIL** | 0.1168 | 0.1066 | 0.26546 | 0.25221 | 否 |
| BTC_7_bottom_opportunity | M3_logistic_subset_k3 | **FAIL** | 0.0742 | 0.0943 | 0.24855 | 0.24871 | 否 |
| BTC_7_top_risk | M3_logistic_subset_k3 | **FAIL** | 0.0956 | 0.0978 | 0.25241 | 0.25234 | 否 |
| BTC_90_bottom_opportunity | M1_four_dimension | **INSUFFICIENT_EVIDENCE** | 0.1523 | 0.2190 | 0.27208 | 0.26015 | 否 |
| BTC_90_top_risk | M4_hgb_depth2 | **INSUFFICIENT_EVIDENCE** | 0.1897 | 0.2774 | 0.29182 | 0.26270 | 否 |
| ETH_30_bottom_opportunity | M3_logistic_subset_k5 | **INSUFFICIENT_EVIDENCE** | 0.0903 | 0.0931 | 0.23730 | 0.25411 | 否 |
| ETH_30_top_risk | M3_logistic_subset_k3 | **INSUFFICIENT_EVIDENCE** | 0.0730 | 0.0765 | 0.24698 | 0.25455 | 否 |
| ETH_7_bottom_opportunity | M2_logistic_full_C0.1 | **FAIL** | 0.0732 | 0.0856 | 0.24656 | 0.25180 | 否 |
| ETH_7_top_risk | M2_logistic_full_C0.1 | **PASS** | 0.0692 | 0.0726 | 0.24952 | 0.25468 | 否 |
| ETH_90_bottom_opportunity | M0_unconditional | **INSUFFICIENT_EVIDENCE** | 0.0321 | 0.2314 | 0.27706 | 0.27706 | 是 |
| ETH_90_top_risk | M0_unconditional | **INSUFFICIENT_EVIDENCE** | 0.0334 | 0.2337 | 0.27815 | 0.27815 | 是 |
| SOL_30_bottom_opportunity | M0_unconditional | **FAIL** | 0.0493 | 0.0968 | 0.24350 | 0.24407 | 是 |
| SOL_30_top_risk | M0_unconditional | **FAIL** | 0.0484 | 0.0989 | 0.24454 | 0.24506 | 是 |
| SOL_7_bottom_opportunity | M0_unconditional | **FAIL** | 0.0101 | 0.0862 | 0.24514 | 0.24531 | 是 |
| SOL_7_top_risk | M0_unconditional | **FAIL** | 0.0016 | 0.0782 | 0.24676 | 0.24690 | 是 |
| SOL_90_bottom_opportunity | M0_unconditional | **INSUFFICIENT_EVIDENCE** | 0.0863 | 0.1941 | 0.25406 | 0.25406 | 是 |
| SOL_90_top_risk | M0_unconditional | **INSUFFICIENT_EVIDENCE** | 0.0837 | 0.1966 | 0.25507 | 0.25507 | 是 |

> 与 run3 逐位一致（同种子、同特征集、同交叉拟合校准）；本轮的变量只有**评估协议**与**成本口径**。

## 3. 路径 A（正式准入路径）：滚动 Walk-Forward + 悲观成本

触发规则（冻结）：PointInTimeGate ∈ {STRONG, MODERATE} ∧ p_positive ≥ 0.55 ∧ confidence_overall ≥ 0.50

| 窗口 | regime | 基准收益 | 平均暴露 | 成交 | 可比较 | alpha vs C2 | CI 下界 | 悲观暴露 | 悲观成交 | 悲观收益 | 悲观 alpha | 悲观 CI 下界 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| W1 | range_normal | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W2 | bear_normal | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W3 | bull_normal | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W4 | bull_normal | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W5 | bull_high | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W6 | bull_normal | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W7 | bull_normal | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W8 | bull_low | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W9 | bear_high | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |
| W10 | bear_low | 0.0000 | 0.0000 | 0 | 否 | NaN | NaN | 0.0000 | 0 | 0.0000 | NaN | NaN |

框架 v2 汇总（run4/framework_v2/framework_v2_summary.json）：

| 项 | 值 |
|---|---|
| windows | 10 |
| degenerate_windows | 10 |
| comparable_windows | 0 |
| alpha_ci_lower_bound_positive_windows | 0 |
| alpha_significant_windows | 0 |
| pessimistic_alpha_ci_lower_bound_positive_windows | 0 |
| pessimistic_windows_with_exposure | 0 |
| pessimistic_total_orders | 0 |
| constraint_violations_total | 0 |
| base_rate_30d_min | 0.274725 |
| base_rate_30d_max | 0.672131 |

## 4. 触发统计（十窗口，run4/validation/post_p0_fix_windows.csv）

| 窗口 | 门控可开仓日 | 激活日(p∧conf) | 门控∧激活 | 暴露 | 成交 | 约束违规 |
|---|---|---|---|---|---|---|
| W1 | 21 | 0 | 0 | 0.0000 | 0 | 0 |
| W2 | 56 | 0 | 0 | 0.0000 | 0 | 0 |
| W3 | 21 | 0 | 0 | 0.0000 | 0 | 0 |
| W4 | 2 | 0 | 0 | 0.0000 | 0 | 0 |
| W5 | 0 | 0 | 0 | 0.0000 | 0 | 0 |
| W6 | 1 | 0 | 0 | 0.0000 | 0 | 0 |
| W7 | 5 | 0 | 0 | 0.0000 | 0 | 0 |
| W8 | 3 | 0 | 0 | 0.0000 | 0 | 0 |
| W9 | 51 | 0 | 0 | 0.0000 | 0 | 0 |
| W10 | 30 | 0 | 0 | 0.0000 | 0 | 0 |

激活复现（run4/decision_layer/activation_debug/summary.json）：PATH A 全切分 1296 行 / 激活 0；PATH B 十窗口 5496 行 / 激活 0；共同 1296 天中 tier 不同 64 天。

## 5. 【非准入观察性对照】路径 B（仅门控触发）

> **⚠ 非准入路径。** 路径 B 是 A-13 §22.3 定义的 Exploratory Counterfactual：仅以事前
> PointInTimeGate ∈ {STRONG, MODERATE} 作为开仓许可。**不得**用于判定准入，**不代表**
> 已更换触发规则。

| 项 | 值 |
|---|---|
| windows | 10 |
| comparable_windows | 7 |
| windows_with_exposure | 9 |
| total_orders | 79 |
| constraint_violations_total | 0 |
| alpha_ci_lower_bound_positive_windows | 1 |
| alpha_boot_ci_lower_bound_positive_windows | 2 |
| pessimistic_alpha_ci_lower_bound_positive_windows | 1 |

| 窗口 | 策略收益 | 平均暴露 | 成交 | alpha vs C2 | CI 下界 | bootstrap CI 下界 | 悲观 CI 下界 |
|---|---|---|---|---|---|---|---|
| W1 | -0.0628 | 0.0976 | 13 | 0.000229 | -0.000321 | -0.000362 | -0.000324 |
| W2 | -0.0921 | 0.3183 | 19 | 0.000176 | -0.000387 | -0.000335 | -0.000389 |
| W3 | 0.1091 | 0.2058 | 4 | -0.000290 | -0.000774 | -0.000829 | -0.000775 |
| W4 | 0.1564 | 0.0735 | 4 | 0.000350 | 0.000049 | 0.000069 | 0.000048 |
| W5 | 0.0000 | 0.0000 | 0 | NaN | NaN | NaN | NaN |
| W6 | 0.0113 | 0.0155 | 1 | 0.000034 | -0.000037 | -0.000041 | -0.000037 |
| W7 | 0.0756 | 0.0850 | 8 | 0.000471 | -0.000052 | 0.000067 | -0.000053 |
| W8 | 0.0020 | 0.0028 | 3 | 0.000011 | -0.000023 | -0.000006 | -0.000023 |
| W9 | 0.0132 | 0.2958 | 15 | 0.000447 | -0.000536 | -0.000301 | -0.000535 |
| W10 | -0.0244 | 0.1908 | 12 | 0.000190 | -0.000252 | -0.000263 | -0.000253 |

## 6. 审计门禁与登记表

| 项 | 值 |
|---|---|
| 实验登记表总行数 | 545 |
| run_id 分布 | {"run1": 199, "run3": 173, "run4": 173} |
| SELECTED 行（全部应为 run4） | 18 |
| SUPERSEDED 行 | 38 |
| VOID 行（必须保留） | 1 |

## 7. 边界

- 本轮只切换**评估协议**与**成本口径**，未加入任何新因子（阶段 2 全部 DROP）。
- 未改四维定义/权重/阈值、未改成本参数本身、未降低任何 PASS 门槛、未在 OOS 上调参。
- 路径 B 的结果不参与任何准入判定。
- run3 / post_p0_retrain / run1_pre_p0 目录未被覆写；实验登记表 append-only。

生成于：2026-12-07T14:25:52.396211+00:00