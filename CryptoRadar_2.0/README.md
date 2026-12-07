# CryptoRadar 2.0

面向 BTC / ETH / SOL **现货**的周期决策研究系统：识别底部机会与顶部风险，
对 7 / 30 / 90 天做**独立**预测，并给出分批买入与动态仓位的决策框架。

> **当前状态：研究观察（RESEARCH_OBSERVATION）。**
> 18 个预测任务 **0 个**通过预注册准入门槛，系统**不产生任何买入信号**。
> 先读 `STATUS.md`（结论看板），再读 `AGENTS.md`（交接指南）。

## 快速开始

| 我是 | 从这里开始 |
|---|---|
| 第一次来 | `STATUS.md` → `REPORTS/final_acceptance_report.md` |
| 接手开发 | `AGENTS.md` → `SPEC/experiment_preregistration.md` |
| 审计复现 | `DELIVERY_MANIFEST.md` → `DATA/snapshot_manifest/` → `EXPERIMENTS/logs/` |
| Android 侧 | 仓库根目录 `D:\cryptopp\` + `D:\crypto\docs\SPEC.md` |

## 目录

```
CryptoRadar_2.0/
├── AGENTS.md   STATUS.md   README.md   CHANGELOG.md   DELIVERY_MANIFEST.md
├── SPEC/      冻结规格：主任务书 / 术语 / 数据字典 / 标签规范 / 预注册(A-01..A-06) / 冻结矩阵 / 四维基线
├── DATA/      原始快照(raw) + 缓存(processed) + 质量报告 + 快照哈希清单
├── CONFIG/    research_config.yaml（研究）· production_config.yaml（生产，未激活）
├── SRC/       数据/特征/标签/模型/校准/策略/组合/回测/审计/分析 + pipeline 编排
├── EXPERIMENTS/ 实验登记 / 筛选 / 预测 / 订单 / 冲突日志 / 日志
├── REPORTS/   数据审计 · 基线 · 模型 · 策略 · OOS · 最终验收 · 事后诊断 · 框架v2
└── RELEASE/   模型卡 / 审批记录 / 冻结版本 / APK / 只读数据包
```

## 复现

```powershell
cd D:\crypto\CryptoRadar_2.0
python SRC/data/fetch_market.py
python SRC/data/extend_history.py BTC ETH SOL
python SRC/data/build_manifest.py
python SRC/data/stage1_audit.py
python SRC/pipeline/run_models.py
python SRC/analysis/conditional_stats.py
python SRC/pipeline/run_selection.py
python SRC/pipeline/run_framework.py
python SRC/analysis/build_drift_expectations.py
python SRC/pipeline/run_app_bundle.py
python SRC/pipeline/build_delivery_manifest.py
```

种子固定 20261207；已验证同配置重跑逐位一致。Android 侧见 `AGENTS.md` §5。

## 边界

仅现货 · 不融资不杠杆不做空 · 无自动交易 · 四维模型定义冻结 ·
未准入模型只能研究观察 · AI 只做只读审计。详见 `AGENTS.md` §1 与 §4。
