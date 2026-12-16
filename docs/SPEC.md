# PROJECT_SPEC / AGENTS.md — CryptoRadar (Android Native APK)

> **Document Purpose**: Single Source of Truth (SSOT) for AI coding and auditing agents. Any code modification, bug fix, or final acceptance audit MUST strictly conform to the architectural invariants, API contracts, and mathematical formulas defined below.

---

## 1. Project Identity & Hard Invariants (架构红线)

- **App Name**: `CryptoRadar`
- **Package Name**: `com.cryptoradar.app`
- **Tech Stack**: Kotlin, Jetpack Compose (Material 3, Dark Finance Theme), `minSdk = 26`, `targetSdk = 34+`.
- **Zero-Backend & Keyless Core**: Core market monitoring runs locally on Android without a backend or user key and uses public OKX / Alternative.me feeds. No third-party charting libraries (charts MUST be drawn via native Jetpack Compose `Canvas`).
- **Read-Only Boundary**: NO private exchange API keys, wallet connections, or order placement endpoints. DeepSeek is an explicitly optional direct-provider feature requiring a user-supplied API Key; it stays silent while the key is empty.
- **Deliverable**: Standalone signed `app-release.apk` with R8/ProGuard enabled (`isMinifyEnabled = true`).

---

## 2. Data Contracts & Network Specifications (接口与解析契约)

### 2.1 Dynamic Base URLs (持久化配置)
- Stored in `Jetpack DataStore Preferences`.
- **Default REST Base URL**: `https://www.okx.com`
- **Default WebSocket URL**: `wss://ws.okx.com:8443/ws/v5/public`
- **Invariant**: Changing URLs in the Settings screen MUST take effect immediately without restarting the app (implement via a dynamic OkHttp `Interceptor` that reads the latest host from DataStore per request, and reconnects WebSocket on URL change).

### 2.2 Public REST Endpoints
1. **Daily Candles (for 200D SMA, Daily RSI-14, and 90D Canvas Chart)**:
   - `GET /api/v5/market/candles?instId={SYMBOL}-USDT&bar=1D&limit=250`
2. **Weekly Candles (for Weekly RSI-14)**:
   - `GET /api/v5/market/candles?instId={SYMBOL}-USDT&bar=1W&limit=50`
   - **CRITICAL PARSING RULE**: OKX returns `data` as a reverse-chronological 2D array of strings: `[ts, open, high, low, close, vol, ...]`. Index `[0]` is timestamp (ms), index `[4]` is `close`. You MUST parse `[4]` to `Double` and **sort ascending by timestamp `[0]`** before computing SMA or RSI.
3. **Perpetual Swap Funding Rate**:
   - `GET /api/v5/public/funding-rate?instId={SYMBOL}-USDT-SWAP`
   - Parse `data[0].fundingRate` as `Double` (Note: OKX returns decimal ratios, e.g., `"-0.0003"` equals `-0.03%`).
4. **Crypto Fear & Greed Index**:
   - `GET https://api.alternative.me/fng/?limit=1`
   - Parse `data[0].value` as `Int` (`0–100`).

### 2.3 Mandatory Edge-Case Fallbacks (防崩溃兜底)
- **New Listings (< 200 Daily Candles)**: Compute SMA using all available candles (`available.average()`) and flag `isPartialSma = true`. Never throw `IndexOutOfBoundsException`.
- **Spot-Only Coins (No `-SWAP` Contract)**: Catch HTTP/API errors on `/funding-rate` gracefully and fallback `fundingRate = 0.0`.
- **Network / Rate-Limit Errors**: Catch all `IOException` / `HttpException` (HTTP 429) and empty `data: []` responses cleanly; never crash the UI or background worker.

### 2.4 Foreground WebSocket Engine (`OkHttp`)
- **Subscriptions**: Subscribe to `tickers` (`{SYMBOL}-USDT`), `funding-rate` (`{SYMBOL}-USDT-SWAP`), and `candle1m` (`{SYMBOL}-USDT`) for all monitored symbols (Default watchlist: `BTC`, `ETH`, `SOL`).
- **Keep-Alive**: Send plain text `"ping"` every `20s`.
- **Resilience**: Exponential backoff reconnection (`1s -> 2s -> 4s -> max 30s`) + `ConnectivityManager.NetworkCallback` auto-reconnect on Wi-Fi/Cellular switch.
- **Lifecycle Awareness**: Disconnect on `Lifecycle.Event.ON_STOP` to save battery; reconnect immediately on `Lifecycle.Event.ON_START`.
- **UI Throttling**: Ingest ticks at full speed in background coroutines (recalculating Mayer Multiple & Total Score in real time), but throttle UI `StateFlow` emissions via `.sample(250L)` (max 4 FPS) to prevent overheating/jank.

### 2.5 Optional DeepSeek Risk Audit
- Store `deepseekBaseUrl` (`https://api.deepseek.com`), `deepseekApiKey` (empty by default), and `deepseekModel` (`deepseek-chat` by default, or `deepseek-reasoner`) in local DataStore Preferences. The API Key is password-masked and the DataStore directory is excluded from backup/device transfer.
- Connect directly to `{deepseekBaseUrl}/chat/completions` over HTTPS using the app's shared OkHttp connection pool with `readTimeout = 45s`. Remove inherited BODY logging and automatic retry from this client so the key/prompt are not logged and paid POST requests are not replayed.
- Construct and parse request/response bodies with Android `org.json.JSONObject`; do not add Gson/Moshi or reflection-based request DTOs. Keep new audit snapshot/result classes in `app/proguard-rules.pro`. JVM unit tests add the reference `org.json:json` artifact as a **test-only** dependency so `org.json` code paths can be exercised off-device; the shipped APK keeps the Android platform implementation and gains no new runtime dependency.
- Only the expanded-card audit button or a real alert that has passed its score threshold and independent 12-hour cooldown may call DeepSeek. An empty key means there are no AI calls; ordinary background scans and forced test notifications do not call DeepSeek. API failures never change scores or block normal alerts.
- Foreground audits use `AiContextBuilder` to send compact JSON containing symbol, selected bottom/top mode and score, live indicators, the calculator's active tier prices/discounts/weights/amounts, and that symbol's locally stored alerts from the prior seven days.
- Inject the saved `tradingDiscipline` into the audit system message as the highest-priority trading constraint. Keep the app-wide 1x spot-only/no-order hard boundary. Request `response_format: {"type":"json_object"}` for chat models (omitted for `deepseek-reasoner`) and parse `discipline_check`, `counter_evidence`, and optional `suggested_tiers` with `org.json`; malformed JSON becomes a visible audit error without crashing the card.
- Route ordinary audits to `deepseek-chat`. Route the selected score at or above 80, or a locally recorded flash-crash alert within the prior hour, to `deepseek-reasoner` and show the `R1 深度推演` badge. The worker makes its existing alert-only request after threshold and cooldown checks, uses the same structured response and personal discipline, and appends the first sentence of the discipline verdict to notification expanded text.
- Store a bounded seven-day alert-event list in DataStore Preferences, recording foreground flash-crash events and bottom/top notifications successfully posted by the worker. DataStore remains the source of truth for settings and alert events. A Room copy of legacy events may be imported idempotently for local history continuity; never clear or replace the DataStore records. Applying valid AI tiers sets a per-symbol, per-calculator-mode override and recalculates the plan; AI never changes scores or places orders.

- **Mode-Aware Audit Prompts**: The audit system prompt is chosen by the snapshot mode. In `BOTTOM` mode the prompt states that **0 models currently pass research admission on the bottom side** (the only admitted task is the top-risk task `ETH_7_top_risk`), so the AI may only assess the discipline compliance and risk blind spots of the user own staged plan, must not emit any proactive buy recommendation, and must leave `suggested_tiers` as an empty array - any tier array returned in BOTTOM mode is discarded by the parser. In `TOP` mode the prompt asks the AI to assess the right-side staged take-profit / risk-reduction plan and holding risk, and may return conservative reduction tier references in `suggested_tiers`.
- **Research Admission Facts**: The research audit prompt injects the actual admission state parsed from `research_bundle` (research status, admitted task list, bottom-side admission count) instead of the stale statement that all models in the snapshot failed admission.
- **R1 (`deepseek-reasoner`) Compatibility**: Reasoner requests use `max_tokens = 4096` (the chat model uses 900; the audit floor is 3072 and 4096 keeps extra headroom for the reasoning chain) so a long reasoning chain cannot exhaust the budget and leave `content` empty; `response_format = json_object` is attached only to non-reasoner models, and the reply is still parsed with the brace-extraction logic in `parseStructuredAudit`. `message.reasoning_content` is read optionally, normalized (paragraph breaks kept, redundant blank runs collapsed), truncated to 600 characters on a line boundary, and scrubbed of the API key before being shown as a collapsible reasoning summary next to the R1 badge. A reply with empty `content` but non-empty reasoning shows a visible retryable error.
- **Plain Language Audit Output**: The audit prompt forbids reciting the numbers that are already on screen (price, RSI, Mayer, score) and asks for spoken-style short lines: `discipline_check` starts with a one line verdict (「通过：」/「谨慎：」/「否决：」 plus a reason of at most 25 characters) followed by at most two `- ` bullet lines (at most 35 characters each); `counter_evidence` is exactly 2–3 `- ` bullet lines (at most 40 characters each) that only name the most fatal counter evidence. The research drift review uses the same "one sentence + 2~3 bullets" style. The UI renders every line as a spaced bullet list; the field cap is 2000 characters, and the R1 reasoning summary keeps its paragraph breaks (only runs of blank lines are collapsed and the API key is scrubbed) and is truncated on a line boundary so no sentence is cut in half.
- **Actionable Audit Output (App 1.4)**: The three prompts (wind-control, research audit, drift review) now ask for a **concrete, usable conclusion instead of defensive hedging**: the first line must be the actionable verdict, the numbers that let the user check the claim (S1_EMA reference cap, current position, conditional probability, `n_eff`) should be quoted directly, limitations may appear at most once and only when they genuinely limit the conclusion, and the standing disclaimer (「本系统未准入 / 不能作为投资依据」) must **not** be repeated inside the answer - the research banner already states it. `counter_evidence` must name only counter evidence that really exists; when there is none it says so in one line instead of inventing a risk. 「谨慎」 is no longer the default verdict: a plan and a dataset that are both clean get 「通过」. The hard boundaries are unchanged: bottom side still has 0 admitted models, so no proactive buy advice, no order placement, no leverage / contract / borrow, no changes to scores, thresholds, weights or user positions; in BOTTOM mode `suggested_tiers` stays empty.
- **Plain Language Terms (App 1.5)**: No research identifier may reach the screen. The prompts ship a Chinese vocabulary table (`bear_high`=熊市高波动, `score<50`=底部评分低于 50 分, `n_eff`=独立事件数, `hold_risk_context`=持仓上下文, `EMA20/EMA60`=20/60 日均线, `P0`=首档价格, `Room`=本机记录) and forbid underscores, JSON field names, English codes and raw decimal probabilities (0.629 must be written 62.9%). As a safety net `domain/engine/TermLabels.kt` maps the same vocabulary for the UI (`TermLabels.regime` / `TermLabels.bucket`) and `AiTextSanitizer` rewrites any leftover identifier in every AI answer before it is rendered (research audit card, per-coin audit card, drift review).
- **Read-Only `research_context`**: The audit user prompt carries a `research_context` block with the current research status (`RESEARCH_OBSERVATION`), the admitted task list, the bottom-side admission count, the symbol `market_regime_v2` from the research bundle (labelled as a snapshot approximation rather than a live local computation), the matching 30-day conditional-cell hit rate with its Wilson 95% CI and `n_eff`, and the current `DriftMonitor` four-state assessment (`NORMAL / OBSERVATION / DEGRADED / PAUSED`) with the resolved sample count and observed versus expected drift. The system prompt requires `counter_evidence` to cross-check the regime conditional probability against the drift state and to state explicitly that the four-dimension score historical validity is weaker when the regime is rising or the sample is insufficient.
- **Optional Local `hold_risk_context`**: The user may store a current position percentage and an average cost in USDT purely locally (DataStore Preferences, both empty by default, never linked to any exchange account). When present, `AiContextBuilder` writes a `hold_risk_context` block so the AI can flag violations of the personal position cap or holding-risk discipline.
- **Trend/Vol Cap In The Audit Context**: The audit user prompt also carries a `trend_vol_position_cap` block (formula `S1_EMA`, `EMA20`/`EMA60`, trend flag, `RV_30`, the reference cap and `is_buy_signal = false`). Together with the optional `hold_risk_context` the model is asked to compare 「实际持仓 vs 参考上限 vs 个人交易纪律」. The cap is a sizing reference for an asset that is already held and must never be presented as an entry signal.
- **On-Demand AI Drift Review (Read-Only)**: The research page exposes an explicit AI drift-review action. It fires only on a user click with a non-empty API key, sends at most 20 resolved Room `drift` snapshots (7-day and 30-day horizons already filled) plus the current drift state, and returns a read-only verdict (`discipline_check` + `counter_evidence`). It never auto-executes, never polls in the background, and never accepts tier suggestions.

