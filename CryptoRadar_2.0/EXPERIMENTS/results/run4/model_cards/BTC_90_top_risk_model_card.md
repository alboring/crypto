# 模型卡：BTC_90_top_risk

| 项 | 值 |
|---|---|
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
| 基准 M0 OOS Brier | 0.26270 |
| 四维基线 M1 OOS Brier | 0.26126 |
| 准入判定 | **INSUFFICIENT_EVIDENCE** |
| 数据快照 | stage1_data_snapshot_manifest |
| 规则版本 | prereg_v1.0（amendment A-01/A-02/A-03） |
| 生成时间 | 2026-12-07T14:20:50.935088+00:00 |

## 准入门槛逐项

| 门槛 | 结果 |
|---|---|
| 样本门禁（TRAIN≥30 / VAL≥15） | False |
| OOS 样本门禁（≥10） | True |
| OOS Brier 优于 M0 | False |
| OOS Brier 优于四维基线 M1 | False |
| 对数损失相对 M0 改善 ≥0.01 | False |
| OOS ECE ≤ 0.10 | False |
| VAL 三子块稳定性 | True |
| 概率已校准 | True |

## 使用限制

- 状态：**研究观察（未准入）**。
- 本模型**不得**用于产生正式买入、加或调仓建议；不得作为实盘信号。
- 输出的概率若未完成校准，必须以「原始模型分数」标注。
- Hold Risk 不属于本模型输出，只在决策层计算。
