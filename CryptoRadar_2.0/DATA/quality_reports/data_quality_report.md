# 数据质量报告 (Stage 1)

生成时间: 2026-12-07T06:17:43Z

| 指标 | BTC | ETH | SOL |
|---|---|---|---|
| rows | 2288 | 2288 | 2288 |
| first_day | 2020-09-01 | 2020-09-01 | 2020-09-01 |
| last_day | 2026-12-06 | 2026-12-06 | 2026-12-06 |
| duplicate_days | 0 | 0 | 0 |
| calendar_gaps_gt_1d | 0 | 0 | 0 |
| max_calendar_gap_days | 1.0 | 1.0 | 1.0 |
| missing_close | 0 | 0 | 0 |
| nonpositive_close | 0 | 0 | 0 |
| zero_volume_days | 0 | 0 | 0 |
| funding_missing_days | 0 | 0 | 12 |
| funding_max_age_hours | 152.0 | 152.0 | 152.0 |
| fng_missing_days | 0 | 0 | 0 |
| fng_days_not_observed_directly | 1 | 1 | 1 |
| max_abs_daily_return_pct | 19.536139 | 27.737202 | 45.871151 |
| returns_over_20pct_days | 0 | 4 | 23 |
| weekly_rows | 326 | 326 | 326 |
| weekly_first | 2020-09-07 | 2020-09-07 | 2020-09-07 |
| weekly_last | 2026-11-30 | 2026-11-30 | 2026-11-30 |
| funding_events | 6846 | 6846 | 6883 |
| funding_first | 2020-09-01 00:00:00+00:00 | 2020-09-01 00:00:00+00:00 | 2020-09-13 16:00:00+00:00 |
| funding_last | 2026-11-30 16:00:00+00:00 | 2026-11-30 16:00:00+00:00 | 2026-11-30 16:00:00+00:00 |
| funding_interval_hours_median | 8.0 | 8.0 | 8.0 |

## 资金费率来源分布

- **BTC**: {"binance_bulk": 2288}
- **ETH**: {"binance_bulk": 2288}
- **SOL**: {"binance_bulk": 2276}

## 结论

- 三币种日线覆盖 2020-09-01 起至最后一个完整 UTC 日，超出 5 年目标窗口并留有 200 日 SMA 预热。
- 周线仅使用已收盘 K 线（周日 23:59:59.999 UTC 结束）。
- 资金费率缺失日逐日标记，未静默填充；缺失日不产生信号。
