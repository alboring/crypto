# 阶段 2 实现计划：正交因子只读数据探针（Amendment A-13 配套）

日期：2026-12-07 · 状态：**计划，等负责人批准 A-13 后执行** · 交付物：`REPORTS/audit/orthogonal_factor_probe.md`

> 本计划只描述**将要做什么**，不含任何探针结果。执行前 A-13 必须获批。

## 0. 目标与边界

| 项 | 内容 |
|---|---|
| 目标 | 逐一核查 4 类候选正交因子的**免费、可复现、无前视**数据源是否可得，并给出 PASS / DROP 判定 |
| 边界 | **只读**：只拉数据、只审计、只算相关性与覆盖率；**不写模型、不改任何现有产物、不改配置** |
| 禁止 | 静默填充、静默代理、跨币拼接、索取密钥、使用需付费/需密钥/存在事后回填的源 |
| 产出 | ① `REPORTS/audit/orthogonal_factor_probe.md`（人读结论）；② `EXPERIMENTS/results/run4/probe/` 下的机器可读证据（JSON/CSV） |

## 1. 本机数据源可达性矩阵（实测 2026-12-07，3 轮抽样，仅连通性）

| 源 | 状态 | 证据 | 可支撑的因子 |
|---|---|---|---|
| `data.binance.vision` 现货月 K 线 | **可达**（200，1.8s） | 已验证 zip 可下载 | 基准价（已有） |
| `data.binance.vision` UM 永续 fundingRate 月归档 | **可达**（200，1.1s） | 已验证 zip 可下载 | 期限结构**代理**（年化资金费率） |
| `data.binance.vision` UM metrics / COIN-M 交割 | 404（**路径待发现**） | 猜测的目录/文件名不存在；S3 列举接口超时 | 3M 真实基差 |
| `api.gateio.ws` | **可达** | funding_rate 历史、futures candles、spot tickers 全部 200 | 资金费率代理、交叉校验 |
| `api.alternative.me` | **可达** | F&G 全历史 200 | 已接入 |
| `api.blockchain.info` | **可达**（4.1s） | charts/market-cap 200 | BTC 市值（**仅 BTC**） |
| `api.coinmetrics.io` / community-api | **401 / 403** | 需 API key 或封禁 | Puell / MVRV / 市值占比 |
| `api.coingecko.com` | **超时**（30s） | — | btc_dominance |
| `api.coinpaprika.com` / `coincap` | **超时 / DNS 失败** | — | 市值占比 |
| OKX / Binance 主 API / Deribit / Coinbase | **超时** | — | 期限结构、交割曲线 |
| Aave API / GitHub raw | **超时** | — | 稳定币借贷利率 |

**计划含义**：4 类因子里，**只有"年化资金费率"这一代理**有本机可达、归档不可变（无回填风险）的来源；
真实 3M 交割基差、稳定币借贷利率、市值占比、链上宏观都指向本机不可达或需密钥的源。

## 2. 探针实现结构

新增 `SRC/data/probe_orthogonal_factors.py`（只读），模块内分层：

```
probe_orthogonal_factors.py
├── SOURCE_REGISTRY          # 每个源：url 模板、频率、可得起始、as-of 证据类型、修订风险级别
├── fetch_*                  # 每类因子的抓取器（归档 zip / REST 分页），全部带超时与重试上限
├── align_daily_utc()        # 统一到 UTC 日（as-of = 当日 23:59:59 UTC 前的最后可得值）
├── coverage_report()        # 逐币：起始日、结束日、期望天数、实得天数、缺失率、最长连续缺口
├── asof_audit()             # 证据类型：ARCHIVE_IMMUTABLE / PUBLISH_TIMESTAMP / NONE；NONE → REVISION_RISK
├── orthogonality_matrix()   # TRAIN 期 Spearman：候选因子 vs Mayer Multiple、日 RSI(14)、周 RSI(14)
└── verdict()                # S1..S5 → PASS / DROP，并记录 DROP 原因码
```

落盘（机器可读，run4 目录内，不影响既有产物）：

