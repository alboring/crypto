# 模型卡（run2）：ETH_30_bottom_opportunity

| 项 | 值 |
|---|---|
| run_id | run2 |
| 任务 | bottom_opportunity（ETH，30 天） |
| 模型版本 | M3_logistic_subset_k5 |
| 模型族 | M3 |
| 特征数 | 5 |
| 特征集合 | drawdown_from_365d_high_pct, sma200, mom_7d, btc_mom_30d, btc_mom_90d |
| 训练样本 | 1289 行（N_eff 71.5） |
| 验证样本 | 273 行（N_eff 10.3） |
| OOS 样本 | 401 行（N_eff 20.6） |
| 校准器 | None（状态 INSUFFICIENT_EVIDENCE） |
| VAL Brier / ECE | 0.22999 / 0.0903 |
| OOS Brier / ECE | 0.23730 / 0.0931 |
| M0 OOS Brier | 0.25411 |
| M1 四维基线 OOS Brier | 0.26690 |
| 准入判定 | **INSUFFICIENT_EVIDENCE** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0 + A-01..A-06 |
| 生成时间 | 2026-12-07T11:16:48.965023+00:00 |

> 本卡由 run2（ISO-01 / LEAK-01 修复后重训）生成；run1 的模型卡保留在 RELEASE/model_cards/。
