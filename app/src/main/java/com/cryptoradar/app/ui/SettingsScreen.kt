package com.cryptoradar.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.R
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarSheet
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val STATUS_MESSAGE_AUTO_CLEAR_MILLIS = 4_000L

/**
 * App 1.4: the settings page used to be one long scroll with every knob on
 * it. It is now split into modules, so each screen shows one topic:
 * alerts & scanning, position & discipline, and the read-only history.
 * The network / AI endpoints stay in the advanced sheet.
 */
private enum class SettingsCategory { Alerts, Position, History }

@Composable
private fun HistoryMetricColumn(
    title: String,
    resolvedCount: Int,
    winRate: Double?,
    ratio: Double?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text("胜率 ${winRate?.let { "%.1f%%".format(Locale.US, it) } ?: "—"}", style = MaterialTheme.typography.bodySmall)
        Text("平均盈亏比 ${ratio?.let { if (it.isInfinite()) "∞" else "%.2f".format(Locale.US, it) } ?: "—"}", style = MaterialTheme.typography.bodySmall)
        Text("已复盘 $resolvedCount 条", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun SettingsScreen(
    uiState: RadarUiState,
    notificationsEnabled: Boolean,
    onAlertThresholdChange: (Int) -> Unit,
    onTopAlertThresholdChange: (Int) -> Unit,
    onFlashCrashThresholdChange: (Double) -> Unit,
    onBackgroundScanIntervalChange: (Int) -> Unit,
    onTradingDisciplineChange: (String) -> Unit,
    onHoldRiskChange: (Double?, Double?) -> Unit,
    /** App 1.4: the local budget / position amount moved here from the coin card. */
    onSavePositionBudget: (Double?, Double?) -> Unit = { _, _ -> },
    onSaveNetwork: (String, String) -> Unit,
    onResetNetwork: () -> Unit,
    onSaveDeepSeek: (String, String, String) -> Unit,
    onTestDeepSeekConnection: (String, String, String) -> Unit,
    deepSeekTestMessage: String?,
    deepSeekTestIsError: Boolean,
    isDeepSeekTesting: Boolean,
    onDeepSeekTestStatusShown: () -> Unit,
    onRunTestAlert: () -> Unit,
    testStatusMessage: String?,
    testStatusIsError: Boolean,
    onTestStatusShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings = uiState.settings
    var category by rememberSaveable { mutableStateOf(SettingsCategory.Alerts) }
    var bottomThreshold by rememberSaveable { mutableFloatStateOf(settings.alertScoreThreshold.toFloat()) }
    var topThreshold by rememberSaveable { mutableFloatStateOf(settings.topAlertThreshold.toFloat()) }
    var flashThreshold by rememberSaveable { mutableFloatStateOf(settings.flashCrashThresholdPercent.toFloat()) }
    var scanInterval by rememberSaveable { mutableFloatStateOf(settings.backgroundScanIntervalMinutes.toFloat()) }
    var discipline by rememberSaveable { mutableStateOf(settings.tradingDiscipline) }
    var positionInput by rememberSaveable {
        mutableStateOf(settings.positionPercent?.let { it.toString() } ?: "")
    }
    var costInput by rememberSaveable {
        mutableStateOf(settings.averageCostUsdt?.let { it.toString() } ?: "")
    }
    var budgetInput by rememberSaveable {
        mutableStateOf(settings.totalBudgetUsdt?.let { it.toString() } ?: "")
    }
    var amountInput by rememberSaveable {
        mutableStateOf(settings.positionUsdt?.let { it.toString() } ?: "")
    }
    var holdRiskStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var budgetStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var disciplineStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var disciplineStatusIsError by rememberSaveable { mutableStateOf(false) }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(settings.alertScoreThreshold) { bottomThreshold = settings.alertScoreThreshold.toFloat() }
    LaunchedEffect(settings.topAlertThreshold) { topThreshold = settings.topAlertThreshold.toFloat() }
    LaunchedEffect(settings.flashCrashThresholdPercent) {
        flashThreshold = settings.flashCrashThresholdPercent.toFloat()
    }
    LaunchedEffect(settings.backgroundScanIntervalMinutes) {
        scanInterval = settings.backgroundScanIntervalMinutes.toFloat()
    }
    LaunchedEffect(settings.tradingDiscipline) { discipline = settings.tradingDiscipline }
    LaunchedEffect(settings.totalBudgetUsdt) {
        budgetInput = settings.totalBudgetUsdt?.let { it.toString() } ?: ""
    }
    LaunchedEffect(settings.positionUsdt) {
        amountInput = settings.positionUsdt?.let { it.toString() } ?: ""
    }
    LaunchedEffect(disciplineStatus) {
        if (disciplineStatus != null) {
            delay(STATUS_MESSAGE_AUTO_CLEAR_MILLIS)
            disciplineStatus = null
        }
    }
    LaunchedEffect(testStatusMessage) {
        if (testStatusMessage != null) {
            delay(STATUS_MESSAGE_AUTO_CLEAR_MILLIS)
            onTestStatusShown()
        }
    }
    LaunchedEffect(deepSeekTestMessage) {
        if (deepSeekTestMessage != null) {
            delay(STATUS_MESSAGE_AUTO_CLEAR_MILLIS)
            onDeepSeekTestStatusShown()
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    stringResource(R.string.settings_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = RadarTextSecondary,
                )
            }
        }
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsCategory.entries.forEach { entry ->
                    FilterChip(
                        selected = category == entry,
                        onClick = { category = entry },
                        label = {
                            Text(
                                text = stringResource(
                                    when (entry) {
                                        SettingsCategory.Alerts -> R.string.settings_category_alerts
                                        SettingsCategory.Position -> R.string.settings_category_position
                                        SettingsCategory.History -> R.string.settings_category_history
                                    },
                                ),
                            )
                        },
                    )
                }
            }
        }
        if (category == SettingsCategory.Alerts) {
            item {
                SettingsCard(title = stringResource(R.string.card_alert_threshold)) {
                    ThresholdHeader(
                        label = stringResource(R.string.alert_threshold_label),
                        value = stringResource(R.string.alert_threshold_value, bottomThreshold.roundToInt()),
                    )
                    SettingsHapticSlider(
                        value = bottomThreshold,
                        valueRange = CryptoRadarSettings.MIN_ALERT_SCORE_THRESHOLD.toFloat()..
                            CryptoRadarSettings.MAX_ALERT_SCORE_THRESHOLD.toFloat(),
                        steps = 44,
                        onValueChange = { bottomThreshold = it },
                        onValueChangeFinished = { onAlertThresholdChange(bottomThreshold.roundToInt()) },
                    )
                    RangeLabels(
                        stringResource(R.string.alert_threshold_value, CryptoRadarSettings.MIN_ALERT_SCORE_THRESHOLD),
                        stringResource(R.string.alert_threshold_value, CryptoRadarSettings.MAX_ALERT_SCORE_THRESHOLD),
                    )
                }
            }
            item {
                SettingsCard(title = stringResource(R.string.card_top_alert_threshold)) {
                    ThresholdHeader(
                        label = stringResource(R.string.top_alert_threshold_label),
                        value = stringResource(R.string.alert_threshold_value, topThreshold.roundToInt()),
                    )
                    SettingsHapticSlider(
                        value = topThreshold,
                        valueRange = CryptoRadarSettings.MIN_TOP_ALERT_THRESHOLD.toFloat()..
                            CryptoRadarSettings.MAX_TOP_ALERT_THRESHOLD.toFloat(),
                        steps = 44,
                        onValueChange = { topThreshold = it },
                        onValueChangeFinished = { onTopAlertThresholdChange(topThreshold.roundToInt()) },
                    )
                    RangeLabels(
                        stringResource(R.string.alert_threshold_value, CryptoRadarSettings.MIN_TOP_ALERT_THRESHOLD),
                        stringResource(R.string.alert_threshold_value, CryptoRadarSettings.MAX_TOP_ALERT_THRESHOLD),
                    )
                }
            }
            item {
                SettingsCard(title = stringResource(R.string.card_flash_threshold)) {
                    ThresholdHeader(
                        label = stringResource(R.string.flash_threshold_label),
                        value = stringResource(
                            R.string.flash_threshold_value,
                            String.format(Locale.US, "%.1f", flashThreshold),
                        ),
                    )
                    SettingsHapticSlider(
                        value = flashThreshold,
                        valueRange = CryptoRadarSettings.MIN_FLASH_CRASH_THRESHOLD_PERCENT.toFloat()..
                            CryptoRadarSettings.MAX_FLASH_CRASH_THRESHOLD_PERCENT.toFloat(),
                        steps = 39,
                        onValueChange = { flashThreshold = (it * 10f).roundToInt() / 10f },
                        onValueChangeFinished = { onFlashCrashThresholdChange(flashThreshold.toDouble()) },
                        tickValue = { (it * 10).roundToInt() },
                    )
                    RangeLabels(
                        stringResource(
                            R.string.flash_threshold_value,
                            String.format(Locale.US, "%.1f", CryptoRadarSettings.MIN_FLASH_CRASH_THRESHOLD_PERCENT),
                        ),
                        stringResource(
                            R.string.flash_threshold_value,
                            String.format(Locale.US, "%.1f", CryptoRadarSettings.MAX_FLASH_CRASH_THRESHOLD_PERCENT),
                        ),
                    )
                }
            }
            item {
                SettingsCard(title = stringResource(R.string.card_scan_interval)) {
                    ThresholdHeader(
                        label = stringResource(R.string.scan_interval_label),
                        value = stringResource(R.string.scan_interval_value, scanInterval.roundToInt()),
                    )
                    SettingsHapticSlider(
                        value = scanInterval,
                        valueRange = CryptoRadarSettings.MIN_BACKGROUND_SCAN_INTERVAL_MINUTES.toFloat()..
                            CryptoRadarSettings.MAX_BACKGROUND_SCAN_INTERVAL_MINUTES.toFloat(),
                        steps = 8,
                        onValueChange = { scanInterval = (it / 5f).roundToInt() * 5f },
                        onValueChangeFinished = { onBackgroundScanIntervalChange(scanInterval.roundToInt()) },
                        tickValue = { (it / 5f).roundToInt() },
                    )
                    RangeLabels(
                        stringResource(R.string.scan_interval_value, CryptoRadarSettings.MIN_BACKGROUND_SCAN_INTERVAL_MINUTES),
                        stringResource(R.string.scan_interval_value, CryptoRadarSettings.MAX_BACKGROUND_SCAN_INTERVAL_MINUTES),
                    )
                }
            }
        }
        if (category == SettingsCategory.Position) {
            item {
                val budgetSaved = stringResource(R.string.settings_position_saved)
                val budgetCleared = stringResource(R.string.settings_position_cleared)
                SettingsCard(title = stringResource(R.string.settings_position_budget_title)) {
                    Text(
                        stringResource(R.string.settings_position_budget_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    OutlinedTextField(
                        value = budgetInput,
                        onValueChange = { budgetInput = it.take(14) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.settings_position_budget_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { amountInput = it.take(14) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.settings_position_amount_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                onSavePositionBudget(
                                    budgetInput.trim().toDoubleOrNull(),
                                    amountInput.trim().toDoubleOrNull(),
                                )
                                budgetStatus = budgetSaved
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.settings_position_save)) }
                        OutlinedButton(
                            onClick = {
                                budgetInput = ""
                                amountInput = ""
                                onSavePositionBudget(null, null)
                                budgetStatus = budgetCleared
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.settings_position_clear)) }
                    }
                    budgetStatus?.let { StatusText(it, false) }
                }
            }
            item {
                val holdRiskSaved = stringResource(R.string.hold_risk_saved)
                val holdRiskCleared = stringResource(R.string.hold_risk_cleared)
                SettingsCard(title = stringResource(R.string.hold_risk_title)) {
                    Text(
                        stringResource(R.string.hold_risk_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    OutlinedTextField(
                        value = positionInput,
                        onValueChange = { positionInput = it.take(12) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.hold_risk_position_label)) },
                    )
                    OutlinedTextField(
                        value = costInput,
                        onValueChange = { costInput = it.take(20) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.hold_risk_cost_label)) },
                    )
                    Button(
                        onClick = {
                            onHoldRiskChange(
                                positionInput.trim().toDoubleOrNull(),
                                costInput.trim().toDoubleOrNull(),
                            )
                            holdRiskStatus = holdRiskSaved
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.hold_risk_save))
                    }
                    TextButton(
                        onClick = {
                            positionInput = ""
                            costInput = ""
                            onHoldRiskChange(null, null)
                            holdRiskStatus = holdRiskCleared
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.hold_risk_clear))
                    }
                    val holdRiskMessage = holdRiskStatus
                    if (holdRiskMessage != null) StatusText(holdRiskMessage, false)
                }
            }
            item {
                val disciplineSaved = stringResource(R.string.discipline_saved)
                SettingsCard(title = stringResource(R.string.card_trading_discipline)) {
                    Text(
                        stringResource(R.string.trading_discipline_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    OutlinedTextField(
                        value = discipline,
                        onValueChange = { discipline = it.take(CryptoRadarSettings.MAX_TRADING_DISCIPLINE_LENGTH) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4,
                        maxLines = 8,
                        label = { Text(stringResource(R.string.trading_discipline_label)) },
                        placeholder = { Text(stringResource(R.string.trading_discipline_placeholder)) },
                        supportingText = {
                            Text("${discipline.length}/${CryptoRadarSettings.MAX_TRADING_DISCIPLINE_LENGTH}")
                        },
                    )
                    Button(
                        onClick = {
                            onTradingDisciplineChange(discipline)
                            disciplineStatusIsError = false
                            disciplineStatus = disciplineSaved
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.btn_save_discipline)) }
                    disciplineStatus?.let { StatusText(it, disciplineStatusIsError) }
                }
            }
        }
        if (category == SettingsCategory.History) {
            item {
                val history = uiState.signalHistorySummary
                SettingsCard(title = "策略历史胜率") {
                    Text("高分信号累计触发：${history.highScoreCount} 次", style = MaterialTheme.typography.bodyMedium)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HistoryMetricColumn(
                            title = "7 日",
                            resolvedCount = history.sevenDay.resolvedCount,
                            winRate = history.sevenDay.winRatePercent,
                            ratio = history.sevenDay.averageWinLossRatio,
                            modifier = Modifier.weight(1f),
                        )
                        HistoryMetricColumn(
                            title = "30 日",
                            resolvedCount = history.thirtyDay.resolvedCount,
                            winRate = history.thirtyDay.winRatePercent,
                            ratio = history.thirtyDay.averageWinLossRatio,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        "抄底以价格上涨计胜，逃顶以价格下跌计胜；仅统计已完成回填的信号。",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                }
            }
        }
        item {
            OutlinedButton(
                onClick = { showAdvanced = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.advanced_network_entry)) }
        }
    }

    if (showAdvanced) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showAdvanced = false },
            sheetState = sheetState,
            containerColor = RadarSheet,
            dragHandle = null,
        ) {
            AdvancedSettingsSheet(
                uiState = uiState,
                notificationsEnabled = notificationsEnabled,
                onSaveNetwork = onSaveNetwork,
                onResetNetwork = onResetNetwork,
                onSaveDeepSeek = onSaveDeepSeek,
                onTestDeepSeekConnection = onTestDeepSeekConnection,
                deepSeekTestMessage = deepSeekTestMessage,
                deepSeekTestIsError = deepSeekTestIsError,
                isDeepSeekTesting = isDeepSeekTesting,
                onRunTestAlert = onRunTestAlert,
                testStatusMessage = testStatusMessage,
                testStatusIsError = testStatusIsError,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun AdvancedSettingsSheet(
    uiState: RadarUiState,
    notificationsEnabled: Boolean,
    onSaveNetwork: (String, String) -> Unit,
    onResetNetwork: () -> Unit,
    onSaveDeepSeek: (String, String, String) -> Unit,
    onTestDeepSeekConnection: (String, String, String) -> Unit,
    deepSeekTestMessage: String?,
    deepSeekTestIsError: Boolean,
    isDeepSeekTesting: Boolean,
    onRunTestAlert: () -> Unit,
    testStatusMessage: String?,
    testStatusIsError: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            stringResource(R.string.advanced_network_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        NetworkSettingsCard(
            settings = uiState.settings,
            onSaveNetwork = onSaveNetwork,
            onResetNetwork = onResetNetwork,
        )
        DeepSeekSettingsCard(
            settings = uiState.settings,
            onSave = onSaveDeepSeek,
            onTest = onTestDeepSeekConnection,
            testMessage = deepSeekTestMessage,
            testIsError = deepSeekTestIsError,
            isTesting = isDeepSeekTesting,
        )
        SettingsCard(title = stringResource(R.string.card_background)) {
            Text(
                stringResource(R.string.background_desc, uiState.settings.backgroundScanIntervalMinutes),
                style = MaterialTheme.typography.bodySmall,
                color = RadarTextSecondary,
            )
            Text(
                stringResource(R.string.research_notice_alerts),
                style = MaterialTheme.typography.labelSmall,
                color = RadarCrash,
            )
            StatusText(
                message = stringResource(
                    if (notificationsEnabled) R.string.notifications_enabled else R.string.notifications_disabled,
                ),
                isError = !notificationsEnabled,
            )
            Button(onClick = onRunTestAlert, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.btn_test_alert))
            }
            testStatusMessage?.let { StatusText(it, testStatusIsError) }
            Text(stringResource(R.string.test_alert_desc), style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        }
    }
}

@Composable
private fun NetworkSettingsCard(
    settings: CryptoRadarSettings,
    onSaveNetwork: (String, String) -> Unit,
    onResetNetwork: () -> Unit,
) {
    var restBaseUrl by rememberSaveable(settings.restBaseUrl) { mutableStateOf(settings.restBaseUrl) }
    var wssBaseUrl by rememberSaveable(settings.wssBaseUrl) { mutableStateOf(settings.wssBaseUrl) }
    var statusMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var statusIsError by rememberSaveable { mutableStateOf(false) }
    val restInvalid = stringResource(R.string.msg_rest_invalid)
    val wssInvalid = stringResource(R.string.msg_wss_invalid)
    val saved = stringResource(R.string.msg_network_saved)
    val reset = stringResource(R.string.msg_network_reset)

    SettingsCard(title = stringResource(R.string.card_network)) {
        OutlinedTextField(
            value = restBaseUrl,
            onValueChange = { restBaseUrl = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.label_rest_url)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            value = wssBaseUrl,
            onValueChange = { wssBaseUrl = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.label_wss_url)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    restBaseUrl = CryptoRadarSettings.DEFAULT_REST_BASE_URL
                    wssBaseUrl = CryptoRadarSettings.DEFAULT_WSS_BASE_URL
                    onResetNetwork()
                    statusIsError = false
                    statusMessage = reset
                },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.btn_reset_network)) }
            Button(
                onClick = {
                    when {
                        !SettingsSanitizer.isValidRestBaseUrl(restBaseUrl) -> {
                            statusIsError = true
                            statusMessage = restInvalid
                        }
                        !SettingsSanitizer.isValidWssBaseUrl(wssBaseUrl) -> {
                            statusIsError = true
                            statusMessage = wssInvalid
                        }
                        else -> {
                            onSaveNetwork(restBaseUrl.trim(), wssBaseUrl.trim())
                            statusIsError = false
                            statusMessage = saved
                        }
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.btn_save_network)) }
        }
        statusMessage?.let { StatusText(it, statusIsError) }
    }
}

