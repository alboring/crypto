# 模型卡（run2）：BTC_90_bottom_opportunity

| 项 | 值 |
|---|---|
| run_id | run2 |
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
| M0 OOS Brier | 0.26015 |
| M1 四维基线 OOS Brier | 0.27208 |
| 准入判定 | **INSUFFICIENT_EVIDENCE** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0 + A-01..A-06 |
| 生成时间 | 2026-12-07T11:16:44.208805+00:00 |

> 本卡由 run2（ISO-01 / LEAK-01 修复后重训）生成；run1 的模型卡保留在 RELEASE/model_cards/。
