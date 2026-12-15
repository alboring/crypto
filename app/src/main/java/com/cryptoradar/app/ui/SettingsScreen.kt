package com.cryptoradar.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cryptoradar.app.R
import com.cryptoradar.app.data.local.PositionInputValidator
import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarSheet
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val STATUS_MESSAGE_AUTO_CLEAR_MILLIS = 4_000L

/**
 * App 1.5: the settings page is a list of entries, like the system settings.
 *
 * Every row opens a secondary screen that holds the actual controls, so the
 * first level stays a clean map of the app instead of a wall of sliders.
 */
private enum class SettingsSection(val key: String, val title: String) {
    Alerts("alerts", "报警阈值"),
    Scan("scan", "后台巡检"),
    Position("position", "持仓与纪律"),
    History("history", "历史表现"),
    Advanced("advanced", "高级与网络"),
}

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

/** A simple monochrome glyph; the app ships no icon font, so it is drawn. */
@Composable
private fun SettingsRowIcon(icon: RadarIconKind) {
    RadarIcon(kind = icon, tint = RadarEmerald, plate = true, size = 20.dp)
}

@Composable
private fun SettingsChevron() {
    RadarIcon(kind = RadarIconKind.Chevron, tint = RadarTextSecondary, size = 12.dp)
}

@Composable
private fun SettingsRow(
    icon: RadarIconKind,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsRowIcon(icon)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
        }
        Spacer(Modifier.width(10.dp))
        SettingsChevron()
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelLarge,
            color = RadarTextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            border = BorderStroke(1.dp, RadarOutline),
            colors = CardDefaults.cardColors(containerColor = RadarCard),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column { content() }
        }
    }
}

