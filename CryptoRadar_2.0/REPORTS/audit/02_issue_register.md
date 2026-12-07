# B. 重大问题登记册

优先级：**P0** 阻断任何有效性结论；**P1** 影响结论可信度；**P2** 影响可维护性/流程。
每条含证据（文件路径 + 行号 / 实验记录）、影响、修复方向（**本次不执行**）。

| ID | 类别 | 严重度 | 标题 |
|---|---|---|---|
| SNAP-01 | 数据 | **P0** | 数据快照哈希已失效，"可复现"当前不成立 |
| LEAK-01 | 代码 | **P0** | regime 门控用全窗口统计决定同窗口交易 |
| ISO-01 | 代码 | **P0** | purge 隔离带被加进前一区间，VAL 标签出口落入 OOS |
| REPRO-01 | 治理 | **P0** | 已交付 OOS 结果无法由当前代码复现 |
| REPORT-01 | 治理 | **P1** | 报告与 18 张模型卡早于最后一次重跑 |
| REG-01 | 代码 | **P1** | 登记表混存两轮互斥 SELECTED |
| FREEZE-01 | 治理 | **P1** | 冻结版本记录未覆盖现行代码 |
| STAT-01 | 统计 | **P1** | 留出集被评估 4 次；报告口径仍称"一次性" |
| STAT-02 | 统计 | **P1** | 基准率漂移未在模型层处理 |
| STAT-03 | 统计 | **P1** | 门控版 v2 评估零样本（10/10 窗口 exposure=0） |
| STAT-04 | 统计 | **P2** | PBO 退化不可解释 |
| STAT-05 | 统计 | **P1** | 评价标准在见到结果后引入 |
| STAT-06 | 统计 | **P2** | A-04 声明的 40pp 规则未实现 |
| QUAR-01 | 治理 | **P1** | 预注册的隔离区被用于拟合 |
| CAL-01 | 代码 | **P1** | 决策层校准置信度取自样本内 ECE（恒 0）—— 2026-12-07 已修复 |
| CONF-01 | 代码 | **P1** | 决策层 confidence 的 regime 项恒为 0.5（2026-12-07 已修复） |
| CONF-02 | 代码 | **P2** | SOL 零特征模型 → confidence_data 整列 NaN（2026-12-07 已修复） |
| NEF-01 | 代码 | **P2** | n_eff 上限口径两处不一致 |
| MODEL-01 | 模型 | **P1** | 0/18 优于无条件基准（待重验） |
| MODEL-02 | 模型 | **P2** | 因子数与 OOS 劣化正相关 ρ=0.685 |
| STRAT-01 | 策略 | **P2** | **不可判定**：门控版零暴露，v1 仅 1 窗口可比 |
| DATA-01/02/03 | 数据 | **P2** | 资金费率陈旧段 / F&G 回填 / 交叉校验窗口短 |
| GOV-01 | 治理 | **P1** | 生产配置与研究状态脱节 |
| APP-01..05 | App | P1/P2 | 见 03_capability_assessment.md §5 |

---

## 1. SNAP-01（数据 / P0）快照哈希已失效

**证据** 探针 `SRC/audit/audit_probe.py` 重算 `DATA/raw/**` 的 SHA-256，与
`DATA/snapshot_manifest/stage1_data_snapshot_manifest.json` 比对：**8 匹配 / 5 不符**。
BTCUSDT_daily b04a1180→**3a056111**；BTCUSDT_funding_rate 7a947dd→**e7edc76**；
ETHUSDT_daily 3ebfb4c→**cb3c601**；ETHUSDT_funding_rate 191b869→**b0f3114**；SOLUSDT_daily b1d66b7→**8e993e6**。
实际行数 BTC 3521 / ETH 3521 / SOL 2309（自 2017-08-17 / 2020-08-11 起），清单仍记 2288 / 6953 / 6953。
根因：历史延长后 `SRC/data/build_manifest.py` 未重跑（时间线见 01_audit_report.md §4）。