| 文件 | 内容 |
|---|---|
| `probe/source_matrix.json` | 每个源的 URL、响应码、首个/末个可得日、as-of 证据类型、修订风险 |
| `probe/coverage_<factor>.csv` | 逐币逐日：日期、值、是否缺失、来源标识 |
| `probe/orthogonality.csv` | 候选因子 × 现有四维维度的 Spearman 矩阵（TRAIN 期）+ 判定 |
| `probe/verdict.json` | 每个因子的 S1–S5 逐项结论与最终 PASS/DROP + 原因码 |

## 3. 四类因子的判定流程

### 3.1 `basis_3m_annualized`（3M 年化基差 / 期限结构）

| 步骤 | 动作 | 判定 |
|---|---|---|
| 首选源 | Binance Vision **COIN-M 交割合约**日度结算价（发现路径后逐月取 3 个月后的合约），配 Binance Vision 现货月 K 线算年化基差 | 若路径不可发现或覆盖不足 5 年 → S1 FAIL |
| 备选源 | OKX / Deribit 交割合约（**本机超时**） | 记录为 UNAVAILABLE |
| 代理源 | `data.binance.vision` UM fundingRate 月归档 + Gate.io funding_rate 历史 → 年化资金费率 | **必须标 PROXY**，写明与 3M 基差的差异，默认不进入阶段 3 |
| as-of 证据 | 归档 zip = ARCHIVE_IMMUTABLE；REST 历史接口 = PUBLISH_TIMESTAMP 需逐日确认 | 无证据 → REVISION_RISK |
| 相关性 | TRAIN 期与 Mayer Multiple（价格相对 200 日均线的位置）大概率 **高度共线** → 预判 HIGH_COLLINEARITY | |

### 3.2 `stablecoin_lending_rate`（USDT/USD 借贷或理财利率）

| 步骤 | 动作 | 判定 |
|---|---|---|
| 首选源 | Aave / Compound 公开历史利率（**本机超时 / 需密钥或图节点**） | UNAVAILABLE → S4 FAIL |
| 替代 | 交易所公开历史借贷利率（OKX / Binance 私有区，**需密钥**） | REQUIRES_CREDENTIAL → S4 FAIL |
| 硬条件 | 必须有**发布时戳**（利率是逐日发布的报价，非事后修订值） | 无发布时戳 → S2 FAIL |
| 结论预判 | **最可能整类 MISSING**（免费 + 5 年日度 + 可证明 as-of 三者难同时成立） | |

### 3.3 `btc_dominance`（BTC 市值占比与 ETH/SOL 相对轮动）

| 步骤 | 动作 | 判定 |
|---|---|---|
| 首选源 | CoinGecko / CoinPaprika / CoinMetrics 全球市值（**本机超时 / 需密钥**） | UNAVAILABLE |
| 部分源 | blockchain.info `charts/market-cap`（**可达，仅 BTC**） | 只能得到 BTC 市值，**无法得到 ETH/SOL 市值 → 分母缺失** |
| 替代（明确标注为 PROXY） | 由 Binance Vision 现货月 K 线算 BTC/ETH、BTC/SOL **相对价格轮动**（不是市值占比） | 标 PROXY，默认不进入阶段 3 |
| 硬条件 | 三币分母必须齐备；缺任一币即 S5 FAIL（禁止用价格占比冒充市值占比） | |

### 3.4 `onchain_regime_macro`（Puell Multiple、MVRV）

| 步骤 | 动作 | 判定 |
|---|---|---|
| 首选源 | CoinMetrics Community（**401/403**）、Glassnode/Santiment（付费） | UNAVAILABLE |
| 部分源 | blockchain.info charts（market-cap / transaction-fees-usd / n-unique-addresses）→ BTC 的 Puell 近似 | 只能覆盖 BTC；**ETH/SOL 无源** → S5 FAIL（只能降级为 BTC-only 分层变量） |
| as-of 风险 | 链上活跃地址/转账额会被事后实体聚类修订（地址聚类规则变更会改写历史） → REVISION_RISK | **这是本因子的核心风险，与用户点名的「严禁事后实体聚类修订/回填」直接冲突** |
| 用途限制 | 即便可得，也只允许作 Regime 分层变量，**禁止作为买卖阈值**（A-13 §22.2） | |

