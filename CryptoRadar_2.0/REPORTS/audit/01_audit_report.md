# A. 全仓库独立审计报告

审计时间：2026-12-07 · 审计范围：`D:\crypto`（研究仓 + Android 应用）
审计依据：仓库内代码、配置、日志、登记表、预注册与报告；取证脚本 `SRC/audit/audit_probe.py`、`audit_registry_probe.py`

---

## 0. 结论摘要

| 层 | 判定 | 依据强度 |
|---|---|---|
| 时点纪律 / 无前视特征 | **PASS** | 代码 + 日志 |
| 标签口径与切分隔离 | **PASS** | 代码 + 预注册 |
| 成本与约束执行 | **PASS** | 0 违规（10 窗口 × 199 行日志） |
| 审计链与可复现机制 | **PARTIAL** | 机制在，但**快照哈希与部分版本指针已失效** |
| 对外结论（报告数字） | **FAIL（全部需重发）** | 报告早于最后一次重跑 1.5 小时 |
| 门控决策层 | **FAIL（存在未来信息进入决策）** | `regime_gate.py:90` + `conditional_stats.py` |
| 门控版 v2 评估 | **FAIL（零样本，结论不可用）** | `framework_v2_windows.csv` 10/10 窗口 exposure=0 |
| 模型有效性结论 | **维持"未证明"** | 0/18 准入，且证据链有上述断裂 |
| App 准入状态遵守 | 见 §7 与 issue 登记册 | 代码 |

**总判定：研究流程可以保留并继续使用；但 v1.3 的全部对外报告与 OOS 结论必须标记为"证据链待修复"，
在修复前不得据此做任何投资判断，也不得作为任何准入依据。**

---

## 1. 审计方法与取证范围

| 审计域 | 取证方式 | 产出 |
|---|---|---|
| 代码层泄漏与隔离 | 只读 Agent A 逐文件 + 独立探针复算 | §2 |
| 制品一致性与时效 | 只读 Agent B + 探针（哈希/行数/时间戳） | §3 |
| App 准入遵守 | 只读 Agent C 逐文件 | §7 |
| 历史运行时间线 | `EXPERIMENTS/logs/` 文件名 + 内容时间戳 | §4 |

取证脚本可复现：`python SRC/audit/audit_probe.py`、`python SRC/audit/audit_registry_probe.py`（只读）。

---

## 2. 代码层审计（时点纪律 / 泄漏 / 隔离）

### 2.1 通过项 [已证实]

| 检查 | 证据 |
|---|---|
| 日线特征只用 D 日及之前 | `SRC/features/factors.py`：全部因子由 `close.rolling(...)` / `shift()` 派生，无中心窗口 |
| 周线只用已收盘周 K | `SRC/data/dataset.py`：`np.searchsorted(weekly_close_ms, decision_ms, side="left") - 1`，取 `close_time < D+1 00:00` 的最后一根 |
| 资金费率 as-of | `SRC/data/dataset.py`：`merge_asof(..., allow_exact_matches=False)`，方向 backward，键为决策时点 |
| 标签口径 | `SRC/labels/labels.py`：`entry=open.shift(-1)`、`exit=open.shift(-(1+n))`、区间 `[D+1, D+1+N)` |
| 训练/验证隔离 | `SRC/pipeline/pipeline_common.py`：`split_masks` 按配置给出 train/val/oos，标签窗口跨越边界由任务帧自身可得性裁剪 |
| 校准只在 VAL 拟合 | `SRC/calibration/calibration.py`：`fit_calibrator(p_val, y_val)` |
| 模型选择只用 VAL | `SRC/pipeline/run_models.py`：`MD.select_best(candidates, val[features], y_val, ...)` |

### 2.2 关键缺陷：门控把全窗口统计喂进同窗口决策 [已证实]

- `SRC/analysis/conditional_stats.py`：对**整个研究窗口**（含 OOS 窗口）计算每个
  (币种, 周期, regime, 分档) 的历史概率与基准率，落盘 `DATA/conditional_statistics.csv`。