### 2.6 Room Signal Snapshots & Backtest
- `SignalSnapshotEntity` is stored in the local Room database with symbol, mode, score, trigger price, compact indicator JSON, creation time, nullable 7-day/30-day prices, and backtest status. Preserve the exported schema and use explicit Room migrations; never use destructive migration fallback.
- Record a bottom or top snapshot when its corresponding configured score threshold is met during foreground REST scanning or the periodic worker. A Room transaction enforces at most one snapshot per symbol+mode in any 24-hour period; bottom and top remain independent.
- The periodic worker looks up due target prices at `createdAt + 7 days` and `createdAt + 30 days` through public OKX `/api/v5/market/history-candles` daily candles. Update only missing horizons. Network/API failures return `Result.retry()` and use WorkManager backoff. Snapshot/backfill work must run even when notification permission is off.
- Idempotently copy existing DataStore alert events into Room without deleting the original bounded seven-day JSON. A schema migration adds the signal table and leaves the legacy event table intact.
- Strategy history summarizes score-80+ snapshots. A bottom signal wins when the later close is higher than its trigger price; a top signal wins when the later close is lower. Show completed-horizon win rate and average winner/loser return ratio separately for 7 and 30 days.

---

## 3. Quantitative Models & Business Logic (核心算法—禁止篡改权重)

### 3.1 Four-Dimensional Bottom Resonance Score (`BottomScoreCalculator`, Max = 100 pts)
Calculated per coin:
1. **Mayer Multiple (Max 30 pts)**: `Ratio = LatestPrice / SMA_200D`
   - `Ratio < 0.65` → **30 pts**
   - `0.65 <= Ratio < 0.80` → **20 pts**
   - `0.80 <= Ratio < 0.90` → **10 pts**
   - Otherwise → **0 pts**
2. **Dual-Timeframe Wilder RSI(14) (Max 25 pts)**:
   - `Daily RSI < 30` AND `Weekly RSI < 38` → **25 pts**
   - `Daily RSI < 30` only → **15 pts**
   - Otherwise → **0 pts**
3. **Perpetual Funding Rate (Max 25 pts)** *(compare raw decimal values)*:
   - `fundingRate < -0.0003` (`< -0.03%`) → **25 pts**
   - `-0.0003 <= fundingRate < -0.0001` (`-0.03% to -0.01%`) → **15 pts**
   - `-0.0001 <= fundingRate < 0.0` (`< 0%`) → **5 pts**
   - Otherwise → **0 pts**
4. **Fear & Greed Index (Max 20 pts)**:
   - `FNG <= 12` → **20 pts**
   - `13 <= FNG <= 20` → **12 pts**
   - `21 <= FNG <= 30` → **5 pts**
   - Otherwise → **0 pts**

- **Zone Classification**:
  - `Score >= 75`: `"高赔率底部共振区"` (Emerald Green highlight)
  - `50 <= Score <= 74`: `"左侧观察区"` (Amber/Yellow)
  - `Score < 50`: `"常规波动区"` (Neutral Gray)

### 3.1.2 Four-Dimensional Top Overheat Score (`TopScoreCalculator`, Max = 100 pts)
Uses post-ETF calibrated Mayer thresholds, and the same current price, daily/weekly Wilder RSI(14), OKX decimal funding rate, and Fear & Greed reading as the bottom score.
1. **Mayer Multiple (Max 30 pts)**: `Ratio = LatestPrice / SMA_200D`
   - `Ratio >= 1.80` → **30 pts**
   - `1.55 <= Ratio < 1.80` → **20 pts**
   - `1.35 <= Ratio < 1.55` → **10 pts**
   - Otherwise → **0 pts**
   - When `isPartialSma = true` (fewer than 200 daily candles), this dimension is capped at **10 pts**.
2. **Dual-Timeframe Wilder RSI(14) (Max 25 pts)**:
   - Daily RSI `> 75` AND weekly RSI `> 78` → **25 pts**
   - Only daily RSI `> 75` or only weekly RSI `> 75` → **15 pts**
   - Otherwise → **0 pts**
3. **Perpetual Funding Rate (Max 25 pts)** *(compare raw decimal values)*:
   - `fundingRate >= 0.0005` (`+0.05%`) → **25 pts**
   - `0.0002 <= fundingRate < 0.0005` → **15 pts**
   - `0.0001 <= fundingRate < 0.0002` → **5 pts**
   - Otherwise → **0 pts**
4. **Fear & Greed Index (Max 20 pts)**:
   - `FNG >= 85` → **20 pts**
   - `75 <= FNG <= 84` → **12 pts**
   - `68 <= FNG <= 74` → **5 pts**
   - Otherwise → **0 pts**

- **Zone Classification**:
  - `Score >= 70`: `"高危过热止盈区"` (Coral Red)
  - `50 <= Score <= 69`: `"右侧派发观察区"` (Amber)
  - `Score < 50`: `"常规波动区"` (Neutral Gray)

### 3.2 1-Minute Flash Crash Detector
- Triggered when `(candle1m.open - candle1m.low) / candle1m.open >= spikeThreshold` (User configurable `1.0%–5.0%`, default `2.5%`).
- Displays `"⚡ 1m急跌插针"` badge on the coin card and triggers device vibration.

### 3.3 Batch Entry / Distribution Calculator (分批抄底 / 分批止盈计算器)
- Inputs: `Total_USDT` (default `1000.0`, must safely handle empty/zero/`"."` inputs without `NumberFormatException` or division by zero) and current `P0`.
- Allocations:
  - **Tier 1 (15%)**: Buy at `P0`
  - **Tier 2 (20%)**: Buy at `P0 * 0.95` (-5%)
  - **Tier 3 (30%)**: Buy at `P0 * 0.90` (-10%)
  - **Tier 4 (35%)**: Buy at `P0 * 0.85` (-15%)
- Outputs: Order price & USDT amount per tier, total coins acquired, blended average entry price (`Total_USDT / Total_Coins`), overall discount vs `P0`, and one-tap copy summary.
- The same BottomSheet also has a three-tier **distribution mode**. Input may be coin quantity or current position value in USDT (converted at `P0`); reject empty, zero, non-finite, and invalid input safely.
- Distribution tiers sell **30% at `P0`**, **40% at `P0 * 1.08`**, and **30% at `P0 * 1.15`**. Show the filled-position weighted average sell price and total expected USDT proceeds, plus a one-tap copy summary. Fees and slippage are excluded.
- The dashboard calculator is embedded at the bottom of expanded coin details. Its settings sheet provides conservative/balanced/aggressive presets and controls for first-order discount (`0–10%`), step decline (`1–10%`), and tier count (`2–6`). Defaults keep the existing four-tier 15/20/30/35 allocations and 0/5/10/15% drawdowns. For non-default tier counts, use increasing normalized weights; the distribution tiers remain fixed.

---

## 4. UI & Background Worker Architecture

- **Navigation**: Bottom bar switching between **Radar Dashboard (`雷达看板`)** and **Settings (`参数设置`)**.
- **Settings Map (App 1.5)**: The settings page is a **list of entries**, like the system settings: each row shows a drawn monochrome glyph, the module title, a one line summary and a chevron, and tapping a row opens a **secondary screen** that holds the actual controls and a back chevron. Level 1 groups: 「报警与巡检」 (报警阈值 / 后台巡检), 「持仓与纪律」 (总预算与持仓金额 / 持仓上下文 / 交易纪律) and 「数据与诊断」 (历史表现 / 高级与网络). The OKX and DeepSeek endpoints live in the 「高级与网络」 secondary screen. The first level never shows a slider. This follows the layering rule: thresholds first, the discipline note second, endpoints in the advanced screen.
- **Visual system**: Fixed deep-gray palette: background `#0B0E14`, cards `#131722`, sheets/dialogs `#1C2230`. Cards use zero elevation and a 1 dp `Color.White.copy(alpha = 0.06f)` border. Use only `#00C087` for entry, `#F6465D` for exit, and `#F0B90B` for high-risk emphasis. All Material typography uses `fontFeatureSettings = "tnum"`.
- **Design System (App 1.6)**: `ui/theme/Tokens.kt` is the single source for the visual language - a four step text ramp (primary `#F4F7FB` / secondary `#A7B3C6` / tertiary `#7A8798` / disabled), a four step surface ramp, a three step border ramp (subtle 6% / strong 14% / accent), a spacing scale (4-28 dp), a radius scale (8/12/18/24 dp) and motion durations (120/220/380 ms). `ui/theme/Type.kt` replaces the stock Material scale with a five step type ramp (display / headline / title / body / label) with tuned line heights and tabular numerals on every step. `ui/components/RadarKit.kt` holds the shared pieces: `RadarSurface` (the one card: zero elevation, one hairline, 18 dp radius), `RadarCardTitle`, `RadarSectionLabel`, `RadarPill`, `RadarMetric`, `RadarHairline`, `RadarEmptyState`, `RadarPressable` and a 15 glyph drawn icon set (`RadarIconKind`: alarms, scan, position, history, advanced, shield, target, bell, clock, chart, info, chevron, back, spark, wallet). No emoji or icon font is used anywhere.
- **Color Semantics (App 1.6)**: The app now follows the **crypto convention** used by OKX / Binance / Bybit - **green is up and entry (抄底), red is down and exit (逃顶)**. The previous build mixed the A-share rule (red = up) for price changes with the action colors (green = entry), so a rising price flashed red while an "up probability" was printed in green on the same screen. A separate brand accent (`#D08C60`, warm clay) marks AI moments, so "the model said" never borrows a market color.
- **Launcher icon**: The adaptive icon (`mipmap-anydpi-v26/ic_launcher*.xml`) is vector only - no raster launcher assets. The foreground is a single Bitcoin mark (one bold `B` with the two counters cut by `evenOdd`, plus the four axis ticks) in Bitcoin orange `#F7931A`; the background is the dark `#16212E → #080D14` gradient. Every element stays inside the 72 dp adaptive-icon safe zone (the ticks protrude only 5 dp), so no launcher mask clips the mark, and the monochrome (themed icon) layer reuses the same silhouette.
- **Trend/Vol Reference Position Cap (App 0.6)**: The expanded coin card shows a read-only row 「趋势控波参考仓位上限」 computed by `domain/engine/TrendVolPositionCalculator.kt` from the **closed** daily bars only (`EMA20`, `EMA60`, and `RV_30 = std(last 30 daily log returns) * sqrt(365)`): `EMA20 <= EMA60 -> 0%`, otherwise `min(1.0, 0.40 / RV_30)`. It is a position-sizing reference for an asset that is **already held**; it never feeds `BottomScoreCalculator` / `TopScoreCalculator`, never changes an alert threshold and never produces a buy signal. The row always carries the note 「仅作已持仓控仓参考，不构成买入信号」.
- **App 1.0 Cockpit (今日行动驾驶舱)**:
  - The home screen always shows a data-source status bar (`CockpitStatusBar`) with a direct 「重试」/「切换节点」 entry when the stream is down, reconnecting or stale, so the user never waits on an empty screen.
  - Every coin card shows a **one-line plain-language conclusion** composed locally by `CockpitStatusComposer` from the S1_EMA trend state, the current four dimension score and the 1m flash-crash state, plus the note 「基于历史趋势控波与四维观察，非买卖指令」. No AI call is involved and no score is changed.
  - The four dimension detail grid (Mayer / RSI / funding rate / fear & greed) is **collapsed by default** behind 「展开四维明细」; the home screen keeps the score ring and the conclusion.
  - App 1.4: the expanded card **no longer shows the local position**. The budget / position amount, the hold-risk context and the trading discipline are managed in the settings module 「持仓与纪律」; the coin card keeps the market read only (score ring, four dimension grid, native chart, AI audit, batch calculator). The position still reaches the AI audit through `hold_risk_context`, so the position-aware verdict is unchanged.
  - The AI audit block collapses into a single quiet line when no API key is configured; with a key the result is rendered as ① 纪律裁决（通过 / 否决）② 最大风险盲区 ③ 思考过程（R1 模式默认折叠）, with no English key names and no JSON traces.