**影响** `DELIVERY_MANIFEST.md`、`RELEASE/frozen_versions/`、`REPORTS/data_audit.md`
声明的数据身份全部失效；第三方无法用清单哈希验证任何数据。

**修复方向** 重跑清单与冻结版本 → 引入"清单哈希与磁盘不一致即失败"的守卫（CI）。

## 2. LEAK-01（代码 / P0）门控把全窗口统计喂进同窗口交易  **[已修复 2026-12-07]**

> 修复：决策层改用 PointInTimeGate（按周重建，只用标签出口日 ≤ 决策日的样本）；> 整窗表降级为描述性。验证：look-ahead 违规 **0**、使用未来样本的重建 **0**；> OOS 期间 tier 与旧整窗表有 58%~67% 不同。详见 REPORTS/audit/FIX_NOTES_iso01_leak01.md。

**证据**
- `SRC/analysis/conditional_stats.py:78` build_all 无日期过滤 → `:212` 落盘全样本统计；
- `SRC/pipeline/run_strategies.py:34,42,182,189` 逐日查表写入 gate_tier；
- `SRC/strategies/regime_gate.py:90` pooled_cell 取跨币池化（覆盖全窗口）；
- `SRC/backtest/engine.py:232` gate_tier 决定是否建仓。
- **量化（只读审计 A 实测）**：改用"仅 TRAIN 构建的门控表"，**305/1296（23.5%）个 OOS 币种日** tier 改变，
  **102/1089（9.4%）个 VAL 日**也改变 → VAL 选择（阈值/方案/权重/预算）被 OOS 条件化。
  表内样本量即全样本量（BTC/30/bear_high/score>=50：n=26 全样本 vs TRAIN-only n=19）。

**影响** 门控路径的任何回测结果都不能作为有效性证据。

## 3. ISO-01（代码 / P0）purge 隔离带被加进前一区间  **[已修复 2026-12-07]**

> 修复：purge 改为从前一区间剔除；读取 purge_after_val_days；新增间隙校验。> 验证：VAL→OOS 与 TRAIN→VAL 标签出口跨界行数均为 **0**（9 组 symbol×horizon）。> 详见 REPORTS/audit/FIX_NOTES_iso01_leak01.md。

**证据** `SRC/pipeline/pipeline_common.py:73,75,79-81`
train_end = train_end + purge、val_end = val_end + purge，掩码用 index <= train_end / <= val_end
→ 隔离带被**纳入**前一区间而非剔除。
实测：**29 个 TRAIN 行的 30 日标签出口落在 VAL 内**；**29 个 VAL 行（VAL 的 8.0%）标签出口落在 OOS 内**
（例：信号 2025-09-28 → 出口 2025-10-29）。配置项 `purge_after_val_days` **从未被读取**（`:72` 取的是 purge_after_train_days）。

**影响** VAL 标签部分由 OOS 价格决定 → 模型选择、校准器、全部策略超参被 OOS 污染。

## 4. REPRO-01（治理 / P0）已交付 OOS 结果无法复现

**证据** `RELEASE/approval_records/oos_evaluation_approval.json`（06:21:03Z）冻结 **B4 / g11 / (0.60,0.05)**；
`EXPERIMENTS/results/stage45_selection.json`（07:53）当前为 **B0 / g01 / (0.55,0.50)**；
`SRC/pipeline/run_oos.py` 读后者 → 重跑不能复现 `oos_summary.json`。

## 5. REPORT-01（治理 / P1）报告与模型卡全面过时

**证据** model_report.md mtime 06:20Z vs stage3_model_summary.json 07:49Z。
抽样：ETH_90 底部 M3(k=5)/0.17432 → **M4(hgb d3)/0.17811**；SOL_7 底部 M1/0.25824 → **M0/0.25359**；
BTC_30 底部 M0 基准 0.25197 → **0.25815**。18 张模型卡、STATUS.md、final_acceptance_report.md 同属旧轮次。

