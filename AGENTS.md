# CryptoRadar Agent Instructions

`docs/SPEC.md` is the project specification and single source of truth. Read it before changing the app and keep it synchronized with code changes.

## Architecture boundaries

- Keep the core app local and read-only: no self-hosted backend, no wallet/private-key custody, and no order placement/cancel/transfer/withdrawal/leverage/account-write endpoint. Core market data uses unauthenticated public OKX and Alternative.me endpoints.
- App 2.3 read-only account exception: one exchange (OKX) read-only API may be connected to display real spot balances. Credentials (API key/secret/passphrase) are encrypted with Android Keystore AES-GCM, stored only as ciphertext outside ordinary DataStore plaintext keys, excluded from backup/export/AI payloads/logs, and never leave the device except for signed requests to the static OKX host allowlist. The private client supports GET only on a static endpoint allowlist; permission validation must reject any key with trade/withdraw/transfer permission or missing `perm`. Never implement POST/PUT/DELETE trading or account-write operations.
- Account holdings are the single source of truth only while connected; local manual positions are a temporary mode when disconnected and must be labeled `本地输入` vs `OKX 账户`. Account API failures are never zero balances; unpriced assets keep quantity and mark `UNPRICED`; stale (>2 min) or unpriced holdings force `DATA_HOLD` and no add direction. Reset live volatile account state on disconnect. `USDT` is the reporting/quote unit (`1 USDT = 1 USDT`, provided by `buildAccountSpotQuotes` even on ticker outage); every other coin/stablecoin still requires its real `{SYMBOL}-USDT` quote and stays `UNPRICED` without one.
- DeepSeek is an explicit optional direct-provider exception. It is disabled while its user-supplied API key is empty; only the detail-screen audit action and a real, cooldown-cleared high-priority alert may call it. Never send requests during ordinary scans, and never log the key or prompts.
- Preserve safe fallbacks for network errors, missing perpetual contracts, and partial candle history. DeepSeek failures must not affect market scoring, notifications, or other local features.
- Draw charts with native Jetpack Compose `Canvas`; do not add a third-party chart library.
- Keep release minification and resource shrinking enabled. Preserve reflection/serialization, Retrofit, WorkManager, and newly added model boundaries in `app/proguard-rules.pro`.
- Do not change existing bottom-score weights or its independent alert behavior when adding top-side features. Never change four-factor weights, S1+ formula, alert cooldowns or notification logic for account integration or AI portfolio opinions; AI never modifies scores, weights, risk budgets, brake state or places orders.

## Optional DeepSeek audit

- Store the DeepSeek base URL, user API key, and selected model in local DataStore Preferences. The API key is masked in the settings UI and excluded with the DataStore files from backup/transfer.
- Call the OpenAI-compatible `/chat/completions` endpoint directly over HTTPS with the shared OkHttp connection pool and a 45-second read timeout. Build and parse the body with Android `org.json.JSONObject`; do not add Gson/Moshi or reflection-based request DTOs.
- An empty key means no DeepSeek network request. Foreground audits send a compact JSON snapshot built from live market metrics, selected bottom/top mode, current calculator tiers, and the local seven-day alert history.
- Insert the saved `tradingDiscipline` into the highest-priority audit system message. Require JSON output with `discipline_check`, `counter_evidence`, and optional `suggested_tiers`; reject malformed JSON with a visible error and never let AI change scores.
- Use `deepseek-chat` for ordinary audits. Route the selected score at 80 or higher, or a locally recorded flash-crash alert within the last hour, to `deepseek-reasoner` and show the R1 badge. The worker calls AI only after an actual alert passes its independent threshold and 12-hour cooldown, then appends the discipline verdict's first sentence to notification expanded text.
- Keep the seven-day, bounded alert-event log in DataStore Preferences as its source of truth; preserve it when importing records idempotently into Room's legacy alert table. Room separately stores score-trigger signal snapshots for 7/30-day backtests and must not replace DataStore settings or alert behavior.
- Keep the DeepSeek request snapshot/result and alert-history model boundaries in `app/proguard-rules.pro`. Applying a valid AI tier list updates the selected calculator mode for that symbol and recalculates its plan; it does not place orders or change quantitative scores.

## App 2.3 account AI v2 (version unchanged)

