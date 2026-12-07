# 原始四维共振基线（冻结版本 v1.0-frozen）

> 状态：**FROZEN**（基线配置冻结）
> 冻结时间：2026-12-07（Stage 0，训练前）
> 来源：CryptoRadar Android 应用既有实现，**未经本 Agent 改写**。

---

## 1. 提取来源与版本

| 基线组件 | 源文件 | 关键位置 | 版本 |
|---|---|---|---|
| 底部四维评分 | `app/src/main/java/com/cryptoradar/app/domain/engine/BottomScoreCalculator.kt` | `scoreMayerMultiple` L176-184、`scoreDualWilderRsi` L247-254、`scoreFundingRate` L272-280、`scoreFearGreedIndex` L293-301、`classifyZone` L303-309 | git 工作区快照（本仓库非 git 仓库，以文件 SHA-256 标识） |
| 顶部四维评分 | `app/src/main/java/com/cryptoradar/app/domain/engine/TopScoreCalculator.kt` | `scoreMayerMultiple` L127-136、`scoreDualWilderRsi` L138-146、`scoreFundingRate` L149-157、`scoreFearGreedIndex` L159-167、`classifyZone` L169-173 | 同上 |
| 分批建仓 | `app/src/main/java/com/cryptoradar/app/domain/engine/BottomBatchCalculator.kt` | L13-14、`calculate` L22-85 | 同上 |
| 分批止盈 | `app/src/main/java/com/cryptoradar/app/domain/engine/TopBatchCalculator.kt` | 30/40/30 @ P0/+8%/+15% | 同上 |
| 告警冷却 | `app/src/main/java/com/cryptoradar/app/domain/engine/BottomAlertPolicy.kt` | L4（12 小时）、`dueSymbols` L6-20 | 同上 |
| 指标口径文档 | `docs/SPEC.md` | §3.1、§3.1.2、§3.3 | 同上 |

基线文字规格：`SPEC/master_task.md` §5.2「原始四维共振基线」要求 Agent 不得静默重写、删减或改变其定义。本文件即为提取并冻结的结果。

---

## 2. 底部四维共振评分（BottomScoreCalculator，最大 100 分）

输入：日线收盘价序列、已完成的周线收盘价序列、永续资金费率（十进制小数）、Fear & Greed 指数（0-100，可为 null）。

1. **Mayer Multiple（最大 30 分）**：`Ratio = 最新收盘价 / SMA_200D`
   - `Ratio < 0.65` → **30**
   - `0.65 <= Ratio < 0.80` → **20**
   - `0.80 <= Ratio < 0.90` → **10**
   - 其他 → **0**
   - 若日线不足 200 根，`isPartialSma = true`，SMA 取可用全部收盘价均值（Kotlin：`computeMayerFromValid` L155-162）。
2. **双周期 Wilder RSI(14)（最大 25 分）**
   - `日线 RSI < 30` **且** `周线 RSI < 38` → **25**
   - 仅 `日线 RSI < 30` → **15**
   - 其他 → **0**
   - RSI 采用 Wilder 平滑：首个 14 个变化取简单均值，其后 `avg = (avg*(p-1) + gain)/p`（L210-244）。周线 RSI 只使用**已完成**的周 K 线。
3. **永续资金费率（最大 25 分，比较十进制原值）**
   - `< -0.0003` → **25**
   - `-0.0003 <= r < -0.0001` → **15**
   - `-0.0001 <= r < 0.0` → **5**
   - 其他 → **0**
4. **Fear & Greed 指数（最大 20 分）**
   - `<= 12` → **20**
   - `13..20` → **12**
   - `21..30` → **5**
   - 其他 → **0**

总分 = 四维之和（0-100）。**分区**：`>= 75` 高赔率底部共振区；`50..74` 左侧观察区；`< 50` 常规波动区。

## 3. 顶部四维过热评分（TopScoreCalculator，最大 100 分）

输入与底部完全一致（同一最新价、同一日/周 Wilder RSI、同一资金费率、同一 F&G）。

1. **Mayer Multiple（最大 30 分）**：`>= 1.80` → 30；`>= 1.55` → 20；`>= 1.35` → 10；否则 0。`isPartialSma = true` 时该维度**封顶 10**。
2. **双周期 Wilder RSI(14)（最大 25 分）**：日线 `> 75` 且周线 `> 78` → 25；日线 `> 75` 或周线 `> 75` → 15；否则 0。
3. **永续资金费率（最大 25 分）**：`>= 0.0005` → 25；`>= 0.0002` → 15；`>= 0.0001` → 5；否则 0。
4. **Fear & Greed（最大 20 分）**：`>= 85` → 20；`75..84` → 12；`68..74` → 5；否则 0。

**分区**：`>= 70` 高危过热止盈区；`50..69` 右侧派发观察区；`< 50` 常规波动区。默认顶部告警阈值 70。

## 4. 原始分批计划（决策层基线）

- **建仓（BottomBatchCalculator）**：4 档权重 15% / 20% / 30% / 35%，限价 = `P0 * (1 - 折价%)`，默认折价 0% / 5% / 10% / 15%。输出各档限价、USDT 金额、数量、加权平均成本 `Total_USDT / Total_Coins`、相对 P0 的安全垫。**不含手续费与滑点**。
- **止盈（TopBatchCalculator）**：30% @ P0、40% @ `P0*1.08`、30% @ `P0*1.15`。同样不含费用与滑点。
- **告警冷却**：底部与顶部各自独立 12 小时冷却（`BottomAlertPolicy.COOLDOWN_MILLIS`）。

## 5. 基线复现的实现要求

1. 逐条对应上表阈值，不允许四舍五入或边界改写（例如 `Ratio < 0.65` 是严格小于，`r < -0.0003` 是严格小于）。
2. Wilder RSI 的初值与递推必须与 Kotlin 实现逐位一致（`avgLoss == 0 && avgGain == 0` → 50；`avgLoss == 0` → 100；`avgGain == 0` → 0）。
3. 缺失周线时周线 RSI 维度记 0 分（Kotlin：`weeklyRsi != null && isFinite()` 守卫）。
4. 资金费率缺失时按 `0.0` 且 `isFallbackZero = true` 处理（对应 SPEC §2.3 现货无 SWAP 合约兜底）。

## 6. 本研究环境对基线的已知偏离（必须读）

| 偏离项 | 原始实现 | 本研究 | 原因 | 影响 |
|---|---|---|---|---|
| 价格源 | OKX `/api/v5/market/candles` | Binance 现货 `data-api.binance.vision/api/v3/klines` | 本机网络不可达 OKX（已记录失败证据） | 四维算术不变，指标绝对值存在交易所微差；同一实验内价格源保持一致 |
| 资金费率 | OKX `/api/v5/public/funding-rate`（预测费率） | Gate.io 永续 `/api/v4/futures/usdt/funding_rate`（**结算**费率） | 同上；且研究需时点可得值 | 研究使用「结算值 as-of」，与实盘预测费率口径不同，已在数据字典标注 |
| F&G | Alternative.me `?limit=1` | Alternative.me `?limit=0`（全历史） | 研究需要回溯 | 同一发布方同一口径，无差异 |

除上述数据源替换外，**四维定义、阈值、权重、分区规则与分批计划一律未改动**。

## 7. 与新模型的公平比较约束

新模型与本基线必须使用：相同数据窗口、相同信号时点（D 日收盘后）、相同执行时点（D+1 开盘）、相同成本模型、相同资金约束、相同评价指标。任何一方不得单独变更。
