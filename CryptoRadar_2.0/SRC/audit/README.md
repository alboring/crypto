# SRC/audit - 审计与归因层

| 文件 | 作用 |
|---|---|
| `audit_probe.py` | **数据快照与制品一致性探针**（只读）：重算 `DATA/raw/**` 的 SHA-256 与快照清单比对、原始日线实际覆盖、登记表行数与状态分布、当前模型结果与报告表格抽样对照、门控表覆盖范围。审计报告中的 SNAP-01 / REPORT-01 / REG-01 等结论均由它产出。 |
| `audit_registry_probe.py` | **登记表与门控效果探针**（只读）：experiment_id 重复与两轮 SELECTED 混存、SELECTED 时间分布、framework v2 逐窗暴露与成交、门控表 scope 构成与关键阈值行号。 |
| `attribution.py` | alpha 归因：Newey-West(10) 回归、beta、alpha 的 95% CI、暴露分解。 |
| `statistics.py` | 过拟合控制：Deflated Sharpe Ratio、White Reality Check、CSCV-PBO。 |

## 用法

```powershell
cd D:\crypto\CryptoRadar_2.0
python SRCuditudit_probe.py            # 快照/制品一致性
python SRCuditudit_registry_probe.py  # 登记表与门控效果
```

两个探针都是**只读**的：不写任何文件、不改动实验产物，可随时重跑复现审计结论。

> 审计报告：`REPORTS/audit/01_audit_report.md`；问题登记册：`REPORTS/audit/02_issue_register.md`。
