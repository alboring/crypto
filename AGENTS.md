# CryptoRadar Agent Instructions

`docs/SPEC.md` is the project specification and single source of truth. Read it before changing the app and keep it synchronized with code changes.

## Architecture boundaries

- Keep the core app fully local and keyless: no self-hosted backend, private exchange key, wallet connection, or order placement endpoint. Core market data uses unauthenticated public OKX and Alternative.me endpoints.
- DeepSeek is an explicit optional direct-provider exception. It is disabled while its user-supplied API key is empty; only the detail-screen audit action and a real, cooldown-cleared high-priority alert may call it. Never send requests during ordinary scans, and never log the key or prompts.
- Preserve safe fallbacks for network errors, missing perpetual contracts, and partial candle history. DeepSeek failures must not affect market scoring, notifications, or other local features.
- Draw charts with native Jetpack Compose `Canvas`; do not add a third-party chart library.
- Keep release minification and resource shrinking enabled. Preserve reflection/serialization, Retrofit, WorkManager, and newly added model boundaries in `app/proguard-rules.pro`.
- Do not change existing bottom-score weights or its independent alert behavior when adding top-side features.

## Optional DeepSeek audit

- Store the DeepSeek base URL, user API key, and selected model in local DataStore Preferences. The API key is masked in the settings UI and excluded with the DataStore files from backup/transfer.
- Call the OpenAI-compatible `/chat/completions` endpoint directly over HTTPS with the shared OkHttp connection pool and a 45-second read timeout. Build and parse the body with Android `org.json.JSONObject`; do not add Gson/Moshi or reflection-based request DTOs.
- An empty key means no DeepSeek network request. Foreground audits send a compact JSON snapshot built from live market metrics, selected bottom/top mode, current calculator tiers, and the local seven-day alert history.
- Insert the saved `tradingDiscipline` into the highest-priority audit system message. Require JSON output with `discipline_check`, `counter_evidence`, and optional `suggested_tiers`; reject malformed JSON with a visible error and never let AI change scores.
- Use `deepseek-chat` for ordinary audits. Route the selected score at 80 or higher, or a locally recorded flash-crash alert within the last hour, to `deepseek-reasoner` and show the R1 badge. The worker calls AI only after an actual alert passes its independent threshold and 12-hour cooldown, then appends the discipline verdict's first sentence to notification expanded text.
- Keep the seven-day, bounded alert-event log in DataStore Preferences as its source of truth; preserve it when importing records idempotently into Room's legacy alert table. Room separately stores score-trigger signal snapshots for 7/30-day backtests and must not replace DataStore settings or alert behavior.
- Keep the DeepSeek request snapshot/result and alert-history model boundaries in `app/proguard-rules.pro`. Applying a valid AI tier list updates the selected calculator mode for that symbol and recalculates its plan; it does not place orders or change quantitative scores.

## UI and local preferences

- Keep visual tokens in `app/src/main/java/com/cryptoradar/app/ui/theme/`: background `#0B0E14`, card `#131722`, modal `#1C2230`, and 1 dp white borders at 6% opacity with zero card elevation. Use tabular numerals (`tnum`) throughout Material typography.
- Settings are layered: bottom/top alert thresholds, flash-crash threshold, and background scan interval first; the user's trading-discipline note second; OKX/DeepSeek endpoints and diagnostics in the advanced sheet. Persist settings with the existing DataStore Preferences flow; Room is limited to local alert-history copies and signal snapshots.
- Background scan interval is local DataStore state, defaults to 15 minutes, and ranges from 15 to 60 minutes in 5-minute steps. Reschedule the existing unique WorkManager job on updates while retaining `NetworkType.CONNECTED`.
- The entry calculator defaults remain the existing four-tier 15/20/30/35 allocation at 0/5/10/15% discount. Its in-card settings may change first-order discount, step, and tier count; the distribution plan remains the existing 30/40/30 at P0/+8%/+15%.
- Preserve the dashboard order: market radar overview, score ring, four-factor grid, native Canvas chart, optional AI diagnostic, then the embedded batch calculator. Add haptic ticks/tabs/copy feedback and animate ring values with `AnimatedContent`.

## Signal snapshots and backtesting

- Record bottom/top score snapshots when the current configured alert threshold is met, from foreground REST scans and `BottomMonitorWorker`. Use Room's transactional symbol+mode 24-hour cooldown so scan paths cannot duplicate a snapshot.
- Keep `SignalSnapshotEntity` fields and the Room schema version/migration synchronized. Existing DataStore event history must be imported idempotently without clearing the original Preferences value.
- The periodic worker backfills the signal's 7-day and 30-day target close using the public OKX historical-candles endpoint. A missing/network-failed lookup must return `Result.retry()` so WorkManager applies its configured backoff; run this work even when notifications are disabled.
- The strategy history card includes only score-80+ signal snapshots. Bottom wins are positive price moves; top wins are negative price moves. Display completed 7-day/30-day win rates and average win/loss return ratio.
- Keep Room entities, DAOs, database, and signal summary boundaries in `app/proguard-rules.pro`; retain `app/schemas` exports for review.

## Score algorithms

Bottom and top scores are separate four-dimension 0–100 scores and use the same latest price, 200-day SMA, daily/weekly Wilder RSI(14), raw decimal OKX funding rate, and Fear & Greed reading.

### TopScoreCalculator

The top-side Mayer thresholds are calibrated for the post-ETF volatility regime.
1. Mayer Multiple, max 30: `>= 1.80` = 30; `>= 1.55` and `< 1.80` = 20; `>= 1.35` and `< 1.55` = 10; otherwise 0. If fewer than 200 daily candles make the SMA partial, cap this dimension at 10.
2. Daily/weekly Wilder RSI(14), max 25: daily `> 75` and weekly `> 78` = 25; otherwise, daily `> 75` or weekly `> 75` = 15; otherwise 0.
3. Perpetual funding rate, max 25, compared as the raw decimal: `>= 0.0005` = 25; `>= 0.0002` and `< 0.0005` = 15; `>= 0.0001` and `< 0.0002` = 5; otherwise 0.
4. Fear & Greed, max 20: `>= 85` = 20; `75–84` = 12; `68–74` = 5; otherwise 0.

Top zones: `>= 70` is “高危过热止盈区” (coral red); `50–69` is “右侧派发观察区” (amber); below 50 is “常规波动区”. The default top alert threshold is 70; the dashboard highlights the primary score ring when its matching alert threshold is reached.

The distribution calculator sells 30% at P0, 40% at `P0 * 1.08`, and 30% at `P0 * 1.15`. It accepts coin quantity or current USDT value, and reports weighted average sell price and total proceeds without fees or slippage.