- `SRC/strategies/regime_gate.py:90`：`pooled_cell = gate.get(("ALL", int(horizon), regime, bucket))`
  —— 跨币池化格的统计量覆盖全窗口。
- `SRC/pipeline/run_strategies.py`：逐日调用 `regime_gate_lookup(symbol, 30, regime, bottom_score)`
  并写入 `gate_tier` 列。
- `SRC/backtest/engine.py`：`gate_ok = str(sig.get("gate_tier","")) in ("STRONG","MODERATE")`
  决定是否建仓。

**结论**：回测中的"是否开仓"依赖于**包含被评估窗口自身**的历史统计 → 未来信息进入交易决策。
即便门控不触发（实际结果见 §3.4），该代码路径本身不可用于任何有效性论证。

### 2.3 评价标准事后变更 [已证实]

暴露地板与 alpha CI 门槛是在**看到 v2 结果（9/10 退化、策略近乎不持仓）之后**引入的，
以 amendment A-04/A-05 形式登记 —— 登记动作本身合规（先写后跑），但**动机来自既有结果**，
因此它不能被当作"独立验证"，只能当作"新假设待检验"。

---

## 3. 制品一致性与时效审计

### 3.1 快照哈希已失效（严重）[已证实]

`SRC/audit/audit_probe.py` 重算 `DATA/raw/**` 每个文件的 SHA-256 与
`DATA/snapshot_manifest/stage1_data_snapshot_manifest.json` 比对：

| 数据集 | 清单哈希(前12) | 实际哈希(前12) | 清单行数 | 实际行数 |
|---|---|---|---|---|
| BTCUSDT_daily | b04a1180cd81 | **3a0561114b79** | 2288 | **3521** |
| BTCUSDT_funding_rate | 7a947dd9eb37 | **e7edc7618101** | 6953 | **8051** |
| ETHUSDT_daily | 3ebfb4c7c946 | **cb3c601982d8** | 2288 | **3521** |
| ETHUSDT_funding_rate | 191b869afeb9 | **b0f3114aaf3b** | 6953 | **8051** |
| SOLUSDT_daily | b1d66b7bd6d2 | **8e993e6f6f0e** | 2288 | **2309** |

8 个数据集匹配、5 个不匹配。根因：历史延长后 `build_manifest.py` **未被重跑**。
影响：`DELIVERY_MANIFEST.md`、`RELEASE/frozen_versions/`、`REPORTS/data_audit.md`
所声明的数据身份**均已不成立**；"可复现"这一主张当前**不成立**。

### 3.2 报告全面过时（严重）[已证实]

| 产物 | 时间戳 | 问题 |
|---|---|---|
| `REPORTS/model_report.md` | 2026-12-07T06:20Z | 早于最后一次重跑（07:49Z） |
| `EXPERIMENTS/results/stage3_model_summary.json` | 2026-12-07T07:49Z | 当前真值 |

抽样差异（探针输出）：

| 任务 | 报告记载 | 当前真值 |
|---|---|---|
| BTC_30 底部 | M1 / Brier 0.41621 / M0 0.25197 | M1 / 0.41621 / **M0 0.25815** |
| ETH_90 底部 | **M3(k=5)** / **0.17432** | **M4(hgb d3)** / **0.17811** |
| SOL_7 底部 | **M1** / **0.25824** | **M0** / **0.25359** |

→ 模型选择在历史延长后**发生了实质变化**（ETH_90 从筛选子集变成梯度提升），
而所有对外报告、18 张模型卡、`STATUS.md` 仍是旧轮次结论。

### 3.3 实验登记表混存两轮（重大）[已证实]

