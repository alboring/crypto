# 数据字典 (CryptoRadar 2.0)

状态：**PRE_REGISTERED** → Stage 1 审计后转 **FROZEN**
数据快照标识：见 `DATA/snapshot_manifest/stage1_data_snapshot_manifest.csv`（每数据集一行，含 SHA-256）

---

## 0. 通用规则

| 规则 | 内容 |
|---|---|
| 时区 | 全部 UTC 存储；展示层再转用户时区 |
| 时间戳语义 | 日线 = 该 UTC 日 00:00:00 的开盘时刻；周线 = 该周周一 00:00:00 的开盘时刻；资金费率 = 结算时刻 |
| 首次可得时间 | 日线：D 日 23:59:59.999 UTC 收盘后；周线：周日 23:59:59.999 UTC 收盘后；资金费率：结算时刻当刻；F&G：该 UTC 日 |
| 缺失处理 | **禁止静默填充**。缺失以 NaN 保留并标记，缺失日的 `signal_eligible = false` |
| 异常处理 | 不做 winsorize / 剔除 / 换源；异常值原样保留并进入质量报告 |
| 修订/回填 | Binance 归档为**已结算**历史值，结算后不再修订；F&G 历史值存在事后回填风险，已在可用性日历逐日标记当日是否直接观测 |
| 计价 | USDT（USDT≈USD，未计入脱锚风险，单列为已知偏差） |
| 现货 | 仅现货成交价；资金费率来自永续合约，仅作为**情绪/仓位因子**，不构成本研究任何头寸 |

---

## 1. 价格数据（Binance 现货，主价格源）

| 字段 | 含义 | 单位 | 来源 | 原始频率 | 采样频率 | 时间戳语义 | 首次可得 | 缺失率 | 修订 | 可入特征 | 质量等级 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| open_time_ms | K 线开盘时刻 | ms | Binance `api/v3/klines` | 1d / 1w | 1d / 1w | 日/周开盘 UTC | D 收盘后 | 0 | 否 | 是 | A |
| open | 开盘价 | USDT | 同上 | 同上 | 同上 | 同上 | 同上 | 0 | 否 | 是 | A |
| high | 最高价 | USDT | 同上 | 同上 | 同上 | 同上 | 同上 | 0 | 否 | 是 | A |
| low | 最低价 | USDT | 同上 | 同上 | 同上 | 同上 | 同上 | 0 | 否 | 是 | A |
| close | 收盘价 | USDT | 同上 | 同上 | 同上 | 同上 | 同上 | 0 | 否 | 是 | A |
| volume | 基础币成交量 | 币 | 同上 | 同上 | 同上 | 同上 | 同上 | 0 | 否 | 是 | A |
| quote_volume | 计价币成交额 | USDT | 同上 | 同上 | 同上 | 同上 | 同上 | 0 | 否 | 是 | A |
| trades | 成交笔数 | 笔 | 同上 | 同上 | 同上 | 同上 | 同上 | 0 | 否 | 是 | A |
| taker_buy_base / taker_buy_quote | 主动买入量/额 | 币 / USDT | 同上 | 同上 | 同上 | 同上 | 同上 | 0 | 否 | 是 | A |
| close_time_ms | K 线收盘时刻 | ms | 同上 | 同上 | 同上 | 收盘 UTC | — | 0 | 否 | 否（仅时点） | A |

## 2. 资金费率（永续，主资金源）

| 字段 | 含义 | 单位 | 来源 | 原始频率 | 时间戳语义 | 首次可得 | 缺失率 | 修订 | 可入特征 | 质量等级 |
|---|---|---|---|---|---|---|---|---|---|---|
| settle_time_ms | 结算时刻 | ms | Binance USD-M 月度归档（主）/ Gate.io REST（尾部补齐） | 8h | 结算 UTC 时刻 | 结算当刻 | 见质量报告 | 否 | 是 | A/B |
| funding_rate | **结算**资金费率 | 十进制小数 | 同上 | 8h | 同上 | 同上 | 同上 | 否 | 是 | A/B |
| funding_rate_pct | 百分比形式 | % | 派生 | — | — | — | — | — | 否 | A/B |
| source | 数据来源标记 | 枚举 | 采集层写入 | — | — | — | — | — | 否 | — |