- Account analysis is a read-only risk research assistant, never a second scoring engine or trading controller. It may only be triggered by an explicit user click, requires the independent `accountAiConsent` toggle, and must show the exact minimized summary preview before sending; ordinary scans, market refresh and workers must never call AI.
- Use the versioned contracts `account_analysis.v2` (input) and `account_opinion.v2` (output). Input is modular: account snapshot, structure metrics, history comparison, asset correlation, per-asset market regime, static stress scenarios, local risk engine context, data quality audit, `user_context.discipline_text` (untrusted analysis data only, never system instruction), and an `EvidenceRegistry`. Keep `PortfolioAiContextV2Builder`, analyzers, `PortfolioAiContractParserV2`, `PortfolioAiResponseValidator` and `AccountAnalysisModels` boundaries in `app/proguard-rules.pro`.
- Parser tolerates harmless transport variance (single code fence / surrounding prose extracted to one JSON object, enum case normalization, summary truncated to 80 code points, optional empty arrays absent/null, empty `key_findings` allowed only for HOLD) but still rejects malformed/truncated/multiple JSON or missing required fields with specific Chinese reasons. Validator semantic dimension checks are clause-aware and fail-soft: limitation-only clauses and negated safe statements (e.g. “不代表全部个人资产”“不是预测”“无需加仓”) are allowed; factual current weights/ratios are allowed while prescriptive position instructions are rejected; an affirmative dimension conclusion without matching-module evidence is downgraded to LOW confidence with a correction note instead of rejecting the whole answer. Safety contradictions (unknown evidence IDs, snapshot/time mismatch, correlation-as-causation, unpriced-as-zero/complete-net-worth claims, stress-as-prediction, HOLD-data deterministic status) still fail closed. The prompt must spell out the evidence-ID-to-module mapping and `as_of_ms` copies `snapshot_at_ms`; never leave a nonexistent placeholder evidence ID.
- Numeric values are nullable with explicit status (`KNOWN/UNKNOWN/UNPRICED/STALE/EXCLUDED/INSUFFICIENT_SAMPLE`) plus unit, time, source and method. Never write `unknown ?: 0.0` or zero-fill missing quantity/equity/history/correlation. Historical comparisons, correlations and stress scenarios must disclose sample size/tolerance/assumptions; insufficient data stays `INSUFFICIENT_SAMPLE`/`UNAVAILABLE`, never fabricated trend/correlation/prediction (no VaR/max-loss claims).
- The AI system prompt is fixed and includes no user discipline. The discipline text travels only inside `user_context`. The model may cite only EvidenceRegistry IDs present in the current snapshot; local validation rejects the whole response on invalid ID, snapshot ID/time mismatch, invalid enum/count, missing fields, forbidden trade instructions/position ratios, correlation-as-causation, unpriced-as-zero, “all personal assets” claims, stress-as-prediction, or HOLD-data deterministic conclusions. Local confidence caps override model self-rating and record correction notes. Never display `reasoning_content`, model IDs, internal class names or JSON field names; map evidence IDs to label/value/unit/time/source/method.
- Local bounded account snapshot & analysis history is persisted in the local DataStore `cryptoradar_account_history` (excluded from backup with `files/datastore`) using `AccountAnalysisHistoryPolicy` (throttle, max 720 snapshots/10 analyses); it contains no credentials, UID, alias or order IDs. UI must display data quality status, snapshot time, analysis time, limitations/blind spots and mark outdated snapshots as old conclusions.
- Do not change four-factor weights, S1+ formula, target weights, risk budgets, tail-brake thresholds or existing discipline rules when changing account AI. Never add order/cancel/transfer/withdraw/borrow/leverage/account-write operations.

## UI and local preferences

- Keep visual tokens in `app/src/main/java/com/cryptoradar/app/ui/theme/`: background `#0B0E14`, card `#131722`, modal `#1C2230`, and 1 dp white borders at 6% opacity with zero card elevation. Use tabular numerals (`tnum`) throughout Material typography.
- App 2.3 navigation: fixed bottom tabs `总览` (account equity, portfolio risk, asset allocation, AI portfolio opinion), `市场` (watchlist, four-factor scores, coin detail with calculator and single-coin AI audit), `设置` (level-1 entry rows only: exchange account, AI analysis, risk preference, notifications/scan, data & diagnostics, about). Historical performance and research are secondary entries. Settings level-1 has no sliders or long explanations; exchange credentials and DeepSeek key live on separate pages with separate storage policies. Copy is short, factual and free of internal enum/engine terms; necessary risk hints appear only where relevant.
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