- **Dashboard**:
  - Content order: all-market `MarketRadarRow`, market radar overview, primary bottom/top score ring, two-column four-factor grid with bottom/top tabs, native `Canvas` 90D close line + 200D SMA dashed line and current calculator tier overlays, optional AI diagnostic, and embedded batch calculator. Radar items sort by the selected mode's score and select the matching symbol. The calculator exposes only its input and result table; a top-right settings control opens the strategy sheet.
  - Coin summary: Symbol, live price, 24h %, live funding rate, a circular gauge for the primary score, compact bottom/top labels, and flash-crash state. The expanded details include the content order above and the existing delete gestures.
  - Use haptic feedback for threshold slider ticks, bottom/top tab changes, and plan-copy actions. Animate the score-ring value with `AnimatedContent`.
- **Background Worker (`BottomMonitorWorker` via `WorkManager`)**:
  - Scheduled via `enqueueUniquePeriodicWork` at the DataStore-configured interval (**15–60 minutes**, default **15**) with `NetworkType.CONNECTED`; update the unique job when the interval changes.
  - Fetches REST data for all watchlist coins and computes both scores. The bottom alert uses `alertScoreThreshold`; the top alert uses the separate `topAlertThreshold` (default `70`) and an `IMPORTANCE_HIGH` notification (`PendingIntent.FLAG_IMMUTABLE`).
  - **Independent anti-spam cooldowns**: Persist separate bottom and `lastTopAlertTimestamp_{SYMBOL}` values in DataStore; each alert type suppresses repeats for that symbol for **12 hours** without blocking the other type.
  - **Optional AI alert hint**: Only symbols due for a real bottom/top notification may be sent once to `deepseek-chat`, and only when the user configured a key. Add the first sentence to `BigTextStyle`; a failed AI request leaves the original alert intact.
  - **Settings Test Button**: `"立即触发一次测试报警"` checks both scores and bypasses both 12-hour cooldowns without recording normal alert timestamps.
  - **Signal backtest**: Every worker invocation also records qualified snapshots and fills due 7/30-day closes. The Settings history card shows high-score count, completed-horizon win rates, and mean win/loss return ratios.
- **Settings**: First layer contains only bottom/top score thresholds (`50–95`), flash-crash threshold, and scan interval. The second layer persists a multi-line trading-discipline note in DataStore (up to 1200 characters). A bottom `高级与网络诊断` entry opens a separate sheet containing OKX endpoints, DeepSeek settings, connectivity checks, and the worker test-alert control.
- **Local Hold Context (Optional)**: The settings screen adds an optional, local-only hold card with `positionPercent` (0-100) and `averageCostUsdt` (>= 0). Both default to empty, are sanitized on write, and live only in DataStore Preferences; no exchange account is ever connected or queried.

---

## 5. Final Audit & Acceptance Protocol (验收 Agent 执行指令)

When auditing this codebase, read every actual `.kt`, `.xml`, and `.gradle.kts` file before drawing conclusions, inspect against Sections 1–4, and **directly patch any defects** found:
1. **Dynamic URL Check**: Verify `DataStore` URL updates actually alter Retrofit/OkHttp requests and WebSocket connections at runtime without app restart.
2. **State & Worker Wiring**: Verify `BottomMonitorWorker` is registered on app startup and reads the exact same `DataStore` keys (watchlist, thresholds) written by the UI.
3. **Math & Parsing Precision**: Verify OKX array ascending sort, Wilder RSI-14 formula accuracy, funding rate decimal scaling (`-0.0003` vs `-0.03`), and DCA calculator zero-input safety.
4. **Android 13/14+ & Release Safety**: Verify `POST_NOTIFICATIONS` runtime permission flow, `FLAG_IMMUTABLE` on `PendingIntent`, `ON_STOP`/`ON_START` WebSocket lifecycle binding, `sample(250L)` UI throttling, `usesCleartextTraffic="false"`, and complete `proguard-rules.pro` (`-keep` on all DTOs/models/Retrofit interfaces).
5. **Final Output**: Provide a concise audit table mapping each requirement to `[PASS]` or `[FIXED]` with exact file names.
6. **Payload Integrity**: Verify `app/src/main/assets/research_bundle.json` and `CryptoRadar_2.1/RELEASE/app_research_bundle.json` are byte-identical strict RFC 8259 JSON (no `NaN` / `Infinity`), that `ResearchBundleLoader` reports asset-missing and parse-failure separately instead of collapsing both into `null`, and that every element of the adaptive launcher icon stays inside the 72 dp safe zone.
7. **Reference Cap Isolation**: Verify the S1_EMA reference cap is only rendered in the expanded coin card and the AI audit context, that it never enters `BottomScoreCalculator` / `TopScoreCalculator`, that it never changes an alert threshold or triggers a notification, and that the card always shows the 「仅作已持仓控仓参考，不构成买入信号」 note.
8. **Cockpit Isolation**: Verify the one-line cockpit status and the position-vs-cap comparison are pure local derivations (no AI call, no score change, no alert), that the four dimension grid and the research ledger stay collapsed by default, that the AI block degrades to a single line without an API key, and that the research page keeps its 研究观察状态 banner visible.

---

## 6. CryptoRadar 2.0 研究快照页（只读 MVP）

> 本节对应已归档的研究产物（研究数据包见 `CryptoRadar_2.1/RELEASE/app_research_bundle.json`）。App 只**展示**研究结论，
> 不改变任何模型规则、不产生买入信号、不具备自动交易能力。

### 6.1 定位与边界

- 入口：底部导航新增「研究快照」标签页（`RadarDestination.RESEARCH`）。
- 数据源：内置资产 `app/src/main/assets/research_bundle.json`，由研究流水线
  `SRC/pipeline/run_app_bundle.py` 生成（约 254 KB），只读、冻结、带版本哈希。
- **严格 JSON 门禁**：研究数据包必须是严格 RFC 8259 JSON。Python 导出端在序列化前递归
  把所有非有限浮点（`NaN` / `Inf` / `-Inf`）归一为 `null`，并以 `allow_nan=False` 写出，
  写完立即以 `json.loads(..., parse_constant=...)` 复核；`SRC/tests/` 下的门禁单测与
  `SRC/pipeline/refresh_research_bundle.py` 都会在 CI 中拒绝任何 `NaN` / `Infinity`。
  App 侧 `ResearchBundleLoader` 区分「资产不存在」与「JSON 解析失败」并显示异常摘要，
  不再用 `getOrNull()` 静默吞没；Android 单测直接读取仓库内的 `research_bundle.json`
  做严格解析与非有限字面量扫描，任何非 RFC 8259 字符都在单测阶段直接失败。
- 解析：`ResearchBundleLoader` 使用 `org.json` 手动解析，**不引入反射式 DTO**，
  不新增网络依赖。
- 硬边界：
  - 不输出买入/加仓/减仓建议；所有任务显示准入判定；
  - 顶部固定显示「研究观察状态：未准入 - 不产生买入信号」横幅；
  - 未完成校准的概率标注为「原始模型分数（未校准）」；
  - Confidence 必须四分量拆开展示（数据完整度 / 概率校准置信度 / 模型不确定性 / 市场状态支持度）；
  - 展示数据快照 SHA、研究配置 SHA、预注册 SHA、规则版本；
  - 不新增任何下单、撮合或交易接口。

### 6.2 页面内容

1. **准入横幅**：准入/拒绝/证据不足计数、策略判定、免责声明。
2. **版本追踪**：生成时间、规则版本、数据快照与配置哈希、信号与自动交易开关状态。
3. **币种卡片**（BTC/ETH/SOL）：市场状态、四维底部分/顶部分、数据质量、
   周期方向一致度、Confidence 四分量、7/30/90 天独立预测
   （P_positive、P_negative、预期净收益、预期回撤、尾部风险、概率口径、模型、准入判定、
   OOS Brier 与基准对比、OOS 有效独立事件）。
4. **冻结决策层**：分批方案、仓位权重、风险预算（标注为研究用，非交易指令）。
5. **准入结果总览**：18 个任务的模型、OOS Brier vs 基准、ECE 与判定。
6. **样本外结果**：策略与三个基准的收益/回撤/Sharpe/成交/违规数、成本敏感性三情景。
7. **信号与决策历史**：最近预测记录、决策记录、冲突处理记录。
8. **AI 只读审计**：可选按钮，调用 `DeepSeekRepository.researchAudit`。
9. **App 1.0 人话层**：研究页主视图只保留三张普通人看得懂的卡片 —— ① **历史类似状态赔率**（当前币种 `regime_v2` 下历史上出现当前分数区间后的 30 天上涨概率，大字 + 进度条 + 样本量提示「充足 / 样本偏少」，`n_eff` 与 Wilson 95% 区间降为副文本）② **实盘漂移红绿灯**（正常 / 观察 / 降级 / 暂停 徽章、已回填笔数、实测 vs 期望、一键导出快照）③ **AI 实盘复盘入口**（配置 Key 后可用）。
10. **完整研究台账**：18 任务表、`oosBrier`、成本敏感性、分歧历史、决策记录、SHA-256 版本哈希等全部收入底部默认收起的「展开完整研究台账（仅供审计）」区域；顶部的研究观察状态横幅始终可见。
11. **赔率卡兜底链**：赔率卡按当前币种的底部分（实时分，缺失时用快照 `baseline_bottom_score`）匹配条件表 —— 精细分数段（≥75 → `score>=75`、50..74 → `score 50-74`、<50 → `score<50`）→ 分数 ≥50 且精细段无数据时回退 `score>=50` → **跨币池化**（`symbol=ALL` 的 BTC+ETH+SOL 同 `regime_v2` 池化格：先精细段、再 ≥50 合并段）→ 本币该状态 `ALL` 全样本桶 → 池化 `ALL` 桶；卡片同时标出命中口径（分数段与样本天数、是否跨币池化）。因此 SOL 在 `range_high` 下命中 `score<50`（67 天样本）正常显示 56.72%，高分稀疏格则由跨币池化格兜底。
9. **漂移监控卡（只读）**：显示 `DriftMonitor` 四态评估、已回填样本数、实测漂移与条件格期望漂移，并提供 CSV/JSON 导出。
10. **AI 复盘近期实盘漂移（只读）**：仅用户显式点击触发；要求 API Key 非空且存在已回填 7/30 日结果的 Room `drift` 快照；输出 `discipline_check` 与 `counter_evidence`，不自动执行、不后台轮询、不接受档位建议。
11. **条件格质量证据（App 1.3）**：赔率卡与研究台账里的每个条件格都自带 `n` / `n_eff` 与 Wilson 95% 区间；研究侧新增 `SRC/audit/check_conditional_cell_quality.py`，对全部可执行条件格逐格给出证据等级（充足 / 可用 / 偏薄 / 过薄），`n_eff < 10` 的格标为偏薄且不得单独作为结论展示，跨币池化格必须标注为合并口径。App 1.3 只刷新内置研究数据包（数据快照哈希随早期历史补源与质量审计而更新），交互与 1.2 相同。
12. **赔率卡统计区间切换（App 1.4）**：赔率卡在币种切换之外再提供 7 / 30 / 90 天统计区间切换，`HistoricalOddsLookup.lookup` 新增 `horizonDays` 参数（默认 30 天，与研究结论口径一致）。只展示该币种 + 该 regime 实际有格的区间；某区间没有格时显示「该状态下暂无足够历史样本」，绝不跨区间借用其他周期的数字。样本量文案改用 `n_eff`（独立事件数），与研究侧条件格质量表口径一致。App 1.5 起，状态与分数段一律显示中文（熊市高波动 / 底部评分 < 50 分），不再出现 `bear_high`、`score<50` 这类研究代号。
13. **实盘漂移的「期望」含义（App 1.5）**：期望值来自研究条件概率表，是「同一市场状态 + 同一分数段」下历史上 30 天上涨的命中率基准；本机实测值来自 App 自己已回填的实盘信号样本。两者之差就是漂移：实测明显低于期望说明该状态下四维分的历史有效性在变弱。样本少于 8 笔时只显示「观察」，不判定降级。
14. **结论速览（App 1.6）**：研究快照页在准入横幅之后新增「当前结论速览」卡：每个币种一行，写明当前市场状态（中文）、该状态下当前分数段的历史上涨概率与独立事件数，以及漂移状态徽章。细节与口径仍在下方各卡片里，但一眼能看完三个币。
15. **空态与图标（App 1.6）**：研究快照不可用时用统一空态组件（图标 + 标题 + 说明）代替纯文字；所有卡片标题、状态徽章与图标都走共用组件，界面里不再出现 emoji、方块字符或不成套的字形。

