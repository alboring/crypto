# AGENTS.md — CryptoRadar 2.0 研究项目

> 面向 **人类与 AI 共同接手** 的唯一入口。读完这一份就能安全地继续工作。

## 0. 一句话

面向 BTC / ETH / SOL **现货**的周期决策研究系统：底部机会 + 顶部风险，7/30/90 天独立预测，
分批买入 + 动态仓位。**当前状态：研究观察（RESEARCH_OBSERVATION）——没有任何模型通过准入，
不产生任何买入信号。**

## 1. 不可更改的边界（违反即作废）

| 项 | 内容 |
|---|---|
| 市场 | 仅现货 |
| 交易限制 | 不融资、不杠杆、不做空 |
| 标的 | BTC、ETH、SOL |
| 预测周期 | 7 / 30 / 90 天，**独立**预测 |
| 买入方式 | 分批买入 |
| 仓位方式 | 动态仓位 |
| 自动交易 | **不开发**；本项目不连接任何下单通道 |
| 四维共振模型 | 定义、阈值、权重**冻结**，见 `SPEC/baseline/original_four_dimension_baseline.md` |

## 2. 接手前必读（按顺序，15 分钟）

1. `SPEC/master_task.md` —— 主任务书（约束来源）
2. `STATUS.md` —— **当前结论看板**（先看这个）
3. `SPEC/experiment_preregistration.md` —— 预注册 + 修订 A-01…A-06（**任何实验前必读**）
4. `SPEC/glossary.md` / `SPEC/label_spec.md` / `SPEC/data_dictionary.md` —— 口径
5. `REPORTS/final_acceptance_report.md` —— 最终验收（逐条回答任务书 14 问）
6. `REPORTS/framework_v2_report.md` —— 评价框架 v2 与门控版结果
7. `SPEC/preregistration_v2_draft.md` —— v2 预注册草案（**未生效**；§8 有落地对照表）

> **读文档的顺序原则**：`STATUS.md` 是**当前**结论；`REPORTS/` 与 `REPORTS/audit/` 下的多数文件是**时点记录**，
> 其中的数字属于写就当时的状态，可能已被后续修复取代 —— 每份报告头部都写明日期，冲突时以 STATUS.md 与
> `REPORTS/audit/conf_regime_support_fix.md` 为准。历史文件一律保留原样，更正只能新增勘误，不得改写。

## 3. 目录地图

```
CryptoRadar_2.0/
├── AGENTS.md              ← 你在这里
├── STATUS.md              ← 结论看板
├── README.md              ← 面向人的总览
├── CHANGELOG.md           ← 变更史
├── DELIVERY_MANIFEST.md   ← 全部文件 + SHA-256
├── SPEC/                  规格（冻结）：主任务书 / 术语 / 数据字典 / 标签 / 预注册 / 冻结矩阵 / 基线
├── DATA/                  数据层：raw（原始快照）/ processed（缓存，可再生）/ 质量报告 / 快照哈希
├── CONFIG/                research_config.yaml（研究）· production_config.yaml（生产，未激活）
├── SRC/                   代码（见下）
├── EXPERIMENTS/           实验登记 / 筛选 / 预测 / 订单 / 冲突日志 / 日志
├── REPORTS/               六份报告 + 事后诊断
└── RELEASE/               模型卡 / 审批记录 / 冻结版本 / APK / 只读数据包
```

### SRC/ 模块职责

| 目录 | 职责 | 关键文件 |
|---|---|---|
| `common/` | 路径、YAML 解析、日志、指标 | `util.py` `metrics.py` |
| `data/` | 抓取、延长历史、快照清单、数据审计 | `fetch_market.py` `extend_history.py` `build_manifest.py` `stage1_audit.py` |
| `features/` | 因子与**冻结基线复现** | `baseline.py`（四维原文）`factors.py` `screening.py` |
| `labels/` | 标签与有效独立事件 | `labels.py` |
| `models/` | 模型族与选择 | `models.py` |
| `calibration/` | 概率校准 | `calibration.py` |
| `strategies/` | **regime 分层门控** | `regime_gate.py` |
| `portfolio/` | 仓位函数与资金分配 | `position.py` |
| `backtest/` | 执行模拟、**风险匹配基准** | `engine.py` `benchmarks.py` |
| `audit/` | **alpha 归因**、过拟合控制 | `attribution.py` `statistics.py` |
| `analysis/` | 条件统计、漂移期望 | `conditional_stats.py` `build_drift_expectations.py` |
| `pipeline/` | 编排入口（**按顺序读**）+ **只读维护入口**（条件表 + 漂移期望 + App 数据包） | 见 §5；`refresh_research_bundle.py` |

## 4. 工作纪律（每个接手者都必须遵守）

1. **先预注册，后实验。** 任何新实验必须先在 `SPEC/experiment_preregistration.md` 追加 amendment
   （写明假设、窗口、门槛、统计方法、为什么不看结果），**再**运行。
2. **不得在 OOS 上调参。** 留出集已被多次使用（见 A-06），常设协议是
   **滚动多窗口 walk-forward + 实盘漂移监控**。
3. **失败必须留痕。** 实验登记表 append-only；负结果、失败实验、作废实验都要保留并标注。
4. **不得为了让结论好看而改口径。** 成本、样本门禁、CI、暴露地板都是预注册的。
5. **缺失必须显式标记**，禁止静默填充/剔除/换源。
6. **不得跨币种合并训练标签**；跨币池化只允许用于门控统计量（见 A-05）。
7. **AI 只能只读审计**：解释、检查异常、提假设；不得改预测、改仓位、改阈值、改配置、下单。

