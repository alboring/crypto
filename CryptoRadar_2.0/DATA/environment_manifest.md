# 环境清单（Stage 0）

采集时间：2026-12-07（UTC+8 本机时钟，服务器时间以交易所 `/api/v3/time` 为准）

## 1. 主机与运行时

| 项 | 值 |
|---|---|
| OS | Windows 10.0.26200 x64 (win32) |
| Shell | Windows PowerShell 5.1.26100.9444 |
| 工作目录 | `D:\crypto` |
| Python | 3.12.10（`C:\Users\Aress\AppData\Local\Programs\Python\Python312\python.exe`） |
| 已装科学栈 | numpy 2.5.5 |
| **未装** | pandas / scipy / scikit-learn：PyPI 下载在 `files.pythonhosted.org` 超时（已记录失败证据）。**本研究全部模型、统计与校准算法以 numpy + 标准库自实现**，不依赖第三方 ML 库，保证可复现与可审计。 |
| 随机种子 | 全局 `SEED = 20261207` |
| Android SDK | `C:\Android\Sdk`（build-tools / platforms / platform-tools / licenses 齐备） |

## 2. 数据源可达性实测

| 端点 | 结果 | 用途 |
|---|---|---|
| `data-api.binance.vision/api/v3/klines` | **可达** | 主价格源（日线/周线） |
| `api.gateio.ws/api/v4/spot/candlesticks` | **可达** | 独立价格源，交叉一致性审计 |
| `api.gateio.ws/api/v4/futures/usdt/funding_rate` | **可达** | 永续资金费率（结算值） |
| `api.alternative.me/fng/` | **可达** | Fear & Greed 全历史 |
| `www.okx.com/api/v5/*` | **不可达**（连接超时） | 原始 App 价格/资金源 → 本研究以 Binance/Gate.io 替代，已在基线偏离表登记 |
| `api.binance.com/api/v3/*` | **不可达**（连接超时） | 仅使用官方公共数据镜像 `data-api.binance.vision` |
| `api.bybit.com` / `api.kucoin.com` / `api.coingecko.com` | **不可达** | 未使用 |

> 网络限制是环境事实，不是数据可得性结论的替代品。所有替代均写入 `DATA/source_manifest.csv` 与数据审计报告。

## 3. 算力与磁盘

| 项 | 值 |
|---|---|
| D 盘剩余 | 约 117 GB（已用约 55 GB） |
| 内存 | 足以支撑 3 币 × 3 周期 × 2 任务的网格实验（矩阵规模 < 1e6 样本行） |
| 训练方式 | CPU 单进程，numpy；不使用 GPU；无需分布式训练 |

## 4. 既有项目文件

| 路径 | 用途 |
|---|---|
| `D:\crypto\app/` | 既有 Android 应用（CryptoRadar），提供原始四维基线与后续 APK MVP 宿主 |
| `D:\crypto\docs/SPEC.md` | 既有应用规格，基线定义来源 |
| `D:\crypto\AGENTS.md` | 既有应用 Agent 约束（架构红线） |

## 5. 复现方式

```powershell
cd D:\crypto\CryptoRadar_2.0
python SRC\data\fetch_market.py            # 重建数据快照（需网络）
python SRC\pipeline\run_all.py             # 重建全部实验与报告（离线）
```

每一步写入 `EXPERIMENTS/logs/`；数据快照哈希写入 `DATA/snapshot_manifest/`。
