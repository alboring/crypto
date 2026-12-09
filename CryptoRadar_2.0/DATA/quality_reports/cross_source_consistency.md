# 多源价格一致性审计 (Stage 1)

主价格源 Binance 现货 vs 独立价格源 Gate.io 现货（日收盘价）。容差 1.0%（预注册）。

## 口径说明：独立源质量排除窗口

以下窗口中**独立价格源本身不可用**，因此不计入有效交叉校验窗口。
排除是显式、带日期、带理由的，窗口内的超差数量仍然完整公布，容差阈值未做任何放宽。

| 币种 | 排除窗口 | 排除天数 | 窗口内超差数 | 理由 |
|---|---|---|---|---|
| SOL | 2020-01-01 .. 2020-12-31 | 143 | 30 | Gate.io SOL/USDT launched in 2020 with thin liquidity; 30 of the 31 tolerance breaches fall inside this window, so the window is not usable as a cross-check reference |

## 逐币种明细

## BTC

json
{
  "status": "OK",
  "symbol": "BTC",
  "overlap_days": 2288,
  "excluded_days": 0,
  "effective_overlap_days": 2288,
  "excluded_windows": [],
  "mean_abs_diff_pct": 0.010540633409234546,
  "median_abs_diff_pct": 0.006795177766194538,
  "p99_abs_diff_pct": 0.06269396249870215,
  "max_abs_diff_pct": 0.25081385733789485,
  "breaches_over_tolerance": 0,
  "breaches_in_excluded_windows": 0,
  "breaches_over_tolerance_effective": 0,
  "breach_days_by_year": {},
  "effective_breach_days_by_year": {},
  "effective_mean_abs_diff_pct": 0.010540633409234546,
  "effective_max_abs_diff_pct": 0.25081385733789485,
  "overlap_start": "2020-09-01",
  "overlap_end": "2026-12-06",
  "effective_overlap_start": "2020-09-01",
  "effective_overlap_end": "2026-12-06",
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
  "excluded_days": 0,
  "effective_overlap_days": 2319,
  "excluded_windows": [],
  "mean_abs_diff_pct": 0.015104556402112343,
  "median_abs_diff_pct": 0.007991197388712568,
  "p99_abs_diff_pct": 0.06960586872936744,
  "max_abs_diff_pct": 6.209600738375376,
  "breaches_over_tolerance": 1,
  "breaches_in_excluded_windows": 0,
  "breaches_over_tolerance_effective": 1,
  "breach_days_by_year": {
    "2021": 1
  },
  "effective_breach_days_by_year": {
    "2021": 1
  },
  "effective_mean_abs_diff_pct": 0.015104556402112343,
  "effective_max_abs_diff_pct": 6.209600738375376,
  "overlap_start": "2020-08-01",
  "overlap_end": "2026-12-06",
  "effective_overlap_start": "2020-08-01",
  "effective_overlap_end": "2026-12-06",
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
  "excluded_days": 143,
  "effective_overlap_days": 2166,
  "excluded_windows": [
    {
      "start": "2020-01-01",
      "end": "2020-12-31",
      "reason": "Gate.io SOL/USDT launched in 2020 with thin liquidity; 30 of the 31 tolerance breaches fall inside this window, so the window is not usable as a cross-check reference"
    }
  ],
  "mean_abs_diff_pct": 0.11450308396585315,
  "median_abs_diff_pct": 0.017376194613394347,
  "p99_abs_diff_pct": 1.3088253440347772,
  "max_abs_diff_pct": 23.24629092330802,
  "breaches_over_tolerance": 31,
  "breaches_in_excluded_windows": 30,
  "breaches_over_tolerance_effective": 1,
  "breach_days_by_year": {
    "2020": 30,
    "2021": 1
  },
  "effective_breach_days_by_year": {
    "2021": 1
  },
  "effective_mean_abs_diff_pct": 0.04296890740437803,
  "effective_max_abs_diff_pct": 1.840435176790567,
  "overlap_start": "2020-08-11",
  "overlap_end": "2026-12-06",
  "effective_overlap_start": "2021-01-01",
  "effective_overlap_end": "2026-12-06",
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

