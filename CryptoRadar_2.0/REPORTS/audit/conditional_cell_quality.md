# 条件概率格质量表 (只读审计)

> 只读脚本：SRC/audit/check_conditional_cell_quality.py；数字全部由脚本生成。
> 输入：DATA/conditional_statistics.csv（SRC/analysis/conditional_stats.py 产出）。

## 1. 口径

- **可执行格**：与 App 数据包同口径，即 scope 属于 regime / pooled 且 n >= 10 的格。
- **n**：该格内的样本日数；**n_eff**：按一阶自相关修正后的独立事件数（conditional_stats.py 的 effective_events）。
- 展示时以 n_eff 衡量证据强度，n 只说明样本厚度。
- 池化格（symbol=ALL）是 BTC+ETH+SOL 同状态的跨币合并格，只作为稀疏分数段的兜底展示，不作训练标签。

| 证据等级 | 定义 |
|---|---|
| solid | 充足 (n_eff >= 30) |
| adequate | 可用 (10 <= n_eff < 30) |
| thin | 偏薄 (5 <= n_eff < 10) |
| very_thin | 过薄 (n_eff < 5) |

## 2. 总量

| 指标 | 数值 |
|---|---|
| 可执行格总数 | 524 |
| App 数据包内格数 | 524 |
| 与审计表一致 | 是 |
| 池化格（symbol=ALL） | 159 |
| 单币格 | 365 |
| n_eff 最小值 | 5.0 |
| n_eff 中位数 | 39.3 |
| n_eff 最大值 | 535.0 |

## 3. 证据等级分布

| 等级 | 格数 | 占比 |
|---|---|---|
| 充足 (n_eff >= 30) | 326 | 62.2% |
| 可用 (10 <= n_eff < 30) | 166 | 31.7% |
| 偏薄 (5 <= n_eff < 10) | 32 | 6.1% |
| 过薄 (n_eff < 5) | 0 | 0.0% |

## 4. 逐币种

| 币种 | 可执行格 | 池化格 | n_eff 最小 | n_eff 中位 | 偏薄+过薄 |
|---|---|---|---|---|---|
| ALL | 159 | 159 | 9.0 | 62.3 | 3 |
| BTC | 108 | 0 | 5.6 | 37.5 | 8 |
| ETH | 125 | 0 | 6.0 | 25.9 | 9 |
| SOL | 132 | 0 | 5.0 | 24.2 | 12 |

## 5. 偏薄 / 过薄格清单

共 32 个格的 n_eff < 10（完整清单见 DATA/quality_reports/conditional_cell_quality.csv）。

| 币种 | 周期 | 方向 | 状态格 | 分数段 | n | n_eff | 胜率 | 95% 区间 | 等级 |
|---|---|---|---|---|---|---|---|---|---|
| SOL | 90d | bottom | bull_high | score<50 | 168 | 5.0 | 68.5% | 61.1% - 75.0% | thin |
| SOL | 90d | bottom | bull_high | ALL | 168 | 5.0 | 68.5% | 61.1% - 75.0% | thin |
| SOL | 30d | top | range_low | score<50 | 193 | 5.4 | 46.1% | 39.2% - 53.1% | thin |
| BTC | 90d | bottom | bear_normal | score>=50 | 16 | 5.6 | 50.0% | 28.0% - 72.0% | thin |
| BTC | 90d | bottom | bear_normal | score 50-74 | 13 | 5.8 | 61.5% | 35.5% - 82.3% | thin |
| SOL | 90d | top | bull_high | score<50 | 95 | 5.9 | 47.4% | 37.6% - 57.3% | thin |
| ETH | 30d | top | bull_high | score 50-69 | 16 | 6.0 | 37.5% | 18.5% - 61.4% | thin |
| SOL | 90d | top | range_normal | score 50-69 | 28 | 6.3 | 35.7% | 20.7% - 54.2% | thin |
| SOL | 30d | bottom | range_low | score<50 | 218 | 7.2 | 59.2% | 52.5% - 65.5% | thin |
| SOL | 30d | bottom | range_low | ALL | 218 | 7.2 | 59.2% | 52.5% - 65.5% | thin |
| BTC | 7d | bottom | bear_normal | score 50-74 | 13 | 7.5 | 61.5% | 35.5% - 82.3% | thin |
| SOL | 90d | bottom | bear_normal | score<50 | 213 | 7.9 | 51.6% | 45.0% - 58.3% | thin |
| BTC | 7d | bottom | bear_normal | score>=50 | 16 | 7.9 | 56.2% | 33.2% - 76.9% | thin |
| ETH | 30d | bottom | range_normal | score>=50 | 22 | 8.0 | 72.7% | 51.8% - 86.9% | thin |
| BTC | 90d | bottom | bear_normal | score<50 | 240 | 8.5 | 37.1% | 31.2% - 43.4% | thin |
| ETH | 90d | top | bull_high | score 50-69 | 16 | 8.6 | 31.2% | 14.2% - 55.6% | thin |
| ETH | 30d | bottom | range_normal | score 50-74 | 20 | 8.7 | 75.0% | 53.1% - 88.8% | thin |
| ETH | 90d | top | bull_high | score<50 | 220 | 8.8 | 32.7% | 26.9% - 39.2% | thin |
| SOL | 90d | top | bull_normal | score<50 | 280 | 8.9 | 56.1% | 50.2% - 61.8% | thin |
| ALL | 30d | bottom | bear_low | score>=50 | 53 | 9.0 | 49.1% | 36.1% - 62.1% | thin |
| ETH | 30d | bottom | bear_high | score>=75 | 12 | 9.0 | 66.7% | 39.1% - 86.2% | thin |
| SOL | 90d | top | bull_low | score>=70 | 13 | 9.1 | 30.8% | 12.7% - 57.6% | thin |
| SOL | 30d | top | bull_low | score>=70 | 13 | 9.1 | 30.8% | 12.7% - 57.6% | thin |
| SOL | 7d | top | bull_low | score>=70 | 13 | 9.1 | 30.8% | 12.7% - 57.6% | thin |
| BTC | 90d | bottom | bear_normal | ALL | 256 | 9.3 | 37.9% | 32.2% - 44.0% | thin |
| BTC | 90d | top | bear_normal | score<50 | 256 | 9.3 | 62.1% | 56.0% - 67.8% | thin |
| ETH | 90d | bottom | bull_low | ALL | 329 | 9.7 | 44.7% | 39.4% - 50.1% | thin |
| BTC | 7d | top | bull_normal | score>=70 | 17 | 9.7 | 29.4% | 13.3% - 53.1% | thin |
| ETH | 90d | bottom | bull_low | score<50 | 329 | 9.7 | 44.7% | 39.4% - 50.1% | thin |
| ETH | 90d | top | bull_low | score<50 | 313 | 9.7 | 56.9% | 51.3% - 62.2% | thin |
| ALL | 30d | bottom | bear_low | score 50-74 | 48 | 9.8 | 43.8% | 30.7% - 57.7% | thin |
| ALL | 30d | bottom | bear_low | score 50-74 | 48 | 9.8 | 43.8% | 30.7% - 57.7% | thin |

## 6. 使用约定

- n_eff < 10 的格**不得单独作为结论展示**；若 App 使用该格，必须同屏显示 n_eff 与区间。
- 池化格只用于单币格稀疏时的兜底，且必须标注为跨币合并口径。
- 本表不改变任何准入结论、评分权重或阈值，只补充样本量证据。