**口径说明（重要）**：本字段是**结算费率**（settled），不是实盘界面显示的**预测费率**（predicted）。回测只能使用结算值，因为结算值是当时唯一可验证的历史事实。App 实时界面用 OKX 预测费率，两者口径不同，已在 `SPEC/baseline/original_four_dimension_baseline.md` 偏离表登记。

**采集层已剔除**：归档中夹带的哨兵时间戳行（时间早于 2020-01-01 或晚于当前时刻），剔除数量记入质量报告，不做静默丢弃。

## 3. 情绪数据（Alternative.me Fear & Greed）

| 字段 | 含义 | 单位 | 来源 | 原始频率 | 时间戳语义 | 首次可得 | 缺失率 | 修订 | 可入特征 | 质量等级 |
|---|---|---|---|---|---|---|---|---|---|---|
| day_start_s | 指数所属 UTC 日 | s | `api.alternative.me/fng/?limit=0` | 1d | 当日 00:00 UTC | 当日发布后 | 见质量报告 | **可能事后回填** | 是（标记） | B |
| fng_value | 恐慌贪婪指数 | 0-100 | 同上 | 1d | 同上 | 同上 | 同上 | 同上 | 是 | B |
| fng_classification | 分类文本 | 枚举 | 同上 | 1d | 同上 | 同上 | 同上 | 同上 | 否 | B |

## 4. 交叉校验价格源（Gate.io 现货）

| 字段 | 含义 | 单位 | 来源 | 用途 |
|---|---|---|---|---|
| open/high/low/close | 日 OHLC | USDT | `api/v4/spot/candlesticks` | **仅**用于多源一致性审计，不入特征、不入回测 |
| base_volume | 基础币成交量 | 币 | 同上 | 同上 |

**覆盖范围（2026-12-09 更新）**：BTC 2288 天（2020-09-01 → 2026-12-06）、ETH 与 SOL 各 2320 天（2020-08-01 → 2026-12-07）。
多源一致性（预注册容差 1.0%）：BTC 0 处超差；ETH 1 处（2021-08-31）；SOL 31 处，其中 30 处集中在 2020 年
（Gate.io 上线初期 SOL/USDT 流动性不足导致的价格偏离），2021 年起两源全在 1% 以内。超差按年份统计写入
DATA/quality_reports/cross_source_consistency.md。

### 4.1 早期现货价格源（隔离目录，仅供只读早期周期验证）

| 字段 | 含义 | 单位 | 来源 | 用途 |
|---|---|---|---|---|
| open_time_s | 日线开始时刻 | s | 见下方来源清单 | **仅**早期周期趋势验证 |
| open_time_utc | 日线开始时刻（UTC 文本） | — | 同上 | 同上 |
| open/high/low/close | 日 OHLC | USD | 同上 | 同上 |
| base_volume | 成交量 | 币（base）或 USD（usd_24h，见 volume_unit） | 同上 | 同上 |
| is_closed | 是否为已收盘日线 | 布尔 | 同上 | 同上 |
| volume_unit | 成交量单位标记 | 枚举 | 同上 | 同上 |

**位置**：DATA/raw/early_spot/（与主数据目录分离）。**禁止**：不得进入四维模型、实验登记表或任何已发布数据包；
只允许 SRC/audit/check_early_cycle_trend_vol.py 这一个隔离只读验证脚本读取。