## 6. FREEZE-01（治理 / P1）冻结版本未覆盖现行系统

**证据** `RELEASE/frozen_versions/code_manifest.json`（06:22:56Z）**遗漏** regime_gate.py、conditional_stats.py、
run_framework.py、benchmarks.py、attribution.py、run_diagnostics.py；engine.py / pipeline_common.py /
run_strategies.py 哈希均不符；research_config_sha256 与 prereg_sha256 亦不符 → 预注册 §18 冻结清单不可验证。

## 7. REG-01（代码 / P1）登记表混存两轮互斥 SELECTED

**证据** 199 行；SELECTED 时间戳两簇（07:05–07:06 共 4 行、07:49–07:50 共 18 行）；4 个任务各有两条互斥 SELECTED
（experiment_id 内嵌模型名 → append-only 合并无法替换旧行，无 run_id 字段）；VOID 行在册 ✓。

## 8. 统计方法缺陷

- **STAT-01（P1）** 窗口 2025-10-01..2026-12-06 被评估 4 次（OOS-v1 06:10Z 作废、OOS-v2 06:16Z、
  framework v2 的 W8–W10、门控版 framework v2）。A-06 已承认，但 oos_report.md / final_acceptance_report.md /
  STATUS.md 仍以"一次性正式评估"表述。
- **STAT-02（P1）** 30 日基准率跨窗口 0.275↔0.672（40pp），模型层无漂移项、无状态条件化基准率
  （`SRC/features/factors.py` 无 base-rate 特征）。
- **STAT-03（P1）** `EXPERIMENTS/results/framework_v2_windows.csv`：10 窗口全部 avg_exposure=0.0000、orders=0、
  alpha 空 → "10/10 退化"应读作"门控一次未触发，评估无样本"，**不能**作为"策略更无效"的证据。
- **STAT-04（P2）** PBO=0.000 但候选族同质退化（已在 post_study_diagnostics.md 标注）。
- **STAT-05（P1）** A-03（06:25）触发原因写明"OOS-v1 判定为退化"；A-04 的修订理由引用**含 OOS 窗口**的 rho
  （`SRC/pipeline/run_framework_spike.py:154-158` 对 W1–W10 计算，含 W8–W10），与其"不使用任何 OOS 标签"声明冲突。
- **STAT-06（P2）** A-04 写明"基准率摆幅 >40pp 判 INSUFFICIENT_EVIDENCE"，
  `SRC/pipeline/run_framework.py:68,107-108` 只记录 min/max，全仓库无该判定。

## 9. QUAR-01（治理 / P1）预注册的隔离区被用于拟合

预注册 §3：预热区 2020-09-01..2021-11-30"不参与任何拟合与评价"；
`CONFIG/research_config.yaml` 的 train_start=2017-08-17 使 TRAIN 掩码自首根可用 K 线（2020-09-01）起算
→ 15 个隔离月被纳入拟合。

## 10. CAL-01（代码 / P1）决策层校准置信度取自样本内 ECE

校准器在 VAL 拟合（`run_models.py:146`）→ `metrics_val.ece` 在同一批行评分 → 9 个已校准任务 VAL ECE 全 0.0000；
`run_strategies.py:94,97` 直接取该值 → cal_conf=1.0，而 OOS ECE 为 0.07–0.39 → Confidence 分量被系统性虚高。

## 11. NEF-01（P2）n_eff 上限口径不一致

`SRC/labels/labels.py:87` 仅 max(1.0, neff)（不封顶 n）；`SRC/analysis/conditional_stats.py:51` 则 min(n, …)。
准入门禁用前者，条件统计用后者。

## 12. 数据与治理其他项

