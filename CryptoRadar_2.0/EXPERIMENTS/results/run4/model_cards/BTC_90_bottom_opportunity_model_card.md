# 模型卡：BTC_90_bottom_opportunity

| 项 | 值 |
|---|---|
| 任务 | bottom_opportunity（BTC，90 天） |
| 模型版本 | M1_four_dimension |
| 模型族 | M1 |
| 特征数 | 1 |
| 特征集合 | baseline_bottom_score |
| 训练样本 | 1289 行（N_eff 27.1） |
| 验证样本 | 273 行（N_eff 7.2） |
| OOS 样本 | 341 行（N_eff 10.9） |
| 校准器 | None（状态 INSUFFICIENT_EVIDENCE） |
| VAL Brier / ECE | 0.22794 / 0.1523 |
| OOS Brier / ECE | 0.27208 / 0.2190 |
| 基准 M0 OOS Brier | 0.26015 |
| 四维基线 M1 OOS Brier | 0.27208 |
| 准入判定 | **INSUFFICIENT_EVIDENCE** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0（amendment A-01/A-02/A-03） |
| 生成时间 | 2026-12-07T14:20:48.149614+00:00 |

## 准入门槛逐项

| 门槛 | 结果 |
|---|---|
| 样本门禁（TRAIN≥30 / VAL≥15） | False |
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