| 文件 | 来源 | 币种 | 天数 | 覆盖区间 | 说明 |
|---|---|---|---|---|---|
| BTC_USD_daily.csv | Gate.io | BTC | 1325 | 2014-01-01 .. 2017-08-17 | 早期主源 |
| BTC_USD_daily_bitfinex.csv | Bitfinex | BTC | 1318 | 2014-01-01 .. 2017-08-17 | 独立第二源，用于早期段交叉校验 |
| ETH_USD_daily.csv | Gate.io | ETH | 0 | - | 该区间无可达公开源，保留 0 行采集证据，不填充 |
| ETH_USD_daily_bitfinex.csv | Bitfinex | ETH | 520 | 2016-03-09 .. 2017-08-17 | 独立交易所源，用于早期段交叉校验 |
| ETH_USD_daily_cmc.csv | CoinMarketCap | ETH | 732 | 2015-08-07 .. 2017-08-17 | 覆盖上线首日；成交量为 24h USD 计价（volume_unit=usd_24h） |
| ETH_USD_daily_kraken.csv | Kraken | ETH | 633 | 2015-08-07 .. 2017-05-05 | 由逐笔成交聚合为 UTC 日线（volume_unit=base） |

**早期段跨源一致性（容差 1.0%）**：BTC Gate.io vs Bitfinex 1318 天，平均 0.028%、最大 9.026%、超 1% 10 天；ETH CoinMarketCap vs Bitfinex 512 天，平均 1.277%、中位 0.524%、最大 13.554%、超 1% 153 天。早期 ETH 各交易所价差本身很大，该数字如实公布、不做静默剔除；源敏感性（换源后结论是否改变）见
REPORTS/audit/early_cycle_trend_vol_check.md 第 6 节。

## 5. 派生因子（Stage 3 产出，定义见 `SRC/features/factors.py`）

| 因子 | 含义 | 单位 | 可用性保证 |
|---|---|---|---|
| sma200 | 200 日简单移动平均收盘价 | USDT | 仅使用 D 日及之前收盘 |
| mayer_multiple | close / sma200 | 倍 | 同上 |
| distance_sma200_pct | (close/sma200-1)*100 | % | 同上 |
| sma200_slope_60d | sma200 / sma200(-60) - 1 | 比率 | 同上 |
| rsi_daily14 | Wilder RSI(14) 日线 | 0-100 | 与 Kotlin 基线同递推 |
| rsi_weekly14 | Wilder RSI(14) 周线 | 0-100 | 仅用已完成周线 |
| mom_7d/30d/90d/180d | N 日动量 | 比率 | 同上 |
| drawdown_from_365d_high_pct / 200d | 距滚动高点回撤 | % | 同上 |
| vol_30d_annualized / 90d | 对数收益标准差×√365 | 年化比率 | 同上 |
| vol_30d_pct_rank_2y | 30 日波动在滚动 730 日中的分位 | 0-1 | 同上 |
| volume_z_30d | 成交量 z 分数 | 标准化 | 同上 |
| volume_ratio_5_30 | 5 日/30 日均量比 | 倍 | 同上 |
| funding_rate / funding_z_90d / funding_annualized_pct | 资金费率及其派生 | 小数 / 标准化 / % | as-of 结算值 |
| fng_value / fng_change_7d | F&G 水平与 7 日变化 | 点 | 当日值 |
| intraday_range_pct / close_position_in_range | 日内形态 | % / 0-1 | 当日 |
| baseline_bottom_score / baseline_top_score | 原始四维共振分 | 0-100 | 冻结基线算法 |
| trend_regime / vol_regime / market_regime | 市场状态 | 枚举 | 全部基于滚动历史 |
| btc_mom_30d/90d, btc_vol_30d_annualized, btc_trend_regime | 跨资产因子 | 同上 | 当日 BTC 值 |

## 6. 标签字段（Stage 2，见 `SPEC/label_spec.md`）

net_return_N、gross_return_N、label_up_N、entry_open_N、exit_open_N、mae_N、mfe_N、max_path_drawdown_N、tail_event_20_N、tail_event_30_N

## 7. 数据质量等级定义

| 等级 | 定义 |
|---|---|
| A | 公开、免费、逐日可得、无回填、时间戳可验证、覆盖完整 5 年窗口 |
| B | 公开可得但存在回填风险（情绪类）或跨源替代（资金费率尾段） |
| C | 仅用于交叉校验，不入特征 |
| D | 不可用（本项目无此级别数据） |