- **DATA-01（P2）** 资金费率陈旧段 152h（2026-12-01..06 沿用 11-30 结算值）；SOL 缺 12 天（预热区）。
- **DATA-02（P2）** F&G 回填风险（已降级为分层用）。**DATA-03（P2）** ETH/SOL 交叉校验仅 400 天。
- **GOV-01（P1）** production_config.yaml 的计数与 data_snapshot_sha256 指向已失效清单。

---

## 13. 明确不构成缺陷的事项（避免过度审计）

| 事项 | 判定 | 依据 |
|---|---|---|
| 四维基线被改写 | **未发生** | SPEC/baseline/…md 与 SRC/features/baseline.py 逐位一致；复现校验 0 不一致 |
| 历史 FAIL 被删除 | **未发生** | 登记表 95 行 FAILED 全在册；VOID 行在册 |
| PASS 门槛被降低 | **未发现** | 预注册 §17 与 CONFIG gates 一致；本次审计未改任何门槛 |
| 生产参数被改动 | **本次未改动** | git 工作区除新增审计文档外无参数改动 |
| 成本被当真实成交 | **未发生** | oos_report.md 明确标为保守假设并做三档敏感性 |

---

## 14. App 合规问题（只读审计 C，代码取证）

判据：未准入模型不得输出正式交易建议；AI 不得修改预测/仓位/阈值；不得存在下单接口。

| ID | 严重度 | 问题 | 证据 | 影响 |
|---|---|---|---|---|
| APP-01 | High | 实时链路以概率/胜率/挂单方案措辞呈现四维分，研究页之外无任何未准入提示 | SettingsScreen.kt:157-160 策略历史胜率/高分信号累计触发；strings.xml 通知标题 %1$s 底部共振 %2$d 分；BatchCalculatorCard.kt:551 分批抄底挂单方案；ResearchScreen.kt 与 DeepSeekRepository.kt 之外 grep 准入/研究/未准入 命中 0 | 研究判定 0/18 准入、策略 FAIL，实盘告警仍以已验证口径呈现 → 口径缺口。合规修复只能是静态提示文案，不得改评分/阈值/告警行为 |
| APP-02 | Medium | 看板内批量计算器缺少 Sheet 版免责声明 | BatchCalculatorCard.kt:84-300 无 disclaimer，对比 BottomBatchCalculatorSheet.kt:159/178 | 订单方案文本可复制到剪贴板却无仅作数量试算提示 |
| APP-03 | Medium | 历史卡直接打印 P_pos30，未标注未校准 | ResearchScreen.kt:396；该值即 ETH 未校准 H30 p_positive（0.538617） | 违反 production_config.yaml 的 uncalibrated_label_required: true |
| APP-04 | Medium | 18 任务准入总览不显示 task.calibration | ResearchBundle.kt:268 已解析但 ResearchScreen.kt:327-372 未渲染 | 8 个未校准任务在总览中无标识 |
| APP-05 | Low | 分批方案行渲染为空 | ResearchBundle.kt:277 读 plan，bundle 实际键 batch_plan | 版本卡信息缺失 |
| APP-06 | Low | App 自己的条件表免责声明覆盖 bundle 原文（丢掉未准入措辞） | ResearchScreen.kt:269 vs bundle conditional_statistics.disclaimer | 范围限制未被完整呈现 |
| APP-07 | Low | research_status 已解析但从未显示；strategy_gates 未解析 | ResearchBundle.kt:253；VersionCard:160-170 | 版本卡未显示 RESEARCH_OBSERVATION 状态 |
| APP-08 | Low | 解析失败时提示误导 | ResearchBundle.kt:152-155 runCatching→null；ResearchScreen.kt:78-83 未找到 research_bundle.json 资产 | 资产损坏被误报为缺文件，横幅消失 |
| APP-09 | Info | ResearchBundle 解析无单测 | app/src/test 仅覆盖 FlashCrash/Bottom*/Okx* | APP-05 可静默发布 |

### 通过项（App 合规）

