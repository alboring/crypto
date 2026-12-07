# CryptoRadar 2.0 交付清单

生成时间: 2026-12-07T06:43:11Z

| 文件 | 字节 | SHA-256 (前 16) |
|---|---|---|
| audit/statistics.py | 6093 | bae8cb3b1d2ebe2c |
| backtest/engine.py | 15462 | 7ef88ac4d03155e6 |
| calibration/calibration.py | 4391 | f4f9456ceb7ea3a2 |
| common/metrics.py | 8717 | 834f93a91d32ed2c |
| common/util.py | 4590 | f8db5f1aed1466d7 |
| data/build_manifest.py | 5920 | 2936ef69ab7b787c |
| data/dataset.py | 8863 | b33acd8ffb30d890 |
| data/fetch_fng.py | 3567 | cb46c3c86e045e29 |
| data/fetch_gate_crosscheck.py | 4797 | d3506d506133d145 |
| data/fetch_market.py | 17697 | 92ddcc6a93d0bcaa |
| data/stage1_audit.py | 7791 | 003b4b1558275356 |
| features/baseline.py | 13699 | 21f2d72aed757374 |
| features/factors.py | 9351 | ca6452a3bc0e4c8c |
| features/screening.py | 3699 | 1506cc20071a4a52 |
| labels/labels.py | 4165 | a24de3e98b6c3b05 |
| models/models.py | 6595 | 1a08e7f6c9ad93ea |
| pipeline/_archive_v1.py | 1655 | dd8dbb9f8228ee38 |
| pipeline/_patch_app3.py | 1200 | 710b96011470ee8c |
| pipeline/_patch_app4.py | 654 | 77bd42775153e39e |
| pipeline/_patch_app5.py | 847 | d61c9b95cc251cee |
| pipeline/_spec_append.txt | 3657 | 6322262eb642cf64 |
| pipeline/build_delivery_manifest.py | 2930 | e90a4fe40f691247 |
| pipeline/pipeline_common.py | 5346 | a7352a895681ee23 |
| pipeline/run_app_bundle.py | 9836 | 5ebaa55bb6c70ed6 |
| pipeline/run_models.py | 15030 | 482eea690433bb81 |
| pipeline/run_oos.py | 18925 | 0af164c60f3382d1 |
| pipeline/run_release.py | 11352 | 734df4b15d0ee5ce |
| pipeline/run_selection.py | 11508 | 66f7229cdf1ddd88 |
| pipeline/run_strategies.py | 12319 | 88b12ac61e837493 |
| portfolio/position.py | 4654 | 53ba15f82599dd50 |

文件数: **30**，合计 **0.21 MB**（不含原始行情快照与构建产物）

## 核心结论

- 18 个独立任务（3 币种 x 3 周期 x 2 任务）中 **0 个**通过预注册准入门槛。
- 原始四维共振基线**逐位复现成功**（30 天 x 3 币种校验 0 处不一致）。
- OOS 一次性评估：模型策略 -1.43% / Sharpe -0.50 / 回撤 -3.50% / 0 约束违规；
  买入并持有 -66.83%；**策略判定 FAIL**（底层模型 0 准入）。
- 验证窗口 Sharpe +2.09 的表现未在样本外延续，这是本研究最重要的负面发现。
- 系统状态：**研究观察（RESEARCH OBSERVATION）**，不产生任何买入信号。

