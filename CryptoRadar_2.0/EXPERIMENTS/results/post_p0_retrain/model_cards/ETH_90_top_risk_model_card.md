# 模型卡（run2）：ETH_90_top_risk

| 项 | 值 |
|---|---|
| run_id | run2 |
| 任务 | top_risk（ETH，90 天） |
| 模型版本 | M0_unconditional |
| 模型族 | M0 |
| 特征数 | 0 |
| 特征集合 | （无特征：无条件基准） |
| 训练样本 | 1289 行（N_eff 30.2） |
| 验证样本 | 273 行（N_eff 6.0） |
| OOS 样本 | 341 行（N_eff 10.7） |
| 校准器 | None（状态 INSUFFICIENT_EVIDENCE） |
| VAL Brier / ECE | 0.24022 / 0.0334 |
| OOS Brier / ECE | 0.27815 / 0.2337 |
| M0 OOS Brier | 0.27815 |
| M1 四维基线 OOS Brier | 0.26466 |
| 准入判定 | **INSUFFICIENT_EVIDENCE** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0 + A-01..A-06 |
| 生成时间 | 2026-12-07T11:16:52.541026+00:00 |

> 本卡由 run2（ISO-01 / LEAK-01 修复后重训）生成；run1 的模型卡保留在 RELEASE/model_cards/。