@Composable
private fun SettingsSubScreenHeader(title: String, onBack: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onBack()
            }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(RadarOutline.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            RadarIcon(kind = RadarIconKind.Back, tint = RadarTextPrimary, size = 16.dp)
        }
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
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
    /** App 1.4/2.2: local budget, total position and per-asset positions. */
    onSavePositionBudget: (Double?, Double?) -> Unit = { _, _ -> },
    onSaveLocalPositions: (Double?, Double?, Map<String, Double>) -> Unit = { _, _, _ -> },
    onAllowOverBudgetChange: (Boolean) -> Unit = {},
    /** App 2.1: S1+ volatility ceiling and local cost-estimate settings. */
    onS1TargetVolChange: (Double) -> Unit = {},
    onExecutionCostChange: (OkxAccountRegion, ExecutionFillMode) -> Unit = { _, _ -> },
    onSaveNetwork: (String, String) -> Unit,
    onResetNetwork: () -> Unit,
    onSaveDeepSeek: (String, String, String) -> Unit,
    onRunTestAlert: () -> Unit,
    testStatusMessage: String?,
    testStatusIsError: Boolean,
    onTestStatusShown: () -> Unit,
    /** App 2.2: local bounded risk audit export. */
    onExportRiskAudit: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val settings = uiState.settings
    var sectionKey by rememberSaveable { mutableStateOf("") }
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
    var assetInputs by rememberSaveable {
        mutableStateOf<Map<String, String>>(emptyMap())
    }
    var holdRiskStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var budgetStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var disciplineStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var disciplineStatusIsError by rememberSaveable { mutableStateOf(false) }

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
    LaunchedEffect(settings.assetPositionUsdt, settings.monitoredSymbols) {
        assetInputs = settings.monitoredSymbols.associateWith { symbol ->
            settings.assetPositionUsdt[symbol]?.let {
                String.format(java.util.Locale.US, "%.2f", it)
            } ?: ""
        }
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
    val section = SettingsSection.entries.firstOrNull { it.key == sectionKey }
    // System back on a settings sub-screen returns to the entry list instead of
    // finishing the activity; the on-screen header back already does the same.
    BackHandler(enabled = section != null) { sectionKey = "" }

    if (section == null) {
        // ---- level 1: a map of the app, every row opens a secondary screen ----
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            item {
                SettingsGroup(title = stringResource(R.string.settings_group_alerts)) {
                    SettingsRow(
                        icon = RadarIconKind.Alarms,
                        title = SettingsSection.Alerts.title,
                        subtitle = stringResource(R.string.settings_sub_alerts),
                        onClick = { sectionKey = SettingsSection.Alerts.key },
                    )
                    SettingsRow(
                        icon = RadarIconKind.Scan,
                        title = SettingsSection.Scan.title,
                        subtitle = stringResource(R.string.settings_sub_scan),
                        onClick = { sectionKey = SettingsSection.Scan.key },
                    )
                }
            }
            item {
                SettingsGroup(title = stringResource(R.string.settings_group_position)) {
                    SettingsRow(
                        icon = RadarIconKind.Position,
                        title = SettingsSection.Position.title,
                        subtitle = stringResource(R.string.settings_sub_position),
                        onClick = { sectionKey = SettingsSection.Position.key },
                    )
                }
            }
            item {
                SettingsGroup(title = stringResource(R.string.settings_group_data)) {
                    SettingsRow(
                        icon = RadarIconKind.History,
                        title = SettingsSection.History.title,
                        subtitle = stringResource(R.string.settings_sub_history),
                        onClick = { sectionKey = SettingsSection.History.key },
                    )
                    SettingsRow(
                        icon = RadarIconKind.Advanced,
                        title = SettingsSection.Advanced.title,
                        subtitle = stringResource(R.string.settings_sub_advanced),
                        onClick = { sectionKey = SettingsSection.Advanced.key },
                    )
                }
            }
        }
        return
    }

    // ---- level 2: the actual controls of one section ----
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SettingsSubScreenHeader(title = section.title) { sectionKey = "" }
        when (section) {
            SettingsSection.Alerts -> {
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
            SettingsSection.Scan -> {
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
            SettingsSection.Position -> {
                val budgetSaved = stringResource(R.string.settings_position_saved)
                val budgetCleared = stringResource(R.string.settings_position_cleared)
                SettingsCard(title = stringResource(R.string.settings_position_budget_title)) {
                    Text(
                        stringResource(R.string.settings_position_budget_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Text(
                        "数据来源：用户本地录入，未连接交易所账户。最后修改：" +
                            (settings.localPositionUpdatedAtMillis?.let {
                                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                                    .format(java.util.Date(it))
                            } ?: "尚未保存"),
                        style = MaterialTheme.typography.labelSmall,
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
                    Text(
                        "逐资产当前持仓（USDT，可选 · 仅本地；填写后启用逐币再平衡参考）",
                        style = MaterialTheme.typography.labelMedium,
                        color = RadarTextSecondary,
                    )
                    uiState.settings.monitoredSymbols.forEach { symbol ->
                        OutlinedTextField(
                            value = assetInputs[symbol].orEmpty(),
                            onValueChange = { value ->
                                assetInputs = assetInputs + (symbol to value.take(14))
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("$symbol 当前持仓（USDT）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = settings.allowOverBudgetPosition,
                            onClick = { onAllowOverBudgetChange(!settings.allowOverBudgetPosition) },
                            label = { Text("允许超预算持仓") },
                        )
                        Text(
                            "默认拒绝 持仓 > 总预算",
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarTextSecondary,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = {
                                val validation = PositionInputValidator.validate(
                                    budgetRaw = budgetInput,
                                    positionRaw = amountInput,
                                    assetRawBySymbol = assetInputs,
                                    allowOverBudget = settings.allowOverBudgetPosition,
                                )
                                if (!validation.ok) {
                                    budgetStatus = "输入错误：" + validation.message
                                    return@Button
                                }
                                onSaveLocalPositions(
                                    validation.totalBudgetUsdt,
                                    validation.positionUsdt,
                                    validation.assetPositionsUsdt,
                                )
                                budgetStatus = budgetSaved
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.settings_position_save)) }
                        OutlinedButton(
                            onClick = {
                                val validation = PositionInputValidator.validate(
                                    budgetRaw = "",
                                    positionRaw = "",
                                    assetRawBySymbol = emptyMap(),
                                    allowOverBudget = settings.allowOverBudgetPosition,
                                )
                                if (validation.ok) {
                                    budgetInput = ""
                                    amountInput = ""
                                    assetInputs = emptyMap()
                                    onSaveLocalPositions(null, null, emptyMap())
                                    budgetStatus = budgetCleared
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.settings_position_clear)) }
                    }
                    budgetStatus?.let { StatusText(it, false) }
                }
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
                            val pct = PositionInputValidator.parseNonNegativeAmount(positionInput, "当前仓位")
                            val cost = PositionInputValidator.parsePositiveCost(costInput)
                            val pctOver = pct.value != null && pct.value!! > 100.0
                            when {
                                !pct.ok -> holdRiskStatus = "输入错误：" + pct.error
                                pctOver -> holdRiskStatus = "输入错误：当前仓位不能超过 100%"
                                !cost.ok -> holdRiskStatus = "输入错误：" + cost.error
                                else -> {
                                    onHoldRiskChange(pct.value, cost.value)
                                    holdRiskStatus = holdRiskSaved
                                }
                            }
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
                val s1CostSaved = stringResource(R.string.settings_s1_cost_saved)
                SettingsCard(title = stringResource(R.string.settings_s1_cost_title)) {
                    Text(
                        stringResource(R.string.settings_s1_cost_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Text(
                        stringResource(
                            R.string.settings_s1_target_vol_label,
                        ) + "：" + "${(uiState.settings.s1TargetVolCeiling * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = RadarTextSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        CryptoRadarSettings.S1_TARGET_VOL_OPTIONS.forEach { option ->
                            FilterChip(
                                selected = kotlin.math.abs(uiState.settings.s1TargetVolCeiling - option) < 1e-6,
                                onClick = { onS1TargetVolChange(option) },
                                label = { Text("${(option * 100).roundToInt()}%") },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.settings_exec_fill_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = RadarTextSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ExecutionFillMode.entries.forEach { mode ->
                            FilterChip(
                                selected = uiState.settings.executionFillMode == mode,
                                onClick = {
                                    onExecutionCostChange(uiState.settings.okxAccountRegion, mode)
                                },
                                label = { Text(mode.label) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    Text(
                        stringResource(R.string.settings_exec_region_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = RadarTextSecondary,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OkxAccountRegion.entries.forEach { region ->
                            FilterChip(
                                selected = uiState.settings.okxAccountRegion == region,
                                onClick = {
                                    onExecutionCostChange(region, uiState.settings.executionFillMode)
                                },
                                label = { Text(region.label, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }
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
            SettingsSection.History -> {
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
                        "抄底以价格上涨计胜，逃顶以价格下跌计胜；仅统计已完成回填的信号。" +
                            "这是价格方向命中率，不是策略收益率，未扣交易成本，也不是真实成交回放。",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                    val winRateDisclosure = listOf(
                        "7 日" to history.sevenDay,
                        "30 日" to history.thirtyDay,
                    ).joinToString("；") { (label, h) ->
                        val ci = if (h.winRateCiLow != null && h.winRateCiHigh != null) {
                            String.format(
                                java.util.Locale.US, "（Wilson 95%%: %.1f%%–%.1f%%）",
                                h.winRateCiLow, h.winRateCiHigh,
                            )
                        } else ""
                        "$label 已完成 ${h.resolvedCount} · 待到期 ${h.pendingCount} · 已放弃 ${h.abandonedCount}$ci"
                    }
                    Text(
                        "样本口径：高分信号共 ${history.highScoreCount}；告警快照 总数 ${history.totalAlertSnapshots}" +
                            "（待到期 ${history.pendingSnapshots} / 已完成 ${history.completedSnapshots}" +
                            " / 已放弃 ${history.abandonedSnapshots} / 回填失败重试中 ${history.snapshotsWithBackfillFailure}）。" +
                            winRateDisclosure + "。价格数据源：OKX 公共 history-candles 1Dutc；不计交易成本。",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                }
                SettingsCard(title = "本地风险审计记录（App 2.2）") {
                    Text(
                        "记录趋势切换、绑定原因、3σ 刹车、数据质量、研究快照无效与本地持仓/成本参数变更；" +
                            "最近 ${uiState.riskAuditEvents.size} 条，最多保留 2000 条。导出不含 API Key、纪律原文或账户信息。",
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    uiState.riskAuditEvents.take(5).forEach { event ->
                        val time = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA)
                            .format(java.util.Date(event.createdAt))
                        Text(
                            text = "$time · ${event.symbol.ifBlank { "组合" }} · ${event.eventType}",
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarTextSecondary,
                        )
                    }
                    if (onExportRiskAudit != null) {
                        Button(onClick = onExportRiskAudit, modifier = Modifier.fillMaxWidth()) {
                            Text("导出风险审计 JSON / CSV")
                        }
                    }
                }
            }
            SettingsSection.Advanced -> {
                NetworkSettingsCard(
                    settings = uiState.settings,
                    onSaveNetwork = onSaveNetwork,
                    onResetNetwork = onResetNetwork,
                )
                DeepSeekSettingsCard(
                    settings = uiState.settings,
                    onSave = onSaveDeepSeek,
                )
            }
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
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.btn_save_deepseek)) }
        settingsMessage?.let { StatusText(it, settingsIsError) }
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
