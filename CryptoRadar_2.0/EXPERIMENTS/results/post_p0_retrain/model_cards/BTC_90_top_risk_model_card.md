# 模型卡（run2）：BTC_90_top_risk

| 项 | 值 |
|---|---|
| run_id | run2 |
| 任务 | top_risk（BTC，90 天） |
| 模型版本 | M4_hgb_depth2 |
| 模型族 | M4 |
| 特征数 | 29 |
| 特征集合 | sma200, sma50_over_sma200, mayer_multiple, distance_sma200_pct, sma200_slope_60d, mom_7d, mom_30d, mom_90d, mom_180d, drawdown_from_365d_high_pct, drawdown_from_200d_high_pct, vol_30d_annualized, vol_90d_annualized, vol_30d_pct_rank_2y, rsi_daily14, rsi_weekly14, volume_z_30d, volume_ratio_5_30, funding_rate, funding_z_90d, fng_value, fng_change_7d, intraday_range_pct, close_position_in_range, btc_mom_30d, btc_mom_90d, btc_vol_30d_annualized, baseline_bottom_score, baseline_top_score |
| 训练样本 | 1289 行（N_eff 27.2） |
| 验证样本 | 273 行（N_eff 7.2） |
| OOS 样本 | 341 行（N_eff 10.6） |
| 校准器 | None（状态 INSUFFICIENT_EVIDENCE） |
| VAL Brier / ECE | 0.23311 / 0.1897 |
| OOS Brier / ECE | 0.29182 / 0.2774 |
| M0 OOS Brier | 0.26270 |
| M1 四维基线 OOS Brier | 0.26126 |
| 准入判定 | **INSUFFICIENT_EVIDENCE** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0 + A-01..A-06 |
| 生成时间 | 2026-12-07T11:16:45.298373+00:00 |

> 本卡由 run2（ISO-01 / LEAK-01 修复后重训）生成；run1 的模型卡保留在 RELEASE/model_cards/。