### 6.3 AI 权限（与 §2.5 一致）

- 系统提示固定声明：允许读取快照、解释指标、查数据异常与逻辑冲突、总结历史表现、
  提出待研究假设；禁止下单、修改预测、修改用户仓位与持仓成本、修改模型权重/阈值/策略配置、
  把未准入模型描述为可用买入信号。
- 用户个人交易纪律仍作为最高优先级约束注入系统提示。
- 请求使用 `response_format: json_object`，解析 `discipline_check` 与 `counter_evidence`；
  格式异常显示为可见错误，不崩溃。
- AI 输出**仅以文本展示**，不写回任何预测、仓位或配置。
- 研究审计提示词按 `research_bundle` 实际准入状态注入（当前研究状态 `RESEARCH_OBSERVATION`、准入任务 `ETH_7_top_risk`、底部方向 0 准入），不再声称「快照中的模型全部未通过准入」。
- 请求体附带只读 `research_context`（regime 快照近似归属 + 30 日条件命中率 / Wilson 95% CI / `n_eff` + 漂移四态），系统提示要求 `counter_evidence` 必须结合 regime 条件概率与漂移状态交叉核验；上涨 regime 或样本不足时须显式提示四维分历史有效性较弱。
- `deepseek-reasoner` 不附加 `response_format`，改用大括号提取稳健解析，`max_tokens` 放宽至 4096；`reasoning_content` 经截断与脱敏后作为折叠思考摘要展示。

### 6.4 变更清单

| 文件 | 变更 |
|---|---|
| `data/local/ResearchBundle.kt` | 新增：只读研究数据包模型与 org.json 加载器 |
| `ui/ResearchScreen.kt` | 新增：只读研究快照 Compose 页面 |
| `ui/CryptoRadarApp.kt` | 新增 RESEARCH 导航目标与导航项 |
| `ui/RadarViewModel.kt` | 新增研究审计状态与 `requestResearchAudit`（仅新增，不改动既有评分与告警逻辑） |
| `data/repository/DeepSeekRepository.kt` | 新增 `researchAudit` 与只读审计系统提示 |
| `res/values/strings.xml` | 新增 `nav_research` |
| `proguard-rules.pro` | 新增研究数据模型 keep 边界 |
| `assets/research_bundle.json` | 新增：研究流水线生成的研究快照 |
| `data/repository/AiContextBuilder.kt` | 重写：新增 `research_context` / `hold_risk_context` 组装与 `buildResearchContext` |
| `domain/model/AiRiskModels.kt` | 新增 `ResearchContextPayload`、`HoldRiskContext` 只读模型 |
| `data/local/CryptoRadarSettings.kt`、`data/local/SettingsDataStore.kt` | 新增本地持仓输入 `positionPercent` / `averageCostUsdt` |
| `data/local/room/SignalSnapshotDao.kt`、`RoomSignalSnapshotRepository.kt` | 新增 `recentResolvedDriftSnapshots` 只读查询 |
| `ui/RadarViewModel.kt` | 新增 `requestDriftReview`、`updateHoldRisk`、`buildDriftReviewPayload` |
| `ui/SettingsScreen.kt` | 新增「当前持仓」本地输入卡片 |
| `ui/ResearchScreen.kt` | 新增准入事实注入与 AI 漂移复盘入口 |
| `res/values/strings.xml` | 新增持仓上下文相关文案 |
| `src/test/.../DeepSeekAuditContextTest.kt` | 新增 AI 审计上下文与提示词分支单测 |
| `domain/engine/TrendVolPositionCalculator.kt` | 新增：S1_EMA 参考仓位上限纯函数引擎（仅用已收盘日线） |
| `domain/model/TrendVolModels.kt` | 新增：`TrendVolPositionCap` 只读模型 |
| `domain/model/RealtimeMarketModels.kt` | `SymbolMarketState` 新增 `trendVolPositionCap` 字段 |
| `ui/MarketCard.kt` | 新增「趋势控波参考仓位上限」只读展示行 |
| `data/repository/AiContextBuilder.kt` | 审计上下文新增 `trend_vol_position_cap` |
| `src/test/.../TrendVolPositionCalculatorTest.kt` | 新增：趋势开关 / 波动率缩放 / 不足 60 根降级 / 未收盘K线剔除 |

### 6.5 App 1.9 边界与可靠性规则

- 条件概率只有 `rate` 为 0–1 的有限值、`n > 0` 且 `n_eff >= 10` 时，才能进入赔率卡、漂移基准或 AI 的研究上下文。较薄格仍可在完整台账中审阅，但必须标注「偏薄，不单独作结论」。本币格不可用时继续走跨币池化兜底；所有回退都保持相同 regime、方向与统计周期。
- 无研究数据包时，研究页仍显示「研究观察状态：未准入 - 不产生买入信号」横幅。
- Worker 先投递通过独立阈值与 12 小时冷却的本地评分通知，再运行可选 AI 和历史收盘价回填。通知后回填失败仍返回 `Result.retry()`；AI 超时、错误或格式异常不撤回、不延迟本地通知。AI 只审计实际投递的符号与方向，R1 路由只看该告警方向的分数是否达到 80，或该币种最近一小时是否有本地急跌事件。
- DeepSeek 请求继续复用共享 OkHttp 连接池和 45 秒读取超时，但移除调试 BODY 日志拦截器，保护纪律文本、行情快照和 Authorization 头。设置页只保存端点和配置，不提供连通性请求；AI 请求仅由显式审计和满足阈值/冷却的真实后台告警触发。
- AI 建议档位按计算器方向校验：顶部建议只能使用不低于 P0 的有序卖出目标（折扣从 0 到更负）；底部计算器只接受不低于 P0 逻辑下的递增买入折扣。顶部审计结果应用到分批止盈计算器，不覆盖买入挂单计划。
- OKX REST / WebSocket candle 时间戳必须为有限、正数、整数且可装入 `Long`；OHLC 必须有限为正且满足 `low <= open/close <= high`。无效行被跳过。用户端点拒绝 user-info、query、fragment 和非法端口；持久化端点只接受 `https` / `wss`，仅回环地址（`localhost`、`127.0.0.0/8`、`::1`）为 JVM MockWebServer 测试保留明文例外。
- 告警冷却与 Room 快照冷却遇到未来时间戳（系统时钟回拨）时一律视为已到期，且新写入的告警时间戳会钳制到当前时间；未来时间戳不得让某个币种长期静音。
- 通知 ID 分区：底部评分使用 `0x00000000..0x3FFFFFFF`，测试摘要/前台服务使用 `0x40000000` / `0x40000001`，顶部评分使用最高位为 1 的负整数区间，确保三类通知互不覆盖。
- 历史收盘价回填使用 OKX `history-candles` 的游标语义：`after` 是上界（返回更早的 K 线），`before` 是下界（返回更新的 K 线），查询窗口为目标时点前后各 36 小时。`backtestStatus` 只有 7 日与 30 日收盘价都存在时才标记为 `complete`。单条快照查询失败不得阻塞同批其他快照，但整批处理结束后仍返回 `Result.retry()`。
- Room 快照 JSON 用 `org.json` 编码；CSV 正确处理逗号、引号与换行。导出优先使用 app-specific external files，目录不可用时回退到 internal files，通过 FileProvider 只共享 `exports/`，并使用临时文件完成成对写入。启动时旧告警导入失败不能阻断 WorkManager 排程。
- 发版版本为 `1.9`（`versionCode 16`）；不改变底部/顶部计分权重、阈值默认值或独立告警策略。

### 6.6 App 2.0 可靠性与边界加固（versionCode 17）

本节只记录 App 2.0 相对 1.9 的变更。所有计分权重、阈值默认值、告警冷却与
「无买入信号 / 不下单」硬边界保持不变。

**已修复的逻辑缺陷**

| 缺陷 | 修复 |
|---|---|
| REST 复扫会静默清空 R1 思考摘要 | `RadarViewModel.applyOutcomesLocked` 保留 `aiAuditReasoning` |
| 通知深链永远打不开对应币种卡片 | `RadarHomeScreen` 的 `snapshotFlow` 读取的是普通值参数，不注册快照读，条件永不重算；改为按派生布尔值 key 的 `LaunchedEffect` |
| AI 审计上下文丢失漂移状态 | `driftAssessments` 由 `WhileSubscribed` 改为 `Eagerly`，否则研究页不可见时 `.value` 恒为空 |
| 一条永久查不到历史收盘价的快照会把周期任务钉死在 `Result.retry()` 退避螺旋里，并饿死后面所有快照 | 新增 `backfillAttempts` 计数与 `abandoned` 状态，预算 `MAX_BACKFILL_ATTEMPTS = 6`，耗尽后不再被 `dueForBacktest` 选中 |
| 急跌记录使用交易所 K 线时间戳，若交易所时钟快于本机则被 `recentAlertHistory` 的 `..now` 窗口丢弃，R1 路由永不触发 | `recordAlertHistory` 把时间戳钳制到当前时间 |
| 研究快照在主线程解析 ~260 KB JSON，且每次 Worker 运行重复解析 | `ResearchBundleLoader` 进程级缓存 + `produceState` 走 `Dispatchers.IO` |
| AI 审计取消后付费请求仍会跑满 45 秒读超时 | OkHttp 改为 `enqueue` + `suspendCancellableCoroutine`，取消即 `call.cancel()` |
| DeepSeek Key 中的换行可造成请求头注入 | `normalizeDeepSeekApiKey` 剔除全部空白与控制字符 |
| 输入 `BTCUSDT` 会被当成不透明代码，后续请求全部打向不存在的 `BTCUSDT-USDT` | 新增 `normalizeUserSymbolInput`（仅作用于用户输入边界，不改写交易所报文） |
| 无日线时传入实时价会合成单样本序列，报出无意义的 Mayer = 1.0 | `TopScoreCalculator` 仅在存在日线时替换最后一根 |
| 监控列表无上限，可轻易打爆公共限频与电量 | `MAX_MONITORED_SYMBOLS = 20`，新增与读取两侧同时强制 |
| `recordQualifiedSignals` 的 Room 失败会把成功扫描变成可见错误 | 逐条隔离，Room 历史失败不影响行情与告警 |
| 注册默认网络回调抛异常会直接杀死 Application 启动 | `start()` 中 `runCatching` 兜底 |
| 无日线历史时看板可长时间用陈旧 K 线打分 | 前台恢复期间每 5 分钟触发一次 REST 复扫 |