| 项 | 判定 | 证据 |
|---|---|---|
| App 不得修改研究参数/输出 | PASS | 无 FileOutputStream/writeText/openFileOutput/cacheDir/filesDir 写入命中；ResearchBundle.kt:152-155 只读资产；SettingsDataStore.kt:406-420 无研究键 |
| 无下单/私有 API/钱包 | PASS | OkxApiService.kt 仅 4 个 public @GET；FearGreedApiService 仅 fng/；grep trade/order/passphrase/OK-ACCESS/hmac/mnemonic/wallet 命中 0；唯一 POST 是 DeepSeek chat/completions |
| AI 只读边界 | PASS | DeepSeekRepository.kt:63-80 只返回文本；:212-217 提示词禁止下单/改预测/改仓位；RadarViewModel.kt:884-918 仅写 audit 文本状态；suggested_tiers 在该路径从不生效 |
| 资产已随 APK 发布且三方一致 | PASS | assets/research_bundle.json SHA256 `c151e6ae…` == RELEASE/app_research_bundle.json == APK 内条目（2026-12-07 随 CONF-01/CONF-02 修复重出并重建 release APK：2251612 字节，SHA-256 `17ca3cf7…`，apksigner 校验 v2+v3 通过） |
| 概率口径标注（研究页 horizon 行） | PASS | ResearchScreen.kt:309 输出 probabilityLabel |

> 附注：bundle 由 Python json.dump 产生 4 个字面量 NaN（非标准 JSON），来源为 `oos.strategy_table[2]` 的 sharpe/sortino/profit_factor/avg_win_loss_ratio（零成交除零，**与 CONF-01/CONF-02 无关**）；AOSP org.json 解析成字符串 NaN
> 并被 optDoubleOrNull 的 isFinite() 过滤；但更严格的解析器可能整体加载失败（见 APP-08）。

## 15. CONF-01 / CONF-02（决策层 confidence 链）

| ID | 严重度 | 问题 | 证据 | 状态 |
|---|---|---|---|---|
| CONF-01 | High | `confidence_overall` 的 regime 项恒为 0.5：`_apply_regime_support` 把 `Series.items()` 的 (index, value) 解包成 (regime, row)，时间戳被当作 regime 去查支撑表，恒 miss → 每次落默认 0.5 | `SRC/pipeline/run_strategies.py:238`（修复前）；修复前 VAL/OOS × 3 币共 6 个 frame 的 `confidence_regime_support` nunique 均为 1；`REPORTS/audit/activation_intersection_discrepancy.md` 附带发现 B | **已修复（2026-12-07）**：改为遍历取值；新增只读门禁 `SRC/audit/check_confidence_regime_support.py` 并接入 CI；前后对照见 `REPORTS/audit/conf_regime_support_fix.md` |
| CONF-02 | Medium | SOL 入选模型为零特征（M0 常数基准），`factors.loc[days, []].notna().mean(axis=1)` 返回 NaN → `confidence_data` / `confidence_overall` 整列为 NaN | `EXPERIMENTS/results/models/SOL_*_model.pkl` 的 `features == []`；SOL OOS 432/432 行 conf 为 NaN；App bundle 因此含 4 个字段级 NaN（非标准 JSON，见 §14 附注） | **已修复（2026-12-07）**：特征为空时 data availability 取 1.0（因子集平凡完整）；实测激活判定逐日不变（OOS 36 天、十窗口 371 天），App 数据包中 SOL 的 confidence 变为有限值 |

> CONF-01 修复说明：修复前冻结激活条件（p≥0.55 且 conf≥0.50）在**机制上不可达**（conf 上限恒为 0.5），
> 10/10 评估窗口零暴露因此**不是**「信号弱」的证据。修复后 4/10 窗口出现暴露、25 笔成交、约束违规 0；
> 底层 18 个任务仍 0/18 准入，**暴露的出现不构成任何有效性结论**。

