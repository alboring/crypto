package com.cryptoradar.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cryptoradar.app.R
import com.cryptoradar.app.data.local.AlertHistoryRecord
import com.cryptoradar.app.data.local.AlertHistoryType
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.data.local.SettingsRepository
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.data.local.room.RoomSignalSnapshotRepository
import com.cryptoradar.app.data.local.room.SignalHistorySummary
import com.cryptoradar.app.data.local.AccountAnalysisHistoryStore
import com.cryptoradar.app.data.local.AccountHistoryPolicy
import com.cryptoradar.app.data.local.ResearchBundle
import com.cryptoradar.app.data.local.ResearchBundleIntegrityReport
import com.cryptoradar.app.data.local.room.RiskAuditEventEntity
import com.cryptoradar.app.data.local.room.SignalSnapshotEntity
import com.cryptoradar.app.domain.engine.DriftMonitor
import com.cryptoradar.app.domain.model.HoldRiskContext
import com.cryptoradar.app.domain.model.DriftAssessment
import com.cryptoradar.app.data.remote.OkxStreamEvent
import com.cryptoradar.app.data.remote.OkxWebSocketClient
import com.cryptoradar.app.data.repository.AiContextBuilder
import com.cryptoradar.app.data.repository.AccountConnectOutcome
import com.cryptoradar.app.data.repository.AccountRepository
import com.cryptoradar.app.data.repository.AccountRepositoryState
import com.cryptoradar.app.data.repository.CryptoRadarRepository
import com.cryptoradar.app.data.repository.DeepSeekCallResult
import com.cryptoradar.app.data.repository.DeepSeekRepository
import com.cryptoradar.app.data.repository.FearGreedReading
import com.cryptoradar.app.data.repository.MessageProvider
import com.cryptoradar.app.data.repository.SpotPairValidation
import com.cryptoradar.app.data.repository.SymbolScanOutcome
import com.cryptoradar.app.domain.engine.BottomScoreCalculator
import com.cryptoradar.app.domain.engine.FlashCrashDetector
import com.cryptoradar.app.domain.engine.TopScoreCalculator
import com.cryptoradar.app.domain.engine.MarketDataHealthEngine
import com.cryptoradar.app.domain.engine.UnifiedTrendVolEngine
import com.cryptoradar.app.domain.model.AccountAnalysisPreview
import com.cryptoradar.app.domain.model.AccountAnalysisState
import com.cryptoradar.app.domain.model.AccountConnectionState
import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AccountHistoryData
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import com.cryptoradar.app.domain.model.AccountDataSource
import com.cryptoradar.app.domain.model.AccountFreshness
import com.cryptoradar.app.domain.model.AccountRiskReport
import com.cryptoradar.app.domain.model.AccountSnapshot
import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.PortfolioAnalysisComparison
import com.cryptoradar.app.domain.model.StoredAccountAnalysis
import com.cryptoradar.app.domain.model.toResult
import com.cryptoradar.app.domain.model.RawAccountSnapshot
import com.cryptoradar.app.domain.model.SpotPriceQuote
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.domain.model.S1PlusPersistedState
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.AiAuditRequestContext
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.AiSuggestedTier
import com.cryptoradar.app.domain.engine.AiTierSetValidator
import com.cryptoradar.app.domain.engine.AccountDataQualityAnalyzer
import com.cryptoradar.app.domain.engine.AccountRiskBridge
import com.cryptoradar.app.domain.engine.AccountSnapshotId
import com.cryptoradar.app.domain.engine.AnalysisValidationResult
import com.cryptoradar.app.domain.engine.PortfolioAiContextV2Builder
import com.cryptoradar.app.domain.engine.PortfolioAiResponseValidator
import com.cryptoradar.app.domain.engine.AccountValuationEngine
import com.cryptoradar.app.domain.engine.PitMarketNormalizer
import com.cryptoradar.app.domain.engine.PortfolioRiskPlanner
import com.cryptoradar.app.domain.model.BatchCalculatorMode
import com.cryptoradar.app.domain.model.FlashCrashAlert
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.WebSocketConnectionState
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

private const val UI_SAMPLE_MILLIS = 250L
private const val STALE_CHECK_INTERVAL_MILLIS = 10_000L
private const val STALE_TICK_MILLIS = 45_000L

/** Full SMA/RSI rescoring is capped at 1/s per symbol unless the price moved enough to matter. */
private const val RESCORE_INTERVAL_MILLIS = 1_000L
private const val RESCORE_PRICE_MOVE_FRACTION = 0.002

data class RadarUiState(
    val settings: CryptoRadarSettings = CryptoRadarSettings(),
    val isScanning: Boolean = false,
    val fearGreed: FearGreedReading? = null,
    val markets: List<SymbolMarketState> = emptyList(),
    val connectionState: WebSocketConnectionState = WebSocketConnectionState.DISCONNECTED,
    val errorMessage: String? = null,
    val subscriptionError: String? = null,
    val lastScannedAtMillis: Long? = null,
    val isAddingSymbol: Boolean = false,
    val addSymbolError: String? = null,
    /** Read-only research audit state (CryptoRadar 2.0 MVP). */
    val isResearchAuditing: Boolean = false,
    val researchAuditText: String? = null,
    val researchAuditIsError: Boolean = false,
    /** Symbols whose WebSocket stream has not delivered a frame within [STALE_TICK_MILLIS]. */
    val staleSymbols: Set<String> = emptySet(),
    val nowMillis: Long = 0L,
    val signalHistorySummary: SignalHistorySummary = SignalHistorySummary(),
    /** Read-only drift-monitor assessments (A-06.2). */
    val driftAssessments: List<DriftAssessment> = emptyList(),
    /** App 2.2: recent bounded local risk audit events (newest first). */
    val riskAuditEvents: List<RiskAuditEventEntity> = emptyList(),
    /** App 2.3: read-only OKX account state + portfolio risk bridge. */
    val accountConnectionState: AccountConnectionState = AccountConnectionState.NOT_CONFIGURED,
    val accountFreshness: AccountFreshness = AccountFreshness.OFFLINE,
    val accountAlias: String = "",
    val accountHasCredentials: Boolean = false,
    val accountLastSuccessAtMillis: Long? = null,
    val accountError: String? = null,
    val accountRefreshing: Boolean = false,
    val accountSnapshot: AccountSnapshot? = null,
    val accountRiskReport: AccountRiskReport? = null,
    val accountDataSource: AccountDataSource = AccountDataSource.NONE,
    /** App 2.3 AI v2: current/restored validated analysis and state. */
    val accountAnalysis: AccountAnalysisState = AccountAnalysisState(),
    val accountSnapshotId: String? = null,
    /** App 2.31: bounded local account snapshots for the trajectory card (not real-time, no credentials). */
    val accountHistory: List<CompactAccountSnapshot> = emptyList(),
)

