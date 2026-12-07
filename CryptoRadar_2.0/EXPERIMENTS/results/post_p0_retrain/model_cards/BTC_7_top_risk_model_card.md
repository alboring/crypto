# 模型卡（run2）：BTC_7_top_risk

| 项 | 值 |
|---|---|
| run_id | run2 |
| 任务 | top_risk（BTC，7 天） |
| 模型版本 | M3_logistic_subset_k3 |
| 模型族 | M3 |
| 特征数 | 3 |
| 特征集合 | drawdown_from_365d_high_pct, mom_7d, btc_mom_30d |
| 训练样本 | 1289 行（N_eff 254.5） |
| 验证样本 | 273 行（N_eff 56.0） |
| OOS 样本 | 424 行（N_eff 86.7） |
| 校准器 | isotonic（状态 OK） |
| VAL Brier / ECE | 0.21885 / 0.0000 |
| OOS Brier / ECE | 0.25595 / 0.1242 |
| M0 OOS Brier | 0.25234 |
| M1 四维基线 OOS Brier | 0.24915 |
| 准入判定 | **FAIL** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0 + A-01..A-06 |
| 生成时间 | 2026-12-07T11:16:40.840827+00:00 |

> 本卡由 run2（ISO-01 / LEAK-01 修复后重训）生成；run1 的模型卡保留在 RELEASE/model_cards/。