- 登记表 199 行：`VOID 1 / EVALUATED 81 / SELECTED 22 / FAILED 95`。
- SELECTED 行的 `timestamp_utc` 分两簇：**07:05–07:06 共 4 行**、**07:49–07:50 共 18 行**。
- 4 个任务同时存在两条互斥的 SELECTED（如 `ETH_90_bottom_opportunity_M3_logistic_subset_k5` 与
  `..._M4_hgb_depth3`），因为 `experiment_id` 内嵌模型名，模型一变 ID 就变，append-only 合并
  **无法替换旧行**，也没有字段标明哪一轮有效。
- `VOID` 行（OOS-v1）**在册** ✓，但它与两轮 SELECTED 混在同一张表里，无 run_id 区分。

### 3.4 门控版 v2 评估零样本（严重）[已证实]

`EXPERIMENTS/results/framework_v2_windows.csv`：10 个窗口 **全部** `avg_exposure=0.0000`、`orders=0`、
`degenerate=True`、alpha 全空。
→ **"10/10 退化"不是"策略无效"的证据，而是"门控一次都没开仓"的证据**。
`REPORTS/framework_v2_report.md` 把该结果解读为"策略更不活跃"，方向正确但**结论强度被高估**：
该运行**没有产生任何可用于评价的样本**，不能作为 FAIL 的证据，只能作为"门控参数不可用"的证据。

### 3.5 OOS 复用（重大）[已证实]

窗口 2025-10-01..2026-12-06 被评估于：
1. OOS-v1（06:10Z，作废）
2. OOS-v2（06:16Z，正式）
3. framework v2 的 W8/W9/W10（含该区间，07:xx）
4. 门控版 framework v2（同上）

amendment A-06 已**诚实承认**留出集被消耗并改为常设多窗口协议 ✓；
但 `REPORTS/oos_report.md`、`REPORTS/final_acceptance_report.md`、`STATUS.md`
仍以"一次性正式评估"的口径表述 → **表述与事实不一致**（属 §3.2 的过时问题）。

### 3.6 过拟合控制不可解释（重大）[已证实]

- PBO = 0.000，但候选策略族几乎全部零暴露/同质 → 秩相关退化，`REPORTS/post_study_diagnostics.md` 已标注不可解释 ✓。
- White Reality Check p = 1.00（无候选跑赢基准）—— 有效。
- DSR 对 OOS 冻结策略给出 z = −38.79 —— 有效但因策略零暴露而无意义。

---

## 4. 时间线（由日志与登记表重建）[已证实]

| 时刻 UTC | 事件 | 证据 |
|---|---|---|
| 05:45 | 首次抓取（5 年，2288 根） | `logs/01_data_acquisition.log` |
| 06:10 | OOS-v1（零成交，作废） | `logs/11_apk_build_v2.log` 之前，登记表 VOID 行 |
| 06:16 | OOS-v2（正式） | `EXPERIMENTS/results/oos_summary.json` |
| 06:20 | 报告定稿 | `REPORTS/*.md` mtime |
| 06:25–06:35 | A-04/A-05/A-06 登记 + 条件概率引擎 + 门控 | 预注册 §19ter/§19quater |
| 07:05 | 历史延长后第一轮重训（旧轮 SELECTED 4 行） | 登记表时间戳 |
| 07:48 | 门控版 framework v2（10/10 零暴露） | `framework_v2_windows.csv` |
| 07:49–07:50 | 历史延长后第二轮重训（新轮 SELECTED 18 行） | `stage3_model_summary.json` 生成时间 |
| — | `build_manifest.py` **未在延长后重跑** | 探针哈希比对 |

→ 关键：**最后一次重训（07:49）之后没有任何报告、模型卡、冻结版本被重生成**。

---

## 5. 数据可得性与统计方法审计

