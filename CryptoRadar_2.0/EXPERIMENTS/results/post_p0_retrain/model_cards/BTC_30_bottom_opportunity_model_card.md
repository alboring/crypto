# 模型卡（run2）：BTC_30_bottom_opportunity

| 项 | 值 |
|---|---|
| run_id | run2 |
| 任务 | bottom_opportunity（BTC，30 天） |
| 模型版本 | M4_hgb_depth2 |
| 模型族 | M4 |
| 特征数 | 29 |
| 特征集合 | sma200, sma50_over_sma200, mayer_multiple, distance_sma200_pct, sma200_slope_60d, mom_7d, mom_30d, mom_90d, mom_180d, drawdown_from_365d_high_pct, drawdown_from_200d_high_pct, vol_30d_annualized, vol_90d_annualized, vol_30d_pct_rank_2y, rsi_daily14, rsi_weekly14, volume_z_30d, volume_ratio_5_30, funding_rate, funding_z_90d, fng_value, fng_change_7d, intraday_range_pct, close_position_in_range, btc_mom_30d, btc_mom_90d, btc_vol_30d_annualized, baseline_bottom_score, baseline_top_score |
| 训练样本 | 1289 行（N_eff 67.5） |
| 验证样本 | 273 行（N_eff 15.1） |
| OOS 样本 | 401 行（N_eff 27.1） |
| 校准器 | isotonic（状态 OK） |
| VAL Brier / ECE | 0.20468 / 0.0000 |
| OOS Brier / ECE | 0.48699 / 0.4476 |
| M0 OOS Brier | 0.25154 |
| M1 四维基线 OOS Brier | 0.25171 |
| 准入判定 | **FAIL** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0 + A-01..A-06 |
| 生成时间 | 2026-12-07T11:16:42.011999+00:00 |

> 本卡由 run2（ISO-01 / LEAK-01 修复后重训）生成；run1 的模型卡保留在 RELEASE/model_cards/。