## 5. 复现流水线（严格按此顺序）

```powershell
python SRC/data/fetch_market.py            # 重建原始快照（需网络）
python SRC/data/extend_history.py BTC ETH SOL   # 回溯历史（≥2017-08）
python SRC/data/fetch_fng.py
python SRC/data/build_manifest.py           # 重建快照哈希清单
python SRC/data/stage1_audit.py             # 数据质量 + 基线逐位复现校验
python SRC/pipeline/run_models.py           # 18 个任务：筛选/训练/校准/OOS 评价
python SRC/analysis/conditional_stats.py    # regime 条件概率表
python SRC/pipeline/run_selection.py        # VAL 选择：门控阈值/方案/权重/风险预算
python SRC/pipeline/run_framework.py        # 框架 v2：10 窗口 + 风险匹配基准 + alpha 归因
python SRC/analysis/build_drift_expectations.py
python SRC/pipeline/run_app_bundle.py       # 生成 App 只读数据包
python SRC/audit/check_confidence_regime_support.py   # 门禁：confidence 的 regime 项必须跟随 VAL 支撑表
python SRC/data/probe_orthogonal_factors.py           # A-13 阶段 2 只读探针（可选，需网络/代理）
$env:CRYPTO_RADAR_RUN_ID='run4'                       # 指定轮次（默认 run3）
python -m unittest discover -s SRC/tests               # 单测（决策层缺陷回归）
python SRC/pipeline/refresh_research_bundle.py      # 只读维护入口：条件表 + 漂移期望值 + App 数据包
python SRC/pipeline/build_delivery_manifest.py
```

Android 侧（仓库根目录 `D:\cryptopp\`）：
```powershell
$env:JAVA_HOME = 'D:\crypto\.toolchain\jdk17\jdk-17.0.21.1+2'   # 工作区内 JDK
cd D:\crypto
.\gradlew.bat :app:assembleRelease
```

随机种子固定 **20261207**；已验证同配置重跑逐位一致。

## 6. 关键文件位置

| 我想知道… | 看这里 |
|---|---|
| 现在到底什么结论 | `STATUS.md` |
| 四维模型原始定义 | `SPEC/baseline/original_four_dimension_baseline.md` |
| 时间/标签口径 | `SPEC/label_spec.md` |
| 每个字段从哪来 | `SPEC/data_dictionary.md` |
| 门槛与统计方法 | `SPEC/experiment_preregistration.md` |
| 原始数据在哪 | `DATA/raw/` + `DATA/snapshot_manifest/` |
| 每个任务的结果 | `EXPERIMENTS/results/stage3_model_summary.json` |
| 每条实验 | `EXPERIMENTS/experiment_registry.csv` |
| 逐窗 alpha | `EXPERIMENTS/results/framework_v2_windows.csv` |
| 条件概率表 | `DATA/conditional_statistics.csv` |
| App 展示什么 | `RELEASE/app_research_bundle.json` |
| 激活计数排查 | `REPORTS/audit/activation_intersection_discrepancy.md` |
| confidence 修复 | `REPORTS/audit/conf_regime_support_fix.md` |
| 正交因子探针（A-13 阶段 2） | `REPORTS/audit/orthogonal_factor_probe.md` |
| run4 终局判定（A-13 阶段 3） | `REPORTS/audit/run4_validation_report.md` |
| 实盘漂移监控真机验证清单 | `REPORTS/audit/app_live_drift_verification.md` |
| run3 验证（校准链修复后） | `REPORTS/audit/run3_validation_report.md` |

## 7. 常见坑（都踩过）

- `DATA/processed/` 是缓存，删了会自动重建；`DATA/raw/` 是原始证据，**不要动**。
- 脚本名不要用下划线开头（曾把一次性补丁混进源码树，已清理）。
- 登记表是 append-only：`run_models.py` 已改为按 `experiment_id` 合并，不要改回覆盖。
- OKX 在本机不可达；研究用 Binance/Gate.io 替代，**已在数据字典与基线偏离表登记**。
- `Series.items()` 产出 **(index, value)**：按 (regime, row) 解包会让查表键变成时间戳，
  静默落默认值（CONF-01）。改决策层 confidence 会连带改变激活集合与回测暴露，
  重跑后必须同步重出 App bundle 与 release APK。
- **一轮一目录**：新轮次的全部产物必须落在 `EXPERIMENTS/results/<run_id>/`（`SRC/pipeline/run_context.py`，
  环境变量 `CRYPTO_RADAR_RUN_ID`）。禁止写回上一轮目录；实验登记表是**唯一**的跨轮共享台账。
- **登记表只追加**：早期轮次的行不得删除或替换；旧轮 SELECTED 标 SUPERSEDED，新轮行带自己的 run_id。
- **漂移监控只读**：App 侧 `domain/engine/DriftMonitor.kt` 严格实现 A-06.2 四态规则，阈值 8/20/0.1 为预注册值，**不得**随实测调整。
- **校准器不得在 VAL 内自证**：校准拟合与族别选择只能用 TRAIN 的 out-of-fold 分数，
  VAL/OOS 只做评价（否则 VAL_ECE 会假性为 0）。