| 项 | 判定 | 证据 |
|---|---|---|
| 资金费率陈旧 | **需处理** | 数据质量报告显示 `funding_max_age_hours=152`（2026-12-01..06 沿用 11-30 结算值） |
| SOL 资金费率缺失 | 12 天（在预热区） | `DATA/quality_reports/data_quality_report.md` |
| F&G 回填 | **已知风险**，已降级为分层用 | `SPEC/data_dictionary.md` |
| 有效独立事件 | 方法可接受，**已 capped 到 n** | `SRC/analysis/conditional_stats.py` `effective_events` |
| 概率校准 | 等渗在 VAL 拟合 → OOS ECE 0.08~0.39 失准；8 任务未校准并已标注 | `stage3_model_summary.json` `calibration` |
| 基准率漂移 | **未在模型层处理** | 绝对 0.5 阈值 + 无漂移项；诊断显示窗口间摆幅 40pp |

---

## 6. 四维指标的跨市场状态稳定性（专项）

来自 `REPORTS/post_study_diagnostics.md` 与 `EXPERIMENTS/results/post_study_diagnostics.json`：

- 四维底部分与 30 日未来收益的 Spearman 在 **7/9 个任务中跨窗口翻转符号**；
- 分窗口看：下跌/震荡窗 **+0.38~+0.54**，上涨窗 **≈ +0.13**，W8 转负；
- 结论：**四维分是状态依赖的反转指标，不是稳定方向指标**。这既解释了它在单一下跌窗口被判"有效"，
  也解释了它在训练窗（上涨）方向对不上 —— 二者是同一现象的两面。

---

## 7. Android App 准入状态遵守

以只读 Agent C 的逐文件取证为准（见 `02_issue_register.md` 中 APP-* 条目）。
核心判定原则：**未准入模型不得输出正式交易建议**。
重点核查对象：研究快照页（只读）、四维实时告警链路（既有功能，其模型未通过研究准入）、
AI 只读审计边界、是否存在下单/撮合接口。

---

## 8. 问题分类（区分缺陷性质）

| 类别 | 条目 |
|---|---|
| **数据缺陷** | SNAP-01 快照哈希失效；DATA-01 资金费率陈旧段；DATA-02 F&G 回填风险；DATA-03 交叉校验窗口仅 400 天（ETH/SOL） |
| **代码缺陷** | CODE-01 门控未来信息；CODE-02 登记表跨轮替换失效；CODE-03 报告/模型卡非自动生成；CODE-04 配置与代码默认值双源 |
| **统计方法缺陷** | STAT-01 留出集被多次使用；STAT-02 基准率漂移未处理；STAT-03 门控版评估零样本；STAT-04 PBO 不可解释；STAT-05 事后引入评价标准 |
| **模型无效（证据支持）** | MODEL-01 0/18 优于无条件基准；MODEL-02 因子数与 OOS 劣化正相关 ρ=0.685 |
| **策略无效（证据不足）** | STRAT-01 无法判定：门控版零暴露，v1 版未用风险匹配基准且仅 1 窗口可比 |
| **治理缺陷** | GOV-01 报告未随重跑更新；GOV-02 OOS 口径表述与事实不符；GOV-03 生产配置未随研究状态版本化 |

---

## 9. 本次审计**没有**回答的问题 [证据不足]

1. 四维模型在**真实点差/滑点/部分成交**下的可执行性 —— 无逐笔或盘口数据，无法评估。
2. 链上、宏观、期限结构类因子是否有增量 —— 本数据集根本不含这些字段，无法评估。
3. 90 天任务在 9.3 年历史下的真实样本门禁 —— 需要先修复快照并重跑（本次审计不重跑）。
4. ChatGPT/Grok 连接器的私有库读取 —— 属外部授权，非研究问题。

---

## 10. 审计后系统可用性判定

| 用途 | 判定 |
|---|---|
| 作为"研究观察工具"提供条件概率参考 | **可用**（需标注窗口与 n_eff） |
| 作为"已验证策略"提供交易建议 | **不可用** |
| 作为"准入依据"驱动 App 下单/加仓 | **不可用** |
| 作为论文/报告引用 | **需重发**（§3.2） |
| 作为可复现研究交付 | **需先修快照与登记表**（§3.1/§3.3） |
