# CryptoRadar 2.0 变更记录 (CHANGELOG)

## v1.1 — 2026-12-07 事后清理与审计缺陷修复

本节记录验收（Stage 8）之后、交付之前所做的**非研究结论性**变更。
研究结论、准入判定与 OOS 结果**未受影响**（见下方验证）。

### 1. 工作区清理（空间与可读性）

| 动作 | 释放 | 说明 |
|---|---|---|
| 删除 `.toolchain/jdk17.zip` | 182.3 MB | 下载压缩包，已解压后冗余；JDK 保留供重建使用 |
| 删除 `app/build/` | 196.8 MB | Gradle 中间产物与输出；`gradlew assembleDebug/assembleRelease` 可完整重建 |
| 删除 `CryptoRadar_2.0/DATA/processed/` | 13.5 MB | 因子/标签缓存；`run_models.py` 自动重建 |
| 删除 `D:\app` | 0.05 MB | 路径拼写错误遗留的工作区外目录 |
| 删除 28 个一次性脚手架脚本 | ~0.05 MB | `_patch*.py` / `_smoke.py` / `_collect*.py` 等，污染交付源码树 |
| **合计** | **约 389 MB** | 工作区 728 MB → **339 MB** |

所有删除均通过可恢复的回收站通道（`mavis-trash`）执行，**非永久删除**。

### 2. 归档（在清理前抢下）

- `app/build/outputs/mapping/release/mapping.txt`（43,145,259 字节）
  → `RELEASE/frozen_versions/r8-mapping-release.txt.gz`（3,114,026 字节，gzip）
  SHA-256 前缀 `60c462d35d929725`。
  理由：它是**已交付 release APK 的唯一反混淆依据**，随 `build/` 一起清掉将无法复现线上崩溃栈。

### 3. 审计缺陷修复

- **实验登记改为 append-only**：`SRC/pipeline/run_models.py` 原先每次重跑都整体覆写
  `experiment_registry.csv`，会连带抹掉其他阶段写入的行（本次即曾抹掉作废的 `OOS-v1` 行，
  需人工补回）。现改为按 `experiment_id` 合并覆盖、其余行保留。
  验证：重跑后登记表仍为 199 行（180 EVALUATED / 18 SELECTED / 1 VOID），VOID 行完好。

### 4. `.gitignore` 补强

新增 `/.toolchain/`、`/app/build/`、`/CryptoRadar_2.0/DATA/processed/`。
注意：仓库尚未 `git init`，现有忽略规则此前**并未生效**；`*.jks` 与 `keystore.properties`
必须在下一次 `git init` 前确认被忽略。

### 5. 清理后的可复现性验证

| 检查 | 结果 |
|---|---|
| 因子/标签缓存删除后自动重建 | PASS（6 个文件重建成功） |
| 18 个任务的选中模型、准入判定、OOS Brier 与清理前完全一致 | PASS（逐项相等，误差 < 1e-12） |
| 交付 APK 哈希未变 | PASS（release `0719826B…`、debug `9D4CDC7B…`） |
| 数据快照哈希未变 | PASS（原始 CSV 未触碰） |
| 登记表行数与内容 | PASS（199 行，VOID 行保留） |

### 6. 未决事项（仍需处理）

1. `.toolchain/`（303 MB 的 JDK）仍位于工作区内，建议迁到 `D:\toolchains\` 之类的项目外位置；
2. 工作区**仍未初始化 git**，研究产物缺少版本历史；
3. APK **未在设备/模拟器上运行验证**，只完成了编译、R8 打包与签名校验；
4. `REPORTS/post_study_diagnostics.md` 提出的 P0 评价框架改造尚未开始。

## v1.2 — 2026-12-07 评价框架 v2 与条件概率产品化

### 新增
- `SRC/analysis/conditional_stats.py`：regime 条件化历史概率引擎（702 行统计、259 个可用格，
  含 Wilson 95% CI 与有效独立事件数 n_eff）。
- `SRC/backtest/benchmarks.py`、`SRC/audit/attribution.py`、`SRC/pipeline/run_framework.py`：
  评价框架 v2（等暴露 / vol-target 基准、Newey-West alpha 归因、暴露地板、regime 分层）。
- `SPEC/evaluation_framework_v2_plan.md`、`REPORTS/framework_feasibility_spike.md`、
  `REPORTS/framework_v2_report.md`。
- App 研究快照页新增「历史条件概率（按当前 regime）」区块与 **regime v2**。

### 变更
- `SPEC/experiment_preregistration.md` 新增 **amendment A-04**（先于 v2 结果写入）。
- 因子层新增 `vol_30d_pct_rank_250d` / `vol_regime_v2` / `market_regime_v2`；
  regime v2 采用 250 日窗口，与 App 的 250 根日线一致，**实盘可复现**。
- `DATA/conditional_statistics.csv`、`RELEASE/conditional_statistics.json` 新增。
- `assets/research_bundle.json` 扩展至 148 KB（含 259 个条件概率格）。

### 关键结论（v2 框架）
- 10 个评估窗口中 **9 个退化**（平均暴露 0~2.8%，4 个窗口零成交），仅 1 个可比较；
- 可比较窗口的 alpha 95% CI 下界为负 → **FAIL**；
- 四维共振分**在下跌/震荡窗口有效**（rho +0.38~+0.54），上涨窗口接近无效 → 已产品化为条件概率表。

### 仍未决
决策层暴露地板与重新校准；regime 门控；实盘漂移监控；延长历史 / 改标签。

## v1.3 - 2026-12-07 工作区工程化整理（交接优化）

- 新增 **AGENTS.md**：人类与 AI 的唯一交接入口（边界、必读顺序、模块职责、复现流水线、
  文件位置索引、已踩过的坑）。
- 新增 **STATUS.md**：结论看板（当前状态、阶段判定、三个最关键数字、唯一被证明有价值的
  资产、当前不可做的事、下一步优先级）。
- **README.md** 重写：按角色给出「从哪里开始读」的入口表。
- 清理交付源码树中的 17 个一次性脚本（曾混入 SRC/pipeline、SRC/analysis 等目录）。
- 根 README.md 增加工作区路由头，指向两个协同项目。
- 交付清单重建：逐文件附 SHA-256。

### 背景结论（重跑后更新）

- 评价框架 v2 在启用 **regime 门控 + 暴露地板** 后，10 个评估窗口**全部退化**
  （门控在当前证据强度下几乎不触发，比较本身不成立）-> 门控阈值需在预注册前提下重新设计。
- 延长历史后 BTC/ETH 覆盖 2017-08-17 起 3521 根日线（9.3 年），90 天任务的样本门禁待重跑确认。