**数据结构变更（Room 版本 3 → 4，`MIGRATION_3_4`）**

- `signal_snapshots` 新增 `backfillAttempts INTEGER NOT NULL DEFAULT 0`。
- 新增索引 `index_signal_snapshots_snapshotType_score_createdAt`，支撑两条热查询。
- 两条 `Flow` 观察查询（高分信号、漂移总体）加 `LIMIT 2000`；高分信号总数改由
  独立 `COUNT(*)` 提供，保证统计口径精确且聚合开销为 O(1)。
- 导出 CSV / JSON 增加 `backfillAttempts` 列。

**发版**：`versionName = 2.0`，`versionCode = 17`；签名沿用 `cryptoradar-release.jks`
（证书 SHA-256 `902dc47d…eaebc4dd`），可直接覆盖安装 1.9。

### 6.7 App 2.1 S1+ 统一参考内核 · 成本感知 · Fail-Hold 边界（versionCode 18）

本节记录 App 2.1 相对 2.0 的增量。底部/顶部四维评分权重、阈值默认值、独立 12 小时告警冷却、
通知与 AI 只读路径全部保持不变；无后端/无私钥/无钱包/无下单/无账户持仓 API 的红线不变。
完整设计与两份参考文档（3.0 重构方案 + 深度评估）的映射见 `docs/2.1-设计方案.md`。

**三个关键取舍**

1. **2.0 统计倾斜层删除（深度评估 P0-1 方案 A）**：`AdmissionGateEngine` 不再存在
   `ADMITTED_FULL` / `ADMITTED_CALIBRATED_WARNING` / `canUseStatisticalTilt` / `bhAdjustedQValue`
   等恒 false 字段；研究快照只作观察展示。`AdmissionGateEngine.evaluateSafety` 仅产出
   `NORMAL_LOCAL_ADVISORY` / `FAIL_HOLD_RESEARCH_DISABLED` / `FAIL_HOLD_MARKET_GAP`：
   行情缺口 = 停止交易、保持先验状态、**不自动清仓**；研究失效只停用研究参考，本地 S1+ 继续。
2. **`σ_target` 语义统一为波动率上限（ceiling，只压不扩）**：`UnifiedTrendVolEngine` 使用
   `σ_eff = max(RV30, 0.5*EWMA14 + 0.5*RS20)`（RS20 逐日不截断负项；删除被 `min(1,·)` 吸收的
   `σ_floor`），`volRatio = min(1, ceiling/σ_eff)`，`ceiling ∈ {10%,30%,40%(默认),60%}`。
   删除恒不生效的 `singleAssetMaxCaps`；单币唯一显式上限为风险预算 `b_i`（BTC 45% / ETH 35% /
   SOL 20% / 自定义 10% ），`targetWeight = min(b_i, T*volRatio)`。
   `T=1.0`（多头且收盘>SMA200 或足 200 根且在上方）/`0.5`（多头但 200D 下方或 60–199 根）/`0`（空头）。
3. **尾部刹车只禁加仓、不清仓**：仅当最近 2 个已收盘交易日某日 `r_t <= -3*σ_lag`（滞后 30 日、
   不含当日收益）触发；冷却窗口 `[shockBarClose, shockBarClose + 48h]` 恰好 2 个闭合交易日；
   刹车期保留 `targetWeight`，置 `noAddAllowed = true`，可维持或减仓。

**S1+ 状态持久化（DataStore Preferences，无 Room 迁移）**

- `s1_states_json`：`{SYMBOL:{trend:Bool?, until:Long?}}`；`UnifiedTrendVolEngine.calculate` 读取
  `+/-0.5%` 迟滞带所需的上一状态与刹车到期时间，扫描后合并写回。
- `s1_target_vol_ceiling`（默认 0.40，归一化到 0.10/0.30/0.40/0.60）、`okx_account_region`
  （默认 `global_regular`）、`execution_fill_mode`（默认 `maker`）。
- 后台 Worker 的扫描经由同一 `CryptoRadarRepository`（1Dutc/1Wutc + funding 周期年化）取数，
  不新增 AI 请求、不改告警逻辑。

**组合级参考 `PortfolioRiskPlanner`**

- `summarize(caps, totalBudgetUsdt, ceiling)`：总暴露封顶 100%；保守 `ρ=1` 波动率上界
  `Σ w_i σ_eff,i` 超过 ceiling 时整体缩放；输出参考总投入/现金储备（含本地预算金额）。
- `assessRebalance(summary, currentPositionUsdt, roundTripFrictionBps)`：摩擦感知死区
  `max(5%, roundTripFrictionRate * 5)`；差小于死区建议持有不动；刹车禁加仓；无本地持仓输入
  时只展示比例不判断调仓。持仓真值仅来自用户本地录入（`totalBudgetUsdt`/`positionUsdt`），
  不查询任何交易所账户。

**成本感知只读叠加 `CostAwareExecutionOverlay`**

- 作为 `BottomBatchCalculator` / `TopBatchCalculator` 输出的只读叠加，不改基础档位/权重。
- `BigDecimal` 整数刻度对齐：买价/数量 `FLOOR`、卖价 `CEILING`；低于 `minSz` 的远端档位
  预算/数量向近端档位滚存；向上暴露 `executionRatio`、`residualUsdt`/`residualQuantity`、
  `skippedCount` 与逐档 `skipReason`（修复静默少执行）。
- 买入手续费从所得基础币扣、卖出手续费从 USDT 所得扣；Maker 滑点 0，Taker 用流动性档默认
  滑点；单边摩擦 > 35 bps 或刹车期标记 `recommendTwap`。
- 区域费率档：GLOBAL_REGULAR / GLOBAL_VIP1 / EEA_SPOT_ONLY / SINGAPORE_REGULAR /
  US_REGULAR / AUSTRALIA_REGULAR。

**UI 与 AI 边界**

- 币卡常驻「四维分为观察遥测，非交易许可信号 · F&G 仅跟踪 BTC 情绪」；展开区 S1+ 行展示
  EMA/波动率上限/σ_eff/风险预算/绑定原因/200D 滤网/迟滞/刹车提示，并保留
  「仅作已持仓控仓参考，不构成买入信号」。
- 看板新增只读 `PortfolioRiskCard`；分批计算器卡片追加成本估算摘要（净均价/净卖均价、
  执行比例与残余、费用/滑点/摩擦 bps、跳过原因、TWAP）。
- 设置 → 持仓与纪律新增 S1+ 波动率上限、Maker/Taker 与区域费率选择（仅本地）。
- 研究页新增快照健康行（>30 天过期提示）与「统计倾斜层保持关闭」声明。
- AI 审计上下文 `trend_vol_position_cap` 升级为 `formula=S1_PLUS_V2_1` 并附带 σ_eff 分量、
  宏观因子、刹车、禁加仓、风险预算与绑定原因；AI 仍只读、不得修改权重/档位/仓位。

**验收**

- 新增 `UnifiedTrendVolEngineTest`、`PortfolioRiskPlannerTest`、`CostAwareExecutionOverlayTest`、
  `AdmissionGateEngineTest`、`PitMarketNormalizerTest` 及设置归一化用例；既有单测全部回归通过。
- `proguard-rules.pro` 保留新引擎/模型边界；R8 + 资源压缩保持开启。
- 发版：`versionName = 2.1`，`versionCode = 18`；签名沿用 `cryptoradar-release.jks`。

### 6.8 App 2.2 可靠性版本（versionCode 19）

本节记录 App 2.2 相对 2.1 的增量。四维评分权重/阈值、独立 12 小时冷却、通知逻辑与
无后端/无私钥/无钱包/无下单/无账户持仓 API 红线保持不变。详见 `docs/2.2-实施方案.md`。

**研究快照口径与证据链**

- `ResearchBundle` 拆分 `taskRawPassCount/taskFailCount/taskInsufficientEvidenceCount`,
  `modelAdmittedCount`（取 `admission.strategy_gates.models_admitted`）、`strategyDecision`、
  `signalsEnabled`、`autoTradingEnabled`；`canEmitSignalReference` 仅在整体 PASS 且模型准入 >0
  且产品信号开启时为 true（当前包恒为 false）。
- `ResearchBundleIntegrityChecker` 校验 SHA-256/字节数、必需字段、概率/Brier/ECE∈[0,1]、
  分数∈[0,100]、样本数非负、置信区间顺序、UTC 时间戳非未来（容差 5 分钟）、权限一致性
  （signals=true 但 models_admitted=0 或策略非 PASS 即 `BUNDLE_INVALID`）、禁止 auto_trading=true。
- 时效分层：0–7 天 `FRESH`；8–30 天 `WARNING`（警告但不停用）；>30 天 `EXPIRED`（研究参考停用）；
  时间不可解析/未来/校验失败 `UNKNOWN`/`BUNDLE_INVALID`（只停用研究参考，不影响 S1+）。
- UI 横幅分别展示任务级原始通过与策略门禁准入模型数；`ETH_7_top_risk` 明确标注
  「单任务原始门禁通过，不代表整体策略准入」。provenance 标注「快照消费端 · 原始研究与数据
  未随应用仓库提供（不可独立重建）」。
- 内置资产与 `CryptoRadar_2.1/RELEASE/app_research_bundle.json` 必须字节一致（单测 + CI 脚本）。

**数据质量与新鲜度（一等模型）**

- `DataQualityStatus = HEALTHY/DEGRADED/STALE/UNAVAILABLE/INVALID`；`DataQualityReason` 固定中文词典；
  `DataQualityAssessment{status, checkedAtMillis, sourceTimestampMillis, missingFields, reasonCodes,
  isUsableForScoring, isUsableForSizing, sources}`。
- 价格：有限 >0；接收后 45s 内健康，超过为 STALE；未来 >60s INVALID；缺失 UNAVAILABLE。
- 日线：仅已闭合 bar 参与；重复/缺口/非 UTC 对齐/非法 OHLC 降级；<60 根 `isUsableForSizing=false`；
  60–199 根标 partial SMA。
- 资金费率：`isFallbackZero=true` 一律 DEGRADED，不显示为真实 0；区间必须为 1/2/4/6/8h。
- F&G：记录 Alternative.me `timestamp`；缺失 UNAVAILABLE、>3 天 STALE、始终标注仅 BTC 口径。
- 精度元数据缺失/不完整：成本估算标注「不完整/理论估算」，不宣称完全符合交易所精度。
- `isUsableForSizing=false` 时：`RadarViewModel` 保留上次有效 `trendVolPositionCap`（不更新、不清零），
  卡片与质量卡明确显示「暂停更新并保留上次有效参考」；拉取失败 `markFetchFailed` 保留旧状态并标 UNAVAILABLE。

**S1+ 内核（算法基线不变，补充验证与披露）**

- 引擎版本 `S1_PLUS_V2_2`；拒绝非有限/非正价格、非正时间戳、乱序或重复时间戳输入。
- `SigmaEffBasis` 披露实际分支：`HYBRID_RS20_EWMA14` / `RV30_WITH_RS20` /
  `RV30_WITH_EWMA14` / `RV30_ONLY`，禁止把仅 RV30 标成混合。
- `S1PlusPersistedState.engineVersion`：2.1 旧状态（缺失或 `S1_PLUS_V2_1`）兼容读取；
  未知版本忽略而非按 2.2 解释；DataStore 写入 `engine` 字段。

