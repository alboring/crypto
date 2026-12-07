# 正交因子只读数据探针结论（Amendment A-13 阶段 2）

日期：2026-12-07 · run_id：run4 · 探针脚本：SRC/data/probe_orthogonal_factors.py
机器可读证据：EXPERIMENTS/results/run4/probe/（verdict.json / source_matrix.csv /
coverage.csv / orthogonality.csv / fetch_log.csv / coverage_<source>_<symbol>.csv）

> **本报告只陈述数据可得性与筛选判定，不构成任何模型有效性或准入结论。**
> 探针为**只读**：未写入模型、未改配置、未触碰任何既有产物。

- 网络路径：local proxy http://127.0.0.1:7897（代理只改变网络出口，不改变数据源本身的 as-of 性质与修订风险）

## 0. 总结论

| 因子 | 角色 | 判定 | 主要原因 |
|---|---|---|---|
| basis_3m_annualized（3 个月年化基差 / 期限结构） | PROXY | **DROP** | ROLE_NOT_TARGET(PROXY)、S3_HIGH_COLLINEARITY |
| stablecoin_lending_rate（USDT/USD 借贷或理财利率） | TARGET | **DROP** | S1_NO_DATA、S3_NO_CORRELATION、S5_SYMBOL_COVERAGE |
| btc_dominance（BTC 市值占比与 ETH/SOL 相对轮动） | PROXY | **DROP** | ROLE_NOT_TARGET(PROXY)、S1_NO_DATA、S3_NO_CORRELATION、S5_SYMBOL_COVERAGE |
| onchain_regime_macro（Puell Multiple、MVRV） | TARGET | **DROP** | S1_SPAN_OR_COVERAGE、S2_REVISION_RISK_OR_NO_EVIDENCE、S5_SYMBOL_COVERAGE |

**通过 S1–S5 且为 TARGET 角色的因子数：0。**

代理政策（A-13 §22.3）：代理因子即使门槛全过也**不进入阶段 3**，除非项目负责人逐条点名批准。
本次批准口径为「按现有口径执行探针」，**未批准任何代理**。

## 1. 判定口径

| 门槛 | 口径 |
|---|---|
| S1 历史跨度 | 跨度 ≥ 5.0 年 且 跨度内覆盖率 ≥ 95%（目标起点：BTC/ETH 2017-08-17，SOL 2020-08-11；目标起点是否达成单独列出） |
| S2 As-Of / 防回填 | 来源须为归档不可变或带发布时戳；链上活跃地址类（事后实体聚类修订）判 REVISION_RISK |
| S3 低共线 | TRAIN 期与 Mayer Multiple、日 RSI(14)、周 RSI(14) 的 Spearman 最大绝对相关 < 0.70 |
| S4 免费可复现 | 无需付费账号或私有密钥（需密钥 → REQUIRES_CREDENTIAL） |
| S5 币种对称性 | 三币均有覆盖，否则只能降级为分层变量或整体 DROP |

## 2. 数据源可达性与证据（逐一）

| 源 | 因子 | 角色 | 结果 | HTTP | as-of 证据 | 修订风险 | 说明 |
|---|---|---|---|---|---|---|---|
| binance_vision_cm_delivery_futures | basis_3m_annualized | TARGET | FAIL | 404 | ARCHIVE_IMMUTABLE | LOW | 交割合约（季度）结算价 -> 3M 真实基差。本机需先确认归档路径是否仍存在。 |
| binance_vision_um_funding_rate | basis_3m_annualized | PROXY | OK | 200 | ARCHIVE_IMMUTABLE | LOW | 归档 zip 不可变，但只含永续 8h 资金费率，不是 3M 交割基差；项目数据层已用同一归档（research_config.funding_source_primary），因子池已含 funding_rate / funding_z_90d -> 不是新增信息。 |
| deribit_dated_futures | basis_3m_annualized | TARGET | OK | 200 | PUBLISH_TIMESTAMP | LOW | 交割合约（季度）结算/收盘价 -> 真实 3M 年化基差；仅 BTC/ETH，无 SOL。 |
| gateio_futures_funding_rate | basis_3m_annualized | PROXY | OK | 200 | PUBLISH_TIMESTAMP | LOW | 永续资金费率历史（结算值），同样不是 3M 基差；用作交叉校验。 |
| okx_public_futures | basis_3m_annualized | TARGET | OK | 200 | PUBLISH_TIMESTAMP | LOW | OKX 交割合约清单（需含 Dated 类）。 |
| blockchain_info_market_cap | btc_dominance | PARTIAL | OK | 200 | PUBLISH_TIMESTAMP | LOW | 仅 BTC 市值；缺 ETH/SOL 市值 -> 分母缺失，禁止用价格占比冒充。 |
| coingecko_global | btc_dominance | TARGET | OK | 200 | PUBLISH_TIMESTAMP | LOW | 全球市值 -> BTC 占比（需 ETH/SOL 各自市值可按 UTC 日对齐）。 |
| coinmetrics_community | btc_dominance | TARGET | OK | 200 | PUBLISH_TIMESTAMP | LOW | 市值 CapMrktCurUSD；本机实测 403（需密钥或封禁）。 |
| coinpaprika_global | btc_dominance | TARGET | OK | 200 | PUBLISH_TIMESTAMP | LOW | 同上，替代源。 |
| blockchain_info_btc_charts | onchain_regime_macro | PARTIAL | OK | 200 | PUBLISH_TIMESTAMP | HIGH | 仅 BTC：market-cap / transaction-fees-usd -> Puell 近似；ETH/SOL 无源。 |
| coinmetrics_puell_mvrv | onchain_regime_macro | TARGET | FAIL | 403 | PUBLISH_TIMESTAMP | HIGH | Puell 需日活跃地址+转账价值+市值；MVRV 需已实现市值。链上活跃地址存在事后实体聚类修订风险（与 A-13 S2 直接冲突）。 |
| aave_lending_rates | stablecoin_lending_rate | TARGET | OK | 200 | PUBLISH_TIMESTAMP | MEDIUM | Aave 公开池子当前利率；需逐日历史与发布时戳才能过 S1/S2。 |
| compound_rates_source | stablecoin_lending_rate | TARGET | FAIL | 404 | PUBLISH_TIMESTAMP | MEDIUM | Compound 历史利率（仓库/图节点），需证明逐日可得。 |
| coinmetrics_total_market_cap | btc_dominance | TARGET | FAIL | 400 | PUBLISH_TIMESTAMP | LOW | 总市值（真占比的分母） |