## 16. Amendment A-12：run3 校准链修复与隔离重跑（2026-12-07）

| ID | 严重度 | 问题 | 证据 | 状态 |
|---|---|---|---|---|
| CAL-01 | High | 校准器在 VAL 样本内拟合并按 VAL Brier 选型，VAL_ECE = 0 使 confidence_calibration 不具样本外含义 | `REPORTS/audit/post_p0_prob_analysis.md` §3；`REPORTS/audit/run3_validation_report.md` §2 | **已修复**：TRAIN 内 5 折交叉拟合，族别在 TRAIN 内按 pooled OOF Brier 选；VAL/OOS 不参与拟合与选型；证据门禁取 min(train_n_eff, val_n_eff) ≥ 15（比原门禁更严） |
| REG-02 | High | 实验登记表只给失败行写 run_id，且同 experiment_id 的旧轮次行被**替换**而非保留，违反 append-only | `SRC/pipeline/run_models.py` 合并段（修复前） | **已修复**：每行写 run_id；合并改为 append-only（只替换同轮同 id，旧轮 SELECTED 标 SUPERSEDED）。run3 后：372 行 / 18 SELECTED 全为 run3 / 20 SUPERSEDED / 1 VOID 保留 |
| ISO-02 | High | 审计脚本用 BTC 索引掩码 SOL（历史长度不同）→ 崩溃，`check_split_isolation.py` 与 `check_gate_point_in_time.py` 长期处于「跑不起来」状态 | `SRC/audit/check_split_isolation.py` / `check_gate_point_in_time.py` / `run_oos.py`（修复前 IndexError） | **已修复**：按币种各自建掩码；现 9/9 组合 0 泄漏、0 前瞻违规 |
| RUN-01 | Medium | 全部阶段共用 `EXPERIMENTS/results/`，新轮次会覆写旧轮次产物 | `SRC/common/util.py:RESULTS` 与 6 处硬编码路径 | **已修复**：新增 `SRC/pipeline/run_context.py`（一轮一目录，环境变量 `CRYPTO_RADAR_RUN_ID`）；run3 产物全部在 `EXPERIMENTS/results/run3/` |
| — | — | **run3 结果（事实）**：18 任务 1 PASS / 9 FAIL / 8 证据不足；ETH_7_top_risk 通过全部门禁；正式路径 A 仍 0 暴露、0 可比窗口；非准入观察性路径 B 有暴露但不判准入；止损线不触发 | `REPORTS/audit/run3_validation_report.md` | 记录 |

## 17. A-13 阶段 2/3 结论（2026-12-07）

| ID | 严重度 | 问题 | 证据 | 状态 |
|---|---|---|---|---|
| A-13-S2 | Info | 4 类正交候选因子的免费公开源可得性核查 | `REPORTS/audit/orthogonal_factor_probe.md`；`EXPERIMENTS/results/run4/probe/` | **全部 DROP、0 个通过**：唯一可交易量（年化永续资金费率代理）覆盖 6.2~6.9 年且归档不可变，但与四维量共线 max&#124;rho&#124; = 0.900，且项目因子池已含 funding_rate；3M 交割基差源（CM 归档 404 / Deribit 无过期清单 / OKX 无 USDT 交割）、稳定币借贷利率（CoinPaprika 402 / Aave 改版）、市值占比（总市值 400 / 历史 401、402）、链上宏观（CoinMetrics 403 + 实体聚类修订风险）均不可得 |
| A-13-S3 | High | 滚动 Walk-Forward + 悲观成本下的终局判定 | `REPORTS/audit/run4_validation_report.md`；`EXPERIMENTS/results/run4/` | **硬退出条款触发**：路径 A 10/10 窗口零暴露、0 可比窗口；0 个底部机会任务通过准入 → 系统定性为「Regime 条件概率观察与仓位纪律工具」，停止主动买入信号研发 |
