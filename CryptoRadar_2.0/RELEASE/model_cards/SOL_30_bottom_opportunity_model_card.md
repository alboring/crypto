# 模型卡：SOL_30_bottom_opportunity

| 项 | 值 |
|---|---|
| 任务 | bottom_opportunity（SOL，30 天） |
| 模型版本 | M3_logistic_subset_k8 |
| 模型族 | M3 |
| 特征数 | 8 |
| 特征集合 | drawdown_from_200d_high_pct, drawdown_from_365d_high_pct, fng_value, intraday_range_pct, rsi_daily14, rsi_weekly14, mom_30d, mayer_multiple |
| 训练样本 | 1033 行（N_eff 60.0） |
| 验证样本 | 363 行（N_eff 28.3） |
| OOS 样本 | 401 行（N_eff 26.3） |
| 校准器 | isotonic（状态 OK） |
| VAL Brier / ECE | 0.23622 / 0.0000 |
| OOS Brier / ECE | 0.32397 / 0.3073 |
| 基准 M0 OOS Brier | 0.24183 |
| 四维基线 M1 OOS Brier | 0.24422 |
| 准入判定 | **FAIL** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0（amendment A-01/A-02/A-03） |
| 生成时间 | 2026-12-07T06:18:08.082103+00:00 |

## 准入门槛逐项

| 门槛 | 结果 |
|---|---|
| 样本门禁（TRAIN≥30 / VAL≥15） | True |
| OOS 样本门禁（≥10） | True |
| OOS Brier 优于 M0 | False |
| OOS Brier 优于四维基线 M1 | False |
| 对数损失相对 M0 改善 ≥0.01 | False |
| OOS ECE ≤ 0.10 | False |
| VAL 三子块稳定性 | False |
| 概率已校准 | True |

## 使用限制

- 状态：**研究观察（未准入）**。
- 本模型**不得**用于产生正式买入、加或调仓建议；不得作为实盘信号。
- 输出的概率若未完成校准，必须以「原始模型分数」标注。
- Hold Risk 不属于本模型输出，只在决策层计算。