失败源只记录 HTTP 状态/超时证据，不做「数据不存在」的断言。

## 3. 实际抓取与覆盖

| 源 | 币种 | 行数 | 首个日期 | 末个日期 | 错误数 |
|---|---|---|---|---|---|
| binance_vision_um_funding_rate | BTC | 2517 | 2020-01-10 | 2026-11-30 | 0 |
| gateio_futures_funding_rate | BTC | 351 | 2025-12-22 | 2026-12-07 | 0 |
| binance_vision_um_funding_rate | ETH | 2517 | 2020-01-10 | 2026-11-30 | 0 |
| gateio_futures_funding_rate | ETH | 351 | 2025-12-22 | 2026-12-07 | 0 |
| binance_vision_um_funding_rate | SOL | 2261 | 2020-09-22 | 2026-11-30 | 0 |
| gateio_futures_funding_rate | SOL | 351 | 2025-12-22 | 2026-12-07 | 0 |
| deribit_dated_futures | BTC | 0 | — | — | 1 |
| deribit_dated_futures | ETH | 0 | — | — | 1 |
| blockchain_info_puell | BTC | 1706 | 2022-04-06 | 2026-12-06 | 0 |
| coinmetrics_btc | BTC | 5986 | 2010-07-18 | 2026-12-06 | 0 |
| coinmetrics_eth | ETH | 4139 | 2015-08-08 | 2026-12-06 | 0 |
| coinmetrics_sol | SOL | 0 | — | — | 1 |

| 因子 | 币种 | 有数据 | 期望天数 | 实得天数 | 跨度内覆盖率 | 缺失率 | 跨度(年) | 目标起点达成 | 首日 | 末日 | 最长连续缺口 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| basis_3m_annualized | BTC | 是 | 3399 | 2517 | 1.000000 | 0.000000 | 6.89 | 否 | 2020-01-10 | 2026-11-30 | 0 |
| basis_3m_annualized | ETH | 是 | 3399 | 2517 | 1.000000 | 0.000000 | 6.89 | 否 | 2020-01-10 | 2026-11-30 | 0 |
| basis_3m_annualized | SOL | 是 | 2309 | 2261 | 1.000000 | 0.000000 | 6.19 | 否 | 2020-09-22 | 2026-11-30 | 0 |
| stablecoin_lending_rate | BTC | 否 | 3399 | 0 | 0.000000 | 1.000000 | 0.00 | 否 | — | — | — |
| stablecoin_lending_rate | ETH | 否 | 3399 | 0 | 0.000000 | 1.000000 | 0.00 | 否 | — | — | — |
| stablecoin_lending_rate | SOL | 否 | 2309 | 0 | 0.000000 | 1.000000 | 0.00 | 否 | — | — | — |
| btc_dominance | BTC | 否 | 3399 | 0 | 0.000000 | 1.000000 | 0.00 | 否 | — | — | — |
| btc_dominance | ETH | 否 | 3399 | 0 | 0.000000 | 1.000000 | 0.00 | 否 | — | — | — |
| btc_dominance | SOL | 否 | 2309 | 0 | 0.000000 | 1.000000 | 0.00 | 否 | — | — | — |
| onchain_regime_macro | BTC | 是 | 3399 | 1706 | 1.000000 | 0.000000 | 4.67 | 否 | 2022-04-06 | 2026-12-06 | 0 |
| onchain_regime_macro | ETH | 否 | 3399 | 0 | 0.000000 | 1.000000 | 0.00 | 否 | — | — | — |
| onchain_regime_macro | SOL | 否 | 2309 | 0 | 0.000000 | 1.000000 | 0.00 | 否 | — | — | — |

