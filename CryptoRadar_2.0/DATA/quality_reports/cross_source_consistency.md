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
  "breach_days_by_year": {},
  "overlap_start": "2020-09-01",
  "overlap_end": "2026-12-06",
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
  "overlap_days": 2319,
  "mean_abs_diff_pct": 0.015104556402112343,
  "median_abs_diff_pct": 0.007991197388712568,
  "p99_abs_diff_pct": 0.06960586872936744,
  "max_abs_diff_pct": 6.209600738375376,
  "breaches_over_tolerance": 1,
  "breach_days_by_year": {
    "2021": 1
  },
  "overlap_start": "2020-08-01",
  "overlap_end": "2026-12-06",
  "tolerance_pct": 1.0,
  "worst_days": [
    {
      "date": "2021-08-31",
      "diff_pct": 6.209600738375376
    },
    {
      "date": "2020-09-08",
      "diff_pct": 0.16030874276382612
    },
    {
      "date": "2021-01-19",
      "diff_pct": -0.14772777135837467
    },
    {
      "date": "2020-09-06",
      "diff_pct": 0.14476709529080978
    },
    {
      "date": "2020-09-04",
      "diff_pct": -0.11666796297736814
    }
  ]
}

## SOL

json
{
  "status": "OK",
  "symbol": "SOL",
  "overlap_days": 2309,
  "mean_abs_diff_pct": 0.11450308396585315,
  "median_abs_diff_pct": 0.017376194613394347,
  "p99_abs_diff_pct": 1.3088253440347772,
  "max_abs_diff_pct": 23.24629092330802,
  "breaches_over_tolerance": 31,
  "breach_days_by_year": {
    "2020": 30,
    "2021": 1
  },
  "overlap_start": "2020-08-11",
  "overlap_end": "2026-12-06",
  "tolerance_pct": 1.0,
  "worst_days": [
    {
      "date": "2020-08-13",
      "diff_pct": -23.24629092330802
    },
    {
      "date": "2020-08-12",
      "diff_pct": -20.08936170212766
    },
    {
      "date": "2020-08-14",
      "diff_pct": -12.341902313624686
    },
    {
      "date": "2020-08-15",
      "diff_pct": -12.110132402636964
    },
    {
      "date": "2020-08-19",
      "diff_pct": -11.823818687192645
    }
  ]
}