**组合风险资产级动作**

- `AssetRiskAction` 字段：symbol/currentWeight/targetWeight/deltaWeight/noAddAllowed/canAdd/canReduce/
  action/reasonCodes/capReason/dataQualityStatus。
- `RiskAction = HOLD / ADD_REFERENCE / ADD_BLOCKED / REDUCE_ONLY / DATA_HOLD`；
  `RiskReason` 固定中文词典。
- `PortfolioRiskPlanner.buildAssetRebalancePlan`：逐资产计算 `delta_i = target_i − current_i`；
  死区 `max(5%, roundTripFriction*5)`；刹车资产 `delta>deadband` 必为 `ADD_BLOCKED`；
  组合总增仓需 `portfolioDelta>deadband`、所有正 delta 资产 `canAdd`、无 DATA_HOLD 且目标总暴露≤1；
  纯减仓可为 `REDUCE_ONLY`；未录入逐资产持仓（`assetPositionsUsdt` 空或预算缺失）时
  `assetAllocationKnown=false`、`ASSET_ALLOCATION_UNKNOWN`，所有资产 `DATA_HOLD`、不生成逐币方向，
  仅可选展示组合总暴露差；数据质量不可用资产 `DATA_HOLD` 并阻断组合加仓。
- 目标权重仍来自 S1+ 参考上限（风险预算配置不是必须持有的目标仓位）。

**本地持仓输入校验与设置**

- DataStore 新增 `asset_positions_json`、`allow_over_budget_position`（默认 false）、
  `local_position_updated_at`。
- `PositionInputValidator` 严格解析：拒绝 `.`、`-`、非法文字、NaN/Infinity、`1e999`；
  总预算正数；持仓非负；成本均价有限正数；持仓/资产合计 > 总预算默认拒绝，显式开启允许后放行；
  逐资产合计与总持仓（同时填写时）差 >0.01 拒绝；空字段表示清除而非隐式 0。
- 设置页「持仓与纪律」显示本地录入来源声明、最后修改时间、逐监控币种当前持仓（USDT）输入、
  「允许超预算持仓」开关；保存前显示明确错误，不覆盖原值。

**Room 风险审计与导出（v4 → v5）**

- 新表 `risk_audit_events`：id/createdAt/symbol/eventType/engineVersion/inputSnapshotJson/
  outputSnapshotJson/dataQualityJson/reasonCodesJson/researchBundleSha256/settingsFingerprint/appVersion；
  索引 `(symbol, createdAt)`、`(createdAt)`、`(eventType, createdAt)`；最多保留 2000 条。
- 显式 `MIGRATION_4_5`；导出 `app/schemas/.../5.json`；禁止 destructive migration。
- 事件：`TREND_SWITCH` / `CAP_BIND_REASON_SWITCH` / `TAIL_BRAKE_ON/OFF` / `DATA_QUALITY_CHANGE` /
  `RESEARCH_BUNDLE_INVALID/VALID` / `USER_POSITION_EDIT` / `COST_SETTINGS_CHANGE`。
- JSON 导出含 `format_version=1`、`kind=cryptoradar_risk_audit_export`、appVersion、exportedAt、rowCount、
  privacy_note 与 events；CSV 列顺序固定；不导出 API Key、交易纪律原文或账户信息。

**历史统计可信度**

- `SignalHistorySummary` 增加告警快照总数/待到期/已完成/已放弃/回填失败重试数（SQL 聚合有界）。
- `HorizonSummary` 增加 Wilson 95% 区间、平均正/负收益、待到期/已放弃数、`costIncluded=false` 与
  `metricLabel`「价格方向命中率（非策略收益率，未扣交易成本）」；UI 明确非真实成交回放。

**AI 加固**

- 研究上下文携带任务级/模型级计数、策略判定、signals/autoTrading 开关、完整性违规、bundle SHA、
  generated_at_utc、freshness；用户快照携带 `data_timestamp_ms` 与 `data_quality{status,reasons}`。
- 提示词强制：task_raw_pass_count ≠ 整体准入；model_admitted_count=0 或 signals_enabled=false 时禁止
  表述为已准入/可买入；必须引用数据时间；数据降级不得假定为真实中性值；不得臆造反证；
  不得建议合约/杠杆/借贷/做空/自动交易。AI 档位继续经本地 validator。

**CI / 发布**

- `scripts/verify_release.py`：版本号、研究包严格 JSON/字节一致/权限一致、Room v5 schema 与迁移、
  Git 凭据文件扫描、可选 APK 内置研究包一致与 SHA-256。
- `.github/workflows/ci.yml`：PR 必检（脚本门禁 + 单测 + lintRelease + debug/androidTest 构建）。
- `.github/workflows/release-verify.yml`：手动/tag 触发，构建 lint/assembleRelease，可选 Secrets 签名并校验证书指纹；
  生成 `SHA256SUMS.txt` 并上传产物。
- `.github/workflows/android-device.yml`：nightly/manual 模拟器 `connectedDebugAndroidTest`，不混入 PR 门禁。
- `RoomMigrationTest`（androidTest）：以真实导出的 v4 schema 建库、插入旧数据、经 `MIGRATION_4_5` 打开 v5 并校验保留与新增表。

**发版**：`versionName = 2.2`、`versionCode = 19`；签名沿用 `cryptoradar-release.jks`
（SHA-256 `902dc47d…eaebc4dd`，v2+v3），可覆盖安装 2.1。

### 6.9 App 2.3 只读账户资产终端 + 组合风险分析（versionCode 20）

本节为 App 2.3 增量，SSOT。四维权重/阈值、S1+ 公式、12 小时独立告警冷却、通知逻辑与
AI 只读约束全部保持不变。完整交付记录见 `docs/2.3-实施方案.md`。

**边界更新（取代 2.2 的“禁止账户 API”）**

- 仅 OKX 一家；只读账户 API 是唯一新增例外。`ExchangeAdapter` 只含
  `validateReadOnlyCredentials / fetchAccountBalances / fetchFundingBalances /
  connectBalanceStream / disconnect / syncServerTime`，无写方法。
- 私有 REST 客户端 `OkxPrivateRestClient`：仅 `GET`；静态 host 白名单 `www.okx.com`；静态路径白名单
  `/api/v5/account/config`、`/api/v5/account/balance`、`/api/v5/asset/balances`；
  公共时间 `/api/v5/public/time` 仅用于时钟校准且仅 GET；不使用 BODY 日志拦截器与自动重试拦截器；
  不实现 POST/PUT/DELETE/RequestBody；错误消息脱敏（替换凭据、截断 160 字）。
- 权限验证严格只读：`OkxAccountParser.parsePermission` 仅接受 `read` / `read_only` 标记；
  `perm` 缺失、空、含 trade/withdraw/transfer/unknown 一律拒绝连接，且不保存凭据。
- 签名：`Base64(HMAC_SHA256(timestamp + METHOD + requestPath + body, secret))`，UTC ISO-8601 毫秒；
  query 纳入 requestPath；连接前调用 `public/time` 计算设备时间偏移，不自动重放认证请求；
  WS 登录 sign = `GET /users/self/verify`。
- 凭据：`AndroidKeystoreCredentialCipher` 使用 AndroidKeyStore AES-256-GCM（别名
  `cryptoradar_exchange_credentials_v1`）；`DataStoreExchangeCredentialStore` 仅写入独立 DataStore
  `cryptoradar_credentials` 的密文 JSON（version/alias/id + 三个 `cipher.encrypt` 密文）；
  `files/datastore` 整体排除云备份与设备迁移；断开并删除凭据清除条目、内存凭据、余额快照、报价与推送。
- 只读边界静态检查由单测 `ReadOnlyBoundaryTest` 与 `scripts/verify_release.py` 双重执行。

**账户同步 `AccountRepository`**

- 状态：`AccountConnectionState = CONNECTED_LIVE / CONNECTED_REST / STALE / AUTH_ERROR /
  RATE_LIMITED / DISCONNECTED / NOT_CONFIGURED`；`AccountFreshness = LIVE / DELAYED(>30s) /
  STALE(>2min) / OFFLINE`；有效状态在 2 分钟无成功快照时显示 `STALE`。
- 首次连接：验证只读权限成功 → 保存密文 → 交易账户余额 + 资金账户余额 REST → 公共 tickers 估值报价 →
  建立 WS（仅前台）。WS 登录后订阅 `account`；收到账户变更事件 1.5s 去抖后执行 REST 全量校准。
- WS 断开 → `CONNECTED_REST` 并退避重连（5s 起倍增，上限 60s）；重连前先 REST 全量快照再恢复 WS。
- 前台轮询 30s 刷新；`LifecycleResumeEffect` 前台 `setForeground(true)`、暂停/销毁
  `setForeground(false)` 关闭轮询与 WS，但保留最近 REST 快照与状态。
- 失败语义：交易账户失败不覆盖旧快照；`AUTH/PERMISSION` → `AUTH_ERROR` 停用自动重试；
  `RATE_LIMITED` → `RATE_LIMITED`；`NETWORK/PROTOCOL` 无成功历史时 `DISCONNECTED`，否则保留旧快照并在超时后
  `STALE`；资金账户失败仍采用交易账户快照但 `balancesComplete=false` 且记录“资金账户同步失败”。
- 内存仅保存原始快照与报价；账户快照/凭据不写 Room。

**估值 `AccountValuationEngine`**

- 输入：`RawAccountSnapshot`（entries 含分区、数量、可用、冻结、负债）+ 公开行情 `SpotPriceQuote`。
- 同一币种交易账户与资金账户合并为一项，`sections` 记录来源分区；`quantity/available/frozen/liability` 合计。
- 价格要求：有限 >0、时间戳非未来（容差 60s）、`|now - ts| <= 45s`；不满足即 `UNPRICED`，
  `valueUsdt=null`，保留数量与备注；缺失/陈旧不按 0 或稳定币 1 美元处理。
- 报价例外：USDT 是账户计价/结算单位，`1 USDT = 1 USDT` 为单位恒等（不是稳定币 $1 假设），
  `buildAccountSpotQuotes` 始终提供时间戳为当前时钟的 USDT 报价（公开 ticker 失败时也保留）；
  其他稳定币（USDC/DAI 等）仍必须来自真实 `{SYMBOL}-USDT` 行情，无报价保持 `UNPRICED`。
- `AccountSnapshot{pricedEquityUsdt, unpricedAssetCount, completeness=COMPLETE/PARTIAL_UNPRICED/EMPTY,
  hasExcludedParts/excludedNote, balancesComplete}`；UI 只展示“已估值合计 + 未估值项数”，不冒充完整净值。

**组合风险桥 `AccountRiskBridge`**

- `buildFromAccount` 输入账户快照 + `PortfolioRiskPlanner.summarize` 目标 + 摩擦 bps；死区
  `max(5%, 往返摩擦率×5)`；`actualWeight = value / totalPricedEquity`（不截断），
  `deltaWeight = target - actual`，`deltaValue = delta × totalPricedEquity`。
- 稳定币在有真实报价时归为现金储备（`isCashReserve=true`, `HOLD`, 原因 `CASH_RESERVE`），不计入风险资产
  `actualInvestedWeight`；金库/未监控报价资产（非稳定币、无 S1+ 目标）展示 `HOLD` 且不生成加仓。
- 账户陈旧（`receivedAt` 缺失/未来/超过 2 分钟）、任一未估值资产、`balancesComplete=false` →
  组合 `DATA_HOLD`，所有风险资产 `DATA_HOLD`、无 `ADD_REFERENCE`。
- 缺失持仓：完整快照 + 未陈旧时，缺失目标资产按明确零处理（可 `ADD_REFERENCE`，刹车时 `ADD_BLOCKED`）；
  不完整或陈旧时缺失目标资产 `DATA_HOLD` + `MISSING_HOLDING`，不伪造零。
