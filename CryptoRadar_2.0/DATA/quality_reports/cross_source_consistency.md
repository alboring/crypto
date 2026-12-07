# 多源价格一致性审计 (Stage 1)

主价格源 Binance 现货 vs 独立价格源 Gate.io 现货（日收盘价）。容差 1.0%（预注册）。

## BTC

json
{
  "status": "OK",
  "symbol": "BTC",
  "overlap_days": 2288,
  "mean_abs_diff_pct": 0.010540633409234546,
  "median_abs_diff_pct": 0.006795177766194538,
  "p99_abs_diff_pct": 0.06269396249870215,
  "max_abs_diff_pct": 0.25081385733789485,
  "breaches_over_tolerance": 0,
  "tolerance_pct": 1.0,
  "worst_days": [
    {
      "date": "2021-08-31",
      "diff_pct": 0.25081385733789485
    },
    {
      "date": "2023-10-23",
      "diff_pct": -0.20463036170175197
    },
    {
      "date": "2022-05-09",
      "diff_pct": -0.179254651128824
    },
    {
      "date": "2020-09-28",
      "diff_pct": -0.10889278636654343
    },
    {
      "date": "2021-01-28",
      "diff_pct": 0.10146698092827755
    }
  ]
}

## ETH

json
{
  "status": "OK",
  "symbol": "ETH",
  "overlap_days": 400,
  "mean_abs_diff_pct": 0.005815290867143552,
  "median_abs_diff_pct": 0.004505409357391521,
  "p99_abs_diff_pct": 0.027442363283302736,
  "max_abs_diff_pct": 0.04524987245746459,
  "breaches_over_tolerance": 0,
  "tolerance_pct": 1.0,
  "worst_days": [
    {
      "date": "2026-10-29",
      "diff_pct": -0.04524987245746459
    },
    {
      "date": "2026-12-04",
      "diff_pct": -0.043814706194122977
    },
    {
      "date": "2026-10-30",
      "diff_pct": 0.042323987899783866
    },
    {
      "date": "2026-01-25",
      "diff_pct": -0.027682446844390363
    },
    {
      "date": "2026-04-13",
      "diff_pct": 0.027439938196827107
    }
  ]
}

## SOL

json
{
  "status": "OK",
  "symbol": "SOL",
  "overlap_days": 400,
  "mean_abs_diff_pct": 0.00959141907543562,
  "median_abs_diff_pct": 0.009713935016986142,
  "p99_abs_diff_pct": 0.04148125446079942,
  "max_abs_diff_pct": 0.05236150382239568,
  "breaches_over_tolerance": 0,
  "tolerance_pct": 1.0,
  "worst_days": [
    {
      "date": "2026-10-31",
      "diff_pct": 0.05236150382239568
    },
    {
      "date": "2026-06-23",
      "diff_pct": 0.04305396096440095
    },
    {
      "date": "2026-08-22",
      "diff_pct": -0.04261666311528023
    },
    {
      "date": "2026-10-30",
      "diff_pct": 0.04151961801950321
    },
    {
      "date": "2026-05-10",
      "diff_pct": 0.041480866950105444
    }
  ]
}