## 4. 相关性判定口径（S3）

- 样本区间：**仅 TRAIN**（2017-08-17..2024-06-30 / SOL 2020-08-11..），与 A-12 的 split 完全一致，**不使用 VAL/OOS**。
- 对照维度：Mayer Multiple（价格/SMA200 − 1）、日线 Wilder RSI(14)、周线 Wilder RSI(14)（与 App 的 `BottomScoreCalculator` 同源计算，保证与冻结基线一致）。
- 统计量：Spearman 秩相关（pandas `corr(method="spearman")`），逐币计算后取三币**最大值**作为该因子的判定值。
- 阈值：与任一对照维度 **|rho| ≥ 0.70** → 直接 DROP（原因码 HIGH_COLLINEARITY），记录完整矩阵供复核。

## 5. 覆盖与缺失口径（S1）

- 期望区间：BTC/ETH 2017-08-17..2026-12-06；SOL 2020-08-11..2026-12-06（与项目其余部分同口径）。
- 覆盖率 = 实得日 / 期望交易日；**缺失率 > 5%** 记为不合格（S1 FAIL 的一种）；最长连续缺口单独报告。
- 任何**跨币拼接、插值补齐、代理值回填**一律禁止；缺口保留为缺失并在报告中计数。

## 6. 预判与风险（供审阅者参考，非结论）

1. **最可能结果：0 个因子 PASS**。本机可达源里没有「免费 + 5 年日度 + 可证明 as-of + 非事后修订」四条件同时成立的真实目标量。
2. 唯一可得的**归档不可变**数据是资金费率（年化），它是 3M 基差的**代理**，按 A-13 代理政策默认不进入阶段 3，除非你点名批准。
3. 若最终 **0 PASS**：阶段 3 的 run4 就只剩「协议切换」（滚动 Walk-Forward 取代单一 OOS 作为主评估）+ 用冻结特征集重跑 —— 这仍有独立价值（它是 A-13 硬退出条款的最后一道判定），但预期结论仍可能是「触发硬退出 → 定性为 Regime 条件概率观察与仓位纪律工具」。
4. 探针本身的风险：归档路径发现可能耗时（Binance Vision 无目录列举接口，需按月名规律试探）；所有抓取均带超时与重试上限，单源失败不影响其余源的核查。

## 7. 失败与不可达的处理

- 单源失败 → 记 UNAVAILABLE（附 HTTP 状态/超时证据），**不重试到底、不换源猜测**。
- 某类因子全部源不可达 → 该因子 **MISSING**（整类 DROP），报告给出「本机不可得」的证据链，而不是「数据不存在」的断言。
- 探针**不得**为了凑 PASS 而改用未在 A-13 中登记的源；如需新源，必须先改 A-13 再执行。

## 8. 与阶段 3 的衔接

- 阶段 3 只接受 `verdict.json` 中 **PASS** 的因子（默认即真实目标量，不含 PROXY）。
- 若有 PASS 因子 → 作为**候选正交特征**进入 run4 的因子筛选（TRAIN 内 BH-FDR + 稳定性），或按 A-13 降级为分层变量。
- run4 仍走 `run_context.py`（独立目录 `EXPERIMENTS/results/run4/`），保持 CONF-01 / CONF-02 / CAL-01 / ISO-01 / LEAK-01 全部门禁启用，登记表 append-only。

## 9. 探针自身的验收口径

| 项 | 要求 |
|---|---|
| 只读 | 探针不写任何既有产物；新文件只落在 `EXPERIMENTS/results/run4/probe/` |
| 可复现 | 每个源记录精确 URL 与请求时间；抓取结果带内容哈希 |
| 证据化 | 每个结论都有 URL + 日期范围 + 缺失率 + 哈希，报告里不出现无出处的判断 |
| 判定唯一 | 每个因子一个最终判定（PASS / DROP）+ 原因码；DROP 原因可枚举、可复核 |
| 边界 | 明确写出「本结论只覆盖本机可达源」，不外推到全球数据可得性 |