- 逐资产动作沿用 `RiskAction` 并翻译 UI：`ADD_REFERENCE`=低于参考区间、`HOLD`=已达到参考区间、
  `REDUCE_ONLY`=高于参考区间、`ADD_BLOCKED`=风险刹车 · 暂不增加、`DATA_HOLD`=数据不足 · 暂不判断；
  `RiskReason` 新增 `UNPRICED_ASSET / ACCOUNT_STALE / BALANCE_SNAPSHOT_INCOMPLETE / CASH_RESERVE /
  MISSING_HOLDING / EXCLUDED_ACCOUNT_PARTS`。
- `AccountRiskState = NORMAL / ATTENTION / REDUCE_ONLY / DATA_HOLD`，只输出一条 `primaryReason`。
- `buildFromLocal` 仅未连接时临时使用：预算/逐资产输入；无逐资产持仓 → `DATA_HOLD` 无逐币方向；
  超预算权重不截断；本地数据源标记 `LOCAL_INPUT`，连接后自动切换 `OKX_ACCOUNT`。
- 修复 2.2：`PortfolioRiskPlanner.assessRebalance` 与 `buildAssetRebalancePlan` 的当前权重/总暴露不再
  `coerceIn(0,1)` 截断；`PortfolioRiskCard` 存在逐资产方案时不再并列显示旧总建议。

**AI 组合意见**

- 独立设置键 `account_ai_consent`（DataStore，默认 false）；设置 → AI 分析页首次开启弹确认说明。
- `PortfolioAiContextBuilder` 生成 `payloadJson` 与 `previewLines`：仅数据来源、快照时间、已估值合计、
  未估值数、现金/投资/目标权重、风险状态/原因、资产行（symbol/quantity/value/actual/target/delta/动作/
  估值状态/数据时间）与数据限制；不包含别名/UID/API Key/Secret/Passphrase/订单号。
- 用户点击「分析组合」先弹出摘要确认；数据不完整（未估值/DATA_HOLD）要求确认“仍要发送（部分数据）”；
  `stale` 时禁用按钮并提示暂停分析；任何扫描/Worker 不调用该能力。
- `DeepSeekRepository.portfolioOpinion` 复用直连、无自动重试、45s 超时、不记录 prompt/key；
  `buildPortfolioOpinionSystemPrompt` 明确只读、禁止修改模型/自动交易、`DATA_HOLD` 不得给确定性加仓、
  必须引用快照时间；`PortfolioAiContractParser` 严格校验全部契约字段与每条 `top_risks` 的
  `claim / evidence_fields(非空) / severity / reasoning / what_would_change_this_view`，
  任一缺失/类型错误整体拒绝并显示错误，不展示半截结果。
- `PortfolioOpinionState{isAnalyzing, opinion, error, model, generatedAtMillis, inputSnapshotAtMillis,
  inputDataSource}`；总览显示最多 3 条重点，证据可展开；输入快照与当前账户快照不同则标注“旧结论”。

**UI / 文案**

- 底部导航固定 3 项：总览（账户净值/组合风险/资产配置/AI 意见/仅异常时异常区）、市场（观察列表 +
  币种详情内四维/图表/S1+/计算器/单币 AI）、设置（一级仅 6 个入口：交易所账户、AI 分析、风险偏好、
  通知与巡检、数据与诊断、关于）。研究快照与历史表现从设置 → 数据与诊断进入二级页面。
- 设置一级无滑块/长说明；交易所凭据页与 DeepSeek 页分离且存储策略不同。交易所连接页明确“同一把只读 API Key 的三项凭据，不是三把 Key”，不展示账户别名输入框；仅填 API Key 时提示还需 Secret Key / Passphrase。
- 关键文案采用短提示（如“参考仓位，不是订单”“数据不足 · 暂不判断”“行情数据不足 · 暂停更新”），
  全局安全边界仅在关于页统一说明一次。
- 市场列表每行：币种、价格、24h 涨跌、当前模式评分、趋势状态；异常才突出显示。

**发布与验证**

- `versionName=2.3` / `versionCode=20`；`gradlew` Git 模式 `100755`，CI 统一 `bash ./gradlew`。
- CI/Release/Device workflows 版本参数更新为 2.3/20；发布门禁脚本新增只读边界与凭据存储检查。
- 新增单测：`OkxRequestSignerTest / OkxReadOnlyGuardTest / OkxAccountParserTest /
  OkxPrivateRestClientTest / OkxPrivateWebSocketTest / CredentialEnvelopeTest / AccountValuationEngineTest /
  AccountRiskBridgeTest / PortfolioAiTest / AccountRepositoryTest / ReadOnlyBoundaryTest`；
  androidTest 新增 `KeystoreCredentialCipherInstrumentedTest`。
- 251 单测全绿，`lintRelease` 0 error，`assembleRelease`/`assembleDebugAndroidTest` 成功；
  APK 2,481,124 字节 SHA-256 `6a4f48ce3ab1078d01020b7b7750b5c07cf7208e57983eca14d491af6bc6d18e`。

**App 2.3 补丁（versionCode 20 不变，不升级版本）**

- `Settings23Screen` 交易所账户页文案澄清：三项输入属于同一把只读 API Key（API Key 标识、Secret Key 签名密钥、Passphrase 创建时自设口令），不是三个 Key；移除账户别名输入框；仅填入 API Key 时提示缺少 Secret Key / Passphrase；提示旧 Key 若只剩 API Key 需在 OKX 重新创建仅勾选「读取」的 Key。
- 无逻辑/存储/安全边界变更；补丁 APK SHA-256 `aa2c46228a6e4d3bf2ae12fd7e333058d6512413175dc4f56571c3bbf80a16e0`。

### 6.10 App 2.3 AI v2 账户分析专项重构（versionCode 20 不变）

本节为 App 2.3 不升版本的专项重构，取代 §6.9 中旧 `portfolioOpinion` 账户 AI 路径。四维权重/阈值、S1+ 公式、目标权重/风险预算/刹车阈值、只读/无写操作与凭据边界保持不变。详见 `docs/2.3-AI-v2-重构.md`。

**已移除的旧 v1 路径**

- 删除 `PortfolioAiContractParser.kt`、旧 `PortfolioAiContextBuilder.build`、`DeepSeekRepository.portfolioOpinion`、
  `buildPortfolioOpinionSystemPrompt`、`PortfolioOpinionState` / 旧 `PortfolioAiOpinion` 等模型与旧
  `RadarViewModel.requestPortfolioOpinion`。`PortfolioAiContextBuilder` 仅保留 `uiActionLabel` 供风险动作展示。

**v2 数据能力与字段语义**

- 所有数值 nullable + 状态：`AnalysisValueStatus = KNOWN / UNKNOWN / UNPRICED / STALE / EXCLUDED /
  INSUFFICIENT_SAMPLE`；模块状态 `AnalysisModuleStatus = PASS / PARTIAL / INSUFFICIENT_SAMPLE / UNAVAILABLE / HOLD`；
  数据质量 `AccountDataQualityStatus = PASS / PARTIAL / HOLD`；禁止缺失 `?: 0.0`。
- `AccountSnapshotId`：`snap-<sha256前16hex>`，绑定接收时间/权益/未估值数/资产数量估值状态价格时间。
- 结构 `PortfolioStructureAnalyzer`：最大单一资产权重、Top2/Top3、HHI、现金/稳定币权重、估值覆盖率（按项数）、
  `CASH_LIKE/UNCLASSIFIED`；集中度只覆盖已估值资产并披露覆盖率；无已估值资产指标为 null。
- 数据质量 `AccountDataQualityAnalyzer`：快照年龄≤120s/非未来、余额接口完整、源时间差≤300s、数量有限非负、
  已估值资产价格时间≤45s/非未来、估值覆盖、排除部分、历史快照、相关性与市场检查；HOLD 优先于 PARTIAL。
- 历史 `AccountHistoryAnalyzer`：最近/24h(±3h)/7d(±18h) 窗口；样本不足 `INSUFFICIENT_SAMPLE`；
  分解 `(q1-q0)p0 + q0(p1-p0) + (q1-q0)(p1-p0)`，方法 `discrete_qty_price_cross_decomposition_v1`。
- 相关性 `AssetCorrelationAnalyzer`：UTC 日线对数收益率 `log_return_close_to_close_1d_utc`、30 日窗口、
  最少 20 对齐样本；缺失/错位资产列 `missingSymbols` 与覆盖率；ρ∈[-1,1]；明确历史/非因果。
- 市场 `MarketRegimeContextBuilder`：逐资产价格/24h/四维分/趋势/波动率上限/刹车/质量/时间；缺失 UNAVAILABLE，
  不用 BTC 替代；陈旧时评分/趋势置空。
- 压力 `PortfolioStressAnalyzer`：风险资产 -10%/-20%、BTC -10%+其他 -5%、ρ≥0.70 高相关组 -15%
  （相关性样本不足不估算金额）、稳定币脱锚 -5%、未估值资产单独未知敞口；声明非预测/非最大损失/非 VaR。
- 证据 `PortfolioEvidenceRegistry`：唯一白名单 `E001...`，每条含字段路径/中文标签/展示值/数值/单位/状态/时间/来源/口径/模块。
- 输入契约 `account_analysis.v2` 字段：`account, portfolio_structure, history, correlation, market_context,
  stress_scenarios, risk_engine, data_quality, user_context, evidence_registry, limitations`，模块化状态/时间/sample_count。
- 输出契约 `account_opinion.v2` 字段：`contract_version, input_snapshot_id, overall_status(NORMAL/ATTENTION/HIGH_RISK/DATA_HOLD),
  executive_summary(≤80字), key_findings(1..3；finding_id/title/severity/confidence/claim/evidence_ids/risk_path/
  counter_evidence_ids/what_to_watch/invalidated_if), portfolio_readthrough{structure,history,correlation,market,stress},
  blind_spots, data_limitations, as_of_ms`。
- 严格解析 `PortfolioAiContractParserV2`：所有必填字段/枚举/1..3 发现/证据列表类型严格，任一缺失给出具体中文原因并整包拒绝；
  兼容无害传输格式差异：单层 Markdown 代码围栏或 JSON 前后说明文字会被剥离，枚举大小写归一化，超长摘要截断到 80 字，
  可选空数组（`counter_evidence_ids`/`blind_spots`/`data_limitations`）可省略或为 null，HOLD 场景允许空 `key_findings`（由校验器按数据状态约束）；
  截断/损坏 JSON、多对象拼接、缺字段与非法枚举仍拒绝。
- 本地校验 `PortfolioAiResponseValidator`：快照 ID 与时间一致；证据 ID 必须存在；**分句语义支持检查为降级披露而非整份拒绝**（只陈述“数据不足/不可用/
  无法判断/未估值”等限制的分句不检查；权重/占比可由 structure/account/risk_engine 证据支持；肯定维度结论若未引用对应模块证据，仅将发现置信度降为 LOW 并写入
  `correctionNotes`，不丢弃整份有效结果）；相关性不得因果/无样本不得结论；未估值不得归零/宣称完整（解释未估值限制的句子不算宣称）；
  不得称全部个人资产（否定句如“不代表全部个人资产/不等于”允许）；禁止交易动作与建议性仓位比例/目标权重调整（客观当前权重、参考目标权重与占比陈述不误杀）；
  压力不得预测/VaR（“不是预测/非预测”等否定说明允许）；HOLD/DATA_HOLD 必须 DATA_HOLD；非正常风险状态不得 NORMAL；
  HOLD 时允许 `key_findings=[]`（仅展示限制并记录校正说明），正常账户无发现拒绝；历史/相关性不足须说明（识别“有限/暂无/暂不/无法评估”等同义表述）；
  本地置信度上限（HOLD→LOW、非 KNOWN 证据→LOW、未估值引用结构/账户→LOW、历史/相关不足引用→LOW、市场不完整引用→LOW、
  证据冲突→LOW、维度证据缺口→LOW、单一证据/模块或时间跨度>5min 不得 HIGH）并写入 `correctionNotes`。