class RadarViewModel(
    private val settingsRepository: SettingsRepository,
    private val repository: CryptoRadarRepository,
    private val deepSeekRepository: DeepSeekRepository,
    private val webSocketClient: OkxWebSocketClient,
    private val messages: MessageProvider,
    private val signalSnapshotRepository: RoomSignalSnapshotRepository,
    private val accountRepository: AccountRepository,
    private val accountAnalysisHistoryStore: AccountAnalysisHistoryStore,
) : ViewModel() {

    private data class SymbolRuntime(
        val market: SymbolMarketState,
        val weeklyCandles: List<CandlePoint> = emptyList(),
        val fearGreed: FearGreedReading? = null,
        val lastScoredPrice: Double? = null,
        val lastScoredAtMillis: Long = 0L,
    )

    private data class RiskAuditDraft(
        val eventType: String,
        val symbol: String,
        val inputSnapshotJson: String,
        val outputSnapshotJson: String,
        val dataQualityJson: String,
        val reasonCodesJson: String,
    )

    private data class ScanSnapshot(
        val isScanning: Boolean = false,
        val fearGreed: FearGreedReading? = null,
        val errorMessage: String? = null,
        val subscriptionError: String? = null,
        val lastScannedAtMillis: Long? = null,
        val isAddingSymbol: Boolean = false,
        val addSymbolError: String? = null,
        val isResearchAuditing: Boolean = false,
        val researchAuditText: String? = null,
        val researchAuditIsError: Boolean = false,
    )

    private val scanSnapshot = MutableStateFlow(ScanSnapshot())
    private val marketSnapshot = MutableStateFlow<Map<String, SymbolMarketState>>(emptyMap())
    private val runtimeLock = Mutex()
    private val runtimeBySymbol = mutableMapOf<String, SymbolRuntime>()
    private val lastNotifiedCrash = mutableMapOf<String, Long>()
    private var scanJob: Job? = null

    @Volatile
    private var monitoredSymbols = CryptoRadarSettings.DEFAULT_SYMBOLS.toSet()

    @Volatile
    private var flashCrashThresholdFraction =
        CryptoRadarSettings.DEFAULT_FLASH_CRASH_THRESHOLD_PERCENT / 100.0

    private val mutableFlashCrashEvents = MutableSharedFlow<FlashCrashAlert>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val flashCrashEvents: SharedFlow<FlashCrashAlert> = mutableFlashCrashEvents.asSharedFlow()

    private val clockTicker = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(STALE_CHECK_INTERVAL_MILLIS)
        }
    }

    @OptIn(FlowPreview::class)
    private val baseUiState: Flow<RadarUiState> = combine(
        settingsRepository.settingsFlow,
        scanSnapshot,
        marketSnapshot,
        webSocketClient.state,
        clockTicker,
    ) { settings, snapshot, markets, connectionState, nowMillis ->
        val ordered = settings.monitoredSymbols.map { symbol ->
            markets[symbol] ?: SymbolMarketState(symbol = symbol)
        }
        RadarUiState(
            settings = settings,
            isScanning = snapshot.isScanning,
            fearGreed = snapshot.fearGreed,
            markets = ordered,
            connectionState = connectionState,
            errorMessage = snapshot.errorMessage,
            subscriptionError = snapshot.subscriptionError,
            lastScannedAtMillis = snapshot.lastScannedAtMillis,
            isAddingSymbol = snapshot.isAddingSymbol,
            addSymbolError = snapshot.addSymbolError,
            isResearchAuditing = snapshot.isResearchAuditing,
            researchAuditText = snapshot.researchAuditText,
            researchAuditIsError = snapshot.researchAuditIsError,
            staleSymbols = ordered.asSequence()
                .filter { it.lastTickReceivedAtMillis != null }
                .filter { nowMillis - it.lastTickReceivedAtMillis!! > STALE_TICK_MILLIS }
                .map { it.symbol }
                .toSet(),
            nowMillis = nowMillis,
        )
    }

    private val researchBundleFlow = MutableStateFlow<ResearchBundle?>(null)
    private val researchIntegrityFlow = MutableStateFlow<ResearchBundleIntegrityReport?>(null)

    /** The app hands the read-only research bundle to the view model (research screen). */
    fun setResearchBundle(bundle: ResearchBundle?) {
        researchBundleFlow.value = bundle
    }

    /** App 2.2: keeps the integrity report for AI context and records invalid/recovered events. */
    fun setResearchIntegrity(report: ResearchBundleIntegrityReport?) {
        val previous = researchIntegrityFlow.value
        researchIntegrityFlow.value = report
        if (report == null) return
        val wasInvalid = previous?.isValid == false
        val isInvalid = !report.isValid
        if (wasInvalid != isInvalid) {
            viewModelScope.launch {
                signalSnapshotRepository.recordRiskAuditEvent(
                    eventType = if (isInvalid) RiskAuditEventEntity.EVENT_RESEARCH_INVALID
                    else RiskAuditEventEntity.EVENT_RESEARCH_RECOVERED,
                    inputSnapshotJson = JSONObject()
                        .put("previous_valid", previous?.isValid)
                        .put("sha256", report.sha256 ?: "")
                        .toString(),
                    outputSnapshotJson = JSONObject()
                        .put("status", report.status.name)
                        .put("freshness", report.freshness.name)
                        .put("violations", report.violations.size)
                        .toString(),
                    reasonCodesJson = JSONArray(report.violations).toString(),
                    researchBundleSha256 = report.sha256,
                )
            }
        }
    }

    /**
     * Read-only drift monitor (A-06.2): the app's own Room snapshots are compared
     * with the research expectation. Nothing here writes research parameters.
     */
    val driftAssessments: StateFlow<List<DriftAssessment>> = combine(
        researchBundleFlow,
        signalSnapshotRepository.observeDriftObservations(),
    ) { bundle, observations ->
        if (bundle == null) {
            emptyList()
        } else {
            observations.map { observation ->
                val expectation = bundle.driftExpectationFor(
                    symbol = observation.symbol,
                    regime = observation.regime,
                    horizonDays = observation.horizonDays,
                )
                DriftMonitor.assess(observation, expectation, bundle.driftThresholds)
            }
        }
    }.stateIn(
        scope = viewModelScope,
        // Eagerly on purpose: the per-coin AI audit reads `driftAssessments.value` to build its
        // read-only research context. With WhileSubscribed the value would be empty whenever the
        // research tab is not on screen, silently dropping the drift state from the audit.
        started = SharingStarted.Eagerly,
        initialValue = emptyList(),
    )

    /** Read-only review of the app's own live drift snapshots. */
    private val driftReviewFlow = MutableStateFlow<String?>(null)
    val driftReviewText: StateFlow<String?> = driftReviewFlow

    /** Optional local hold-risk input (never fetched from an exchange). */
    fun updateHoldRisk(positionPercent: Double?, averageCostUsdt: Double?) {
        viewModelScope.launch {
            settingsRepository.updateHoldRisk(positionPercent, averageCostUsdt)
        }
    }

    /**
     * Local budget + position amount for the cockpit strip (App 1.0). Purely local:
     * nothing is fetched from an exchange and no score is touched.
     */
    fun updatePositionBudget(totalBudgetUsdt: Double?, positionUsdt: Double?) {
        viewModelScope.launch {
            settingsRepository.updatePositionBudget(totalBudgetUsdt, positionUsdt)
        }
    }

    /** Saves budget, total position and per-asset positions in one ordered local write. */
    fun updateLocalPositions(
        totalBudgetUsdt: Double?,
        positionUsdt: Double?,
        assetPositionsUsdt: Map<String, Double>,
    ) {
        viewModelScope.launch {
            settingsRepository.updatePositionBudget(totalBudgetUsdt, positionUsdt)
            settingsRepository.updateAssetPositions(assetPositionsUsdt)
            val normalizedAssets = SettingsSanitizer.normalizeAssetPositions(assetPositionsUsdt)
            signalSnapshotRepository.recordRiskAuditEvent(
                eventType = RiskAuditEventEntity.EVENT_USER_POSITION_EDIT,
                inputSnapshotJson = JSONObject()
                    .put("total_budget_usdt", totalBudgetUsdt?.asAuditValue() ?: JSONObject.NULL)
                    .put("position_usdt", positionUsdt?.asAuditValue() ?: JSONObject.NULL)
                    .put("asset_positions", JSONObject().apply {
                        normalizedAssets.forEach { (symbol, value) -> put(symbol, value) }
                    })
                    .toString(),
                outputSnapshotJson = JSONObject()
                    .put("source", "user_local_input_only")
                    .put("allow_over_budget", settingsRepository.currentSettings().allowOverBudgetPosition)
                    .toString(),
                settingsFingerprint = positionFingerprint(),
            )
        }
    }

    private fun positionFingerprint(): String =
        signalSnapshotRepository.settingsFingerprint(listOf("local_position", "v2.2"))

    /** App 2.2: per-symbol local position amounts in USDT. */
    fun updateAssetPositions(positions: Map<String, Double>) {
        viewModelScope.launch {
            settingsRepository.updateAssetPositions(positions)
        }
    }

    fun updateAllowOverBudgetPosition(allow: Boolean) {
        viewModelScope.launch {
            settingsRepository.updateAllowOverBudgetPosition(allow)
        }
    }

    /** S1+ volatility ceiling (a ceiling, never a leverage target). */
    fun updateS1TargetVolCeiling(ceiling: Double) {
        viewModelScope.launch {
            settingsRepository.updateS1TargetVolCeiling(ceiling)
        }
    }

    /** Local-only cost estimate settings for the read-only execution overlay. */
    fun updateExecutionCostSettings(region: OkxAccountRegion, fillMode: ExecutionFillMode) {
        viewModelScope.launch {
            settingsRepository.updateExecutionCostSettings(region, fillMode)
            signalSnapshotRepository.recordRiskAuditEvent(
                eventType = RiskAuditEventEntity.EVENT_COST_SETTINGS_CHANGE,
                inputSnapshotJson = JSONObject()
                    .put("region", region.wireValue)
                    .put("fill_mode", fillMode.wireValue)
                    .toString(),
                outputSnapshotJson = JSONObject().put("read_only_estimate", true).toString(),
                settingsFingerprint = positionFingerprint(),
            )
        }
    }

    // ------------------------------------------------------- App 2.3 account (read-only)

    /** User consent toggle for sending a portfolio summary to the configured AI provider. */
    fun updateAccountAiConsent(consent: Boolean) {
        viewModelScope.launch { settingsRepository.updateAccountAiConsent(consent) }
    }

    fun connectAccount(
        apiKey: String,
        secretKey: String,
        passphrase: String,
        alias: String,
        onResult: (String?) -> Unit = {},
    ) {
        viewModelScope.launch {
            val outcome = accountRepository.connect(apiKey, secretKey, passphrase, alias)
            onResult(
                when (outcome) {
                    AccountConnectOutcome.Connected -> null
                    is AccountConnectOutcome.Failure -> outcome.message
                },
            )
        }
    }

    fun disconnectAccount() {
        viewModelScope.launch {
            accountRepository.disconnectAndDelete()
            accountAnalysisStateFlow.value = AccountAnalysisState()
            pendingAccountAnalysis = null
        }
    }

    /**
     * App 2.31: explicit local reset. Credentials, settings and the live account
     * connection are untouched; only this device's snapshots + account-AI history go.
     * If a connected snapshot is available, one fresh point is recorded immediately so
     * the new trajectory starts from "now" instead of remaining empty until the next poll.
     */
    fun clearAccountHistory() {
        viewModelScope.launch {
            val cleared = try {
                accountAnalysisHistoryStore.clear()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                return@launch
            }
            accountHistoryFlow.value = cleared
            accountAnalysisStateFlow.value = AccountAnalysisState()
            pendingAccountAnalysis = null
            lastRecordedSnapshotId = null
            val state = uiState.value
            val snapshot = state.accountSnapshot
            val report = state.accountRiskReport
            if (!state.accountHasCredentials || snapshot == null) return@launch
            if (state.accountFreshness != AccountFreshness.LIVE && state.accountFreshness != AccountFreshness.DELAYED) return@launch
            if (!snapshot.balancesComplete || snapshot.unpricedAssetCount != 0) return@launch
            val quality = AccountDataQualityAnalyzer.analyze(
                snapshot = snapshot,
                nowMillis = System.currentTimeMillis(),
                historySnapshotCount = 0,
            )
            if (quality.status == AccountDataQualityStatus.HOLD) return@launch
            val compact = PortfolioAiContextV2Builder.compactSnapshotOf(snapshot, report, quality.status)
                ?: return@launch
            runCatching { accountAnalysisHistoryStore.recordSnapshot(compact) }
                .getOrNull()?.let { updated ->
                    accountHistoryFlow.value = updated
                    lastRecordedSnapshotId = updated.snapshots.lastOrNull()?.snapshotId
                }
        }
    }

    fun refreshAccount() {
        viewModelScope.launch { accountRepository.refresh() }
    }

    /** Foreground-only account stream/poll lifecycle (paused when the app leaves foreground). */
    fun setAccountForeground(active: Boolean) {
        accountRepository.setForeground(active)
    }

    // ------------------------------------------- App 2.3 AI v2 account analysis

    /**
     * Builds the exact versioned input snapshot + preview and waits for the user's
     * explicit confirmation. Does not call any AI or network endpoint.
     */
    fun prepareAccountAnalysis(onReady: (AccountAnalysisPreview?, String?) -> Unit) {
        viewModelScope.launch {
            val settings = try {
                settingsRepository.currentSettings()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                onReady(null, "读取本地设置失败，请重试")
                return@launch
            }
            if (!settings.accountAiConsent) {
                onReady(null, "请先在设置中开启「账户分析授权」")
                return@launch
            }
            if (settings.deepseekApiKey.isBlank()) {
                onReady(null, "请先配置 AI 服务 API Key")
                return@launch
            }
            val state = uiState.value
            val snapshot = state.accountSnapshot
            val report = state.accountRiskReport
            if (!state.accountHasCredentials || snapshot == null || report == null) {
                onReady(null, "暂无可分析的已连接 OKX 账户快照")
                return@launch
            }
            if (state.accountFreshness == AccountFreshness.STALE || report.stale) {
                onReady(null, "账户数据陈旧，暂停账户 AI 分析")
                return@launch
            }
            val now = System.currentTimeMillis()
            val input = PortfolioAiContextV2Builder.build(
                snapshot = snapshot,
                report = report,
                markets = state.markets,
                staleSymbols = state.staleSymbols,
                storedHistory = accountHistoryFlow.value.snapshots,
                disciplineText = settings.tradingDiscipline,
                nowMillis = now,
            )
            if (input == null) {
                onReady(null, "构建账户分析输入失败，请稍后重试")
                return@launch
            }
            val preview = AccountAnalysisPreview(
                previewId = "preview-$now-${input.inputSnapshotId}",
                input = input,
                previewLines = input.previewLines,
                requiresPartialConfirm = input.dataQuality.status != AccountDataQualityStatus.PASS ||
                    (input.account.unpricedAssetCount ?: 0) > 0 ||
                    input.riskEngine.stale ||
                    input.riskEngine.riskState == "DATA_HOLD",
                dataQualityStatus = input.dataQuality.status,
            )
            pendingAccountAnalysis = preview
            accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                pendingPreview = preview,
                error = null,
            )
            onReady(preview, null)
        }
    }

    fun cancelAccountAnalysisPreview() {
        pendingAccountAnalysis = null
        accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(pendingPreview = null)
    }

    /**
     * Sends only the previewed input snapshot after explicit user confirmation,
     * validates the response locally (contract + evidence + time + enums) and
     * persists only a valid result. Invalid output is rejected as a whole.
     */
    fun confirmAccountAnalysis(previewId: String) {
        if (accountAnalysisStateFlow.value.isAnalyzing) return
        viewModelScope.launch {
            val pending = pendingAccountAnalysis
            if (pending == null || pending.previewId != previewId) {
                accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                    error = "分析预览已失效，请重新发起分析",
                    pendingPreview = null,
                )
                return@launch
            }
            if (uiState.value.accountSnapshotId != pending.input.inputSnapshotId) {
                pendingAccountAnalysis = null
                accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                    error = "账户快照已更新，请重新发起分析",
                    pendingPreview = null,
                )
                return@launch
            }
            val settings = try {
                settingsRepository.currentSettings()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                    isAnalyzing = false, error = "读取本地设置失败，请重试", pendingPreview = null,
                )
                return@launch
            }
            if (!settings.accountAiConsent) {
                pendingAccountAnalysis = null
                accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                    error = "请先在设置中开启「账户分析授权」", pendingPreview = null,
                )
                return@launch
            }
            if (settings.deepseekApiKey.isBlank()) {
                pendingAccountAnalysis = null
                accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                    error = "请先配置 AI 服务 API Key", pendingPreview = null,
                )
                return@launch
            }
            pendingAccountAnalysis = null
            accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                isAnalyzing = true,
                error = null,
                pendingPreview = null,
            )
            val startedAt = System.currentTimeMillis()
            try {
                when (
                    val result = deepSeekRepository.portfolioOpinionV2(
                        baseUrl = settings.deepseekBaseUrl,
                        apiKey = settings.deepseekApiKey,
                        model = settings.deepseekModel,
                        snapshotJson = pending.input.payloadJson,
                    )
                ) {
                    is DeepSeekCallResult.Success -> {
                        when (
                            val validation = PortfolioAiResponseValidator.validate(
                                raw = result.text,
                                input = pending.input,
                                model = settings.deepseekModel,
                                generatedAtMillis = startedAt,
                            )
                        ) {
                            is AnalysisValidationResult.Valid -> {
                                val previous = accountHistoryFlow.value.analyses.lastOrNull()
                                val comparison = compareWithPrevious(previous, validation.validated)
                                accountAnalysisStateFlow.value = AccountAnalysisState(
                                    isAnalyzing = false,
                                    result = validation.validated.toResult(comparison),
                                    error = null,
                                    pendingPreview = null,
                                )
                                val stored = StoredAccountAnalysis(
                                    analysisId = "ana-$startedAt-${pending.input.inputSnapshotId.removePrefix("snap-")}",
                                    inputSnapshotId = validation.validated.inputSnapshotId,
                                    snapshotAtMillis = validation.validated.inputSnapshotAtMillis,
                                    generatedAtMillis = validation.validated.generatedAtMillis,
                                    model = validation.validated.model,
                                    promptVersion = validation.validated.promptVersion,
                                    contractVersion = validation.validated.contractVersion,
                                    overallStatus = validation.validated.opinion.overallStatus,
                                    executiveSummary = validation.validated.opinion.executiveSummary,
                                    keyFindings = validation.validated.opinion.keyFindings,
                                    readthrough = validation.validated.opinion.readthrough,
                                    blindSpots = validation.validated.opinion.blindSpots,
                                    dataLimitations = validation.validated.opinion.dataLimitations,
                                    correctionNotes = validation.validated.correctionNotes,
                                    dataQualityStatus = validation.validated.dataQualityStatus,
                                    evidenceItems = validation.validated.evidenceRegistry.items,
                                )
                                runCatching { accountAnalysisHistoryStore.recordAnalysis(stored) }
                                    .getOrNull()?.let { accountHistoryFlow.value = it }
                            }
                            is AnalysisValidationResult.Invalid -> {
                                accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                                    isAnalyzing = false,
                                    error = "分析结果未通过本地校验：${validation.reason}。可点击重试；若持续失败请在设置中改选 deepseek-chat",
                                    pendingPreview = null,
                                )
                            }
                        }
                    }
                    is DeepSeekCallResult.Failure -> {
                        accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                            isAnalyzing = false,
                            error = result.message,
                            pendingPreview = null,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                    isAnalyzing = false,
                    error = "账户分析失败，请检查网络与模型设置后重试",
                    pendingPreview = null,
                )
            }
        }
    }

    private fun compareWithPrevious(
        previous: StoredAccountAnalysis?,
        current: com.cryptoradar.app.domain.model.ValidatedAccountOpinionV2,
    ): PortfolioAnalysisComparison? {
        if (previous == null) return null
        if (previous.inputSnapshotId == current.inputSnapshotId) {
            return PortfolioAnalysisComparison(
                comparable = false,
                note = "输入快照未变化，不重复比较",
                newFindingTitles = emptyList(),
                resolvedFindingTitles = emptyList(),
                severityChanges = emptyList(),
                previousSummary = previous.executiveSummary,
                previousGeneratedAtMillis = previous.generatedAtMillis,
                currentGeneratedAtMillis = current.generatedAtMillis,
            )
        }
        if (current.generatedAtMillis <= previous.generatedAtMillis) {
            return PortfolioAnalysisComparison(
                comparable = false,
                note = "分析时间顺序异常，不做强行比较",
                newFindingTitles = emptyList(),
                resolvedFindingTitles = emptyList(),
                severityChanges = emptyList(),
                previousSummary = previous.executiveSummary,
                previousGeneratedAtMillis = previous.generatedAtMillis,
                currentGeneratedAtMillis = current.generatedAtMillis,
            )
        }
        val prevByTitle = previous.keyFindings.associateBy { it.title }
        val curByTitle = current.opinion.keyFindings.associateBy { it.title }
        return PortfolioAnalysisComparison(
            comparable = true,
            note = "与上次分析对比（输入快照不同）",
            newFindingTitles = curByTitle.keys.filter { it !in prevByTitle },
            resolvedFindingTitles = prevByTitle.keys.filter { it !in curByTitle },
            severityChanges = curByTitle.mapNotNull { (title, finding) ->
                prevByTitle[title]?.takeIf { it.severity != finding.severity }?.let { old ->
                    "$title：${old.severity.label} → ${finding.severity.label}"
                }
            },
            previousSummary = previous.executiveSummary,
            previousGeneratedAtMillis = previous.generatedAtMillis,
            currentGeneratedAtMillis = current.generatedAtMillis,
        )
    }

    /**
     * Read-only AI review of the recent live drift snapshots. It only runs when
     * the user taps the button and a DeepSeek key is configured; it never
     * executes anything and never polls in the background.
     */
    fun requestDriftReview(symbol: String = "") {
        viewModelScope.launch {
            val settings = try {
                settingsRepository.currentSettings()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                driftReviewFlow.value = "读取本地设置失败，请重试"
                return@launch
            }
            if (settings.deepseekApiKey.isBlank()) {
                driftReviewFlow.value = "请先在设置中填写 DeepSeek API Key"
                return@launch
            }
            val rows = signalSnapshotRepository.recentResolvedDriftSnapshots(20)
                .let { all -> if (symbol.isBlank()) all else all.filter { it.symbol == symbol } }
            if (rows.isEmpty()) {
                driftReviewFlow.value = "尚无已结算的实盘漂移快照（需等待 7/30 日回填）"
                return@launch
            }
            val result = deepSeekRepository.driftReview(
                baseUrl = settings.deepseekBaseUrl,
                apiKey = settings.deepseekApiKey,
                model = settings.deepseekModel,
                discipline = settings.tradingDiscipline,
                reviewJson = buildDriftReviewPayload(rows, driftAssessments.value),
                reviewTarget = symbol,
            )
            driftReviewFlow.value = when (result) {
                is DeepSeekCallResult.Success -> result.text
                is DeepSeekCallResult.Failure -> result.message
            }
        }
    }

    private fun buildDriftReviewPayload(
        rows: List<SignalSnapshotEntity>,
        assessments: List<DriftAssessment>,
    ): String {
        val snapshots = JSONArray().apply {
            rows.forEach { row ->
                put(
                    JSONObject()
                        .put("symbol", row.symbol)
                        .put("regime", row.marketRegime ?: "")
                        .put("score", row.score)
                        .put("trigger_price_usdt", row.triggerPrice)
                        .put("price_7d", row.price7d.jsonOrNull())
                        .put("price_30d", row.price30d.jsonOrNull())
                        .put("created_at_ms", row.createdAt),
                )
            }
        }
        val states = JSONArray().apply {
            assessments.forEach { assessment ->
                put(
                    JSONObject()
                        .put("symbol", assessment.symbol)
                        .put("horizon_days", assessment.horizonDays)
                        .put("regime", assessment.regime)
                        .put("status", assessment.status.label)
                        .put("settled_samples", assessment.samples)
                        .put("observed_hit_rate", assessment.observedHitRate.jsonOrNull())
                        .put("expected_hit_rate", assessment.expectedRate.jsonOrNull())
                        .put("note", assessment.reason),
                )
            }
        }
        return JSONObject()
            .put("scope", "app_live_drift_review")
            .put("research_status", researchBundleFlow.value?.researchStatus ?: "UNKNOWN")
            .put("recent_resolved_drift_snapshots", snapshots)
            .put("drift_monitor_states", states)
            .toString()
    }

    private fun Double?.jsonOrNull(): Any =
        this?.takeIf { it.isFinite() } ?: JSONObject.NULL

    /** Offline export of the local snapshot table (read-only maintenance). */
    suspend fun exportSnapshotsCsv(): String = signalSnapshotRepository.exportSnapshotsCsv()

    /** Offline export of the local snapshot table as JSON (read-only maintenance). */
    suspend fun exportSnapshotsJson(): String = signalSnapshotRepository.exportSnapshotsJson()

    /** App 2.2: bounded local risk audit export (no secrets/keys/discipline text). */
    suspend fun exportRiskAuditJson(): String = signalSnapshotRepository.exportRiskAuditJson()

    suspend fun exportRiskAuditCsv(): String = signalSnapshotRepository.exportRiskAuditCsv()

    private data class AccountBundle(
        val state: AccountRepositoryState,
        val raw: RawAccountSnapshot?,
        val quotes: Map<String, SpotPriceQuote>,
        val nowMillis: Long,
        val history: List<CompactAccountSnapshot>,
    )

    /** Snapshot fields that can change whether a local history point is eligible. */
    private data class AccountHistoryCandidate(
        val snapshotId: String?,
        val snapshot: AccountSnapshot?,
        val report: AccountRiskReport?,
        val freshness: AccountFreshness,
        val hasCredentials: Boolean,
    )

    private val accountAnalysisStateFlow = MutableStateFlow(AccountAnalysisState())
    private val accountHistoryFlow = MutableStateFlow(AccountHistoryData())
    private val accountHistoryLoaded = CompletableDeferred<Unit>()
    private var pendingAccountAnalysis: AccountAnalysisPreview? = null
    private var lastRecordedSnapshotId: String? = null

    @OptIn(FlowPreview::class)
    private val accountBundleFlow = combine(
        accountRepository.state,
        accountRepository.rawSnapshot,
        accountRepository.quotes,
        clockTicker,
        accountHistoryFlow,
    ) { state, raw, quotes, now, history ->
        AccountBundle(state, raw, quotes, now, history.snapshots)
    }

    @OptIn(FlowPreview::class)
    val uiState: StateFlow<RadarUiState> = combine(
        baseUiState.sample(UI_SAMPLE_MILLIS),
        signalSnapshotRepository.observeSummary(),
        signalSnapshotRepository.observeRecentRiskAudit(20),
        accountBundleFlow,
        accountAnalysisStateFlow,
    ) { base, historySummary, auditEvents, account, accountAnalysisState ->
        val now = account.nowMillis
        val marketQuotes = base.markets.mapNotNull { market ->
            val price = market.latestPrice?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
            val quality = market.dataQuality?.status
            if (quality == com.cryptoradar.app.domain.model.DataQualityStatus.STALE ||
                quality == com.cryptoradar.app.domain.model.DataQualityStatus.INVALID ||
                quality == com.cryptoradar.app.domain.model.DataQualityStatus.UNAVAILABLE
            ) {
                return@mapNotNull null
            }
            // App 2.31: never invent "now" for a price with no usable timestamp.
            // REST-only markets have no WS receive time; fall back to the exchange/data-quality
            // source time and drop the quote when absent, so valuation marks it UNPRICED.
            val quoteTime = market.lastTickReceivedAtMillis
                ?: market.lastTickerAtMillis?.takeIf { it > 0L }
                ?: market.dataQuality?.sourceTimestampMillis?.takeIf { it > 0L }
                ?: return@mapNotNull null
            market.symbol to SpotPriceQuote(
                symbol = market.symbol,
                priceUsdt = price,
                timestampMillis = quoteTime,
                source = "OKX 公共现货行情",
            )
        }.toMap()
        val quotes = marketQuotes + account.quotes
        val snapshot = AccountValuationEngine.valuate(account.raw, quotes, now)
        val caps = base.markets.mapNotNull { market ->
            market.trendVolPositionCap?.let { market.symbol to it }
        }.toMap()
        val summary = PortfolioRiskPlanner.summarize(
            capsBySymbol = caps,
            totalBudgetUsdt = snapshot?.pricedEquityUsdt ?: base.settings.totalBudgetUsdt,
            targetVolCeiling = base.settings.s1TargetVolCeiling,
        )
        val frictionBps = caps.keys.maxOfOrNull { symbol ->
            PortfolioRiskPlanner.estimateRoundTripFrictionBps(
                region = base.settings.okxAccountRegion,
                fillMode = base.settings.executionFillMode,
                liquidityTier = PitMarketNormalizer.inferLiquidityTier(symbol),
            )
        }
        val connected = account.state.hasCredentials
        val riskReport = when {
            connected && snapshot != null -> AccountRiskBridge.buildFromAccount(
                snapshot = snapshot,
                summary = summary,
                nowMillis = now,
                roundTripFrictionBps = frictionBps,
                marketDataHoldSymbols = base.staleSymbols,
            )
            connected -> null
            else -> AccountRiskBridge.buildFromLocal(
                summary = summary,
                totalBudgetUsdt = base.settings.totalBudgetUsdt,
                totalPositionUsdt = base.settings.positionUsdt,
                assetPositionsUsdt = base.settings.assetPositionUsdt,
                nowMillis = now,
                roundTripFrictionBps = frictionBps,
                marketDataHoldSymbols = base.staleSymbols,
            )
        }
        val freshness = run {
            val st = account.state
            when {
                !st.hasCredentials || st.connectionState == AccountConnectionState.NOT_CONFIGURED ||
                    st.connectionState == AccountConnectionState.DISCONNECTED -> AccountFreshness.OFFLINE
                st.connectionState == AccountConnectionState.STALE ||
                    st.connectionState == AccountConnectionState.AUTH_ERROR -> AccountFreshness.STALE
                st.lastSuccessAtMillis == null -> AccountFreshness.STALE
                now - st.lastSuccessAtMillis!! > AccountRepository.STALE_AFTER_MILLIS -> AccountFreshness.STALE
                now - st.lastSuccessAtMillis!! > AccountRepository.DELAYED_AFTER_MILLIS -> AccountFreshness.DELAYED
                else -> AccountFreshness.LIVE
            }
        }
        val effectiveState = if (freshness == AccountFreshness.STALE &&
            (account.state.connectionState == AccountConnectionState.CONNECTED_LIVE ||
                account.state.connectionState == AccountConnectionState.CONNECTED_REST)
        ) {
            AccountConnectionState.STALE
        } else {
            account.state.connectionState
        }
        base.copy(
            signalHistorySummary = historySummary,
            riskAuditEvents = auditEvents,
            accountConnectionState = effectiveState,
            accountFreshness = freshness,
            accountAlias = account.state.alias,
            accountHasCredentials = connected,
            accountLastSuccessAtMillis = account.state.lastSuccessAtMillis,
            accountError = account.state.lastError,
            accountRefreshing = account.state.refreshing,
            accountSnapshot = if (connected) snapshot else null,
            accountRiskReport = riskReport,
            accountDataSource = when {
                connected -> AccountDataSource.OKX_ACCOUNT
                riskReport != null -> AccountDataSource.LOCAL_INPUT
                else -> AccountDataSource.NONE
            },
            accountAnalysis = accountAnalysisState,
            accountSnapshotId = if (connected) AccountSnapshotId.of(snapshot) else null,
            accountHistory = account.history,
        )
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = RadarUiState(),
        )

    init {
        viewModelScope.launch {
            val loaded = try {
                accountAnalysisHistoryStore.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                AccountHistoryData()
            }
            accountHistoryFlow.value = loaded
            if (accountAnalysisStateFlow.value.result == null) {
                loaded.analyses.lastOrNull()?.let { last ->
                    accountAnalysisStateFlow.value = accountAnalysisStateFlow.value.copy(
                        result = last.toResult(null),
                    )
                }
            }
            // Start recording only after the persisted history has been read, so a
            // late load can never overwrite a newer snapshot/analysis write.
            accountHistoryLoaded.complete(Unit)
        }
        viewModelScope.launch {
            accountHistoryLoaded.await()
            uiState
                .map {
                    AccountHistoryCandidate(
                        snapshotId = it.accountSnapshotId,
                        snapshot = it.accountSnapshot,
                        report = it.accountRiskReport,
                        freshness = it.accountFreshness,
                        hasCredentials = it.accountHasCredentials,
                    )
                }
                .distinctUntilChanged()
                .collect { candidate ->
                    val snapshot = candidate.snapshot
                    val snapshotId = candidate.snapshotId
                    if (!candidate.hasCredentials || snapshotId == null || snapshot == null ||
                        snapshotId == lastRecordedSnapshotId
                    ) {
                        return@collect
                    }
                    // App 2.31: record only a fresh, fully priced, complete account snapshot.
                    // Backgrounding/quote aging can turn the derived valuation into a partial
                    // or zero-equity state; that must never enter the trajectory or AI history.
                    if (candidate.freshness != AccountFreshness.LIVE &&
                        candidate.freshness != AccountFreshness.DELAYED
                    ) {
                        return@collect
                    }
                    if (!snapshot.balancesComplete || snapshot.unpricedAssetCount != 0) return@collect
                    val quality = AccountDataQualityAnalyzer.analyze(
                        snapshot = snapshot,
                        nowMillis = System.currentTimeMillis(),
                        historySnapshotCount = accountHistoryFlow.value.snapshots.size,
                    )
                    if (quality.status == AccountDataQualityStatus.HOLD) return@collect
                    lastRecordedSnapshotId = snapshotId
                    val compact = PortfolioAiContextV2Builder.compactSnapshotOf(snapshot, candidate.report, quality.status)
                        ?: return@collect
                    if (!AccountHistoryPolicy.shouldRecordSnapshot(accountHistoryFlow.value.snapshots, compact)) {
                        return@collect
                    }
                    runCatching { accountAnalysisHistoryStore.recordSnapshot(compact) }
                        .getOrNull()?.let { accountHistoryFlow.value = it }
                }
        }
        viewModelScope.launch(Dispatchers.Default) {
            settingsRepository.settingsFlow.collect { settings ->
                monitoredSymbols = settings.monitoredSymbols.toSet()
                flashCrashThresholdFraction = settings.flashCrashThresholdPercent / 100.0
                runtimeLock.withLock {
                    runtimeBySymbol.keys.retainAll(monitoredSymbols)
                    lastNotifiedCrash.keys.retainAll(monitoredSymbols)
                    publishRuntimeLocked()
                }
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            settingsRepository.settingsFlow
                .map { it.restBaseUrl }
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    scanNow(forceRestart = true)
                }
        }
        viewModelScope.launch(Dispatchers.Default) {
            webSocketClient.events.collect { event -> handleStreamEvent(event) }
        }
        scanNow()
    }

    fun scanNow(forceRestart: Boolean = false) {
        if (!forceRestart && scanJob?.isActive == true) return
        scanJob?.cancel()
        scanJob = viewModelScope.launch {
            scanSnapshot.value = scanSnapshot.value.copy(
                isScanning = true,
                errorMessage = null,
            )
            try {
                val batch = repository.scanAllMonitored()
                val s1Updates = mutableMapOf<String, S1PlusPersistedState>()
                val auditEvents = mutableListOf<RiskAuditDraft>()
                runtimeLock.withLock {
                    applyOutcomesLocked(
                        outcomes = batch.outcomes,
                        fearGreed = batch.fearGreed,
                        preferFreshRest = forceRestart,
                        settings = batch.settings,
                        stateUpdates = s1Updates,
                        auditEvents = auditEvents,
                    )
                }
                if (s1Updates.isNotEmpty()) {
                    viewModelScope.launch { settingsRepository.updateS1States(s1Updates) }
                }
                flushRiskAuditEvents(auditEvents)
                recordQualifiedSignals(
                    outcomes = batch.outcomes,
                    bottomThreshold = batch.settings.alertScoreThreshold,
                    topThreshold = batch.settings.topAlertThreshold,
                )
                scanSnapshot.value = scanSnapshot.value.copy(
                    fearGreed = batch.fearGreed ?: scanSnapshot.value.fearGreed,
                    lastScannedAtMillis = batch.scannedAtEpochMillis,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                scanSnapshot.value = scanSnapshot.value.copy(
                    errorMessage = t.message ?: messages.get(R.string.error_scan_failed),
                )
            } finally {
                scanSnapshot.value = scanSnapshot.value.copy(isScanning = false)
            }
        }
    }

    fun addSymbol(rawSymbol: String, onAdded: () -> Unit) {
        if (scanSnapshot.value.isAddingSymbol) return
        val normalized = SettingsSanitizer.normalizeUserSymbolInput(rawSymbol)
        if (normalized.isEmpty()) {
            scanSnapshot.value = scanSnapshot.value.copy(
                addSymbolError = messages.get(R.string.error_symbol_format),
            )
            return
        }
        if (normalized in monitoredSymbols) {
            scanSnapshot.value = scanSnapshot.value.copy(
                addSymbolError = messages.get(R.string.error_symbol_already_monitored, normalized),
            )
            return
        }
        if (monitoredSymbols.size >= CryptoRadarSettings.MAX_MONITORED_SYMBOLS) {
            scanSnapshot.value = scanSnapshot.value.copy(
                addSymbolError = messages.get(
                    R.string.error_symbol_limit,
                    CryptoRadarSettings.MAX_MONITORED_SYMBOLS,
                ),
            )
            return
        }

        viewModelScope.launch {
            scanSnapshot.value = scanSnapshot.value.copy(
                isAddingSymbol = true,
                addSymbolError = null,
            )
            when (val validation = repository.validateSpotPair(normalized)) {
                is SpotPairValidation.Valid -> {
                    settingsRepository.addMonitoredSymbol(validation.symbol)
                    scanSnapshot.value = scanSnapshot.value.copy(isAddingSymbol = false)
                    onAdded()
                    refreshSingleSymbol(validation.symbol)
                }
                is SpotPairValidation.Invalid -> {
                    scanSnapshot.value = scanSnapshot.value.copy(
                        isAddingSymbol = false,
                        addSymbolError = validation.message,
                    )
                }
            }
        }
    }

    fun clearAddSymbolError() {
        if (scanSnapshot.value.addSymbolError != null) {
            scanSnapshot.value = scanSnapshot.value.copy(addSymbolError = null)
        }
    }

    fun removeSymbol(symbol: String) {
        viewModelScope.launch {
            settingsRepository.removeMonitoredSymbol(symbol)
            runtimeLock.withLock {
                runtimeBySymbol.remove(symbol)
                lastNotifiedCrash.remove(symbol)
                publishRuntimeLocked()
            }
        }
    }

    fun updateAlertScoreThreshold(threshold: Int) {
        viewModelScope.launch { settingsRepository.updateAlertScoreThreshold(threshold) }
    }

    fun updateTopAlertThreshold(threshold: Int) {
        viewModelScope.launch { settingsRepository.updateTopAlertThreshold(threshold) }
    }

    fun updateFlashCrashThreshold(thresholdPercent: Double) {
        viewModelScope.launch { settingsRepository.updateFlashCrashThresholdPercent(thresholdPercent) }
    }

    fun updateBackgroundScanInterval(minutes: Int) {
        viewModelScope.launch { settingsRepository.updateBackgroundScanIntervalMinutes(minutes) }
    }

    fun updateTradingDiscipline(text: String) {
        viewModelScope.launch { settingsRepository.updateTradingDiscipline(text) }
    }

    fun updateBatchStrategy(firstDiscountPercent: Int, stepDeclinePercent: Int, tierCount: Int) {
        viewModelScope.launch {
            settingsRepository.updateBatchStrategy(firstDiscountPercent, stepDeclinePercent, tierCount)
            runtimeLock.withLock {
                runtimeBySymbol.replaceAll { _, runtime ->
                    runtime.copy(market = runtime.market.copy(
                        appliedAiSuggestedTiers = null,
                        appliedAiTierMode = null,
                    ))
                }
                publishRuntimeLocked()
            }
        }
    }

    fun applyAiSuggestedTiers(
        symbol: String,
        mode: BatchCalculatorMode?,
        tiers: List<AiSuggestedTier>?,
    ) {
        val normalized = tiers?.takeIf {
            mode == BatchCalculatorMode.DISTRIBUTION && AiTierSetValidator.isValidDistribution(it)
        }
        viewModelScope.launch {
            runtimeLock.withLock {
                val runtime = runtimeBySymbol[symbol] ?: return@withLock
                runtimeBySymbol[symbol] = runtime.copy(
                    market = runtime.market.copy(
                        appliedAiSuggestedTiers = normalized,
                        appliedAiTierMode = mode.takeIf { normalized != null },
                    ),
                )
                publishRuntimeLocked()
            }
        }
    }

    fun updateNetworkEndpoints(restBaseUrl: String, wssBaseUrl: String) {
        viewModelScope.launch {
            settingsRepository.updateRestBaseUrl(restBaseUrl)
            settingsRepository.updateWssBaseUrl(wssBaseUrl)
        }
    }

    fun updateDeepSeekSettings(baseUrl: String, apiKey: String, model: String) {
        viewModelScope.launch {
            settingsRepository.updateDeepSeekSettings(baseUrl, apiKey, model)
        }
    }

    fun requestDeepSeekAudit(symbol: String, requestContext: AiAuditRequestContext) {
        val auditCalculatorMode = if (requestContext.scoreMode == AiScoreMode.TOP) {
            BatchCalculatorMode.DISTRIBUTION
        } else {
            BatchCalculatorMode.ENTRY
        }
        viewModelScope.launch {
            val settings = try {
                settingsRepository.currentSettings()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                runtimeLock.withLock {
                    val current = runtimeBySymbol[symbol] ?: return@withLock
                    runtimeBySymbol[symbol] = current.copy(
                        market = current.market.copy(aiAuditError = "读取本地设置失败，请重试"),
                    )
                    publishRuntimeLocked()
                }
                return@launch
            }
            if (settings.deepseekApiKey.isBlank()) {
                runtimeLock.withLock {
                    val current = runtimeBySymbol[symbol] ?: return@withLock
                    runtimeBySymbol[symbol] = current.copy(
                        market = current.market.copy(aiAuditError = messages.get(R.string.msg_deepseek_key_missing)),
                    )
                    publishRuntimeLocked()
                }
                return@launch
            }
            val runtime = runtimeLock.withLock {
                val current = runtimeBySymbol[symbol] ?: return@withLock null
                if (current.market.isAiAuditing) return@withLock null
                runtimeBySymbol[symbol] = current.copy(
                    market = current.market.copy(
                        isAiAuditing = true,
                        aiAuditResult = null,
                        aiAuditError = null,
                        aiAuditCalculatorMode = auditCalculatorMode,
                    ),
                )
                publishRuntimeLocked()
                current
            }
            if (runtime == null) {
                runtimeLock.withLock {
                    val current = runtimeBySymbol[symbol] ?: SymbolRuntime(
                        market = SymbolMarketState(symbol = symbol),
                    )
                    runtimeBySymbol[symbol] = current.copy(
                        market = current.market.copy(
                            isAiAuditing = false,
                            aiAuditError = "当前币种尚无行情快照，请等待市场数据后重试",
                        ),
                    )
                    publishRuntimeLocked()
                }
                return@launch
            }

            try {
                val nowMillis = System.currentTimeMillis()
                val recentAlerts = settingsRepository.recentAlertHistory(
                    symbol = symbol,
                    sinceTimestampMillis = nowMillis - ALERT_HISTORY_WINDOW_MILLIS,
                )
                val selectedScore = if (requestContext.scoreMode == AiScoreMode.BOTTOM) {
                    runtime.market.score?.totalScore
                } else {
                    runtime.market.topScore?.totalScore
                } ?: 0
                val hasRecentFlashCrash = recentAlerts.any {
                    it.type == AlertHistoryType.FLASH_CRASH &&
                        nowMillis - it.timestampMillis <= FLASH_CRASH_REASONER_WINDOW_MILLIS
                }
                val useReasoner = selectedScore >= REASONER_SCORE_THRESHOLD || hasRecentFlashCrash
                val snapshot = AiContextBuilder.build(
                    market = runtime.market,
                    requestContext = requestContext,
                    recentAlerts = recentAlerts,
                    researchContext = AiContextBuilder.buildResearchContext(
                        bundle = researchBundleFlow.value,
                        symbol = symbol,
                        driftAssessments = driftAssessments.value,
                        bottomScore = runtime.market.score?.totalScore,
                        integrity = researchIntegrityFlow.value,
                    ),
                    holdRiskContext = HoldRiskContext(
                        positionPercent = settings.positionPercent,
                        averageCostUsdt = settings.averageCostUsdt,
                    ),
                )
                runtimeLock.withLock {
                    runtimeBySymbol[symbol]?.let { current ->
                        runtimeBySymbol[symbol] = current.copy(
                            market = current.market.copy(aiAuditUsesReasoner = useReasoner),
                        )
                        publishRuntimeLocked()
                    }
                }
                val result = deepSeekRepository.audit(
                    baseUrl = settings.deepseekBaseUrl,
                    apiKey = settings.deepseekApiKey,
                    model = if (useReasoner) REASONER_MODEL else CHAT_MODEL,
                    discipline = settings.tradingDiscipline,
                    snapshot = snapshot,
                )
                runtimeLock.withLock {
                    val current = runtimeBySymbol[symbol] ?: return@withLock
                    val updatedMarket = when (result) {
                        is DeepSeekCallResult.Success -> current.market.copy(
                            isAiAuditing = false,
                            aiAuditResult = result.audit,
                            aiAuditError = null,
                            aiAuditUsesReasoner = useReasoner,
                            aiAuditReasoning = result.reasoningSummary,
                            aiAuditCalculatorMode = auditCalculatorMode,
                        )
                        is DeepSeekCallResult.Failure -> current.market.copy(
                            isAiAuditing = false,
                            aiAuditError = result.message,
                            aiAuditUsesReasoner = useReasoner,
                            aiAuditCalculatorMode = auditCalculatorMode,
                        )
                    }
                    runtimeBySymbol[symbol] = current.copy(market = updatedMarket)
                    publishRuntimeLocked()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runtimeLock.withLock {
                    val current = runtimeBySymbol[symbol] ?: return@withLock
                    runtimeBySymbol[symbol] = current.copy(
                        market = current.market.copy(
                            isAiAuditing = false,
                            aiAuditError = e.message?.take(180)?.ifBlank { null }
                                ?: "本地状态读取失败，请重试",
                        ),
                    )
                    publishRuntimeLocked()
                }
            }
        }
    }

    fun resetNetworkEndpoints() {
        updateNetworkEndpoints(
            restBaseUrl = CryptoRadarSettings.DEFAULT_REST_BASE_URL,
            wssBaseUrl = CryptoRadarSettings.DEFAULT_WSS_BASE_URL,
        )
    }

    private suspend fun refreshSingleSymbol(symbol: String) {
        try {
            val outcome = repository.scanSymbol(symbol)
            val settings = settingsRepository.currentSettings()
            val s1Updates = mutableMapOf<String, S1PlusPersistedState>()
            val auditEvents = mutableListOf<RiskAuditDraft>()
            runtimeLock.withLock {
                applyOutcomesLocked(
                    outcomes = listOf(outcome),
                    fearGreed = scanSnapshot.value.fearGreed,
                    settings = settings,
                    stateUpdates = s1Updates,
                    auditEvents = auditEvents,
                )
            }
            if (s1Updates.isNotEmpty()) {
                viewModelScope.launch { settingsRepository.updateS1States(s1Updates) }
            }
            flushRiskAuditEvents(auditEvents)
            recordQualifiedSignals(
                outcomes = listOf(outcome),
                bottomThreshold = settings.alertScoreThreshold,
                topThreshold = settings.topAlertThreshold,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            runtimeLock.withLock {
                val current = runtimeBySymbol[symbol]
                if (current != null) {
                    runtimeBySymbol[symbol] = current.copy(
                        market = current.market.copy(
                            errorMessage = t.message ?: messages.get(R.string.error_kline_load_failed),
                        ),
                    )
                    publishRuntimeLocked()
                }
            }
        }
    }

    private suspend fun recordQualifiedSignals(
        outcomes: List<SymbolScanOutcome>,
        bottomThreshold: Int,
        topThreshold: Int,
    ) {
        // Room history is an optional side channel: a local database failure must never turn a
        // successful market scan into a visible scan error, and one bad row must not stop the rest.
        outcomes.filterIsInstance<SymbolScanOutcome.Success>().forEach { outcome ->
            try {
                val bottom = outcome.result
                if (bottom.totalScore >= bottomThreshold) {
                    signalSnapshotRepository.recordIfDue(
                        symbol = outcome.symbol,
                        mode = SignalSnapshotEntity.MODE_BOTTOM,
                        score = bottom.totalScore,
                        triggerPrice = bottom.mayerDimension.latestPrice,
                        indicatorsJson = JSONObject()
                            .put("mayer_multiple", bottom.mayerDimension.mayerMultiple)
                            .put("daily_rsi14", bottom.rsiDimension.dailyRsi14)
                            .put("weekly_rsi14", bottom.rsiDimension.weeklyRsi14)
                            .put("funding_rate", bottom.fundingDimension.fundingRate)
                            .put("fear_greed", bottom.fearGreedDimension.indexValue ?: JSONObject.NULL)
                            .toString(),
                    )
                }
                val top = outcome.topScoreResult
                if (top.totalScore >= topThreshold) {
                    signalSnapshotRepository.recordIfDue(
                        symbol = outcome.symbol,
                        mode = SignalSnapshotEntity.MODE_TOP,
                        score = top.totalScore,
                        triggerPrice = top.mayerDimension.latestPrice,
                        indicatorsJson = JSONObject()
                            .put("mayer_multiple", top.mayerDimension.mayerMultiple)
                            .put("daily_rsi14", top.rsiDimension.dailyRsi14)
                            .put("weekly_rsi14", top.rsiDimension.weeklyRsi14)
                            .put("funding_rate", top.fundingDimension.fundingRate)
                            .put("fear_greed", top.fearGreedDimension.indexValue ?: JSONObject.NULL)
                            .toString(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Optional local history only.
            }
        }
    }

    private fun applyOutcomesLocked(
        outcomes: List<SymbolScanOutcome>,
        fearGreed: FearGreedReading?,
        preferFreshRest: Boolean = false,
        settings: CryptoRadarSettings? = null,
        stateUpdates: MutableMap<String, S1PlusPersistedState>? = null,
        auditEvents: MutableList<RiskAuditDraft>? = null,
    ) {
        val wsConnected = webSocketClient.state.value == WebSocketConnectionState.CONNECTED
        outcomes.forEach { outcome ->
            when (outcome) {
                is SymbolScanOutcome.Success -> {
                    val previous = runtimeBySymbol[outcome.symbol]
                    val previousMarket = previous?.market
                    val outcomeFearGreed = outcome.result.fearGreedDimension.let { fng ->
                        fng.indexValue?.let { FearGreedReading(it, fng.classification) }
                    }
                    val effectiveFearGreed = fearGreed
                        ?: outcomeFearGreed
                        ?: previous?.fearGreed
                        ?: scanSnapshot.value.fearGreed
                    val useLiveWsMarket = !preferFreshRest && wsConnected && previousMarket?.lastTickerAtMillis != null
                    val outcomeScoredAt = System.currentTimeMillis()
                    val dataQuality = MarketDataHealthEngine.assessSymbol(
                        symbol = outcome.symbol,
                        latestPrice = outcome.result.mayerDimension.latestPrice,
                        priceTimestampMillis = outcomeScoredAt,
                        nowMillis = outcomeScoredAt,
                        dailyCandles = outcome.dailyCandles,
                        fundingRate = outcome.result.fundingDimension.fundingRate,
                        isFundingFallbackZero = outcome.result.fundingDimension.isFallbackZero,
                        fundingIntervalHours = outcome.fundingIntervalHours,
                        annualizedFundingRate = outcome.annualizedFundingRate.takeIf { it != 0.0 },
                        fearGreedValue = effectiveFearGreed?.value,
                        fearGreedTimestampMillis = effectiveFearGreed?.timestampMillis,
                        instrumentMeta = outcome.instrumentMeta ?: previousMarket?.instrumentMeta,
                    )
                    val baseline = SymbolRuntime(
                        market = SymbolMarketState(
                            symbol = outcome.symbol,
                            latestPrice = if (useLiveWsMarket) {
                                previousMarket.latestPrice ?: outcome.result.mayerDimension.latestPrice
                            } else {
                                outcome.result.mayerDimension.latestPrice
                            },
                            change24hPercent = if (useLiveWsMarket) previousMarket.change24hPercent else null,
                            fundingRate = if (useLiveWsMarket) {
                                previousMarket.fundingRate ?: outcome.result.fundingDimension.fundingRate
                            } else {
                                outcome.result.fundingDimension.fundingRate
                            },
                            isFundingFallbackZero = if (useLiveWsMarket) {
                                previousMarket.isFundingFallbackZero
                            } else {
                                outcome.result.fundingDimension.isFallbackZero
                            },
                            score = outcome.result,
                            topScore = outcome.topScoreResult,
                            dailyCandles = outcome.dailyCandles,
                            // App 2.2: data quality is a first-class output. When the
                            // price/candles are not usable for sizing, keep the last valid
                            // reference cap and never emit a new or zeroed one.
                            dataQuality = dataQuality,
                            trendVolPositionCap = if (dataQuality.isUsableForSizing) {
                                run {
                                    val s1 = UnifiedTrendVolEngine.calculate(
                                        symbol = outcome.symbol,
                                        candles = outcome.dailyCandles,
                                        persistedState = settings?.s1States?.get(outcome.symbol)
                                            ?: S1PlusPersistedState(),
                                        targetVol = settings?.s1TargetVolCeiling
                                            ?: CryptoRadarSettings.DEFAULT_S1_TARGET_VOL_CEILING,
                                        nowMillis = outcomeScoredAt,
                                    )
                                    if (s1 != null) {
                                        stateUpdates?.put(outcome.symbol, s1.updatedState)
                                        s1.cap
                                    } else {
                                        previousMarket?.trendVolPositionCap
                                    }
                                }
                            } else {
                                previousMarket?.trendVolPositionCap
                            },
                            instrumentMeta = outcome.instrumentMeta ?: previousMarket?.instrumentMeta,
                            fundingIntervalHours = outcome.fundingIntervalHours,
                            annualizedFundingRate = outcome.annualizedFundingRate,
                            flashCrash = previousMarket?.flashCrash,
                            lastTickerAtMillis = if (useLiveWsMarket) previousMarket.lastTickerAtMillis else null,
                            lastTickReceivedAtMillis = if (useLiveWsMarket) {
                                previousMarket.lastTickReceivedAtMillis
                            } else {
                                null
                            },
                            isAiAuditing = previousMarket?.isAiAuditing ?: false,
                            aiAuditResult = previousMarket?.aiAuditResult,
                            aiAuditUsesReasoner = previousMarket?.aiAuditUsesReasoner ?: false,
                            // The R1 reasoning summary is part of the audit the user is reading;
                            // a REST rescan must never silently wipe it.
                            aiAuditReasoning = previousMarket?.aiAuditReasoning,
                            aiAuditCalculatorMode = previousMarket?.aiAuditCalculatorMode,
                            aiAuditError = previousMarket?.aiAuditError,
                            appliedAiSuggestedTiers = previousMarket?.appliedAiSuggestedTiers,
                            appliedAiTierMode = previousMarket?.appliedAiTierMode,
                        ),
                        weeklyCandles = outcome.weeklyCandles,
                        fearGreed = effectiveFearGreed,
                    )
                    // REST data is authoritative: always rescore instead of waiting for the throttle.
                    val recalculated = recalculate(baseline, force = true)
                    runtimeBySymbol[outcome.symbol] = recalculated
                    collectRiskAuditEvents(
                        previous = previousMarket,
                        current = recalculated.market,
                        output = auditEvents,
                    )
                }
                is SymbolScanOutcome.Failure -> {
                    val previous = runtimeBySymbol[outcome.symbol]
                    runtimeBySymbol[outcome.symbol] = SymbolRuntime(
                        market = (previous?.market ?: SymbolMarketState(outcome.symbol)).copy(
                            errorMessage = outcome.message,
                            dataQuality = MarketDataHealthEngine.markFetchFailed(
                                previous?.market?.dataQuality,
                                System.currentTimeMillis(),
                            ),
                        ),
                        weeklyCandles = previous?.weeklyCandles.orEmpty(),
                        fearGreed = previous?.fearGreed,
                        lastScoredPrice = previous?.lastScoredPrice,
                        lastScoredAtMillis = previous?.lastScoredAtMillis ?: 0L,
                    )
                    val failedMarket = runtimeBySymbol[outcome.symbol]?.market
                    if (failedMarket != null && failedMarket.dataQuality?.status !=
                        previous?.market?.dataQuality?.status
                    ) {
                        auditEvents?.add(
                            RiskAuditDraft(
                                eventType = RiskAuditEventEntity.EVENT_DATA_QUALITY_CHANGE,
                                symbol = outcome.symbol,
                                inputSnapshotJson = JSONObject()
                                    .put("previous_status", previous?.market?.dataQuality?.status?.name
                                        ?: "UNKNOWN")
                                    .toString(),
                                outputSnapshotJson = JSONObject()
                                    .put("status", failedMarket.dataQuality?.status?.name)
                                    .put("is_usable_for_sizing", false)
                                    .toString(),
                                dataQualityJson = failedMarket.dataQuality?.let { q ->
                                    JSONObject()
                                        .put("status", q.status.name)
                                        .put("reasons", JSONArray(q.reasonCodes.map { it.name }))
                                        .toString()
                                } ?: "{}",
                                reasonCodesJson = JSONArray(
                                    failedMarket.dataQuality?.reasonCodes.orEmpty().map { it.name },
                                ).toString(),
                            ),
                        )
                    }
                }
            }
        }
        publishRuntimeLocked()
    }

    private fun collectRiskAuditEvents(
        previous: SymbolMarketState?,
        current: SymbolMarketState,
        output: MutableList<RiskAuditDraft>?,
    ) {
        if (output == null) return
        val prevCap = previous?.trendVolPositionCap
        val cap = current.trendVolPositionCap
        val prevQ = previous?.dataQuality
        val q = current.dataQuality
        val qualityJson = q?.let { quality ->
            JSONObject()
                .put("status", quality.status.name)
                .put("usable_for_scoring", quality.isUsableForScoring)
                .put("usable_for_sizing", quality.isUsableForSizing)
                .put("reasons", JSONArray(quality.reasonCodes.map { it.name }))
                .toString()
        } ?: "{}"
        if (q != null && prevQ?.status != q.status) {
            output += RiskAuditDraft(
                eventType = RiskAuditEventEntity.EVENT_DATA_QUALITY_CHANGE,
                symbol = current.symbol,
                inputSnapshotJson = JSONObject()
                    .put("previous_status", prevQ?.status?.name ?: "UNKNOWN")
                    .toString(),
                outputSnapshotJson = JSONObject()
                    .put("status", q.status.name)
                    .put("usable_for_sizing", q.isUsableForSizing)
                    .toString(),
                dataQualityJson = qualityJson,
                reasonCodesJson = JSONArray(q.reasonCodes.map { it.name }).toString(),
            )
        }
        if (prevCap == null || cap == null) return
        val baseInput = JSONObject()
            .put("previous_weight", prevCap.targetWeight)
            .put("previous_trend_up", prevCap.trendUp)
            .put("previous_brake", prevCap.tailBrakeActive)
            .put("previous_bind_reason", prevCap.capBindReason.name)
            .toString()
        val baseOutput = JSONObject()
            .put("weight", cap.targetWeight)
            .put("trend_up", cap.trendUp)
            .put("no_add_allowed", cap.noAddAllowed)
            .put("bind_reason", cap.capBindReason.name)
            .put("sigma_eff", cap.sigmaEff)
            .put("sigma_basis", cap.sigmaBasis.name)
            .put("target_vol_ceiling", cap.targetVolUsed)
            .toString()
        if (prevCap.trendUp != cap.trendUp) {
            output += RiskAuditDraft(
                eventType = RiskAuditEventEntity.EVENT_TREND_SWITCH,
                symbol = current.symbol,
                inputSnapshotJson = baseInput,
                outputSnapshotJson = baseOutput,
                dataQualityJson = qualityJson,
                reasonCodesJson = JSONArray(listOf(cap.capBindReason.name)).toString(),
            )
        }
        if (!prevCap.tailBrakeActive && cap.tailBrakeActive) {
            output += RiskAuditDraft(
                eventType = RiskAuditEventEntity.EVENT_TAIL_BRAKE_ON,
                symbol = current.symbol,
                inputSnapshotJson = baseInput,
                outputSnapshotJson = JSONObject(baseOutput)
                    .put("until", cap.tailBrakeUntilMillis ?: JSONObject.NULL)
                    .toString(),
                dataQualityJson = qualityJson,
                reasonCodesJson = JSONArray(listOf("TAIL_BRAKE_NO_ADD")).toString(),
            )
        }
        if (prevCap.tailBrakeActive && !cap.tailBrakeActive) {
            output += RiskAuditDraft(
                eventType = RiskAuditEventEntity.EVENT_TAIL_BRAKE_OFF,
                symbol = current.symbol,
                inputSnapshotJson = baseInput,
                outputSnapshotJson = baseOutput,
                dataQualityJson = qualityJson,
                reasonCodesJson = JSONArray(listOf("TAIL_BRAKE_EXPIRED")).toString(),
            )
        }
        if (prevCap.capBindReason != cap.capBindReason) {
            output += RiskAuditDraft(
                eventType = RiskAuditEventEntity.EVENT_BIND_REASON_SWITCH,
                symbol = current.symbol,
                inputSnapshotJson = baseInput,
                outputSnapshotJson = baseOutput,
                dataQualityJson = qualityJson,
                reasonCodesJson = JSONArray(listOf(cap.capBindReason.name)).toString(),
            )
        }
    }

    private fun flushRiskAuditEvents(events: List<RiskAuditDraft>) {
        if (events.isEmpty()) return
        viewModelScope.launch {
            events.forEach { draft ->
                signalSnapshotRepository.recordRiskAuditEvent(
                    eventType = draft.eventType,
                    symbol = draft.symbol,
                    inputSnapshotJson = draft.inputSnapshotJson,
                    outputSnapshotJson = draft.outputSnapshotJson,
                    dataQualityJson = draft.dataQualityJson,
                    reasonCodesJson = draft.reasonCodesJson,
                )
            }
        }
    }

    private suspend fun handleStreamEvent(event: OkxStreamEvent) {
        if (event is OkxStreamEvent.SubscriptionError) {
            val detail = listOf(event.code, event.message)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { "未知错误" }
            scanSnapshot.value = scanSnapshot.value.copy(
                subscriptionError = messages.get(R.string.subscription_error, detail),
            )
            return
        }

        val symbol = when (event) {
            is OkxStreamEvent.Ticker -> event.symbol
            is OkxStreamEvent.FundingRate -> event.symbol
            is OkxStreamEvent.Candle1m -> event.symbol
            is OkxStreamEvent.SubscriptionError -> return
        }
        if (symbol !in monitoredSymbols) return

        // Data is flowing again, so any earlier rejection notice is stale.
        if (scanSnapshot.value.subscriptionError != null) {
            scanSnapshot.value = scanSnapshot.value.copy(subscriptionError = null)
        }

        val receivedAt = System.currentTimeMillis()
        runtimeLock.withLock {
            val current = runtimeBySymbol[symbol]
                ?: SymbolRuntime(market = SymbolMarketState(symbol = symbol))
            val updated = when (event) {
                is OkxStreamEvent.Ticker -> {
                    val changePercent = (event.lastPrice - event.open24h) / event.open24h * 100.0
                    recalculate(
                        current.copy(
                            market = current.market.copy(
                                latestPrice = event.lastPrice,
                                change24hPercent = changePercent,
                                lastTickerAtMillis = event.timestampMillis,
                                lastTickReceivedAtMillis = receivedAt,
                                errorMessage = null,
                            ),
                        ),
                    )
                }
                is OkxStreamEvent.FundingRate -> recalculate(
                    current.copy(
                        market = current.market.copy(
                            fundingRate = event.rate,
                            isFundingFallbackZero = false,
                            lastTickReceivedAtMillis = receivedAt,
                        ),
                    ),
                    // Funding feeds the score directly, so bypass the throttle.
                    force = true,
                )
                is OkxStreamEvent.Candle1m -> {
                    val alert = FlashCrashDetector.detect(
                        symbol = symbol,
                        candle = event.candle,
                        thresholdFraction = flashCrashThresholdFraction,
                    )
                    if (alert != null && lastNotifiedCrash[symbol] != event.candle.timestampMillis) {
                        lastNotifiedCrash[symbol] = event.candle.timestampMillis
                        mutableFlashCrashEvents.tryEmit(alert)
                        viewModelScope.launch(Dispatchers.IO) {
                            runCatching {
                                settingsRepository.recordAlertHistory(
                                    AlertHistoryRecord(
                                        symbol = symbol,
                                        type = AlertHistoryType.FLASH_CRASH,
                                        timestampMillis = alert.candleTimestampMillis,
                                        detail = "1m 跌幅 ${String.format(java.util.Locale.US, "%.2f", alert.dropPercent)}%",
                                    ),
                                )
                            }
                        }
                    }
                    current.copy(
                        market = current.market.copy(
                            flashCrash = alert,
                            lastTickReceivedAtMillis = receivedAt,
                        ),
                    )
                }
                is OkxStreamEvent.SubscriptionError -> current
            }
            runtimeBySymbol[symbol] = updated
            publishRuntimeLocked()
        }
    }

    /**
     * Recomputes the four-dimensional score. Ticks arrive several times per second per symbol, so
     * unless [force] is set the full 250-candle SMA/RSI pass runs at most once per second and only
     * when the price actually moved enough to change the outcome.
     */
    private fun recalculate(runtime: SymbolRuntime, force: Boolean = false): SymbolRuntime {
        val market = runtime.market
        if (market.dailyCandles.isEmpty()) return runtime
        val latestPrice = market.latestPrice ?: market.dailyCandles.last().close
        if (latestPrice <= 0.0 || !latestPrice.isFinite()) return runtime

        val updatedDaily = market.dailyCandles.withLatestClose(latestPrice)
        val now = System.currentTimeMillis()
        val lastScoredPrice = runtime.lastScoredPrice
        val priceMovedEnough = lastScoredPrice == null ||
            abs(latestPrice - lastScoredPrice) / lastScoredPrice >= RESCORE_PRICE_MOVE_FRACTION
        val intervalElapsed = now - runtime.lastScoredAtMillis >= RESCORE_INTERVAL_MILLIS
        val shouldRescore = force || market.score == null || (intervalElapsed && priceMovedEnough)

        if (!shouldRescore) {
            return runtime.copy(
                market = market.copy(latestPrice = latestPrice, dailyCandles = updatedDaily),
            )
        }

        val fallbackFearGreed = market.score?.fearGreedDimension
        val result = BottomScoreCalculator.calculate(
            symbol = market.symbol,
            dailyCandles = updatedDaily,
            weeklyCandles = runtime.weeklyCandles,
            fundingRate = market.fundingRate ?: 0.0,
            isFundingFallbackZero = market.isFundingFallbackZero,
            fearGreedIndex = runtime.fearGreed?.value ?: fallbackFearGreed?.indexValue,
            fearGreedClassification = runtime.fearGreed?.classification
                ?: fallbackFearGreed?.classification,
            calculatedAtEpochMillis = now,
        )
        val topScore = TopScoreCalculator.calculate(
            symbol = market.symbol,
            dailyCandles = updatedDaily,
            weeklyCandles = runtime.weeklyCandles,
            fundingRate = market.fundingRate ?: 0.0,
            isFundingFallbackZero = market.isFundingFallbackZero,
            fearGreedIndex = runtime.fearGreed?.value ?: fallbackFearGreed?.indexValue,
            fearGreedClassification = runtime.fearGreed?.classification
                ?: fallbackFearGreed?.classification,
            calculatedAtEpochMillis = now,
            latestPrice = latestPrice,
        )
        return runtime.copy(
            market = market.copy(
                latestPrice = latestPrice,
                dailyCandles = updatedDaily,
                score = result,
                topScore = topScore,
            ),
            lastScoredPrice = latestPrice,
            lastScoredAtMillis = now,
        )
    }

    private fun List<CandlePoint>.withLatestClose(price: Double): List<CandlePoint> {
        if (isEmpty()) return this
        val lastIndex = lastIndex
        if (this[lastIndex].close == price) return this
        return toMutableList().apply {
            this[lastIndex] = this[lastIndex].copy(close = price)
        }
    }

    /**
     * Read-only research audit (CryptoRadar 2.0 MVP).
     *
     * The AI receives the frozen research snapshot and may only explain it,
     * detect data or logic conflicts and propose hypotheses to research. It can
     * never change predictions, user positions, model weights, thresholds or
     * strategy configuration, and it can never place an order.
     */
    fun requestResearchAudit(
        snapshotJson: String,
        admissionFacts: String = "",
        auditTarget: String = "",
    ) {
        // The request runs in the ViewModel scope so leaving the research tab can
        // never cancel it halfway and leave the audit button stuck on "审计中".
        if (scanSnapshot.value.isResearchAuditing) return
        scanSnapshot.value = scanSnapshot.value.copy(
            isResearchAuditing = true,
            researchAuditText = null,
            researchAuditIsError = false,
        )
        viewModelScope.launch {
            try {
                val settings = settingsRepository.settingsFlow.first()
                when (
                    val result = deepSeekRepository.researchAudit(
                        baseUrl = settings.deepseekBaseUrl,
                        apiKey = settings.deepseekApiKey,
                        model = CHAT_MODEL,
                        discipline = settings.tradingDiscipline,
                        snapshotJson = snapshotJson,
                        admissionFacts = admissionFacts,
                        auditTarget = auditTarget,
                    )
                ) {
                    is DeepSeekCallResult.Success -> {
                        val text = result.audit?.let { audit ->
                            audit.disciplineCheck + "\n\n" + audit.counterEvidence
                        } ?: result.text
                        scanSnapshot.value = scanSnapshot.value.copy(
                            isResearchAuditing = false,
                            researchAuditText = text,
                            researchAuditIsError = false,
                        )
                    }

                    is DeepSeekCallResult.Failure -> {
                        scanSnapshot.value = scanSnapshot.value.copy(
                            isResearchAuditing = false,
                            researchAuditText = result.message,
                            researchAuditIsError = true,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                scanSnapshot.value = scanSnapshot.value.copy(
                    isResearchAuditing = false,
                    researchAuditText = "本地状态读取失败，请重试",
                    researchAuditIsError = true,
                )
            }
        }
    }

    private fun publishRuntimeLocked() {
        val next = runtimeBySymbol.mapValues { it.value.market }
        if (next != marketSnapshot.value) marketSnapshot.value = next
    }

    companion object {
        fun factory(
            settingsRepository: SettingsRepository,
            repository: CryptoRadarRepository,
            deepSeekRepository: DeepSeekRepository,
            webSocketClient: OkxWebSocketClient,
            messages: MessageProvider,
            signalSnapshotRepository: RoomSignalSnapshotRepository,
            accountRepository: AccountRepository,
            accountAnalysisHistoryStore: AccountAnalysisHistoryStore,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return RadarViewModel(
                    settingsRepository = settingsRepository,
                    repository = repository,
                    deepSeekRepository = deepSeekRepository,
                    webSocketClient = webSocketClient,
                    messages = messages,
                    signalSnapshotRepository = signalSnapshotRepository,
                    accountRepository = accountRepository,
                    accountAnalysisHistoryStore = accountAnalysisHistoryStore,
                ) as T
            }
        }
    }
}

private const val ALERT_HISTORY_WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1_000L
private const val FLASH_CRASH_REASONER_WINDOW_MILLIS = 60L * 60L * 1_000L
private const val REASONER_SCORE_THRESHOLD = 80
private const val CHAT_MODEL = "deepseek-chat"
private const val REASONER_MODEL = "deepseek-reasoner"

private fun Double.asAuditValue(): Any = if (isFinite()) this else JSONObject.NULL