@Composable
private fun DeepSeekSettingsCard(
    settings: CryptoRadarSettings,
    onSave: (String, String, String) -> Unit,
    onTest: (String, String, String) -> Unit,
    testMessage: String?,
    testIsError: Boolean,
    isTesting: Boolean,
) {
    var baseUrl by rememberSaveable(settings.deepseekBaseUrl) { mutableStateOf(settings.deepseekBaseUrl) }
    // API credentials stay in memory and are not copied into the Activity saved-state Bundle.
    var apiKey by remember(settings.deepseekApiKey) { mutableStateOf(settings.deepseekApiKey) }
    var model by rememberSaveable(settings.deepseekModel) { mutableStateOf(settings.deepseekModel) }
    var settingsMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsIsError by rememberSaveable { mutableStateOf(false) }
    val urlInvalid = stringResource(R.string.msg_deepseek_url_invalid)
    val saved = stringResource(R.string.msg_deepseek_settings_saved)

    SettingsCard(title = stringResource(R.string.card_deepseek)) {
        Text(stringResource(R.string.deepseek_desc), style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.deepseek_base_url)) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.deepseek_api_key)) },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Text(stringResource(R.string.deepseek_model_label), style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = model == "deepseek-chat",
                onClick = { model = "deepseek-chat" },
                label = { Text(stringResource(R.string.deepseek_model_chat)) },
            )
            FilterChip(
                selected = model == "deepseek-reasoner",
                onClick = { model = "deepseek-reasoner" },
                label = { Text(stringResource(R.string.deepseek_model_reasoner)) },
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    if (!SettingsSanitizer.isValidDeepSeekBaseUrl(baseUrl)) {
                        settingsIsError = true
                        settingsMessage = urlInvalid
                    } else {
                        onSave(baseUrl.trim(), apiKey.trim(), model)
                        settingsIsError = false
                        settingsMessage = saved
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.btn_save_deepseek)) }
            Button(
                onClick = {
                    if (!SettingsSanitizer.isValidDeepSeekBaseUrl(baseUrl)) {
                        settingsIsError = true
                        settingsMessage = urlInvalid
                    } else {
                        settingsMessage = null
                        onTest(baseUrl.trim(), apiKey.trim(), model)
                    }
                },
                enabled = !isTesting,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(if (isTesting) R.string.deepseek_testing else R.string.btn_test_deepseek))
            }
        }
        settingsMessage?.let { StatusText(it, settingsIsError) }
        testMessage?.let { StatusText(it, testIsError) }
    }
}

@Composable
private fun SettingsHapticSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    tickValue: (Float) -> Int = { it.roundToInt() },
) {
    val haptics = LocalHapticFeedback.current
    var lastTick by remember { mutableIntStateOf(tickValue(value)) }
    Slider(
        value = value,
        onValueChange = { newValue ->
            val nextTick = tickValue(newValue)
            if (nextTick != lastTick) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                lastTick = nextTick
            }
            onValueChange(newValue)
        },
        onValueChangeFinished = onValueChangeFinished,
        valueRange = valueRange,
        steps = steps,
    )
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, RadarOutline),
        colors = CardDefaults.cardColors(containerColor = RadarCard),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun ThresholdHeader(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
        Text(value, style = MaterialTheme.typography.titleMedium, color = RadarEmerald)
    }
}

@Composable
private fun RangeLabels(min: String, max: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(min, style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        Text(max, style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
    }
}

@Composable
private fun StatusText(message: String, isError: Boolean) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) RadarCrash else RadarEmerald,
    )
}