## 4. TRAIN 期正交性（Spearman）

| 因子 | 币种 | 对照维度 | 样本数 | rho | 判定 |
|---|---|---|---|---|---|
| basis_3m_annualized | BTC | mayer_multiple | 1634 | 0.6776 | OK |
| basis_3m_annualized | BTC | rsi_daily14 | 1634 | 0.1930 | OK |
| basis_3m_annualized | BTC | rsi_weekly14 | 1289 | 0.7220 | OK |
| basis_3m_annualized | ETH | mayer_multiple | 1634 | 0.8415 | OK |
| basis_3m_annualized | ETH | rsi_daily14 | 1634 | 0.4185 | OK |
| basis_3m_annualized | ETH | rsi_weekly14 | 1289 | 0.9003 | OK |
| basis_3m_annualized | SOL | mayer_multiple | 1221 | 0.8550 | OK |
| basis_3m_annualized | SOL | rsi_daily14 | 1378 | 0.3602 | OK |
| basis_3m_annualized | SOL | rsi_weekly14 | 1289 | 0.8360 | OK |
| onchain_regime_macro | BTC | mayer_multiple | 817 | -0.4455 | OK |
| onchain_regime_macro | BTC | rsi_daily14 | 817 | -0.0660 | OK |
| onchain_regime_macro | BTC | rsi_weekly14 | 817 | -0.5508 | OK |

- basis_3m_annualized：最大绝对 rho = 0.9003（门槛 < 0.70）
- stablecoin_lending_rate：最大绝对 rho = —（门槛 < 0.70）
- btc_dominance：最大绝对 rho = —（门槛 < 0.70）
- onchain_regime_macro：最大绝对 rho = 0.5508（门槛 < 0.70）

## 5. 逐因子结论

### basis_3m_annualized（3 个月年化基差 / 期限结构）

- 角色：**PROXY**（TARGET 才可能 PASS；PROXY 默认不进入阶段 3）
- 判定：**DROP**
- 原因码：ROLE_NOT_TARGET(PROXY)、S3_HIGH_COLLINEARITY
- 门槛逐项：{"S1_history_span": true, "S2_asof_no_backfill": true, "S3_low_collinearity": false, "S4_free_reproducible": true, "S5_symbol_symmetry": true}
- 修订风险：LOW · as-of 证据：ARCHIVE_IMMUTABLE、PUBLISH_TIMESTAMP

### stablecoin_lending_rate（USDT/USD 借贷或理财利率）

- 角色：**TARGET**（TARGET 才可能 PASS；PROXY 默认不进入阶段 3）
- 判定：**DROP**
- 原因码：S1_NO_DATA、S3_NO_CORRELATION、S5_SYMBOL_COVERAGE
- 门槛逐项：{"S2_asof_no_backfill": true, "S3_low_collinearity": false, "S4_free_reproducible": true, "S5_symbol_symmetry": false}
- 修订风险：MEDIUM · as-of 证据：PUBLISH_TIMESTAMP

### btc_dominance（BTC 市值占比与 ETH/SOL 相对轮动）

- 角色：**PROXY**（TARGET 才可能 PASS；PROXY 默认不进入阶段 3）
- 判定：**DROP**
- 原因码：ROLE_NOT_TARGET(PROXY)、S1_NO_DATA、S3_NO_CORRELATION、S5_SYMBOL_COVERAGE
- 门槛逐项：{"S2_asof_no_backfill": true, "S3_low_collinearity": false, "S4_free_reproducible": true, "S5_symbol_symmetry": false}
- 修订风险：LOW · as-of 证据：PUBLISH_TIMESTAMP

### onchain_regime_macro（Puell Multiple、MVRV）

- 角色：**TARGET**（TARGET 才可能 PASS；PROXY 默认不进入阶段 3）
- 判定：**DROP**
- 原因码：S1_SPAN_OR_COVERAGE、S2_REVISION_RISK_OR_NO_EVIDENCE、S5_SYMBOL_COVERAGE
- 门槛逐项：{"S1_history_span": false, "S2_asof_no_backfill": false, "S3_low_collinearity": true, "S4_free_reproducible": true, "S5_symbol_symmetry": false}
- 修订风险：HIGH · as-of 证据：PUBLISH_TIMESTAMP

## 6. 边界

- 本结论只覆盖**本机可达源**，不外推到全球数据可得性。
- 探针未使用任何需密钥的源，未做任何插值/回填/跨币拼接。
- 探针未产出任何模型结论；阶段 3 是否启动由项目负责人依据本报告决定。

生成时间（UTC）：2026-12-07T14:15:46.883242+00:00