- 系统提示 `buildPortfolioOpinionV2SystemPrompt()` 无纪律参数；纪律仅在 `user_context.discipline_text` 且声明非系统指令；
  提示显式列出证据 ID→模块引用映射、说明示例 `E001` 仅为占位且不得保留不存在的 id、要求 `as_of_ms` 复制 `snapshot_at_ms`（不是 `generated_at_ms`）、
  HOLD 仍应输出 1..3 条限制类发现；v2 输出预算 `V2_MAX_TOKENS=4096`；`portfolioOpinionV2` 返回 raw，`reasoningSummary=null`；
  HTTP 401/403/402/429/5xx 与超时/空结论给出可操作中文错误提示；UI 不展示模型 ID/内部类名/JSON 字段/推理内容。

**流程、存储与 UI**

- `prepareAccountAnalysis`：检查授权/Key/陈旧 → 构建输入+证据 → 预览摘要；不调用网络。
- `confirmAccountAnalysis(previewId)`：校验预览存在且当前 `accountSnapshotId` 一致 → 调用 AI → 本地校验 →
  通过后持久化并展示；失败整份拒绝并显示具体原因与重试/模型建议，保留上一次有效结论。
- `DataStoreAccountAnalysisHistoryStore`：`cryptoradar_account_history` DataStore（随 `files/datastore` 排除备份）；
  上限 720 快照 / 10 分析；15 分钟节流，≥60s 且权益变化≥0.5% 可提前记录；不含凭据/UID/别名/订单号。
- 总览 AI 卡片：核心判断+状态+最多 3 发现+「查看依据」（映射证据标签/值/时间/来源/口径）+反证+观察/失效条件+
  数据限制+校正说明+结果说明（只读、不修改评分/权重/预算/风控、未知不按 0）+快照/分析时间+旧快照标注；
  「查看完整分析」按核心结论、关键风险、账户结构、历史变化（含上次分析对比）、
  资产联动、市场环境、压力情景、反面证据、数据限制与盲区、结果说明（压力非预测、与本地冲突以本地为准）展示；
  不展示模型 ID/内部类名/JSON 字段。

**发布门禁**

- 版本保持 `2.3/versionCode 20`；`verify_release.py` 新增 AI v2 静态检查（模块齐全、v2 固定提示、无旧 v1 路径、无凭据字段）。
- 测试：新增 `AccountAnalysisAnalyzersTest`、`PortfolioAiV2ContractTest`（覆盖 15 类无效输出 + 置信度下调 + 历史编解码/策略 + 提示隔离）。

### 6.11 App 2.31 账户轨迹与数据可信度加固（versionCode 21）

本节为 App 2.31 增量，SSOT。四维权重/阈值、S1+ 公式、目标权重/风险预算/刹车阈值、12 小时独立告警冷却、通知逻辑与只读/无写操作红线保持不变。完整交付记录见 `docs/2.31-账户轨迹.md`。

**新增：本地账户轨迹（总览）**

- 新增 `AccountEquityHistoryAnalyzer` 与 `AccountHistoryModels`：从本机已保存的 `CompactAccountSnapshot` 生成只读 `AccountHistoryView`。总览在账户头部之后展示 `AccountHistoryCard`（位于组合风险之前）。
- 轨迹只展示本机记录的「已估值合计」（priced assets only），**不称为完整净值或投资收益**；同时披露变化含充值、提现与交易。
- 区间：`24小时 / 7天 / 30天 / 全部`，默认 24 小时；不跨区间借用旧点。点按 `receivedAtMillis` 升序，重复 snapshotId 去重；时间 ≤0、权益非有限/负、未来超过 60s 容差的记录忽略并披露数量。允许 60s 未来容差以避免刚写入的快照被时钟 tick 误判。
- 变化口径：至少 2 个点；首尾端点均须 `unpricedAssetCount == 0` 才给出金额/百分比变化，否则 `INCOMPLETE_UNPRICED` 且 delta 为 null（不写 0）。区间内其他含未估值点以琥珀色标记，并说明已估值合计可能跳变；高/低基于已估值点。起始权益 ≤0 时只给绝对金额变化，不给百分比。
- 空态：区间无记录、或仅 1 个点；保留区间切换；若本机有更早记录则提示切换到更长区间。未连接时隐藏空轨迹，已有历史时显示并明确标记「历史记录」「不代表当前账户」。
- 图表使用原生 Compose `Canvas`（线 + 渐变填充 + 网格 + 未估值点标记 + 末点），无第三方图表库。
- 可显式「清除本机轨迹」：二次确认后删除本机账户快照轨迹与账户 AI 分析历史；不影响 OKX 连接、凭据、设置、评分或持仓；更换 OKX 账户后建议清除，避免不同账户记录混合。清除后若已连接且有有效快照，立即记录一个起点；下一次同步继续记录。
- 记录资格（`RadarViewModel` + `AccountHistoryPolicy`）：仅当已连接、账户新鲜度为 LIVE/DELAYED、`balancesComplete`、`unpricedAssetCount == 0`、数据质量不是 HOLD，才允许写入；`shouldRecordSnapshot` 额外拒绝 unpriced/非有限权益、零到零重复、以及未满 60s 的微小变化。记录仍受 15 分钟 / 权益变化 ≥0.5% 节流与 720 点上限约束。历史加载完成前不启动记录，避免晚到的 load 覆盖新写入。
- `RadarUiState.accountHistory` 暴露本机快照列表（不含凭据/UID/别名/订单号）；`AccountAnalysisHistoryStore` 新增 `clear()`。

**数据可信度修复**

- **缺失 S1+ 参考权重不再当作 0% 目标**：`AccountRiskBridge.buildFromAccount` 在参考列表为空、或任一已估值非现金持仓无对应参考权重时，令组合 `DATA_HOLD`、`targetInvestedWeight=null`、`portfolioDelta=null`，所有资产不输出 ADD/REDUCE；新增 `RiskReason.REFERENCE_WEIGHT_UNAVAILABLE`。`buildFromLocal` 同样处理；`AccountRiskReport.targetInvestedWeight` 改为可空。覆盖不全/冷启动时不再误报「仅减仓参考」。
- **OKX 响应 fail-closed**：`OkxPrivateRestClient` 要求 `code == "0"` 且存在 `data` 数组；空 code/缺 data 返回 `PROTOCOL` 失败，绝不默认成空数组。`OkxAccountApi.fetchAccountBalances` 要求 `data[0].details` 数组存在，否则返回协议失败，不更新余额。`data: []` 仍可用于资金账户无资产。
- **私有 REST 客户端加固**：新客户端仅复用共享 `connectionPool`/`dispatcher`，不继承任何应用拦截器；关闭 HTTP/HTTPS 重定向，凭据只能到静态白名单 host。
- **瞬时验证失败不锁死认证**：`CredentialValidation.Rejected` 携带 `AccountErrorKind`；只有 AUTH/PERMISSION 进入永久 `AUTH_ERROR`、停止自动重试并清理失败的新凭据。NETWORK/RATE_LIMITED/PROTOCOL 保留已存凭据与上次快照，置 `DISCONNECTED`/`RATE_LIMITED`/`STALE`，`refresh()`、前台恢复、轮询与重连会重新验证（`refreshOrRevalidate`），离线启动后可恢复。
- **断连防复活**：`AccountRepository` 引入连接代际 `sessionGeneration` 与每代仅一个在途刷新；`disconnectAndDelete()` 递增代际，旧刷新即使随后返回也不得写回 snapshot/quotes/state 或 `hasCredentials`。
- **历史变化口径**：`AccountHistoryAnalyzer` 仅在首尾快照均完整（unpriced=0 且质量非 HOLD）时给出权益金额/百分比变化；否则置 null 并标 PARTIAL，证据注册表对应 `equity_delta_pct` 为 `INSUFFICIENT_SAMPLE`。完整快照下清仓/新建仓按 0 处理，计入 `topChanges` 并按数量效应归因，不再被 `take(6)` 丢弃。
- **uTime 语义**：OKX `uTime` 是余额最后变更时间，不是快照生成时间。`AccountDataQualityAnalyzer` 不再因 uTime 超过 300s 判 HOLD；仅未来 uTime 为 HOLD，缺失 uTime 为 PARTIAL，旧 uTime 仅作参考并说明快照新鲜度以接收时间/价格时间为准。
- **报价时间不再伪造**：`buildAccountSpotQuotes` 对缺少/非法 exchange `ts` 的 ticker 跳过（资产保持 UNPRICED），不再盖 `now`；`RadarViewModel` 组装账户估值行情时无 WS 接收时间、无有效 ticker ts、无数据质量源时间则不生成该报价。
- **AI 结论旧态与授权错误**：恢复的账户 AI 结论在当前无快照（未连接/本地模式/同步中）或快照 ID 不匹配时均标「旧结论」/「历史结论」，禁止重新分析直到有匹配的当前快照；未连接时显示历史说明。AUTH_ERROR 时账户入口副标题优先显示认证错误，同步按钮禁用并提示先断开再重新连接只读 Key；账户头不再拼出重复的「OKX 账户 · OKX 账户」。
- **启动误报修复**：研究快照仅在 `researchLoadResult` 非空（加载完成）后做完整性校验；冷启动不再闪现「校验失败」或写入虚假 INVALID 风险审计事件。
- **UI 修复**：总览/市场内容补 `statusBarsPadding()`，避免被状态栏遮挡；市场详情支持系统返回键与「收起」返回列表，长按卡片可触发移出确认；市场列表分数配色复用详情卡分区函数并跟随底部/顶部告警阈值（底部≥阈值绿、顶部≥阈值红、≥50 琥珀）；研究页补系统返回、返回按钮不再覆盖首张准入横幅；移除总览已连接分支的不可达「刷新行情」死按钮。

**测试（App 2.31 新增/更新）**

- 新增 `AccountEquityHistoryAnalyzerTest`（12 项）：区间过滤、空/单点、未知变化、未估值端点/内部点、未来容差、非法记录、重复 ID、零/平坦序列、缺失时钟回退等。
- 更新 `AccountRiskBridgeTest`：缺失/覆盖不全参考权重在真实与本地模式均 `DATA_HOLD`，不产生 ADD/REDUCE；无参考资产行 `DATA_HOLD`。
- 更新 `AccountAnalysisAnalyzersTest`：未估值端点不报权益变化；完整快照清仓/新建仓归因；uTime 旧值不 HOLD、未来值 HOLD。
- 更新 `AccountRepositoryTest`：瞬时验证失败（离线启动/限流）不锁认证且可重试；在途刷新于断连后不得复活；`OkxPrivateRestClientTest` 缺 code/data 协议失败；`OkxAccountParserTest` 要求 details 数组；`AccountSpotQuotesTest` 无有效 ts 的 ticker 不被盖 now；`PortfolioAiV2ContractTest` 历史策略拒绝 unpriced/零到零重复。
- 更新 `AccountAnalysisHistoryStoreInstrumentedTest`：`clear()` 清空快照与分析（设备测试，本机未运行）。
- 结果：JVM 单测 328 项，0 失败，1 skipped（真实 DeepSeek 冒烟需外部 Key）；`lintRelease` 0 error；`assembleRelease`/`assembleDebugAndroidTest` 成功；`verify_release.py --version 2.31 --code 21` 全 PASS；Release APK 签名与归档见 CHANGELOG。

**发版**：`versionName = 2.31`、`versionCode = 21`；签名沿用 `cryptoradar-release.jks`（v2+v3，证书 `902dc47d…eaebc4dd`），可覆盖 2.3。`scripts/verify_release.py` 新增账户轨迹/清除/参考权重 hold 检查；CI/Release workflows 版本参数更新为 2.31/21；归档 `CryptoRadar_2.31/`。NOT_VERIFIED：真机/模拟器 UI 与 Keystore、`connectedDebugAndroidTest`、真实 OKX 只读联网与 DeepSeek 返回、GitHub Actions 实际运行。
