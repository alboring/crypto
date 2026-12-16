package com.cryptoradar.app.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.BuildConfig
import com.cryptoradar.app.data.local.PositionInputValidator
import com.cryptoradar.app.data.local.SettingsSanitizer
import com.cryptoradar.app.domain.model.AccountConnectionState
import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.domain.model.WebSocketConnectionState
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.components.RadarPill
import com.cryptoradar.app.ui.components.RadarSurface
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class S23Section(val title: String) {
    ACCOUNT("交易所账户"),
    AI("AI 分析"),
    RISK("风险偏好"),
    NOTIFY("通知与巡检"),
    DATA("数据与诊断"),
    ABOUT("关于"),
}

/** App 2.3 settings: level-1 is only entries; controls live on second-level pages. */
@Composable
@Suppress("UNUSED_PARAMETER")
fun SettingsScreen23(
    uiState: RadarUiState,
    notificationsEnabled: Boolean,
    onAlertThresholdChange: (Int) -> Unit,
    onTopAlertThresholdChange: (Int) -> Unit,
    onFlashCrashThresholdChange: (Double) -> Unit,
    onBackgroundScanIntervalChange: (Int) -> Unit,
    onTradingDisciplineChange: (String) -> Unit,
    onSaveLocalPositions: (Double?, Double?, Map<String, Double>) -> Unit,
    onAllowOverBudgetChange: (Boolean) -> Unit,
    onS1TargetVolChange: (Double) -> Unit,
    onExecutionCostChange: (OkxAccountRegion, ExecutionFillMode) -> Unit,
    onSaveNetwork: (String, String) -> Unit,
    onResetNetwork: () -> Unit,
    onSaveDeepSeek: (String, String, String) -> Unit,
    onRunTestAlert: () -> Unit,
    testStatusMessage: String?,
    testStatusIsError: Boolean,
    onTestStatusShown: () -> Unit,
    onExportRiskAudit: (() -> Unit)? = null,
    onExportSnapshots: (() -> Unit)? = null,
    onOpenResearch: () -> Unit = {},
    onConnectAccount: (String, String, String, String, (String?) -> Unit) -> Unit = { _, _, _, _, _ -> },
    onDisconnectAccount: () -> Unit = {},
    onRefreshAccount: () -> Unit = {},
    onAccountAiConsentChange: (Boolean) -> Unit = {},
    initialSection: String? = null,
    onInitialSectionHandled: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val settings = uiState.settings
    var section by rememberSaveable { mutableStateOf<S23Section?>(null) }
    LaunchedEffect(initialSection) {
        val target = initialSection?.let { key -> S23Section.entries.firstOrNull { it.name == key } }
        if (target != null) {
            section = target
            onInitialSectionHandled()
        }
    }
    BackHandler(enabled = section != null) { section = null }
    val current = section
    if (current == null) {
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Text("设置", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
            item {
                S23Entry("交易所账户", accountSubtitle(uiState)) { section = S23Section.ACCOUNT }
            }
            item {
                S23Entry(
                    "AI 分析",
                    (if (settings.deepseekApiKey.isNotBlank()) "服务已配置" else "服务未配置") +
                        " · 账户分析授权${if (settings.accountAiConsent) "已开启" else "关闭"}",
                ) { section = S23Section.AI }
            }
            item {
                S23Entry(
                    "风险偏好",
                    "波动率上限 ${(settings.s1TargetVolCeiling * 100).toInt()}% · 预算与交易纪律",
                ) { section = S23Section.RISK }
            }
            item {
                S23Entry(
                    "通知与巡检",
                    "报警阈值 ${settings.alertScoreThreshold}/${settings.topAlertThreshold} · 后台 ${settings.backgroundScanIntervalMinutes} 分钟",
                ) { section = S23Section.NOTIFY }
            }
            item {
                S23Entry("数据与诊断", "连接诊断 · 数据质量 · 历史 · 导出 · 研究") { section = S23Section.DATA }
            }
            item { S23Entry("关于", "版本 ${BuildConfig.VERSION_NAME} 与隐私说明") { section = S23Section.ABOUT } }
        }
        return
    }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { section = null }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(34.dp).background(RadarOutline.copy(alpha = 0.35f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { RadarIcon(kind = RadarIconKind.Back, tint = RadarTextPrimary, size = 16.dp) }
            Spacer(Modifier.width(10.dp))
            Text(current.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        }
        when (current) {
            S23Section.ACCOUNT -> AccountSection(uiState, onConnectAccount, onDisconnectAccount, onRefreshAccount)
            S23Section.AI -> AiSection(uiState, onSaveDeepSeek, onAccountAiConsentChange)
            S23Section.RISK -> RiskSection(
                uiState = uiState,
                onSaveLocalPositions = onSaveLocalPositions,
                onAllowOverBudgetChange = onAllowOverBudgetChange,
                onS1TargetVolChange = onS1TargetVolChange,
                onTradingDisciplineChange = onTradingDisciplineChange,
                onExecutionCostChange = onExecutionCostChange,
            )
            S23Section.NOTIFY -> NotifySection(
                uiState = uiState,
                notificationsEnabled = notificationsEnabled,
                onAlertThresholdChange = onAlertThresholdChange,
                onTopAlertThresholdChange = onTopAlertThresholdChange,
                onFlashCrashThresholdChange = onFlashCrashThresholdChange,
                onBackgroundScanIntervalChange = onBackgroundScanIntervalChange,
                onRunTestAlert = onRunTestAlert,
                testStatusMessage = testStatusMessage,
                testStatusIsError = testStatusIsError,
                onTestStatusShown = onTestStatusShown,
            )
            S23Section.DATA -> DataSection(
                uiState = uiState,
                onExportRiskAudit = onExportRiskAudit,
                onExportSnapshots = onExportSnapshots,
                onOpenResearch = onOpenResearch,
                onSaveNetwork = onSaveNetwork,
                onResetNetwork = onResetNetwork,
            )
            S23Section.ABOUT -> AboutSection()
        }
        Spacer(Modifier.size(24.dp))
    }
}

private fun accountSubtitle(uiState: RadarUiState): String = when {
    // AUTH_ERROR keeps the encrypted credentials on disk but blocks auto-retry, so it
    // must win over the generic "has credentials" branch.
    uiState.accountConnectionState == AccountConnectionState.AUTH_ERROR -> "认证或权限错误 · 需重新连接"
    uiState.accountHasCredentials ->
        "OKX 只读 · ${uiState.accountAlias.ifBlank { "账户" }} · ${uiState.accountFreshness.label}"
    else -> "未连接 · 本地输入模式"
}

@Composable
private fun S23Entry(title: String, subtitle: String, onClick: () -> Unit) {
    RadarSurface(modifier = Modifier.clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = RadarTextPrimary)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
            }
            RadarIcon(kind = RadarIconKind.Chevron, tint = RadarTextSecondary, size = 14.dp)
        }
    }
}

@Composable
private fun S23Card(title: String? = null, content: @Composable () -> Unit) {
    RadarSurface {
        if (title != null) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = RadarTextPrimary)
        }
        content()
    }
}

@Composable
private fun S23Status(message: String, isError: Boolean) {
    Text(
        message,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) RadarCrash else RadarEmerald,
    )
}

@Composable
private fun AccountSection(
    uiState: RadarUiState,
    onConnectAccount: (String, String, String, String, (String?) -> Unit) -> Unit,
    onDisconnectAccount: () -> Unit,
    onRefreshAccount: () -> Unit,
) {
    val connected = uiState.accountHasCredentials
    val authBlocked = uiState.accountConnectionState == AccountConnectionState.AUTH_ERROR
    if (connected) {
        S23Card("OKX 只读账户") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    uiState.accountAlias.ifBlank { "OKX 账户" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                RadarPill(
                    text = uiState.accountConnectionState.label,
                    tone = when (uiState.accountConnectionState) {
                        AccountConnectionState.CONNECTED_LIVE -> RadarEmerald
                        AccountConnectionState.AUTH_ERROR -> RadarCrash
                        else -> RadarAmber
                    },
                )
            }
            Text(
                "同步时间 " + fmtMillis(uiState.accountLastSuccessAtMillis) +
                    " · 新鲜度 ${uiState.accountFreshness.label}",
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
            uiState.accountError?.let { Text("同步错误：$it", style = MaterialTheme.typography.labelSmall, color = RadarCrash) }
            if (authBlocked) {
                Text(
                    "认证或权限已失效，自动同步已停止：请先「断开并删除凭据」，再重新连接仅勾选「读取」的 Key。",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarAmber,
                )
            }
            Text(
                "持仓数据仅用于本机组合风险计算；凭据经系统 Keystore 加密，不进入日志、导出或 AI。",
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onRefreshAccount,
                    modifier = Modifier.weight(1f),
                    enabled = !uiState.accountRefreshing && !authBlocked,
                ) {
                    Text(
                        when {
                            authBlocked -> "需重新连接"
                            uiState.accountRefreshing -> "同步中…"
                            else -> "立即同步"
                        },
                    )
                }
                OutlinedButton(onClick = onDisconnectAccount, modifier = Modifier.weight(1f)) { Text("断开并删除凭据") }
            }
        }
        return
    }
    S23Card("连接 OKX 只读账户") {
        Text(
            "只有一把 Key：同一把只读 API Key 的三项凭据，不是三把 Key。",
            style = MaterialTheme.typography.bodySmall,
            color = RadarTextPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            "API Key 是标识，Secret Key 用于请求签名，Passphrase 是创建时自设的口令；三项都在 OKX 创建 Key 时一次性给出，凭据仅存本机密文。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        Text(
            "旧 Key 若只保留了 API Key：OKX 无法再查看 Secret Key / Passphrase，需要重新创建一把仅勾选「读取」的 Key（禁止交易、提现）。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarAmber,
        )
        uiState.accountConnectionState.takeIf {
            it == AccountConnectionState.AUTH_ERROR || it == AccountConnectionState.DISCONNECTED
        }?.let { state ->
            Text(
                "上次状态：${state.label}" + (uiState.accountError?.let { " · $it" } ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = RadarCrash,
            )
        }
        // Secrets stay in memory only (never in the saved-state Bundle).
        var apiKey by remember { mutableStateOf("") }
        var secretKey by remember { mutableStateOf("") }
        var passphrase by remember { mutableStateOf("") }
        // The account type is rendered by the surrounding UI; a blank alias avoids
        // "OKX 账户 · OKX 账户" duplication. No UID/alias is needed for the read-only API.
        val alias = ""
        var status by remember { mutableStateOf<String?>(null) }
        var statusError by remember { mutableStateOf(false) }
        var connecting by remember { mutableStateOf(false) }
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it.take(128) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("API Key（标识）") },
        )
        OutlinedTextField(
            value = secretKey,
            onValueChange = { secretKey = it.take(128) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Secret Key（同一把 Key）") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        OutlinedTextField(
            value = passphrase,
            onValueChange = { passphrase = it.take(128) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Passphrase（创建时自设口令）") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Button(
            onClick = {
                connecting = true
                status = null
                onConnectAccount(apiKey, secretKey, passphrase, alias) { error ->
                    connecting = false
                    statusError = error != null
                    status = error ?: "连接成功：已通过只读权限校验"
                    if (error == null) {
                        apiKey = ""
                        secretKey = ""
                        passphrase = ""
                    }
                }
            },
            enabled = !connecting && apiKey.isNotBlank() && secretKey.isNotBlank() && passphrase.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (connecting) "验证只读权限中…" else "验证并连接") }
        val missingParts = buildList {
            if (secretKey.isBlank()) add("Secret Key")
            if (passphrase.isBlank()) add("Passphrase")
        }
        if (apiKey.isNotBlank() && (missingParts.isNotEmpty() || secretKey.isNotBlank() || passphrase.isNotBlank())) {
            if (missingParts.isNotEmpty()) {
                Text(
                    "还需同一把 Key 的：" + missingParts.joinToString("、"),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarAmber,
                )
            }
        }
        status?.let { S23Status(it, statusError) }
        Text(
            "只读校验：仅允许 GET 白名单接口，客户端不含下单、撤单、转账、提现或修改账户功能。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
    }
}

@Composable
private fun AiSection(
    uiState: RadarUiState,
    onSaveDeepSeek: (String, String, String) -> Unit,
    onAccountAiConsentChange: (Boolean) -> Unit,
) {
    val settings = uiState.settings
    var baseUrl by rememberSaveable(settings.deepseekBaseUrl) { mutableStateOf(settings.deepseekBaseUrl) }
    var apiKey by remember(settings.deepseekApiKey) { mutableStateOf(settings.deepseekApiKey) }
    var model by rememberSaveable(settings.deepseekModel) { mutableStateOf(settings.deepseekModel) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageError by remember { mutableStateOf(false) }
    var showConsentDialog by remember { mutableStateOf(false) }
    S23Card("AI 服务") {
        Text("可选直连 DeepSeek；API Key 为空时不会发起任何请求。", style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
        OutlinedTextField(
            value = baseUrl,
            onValueChange = { baseUrl = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Base URL") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("API Key") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = model == "deepseek-chat", onClick = { model = "deepseek-chat" }, label = { Text("deepseek-chat") })
            FilterChip(selected = model == "deepseek-reasoner", onClick = { model = "deepseek-reasoner" }, label = { Text("deepseek-reasoner") })
        }
        OutlinedButton(
            onClick = {
                if (!SettingsSanitizer.isValidDeepSeekBaseUrl(baseUrl)) {
                    messageError = true
                    message = "Base URL 无效，请使用 HTTPS 地址"
                } else {
                    onSaveDeepSeek(baseUrl.trim(), apiKey.trim(), model)
                    messageError = false
                    message = "AI 服务设置已保存"
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存 AI 服务设置") }
        message?.let { S23Status(it, messageError) }
    }
    S23Card("账户分析授权") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (settings.accountAiConsent) "已开启" else "未开启（默认）",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "开启后仍需你在总览点击「分析组合」并确认发送摘要；后台告警不会上传账户快照。",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
            }
            FilterChip(
                selected = settings.accountAiConsent,
                onClick = {
                    if (settings.accountAiConsent) onAccountAiConsentChange(false) else showConsentDialog = true
                },
                label = { Text(if (settings.accountAiConsent) "关闭授权" else "开启授权") },
            )
        }
        Text(
            "发送内容仅限：币种、数量、估值金额/权重、参考权重、风险动作、数据时间。" +
                "不发送 API Key、Secret、Passphrase、账户 UID 或订单 ID。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
    }
    if (showConsentDialog) {
        AlertDialog(
            onDismissRequest = { showConsentDialog = false },
            title = { Text("账户分析授权") },
            text = {
                Text(
                    "开启后，当你主动点击「分析组合」并确认发送摘要时，币种、估值金额/权重、风险动作与数据时间会发送给你配置的 AI 服务商。不会发送交易所凭据、账户 UID 或订单号；AI 不会修改模型或执行交易。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showConsentDialog = false
                    onAccountAiConsentChange(true)
                }) { Text("同意并开启") }
            },
            dismissButton = { TextButton(onClick = { showConsentDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun RiskSection(
    uiState: RadarUiState,
    onSaveLocalPositions: (Double?, Double?, Map<String, Double>) -> Unit,
    onAllowOverBudgetChange: (Boolean) -> Unit,
    onS1TargetVolChange: (Double) -> Unit,
    onTradingDisciplineChange: (String) -> Unit,
    onExecutionCostChange: (OkxAccountRegion, ExecutionFillMode) -> Unit,
) {
    val settings = uiState.settings
    S23Card("S1+ 波动率上限") {
        Text(
            "只压不扩的参考上限，不是杠杆目标；仅用于已持仓资产的控仓参考。",
            style = MaterialTheme.typography.bodySmall,
            color = RadarTextSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            com.cryptoradar.app.data.local.CryptoRadarSettings.S1_TARGET_VOL_OPTIONS.forEach { option ->
                FilterChip(
                    selected = kotlin.math.abs(settings.s1TargetVolCeiling - option) < 1e-6,
                    onClick = { onS1TargetVolChange(option) },
                    label = { Text("${(option * 100).toInt()}%") },
                )
            }
        }
    }
    var budgetInput by rememberSaveable(settings.totalBudgetUsdt) {
        mutableStateOf(settings.totalBudgetUsdt?.toString() ?: "")
    }
    var amountInput by rememberSaveable(settings.positionUsdt) {
        mutableStateOf(settings.positionUsdt?.toString() ?: "")
    }
    var assetInputs by remember(settings.assetPositionUsdt, settings.monitoredSymbols) {
        mutableStateOf(
            settings.monitoredSymbols.associateWith { symbol ->
                settings.assetPositionUsdt[symbol]?.let { String.format(Locale.US, "%.2f", it) } ?: ""
            },
        )
    }
    var budgetStatus by remember { mutableStateOf<String?>(null) }
    S23Card("本地预算与持仓（未连接时临时使用）") {
        Text(
            "连接交易所后账户余额是持仓唯一真值，本地输入保留但不参与计算。来源：本地输入，不查询账户。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        OutlinedTextField(
            value = budgetInput,
            onValueChange = { budgetInput = it.take(14) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("总预算（USDT）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        OutlinedTextField(
            value = amountInput,
            onValueChange = { amountInput = it.take(14) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("当前持仓金额（USDT）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        settings.monitoredSymbols.forEach { symbol ->
            OutlinedTextField(
                value = assetInputs[symbol].orEmpty(),
                onValueChange = { value -> assetInputs = assetInputs + (symbol to value.take(14)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("$symbol 当前持仓（USDT，可选）") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FilterChip(
                selected = settings.allowOverBudgetPosition,
                onClick = { onAllowOverBudgetChange(!settings.allowOverBudgetPosition) },
                label = { Text("允许超预算持仓") },
            )
            Spacer(Modifier.width(8.dp))
            Text("默认拒绝持仓超过总预算", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    } else {
                        onSaveLocalPositions(
                            validation.totalBudgetUsdt,
                            validation.positionUsdt,
                            validation.assetPositionsUsdt,
                        )
                        budgetStatus = "已保存本地持仓"
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("保存") }
            OutlinedButton(
                onClick = {
                    budgetInput = ""
                    amountInput = ""
                    assetInputs = emptyMap()
                    onSaveLocalPositions(null, null, emptyMap())
                    budgetStatus = "已清空本地持仓"
                },
                modifier = Modifier.weight(1f),
            ) { Text("清空") }
        }
        budgetStatus?.let { S23Status(it, it.startsWith("输入错误")) }
    }
    var discipline by rememberSaveable(settings.tradingDiscipline) { mutableStateOf(settings.tradingDiscipline) }
    var disciplineStatus by remember { mutableStateOf<String?>(null) }
    S23Card("交易纪律") {
        OutlinedTextField(
            value = discipline,
            onValueChange = { discipline = it.take(1200) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("个人交易纪律（会作为 AI 最高优先级约束）") },
        )
        OutlinedButton(
            onClick = {
                onTradingDisciplineChange(discipline)
                disciplineStatus = "交易纪律已保存"
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("保存交易纪律") }
        disciplineStatus?.let { S23Status(it, false) }
    }
    S23Card("成本估算（仅本地）") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExecutionFillMode.entries.forEach { mode ->
                FilterChip(
                    selected = settings.executionFillMode == mode,
                    onClick = { onExecutionCostChange(settings.okxAccountRegion, mode) },
                    label = { Text(mode.label) },
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OkxAccountRegion.entries.forEach { region ->
                FilterChip(
                    selected = settings.okxAccountRegion == region,
                    onClick = { onExecutionCostChange(region, settings.executionFillMode) },
                    label = { Text(region.label, style = MaterialTheme.typography.labelSmall) },
                )
            }
        }
    }
}

@Composable
private fun NotifySection(
    uiState: RadarUiState,
    notificationsEnabled: Boolean,
    onAlertThresholdChange: (Int) -> Unit,
    onTopAlertThresholdChange: (Int) -> Unit,
    onFlashCrashThresholdChange: (Double) -> Unit,
    onBackgroundScanIntervalChange: (Int) -> Unit,
    onRunTestAlert: () -> Unit,
    testStatusMessage: String?,
    testStatusIsError: Boolean,
    onTestStatusShown: () -> Unit,
) {
    val settings = uiState.settings
    var bottom by rememberSaveable(settings.alertScoreThreshold) { mutableFloatStateOf(settings.alertScoreThreshold.toFloat()) }
    var top by rememberSaveable(settings.topAlertThreshold) { mutableFloatStateOf(settings.topAlertThreshold.toFloat()) }
    var flash by rememberSaveable(settings.flashCrashThresholdPercent) { mutableFloatStateOf(settings.flashCrashThresholdPercent.toFloat()) }
    var scan by rememberSaveable(settings.backgroundScanIntervalMinutes) { mutableFloatStateOf(settings.backgroundScanIntervalMinutes.toFloat()) }
    LaunchedEffect(testStatusMessage) {
        if (testStatusMessage != null) {
            kotlinx.coroutines.delay(4_000L)
            onTestStatusShown()
        }
    }
    S23Card("报警阈值") {
        S23Slider("底部评分 ≥ ${bottom.toInt()}", bottom, 50f..95f, 43) { bottom = it }
        S23Slider("顶部评分 ≥ ${top.toInt()}", top, 50f..95f, 43) { top = it }
        S23Slider("闪崩阈值 ${String.format(Locale.US, "%.1f", flash)}%", flash, 1f..5f, 7) { flash = it }
        LaunchedEffect(bottom) { onAlertThresholdChange(kotlin.math.round(bottom).toInt()) }
        LaunchedEffect(top) { onTopAlertThresholdChange(kotlin.math.round(top).toInt()) }
        LaunchedEffect(flash) {
            onFlashCrashThresholdChange((kotlin.math.round(flash * 2f) / 2f).toDouble())
        }
    }
    S23Card("后台巡检") {
        S23Slider("${scan.toInt()} 分钟", scan, 15f..60f, 8) { scan = it }
        LaunchedEffect(scan) {
            onBackgroundScanIntervalChange(kotlin.math.round(scan / 5f).toInt() * 5)
        }
        Text("后台巡检最少 15 分钟，仅网络可用时运行。", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
    }
    S23Card("通知测试") {
        Text(
            if (notificationsEnabled) "通知权限已开启" else "通知未开启，测试可能不会弹出",
            style = MaterialTheme.typography.labelSmall,
            color = if (notificationsEnabled) RadarTextSecondary else RadarAmber,
        )
        OutlinedButton(onClick = onRunTestAlert, modifier = Modifier.fillMaxWidth()) { Text("发送测试通知") }
        testStatusMessage?.let { S23Status(it, testStatusIsError) }
    }
}

@Composable
private fun S23Slider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = RadarTextPrimary)
        Slider(value = value, onValueChange = onChange, valueRange = range, steps = steps)
    }
}

@Composable
private fun DataSection(
    uiState: RadarUiState,
    onExportRiskAudit: (() -> Unit)?,
    onExportSnapshots: (() -> Unit)?,
    onOpenResearch: () -> Unit,
    onSaveNetwork: (String, String) -> Unit,
    onResetNetwork: () -> Unit,
) {
    val history = uiState.signalHistorySummary
    S23Card("连接诊断") {
        val ws = when (uiState.connectionState) {
            WebSocketConnectionState.CONNECTED -> "行情推送正常"
            WebSocketConnectionState.CONNECTING -> "行情连接中"
            WebSocketConnectionState.RECONNECTING -> "行情重连中"
            WebSocketConnectionState.DISCONNECTED -> "行情推送断开"
        }
        Text(ws + " · 延迟币种 ${uiState.staleSymbols.size} 个", style = MaterialTheme.typography.labelMedium, color = RadarTextSecondary)
        Text(
            "最近扫描：" + fmtMillis(uiState.lastScannedAtMillis) +
                " · 账户：" + (if (uiState.accountHasCredentials) uiState.accountConnectionState.label else "未连接"),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
    }
    DataQualityCard(
        markets = uiState.markets,
        staleSymbols = uiState.staleSymbols,
        connectionState = uiState.connectionState,
    )
    S23Card("历史表现") {
        Text(
            "价格方向命中率（非策略收益率，未扣交易成本，非真实成交回放）",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HistoryColumn("7 日", history.sevenDay, Modifier.weight(1f))
            HistoryColumn("30 日", history.thirtyDay, Modifier.weight(1f))
        }
        Text(
            "高分信号 ${history.highScoreCount} · 告警快照 ${history.totalAlertSnapshots}" +
                "（待到期 ${history.pendingSnapshots} / 已完成 ${history.completedSnapshots}" +
                " / 已放弃 ${history.abandonedSnapshots} / 回填重试 ${history.snapshotsWithBackfillFailure}）",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
    }
    S23Card("研究与本地审计") {
        OutlinedButton(onClick = onOpenResearch, modifier = Modifier.fillMaxWidth()) { Text("查看研究快照") }
        Text(
            if (uiState.riskAuditEvents.isEmpty()) "暂无本地风险审计记录"
            else "最近 ${uiState.riskAuditEvents.size} 条风险审计记录（最多保留 2000 条）",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onExportRiskAudit != null) {
                OutlinedButton(onClick = onExportRiskAudit, modifier = Modifier.weight(1f)) { Text("导出风险审计") }
            }
            if (onExportSnapshots != null) {
                OutlinedButton(onClick = onExportSnapshots, modifier = Modifier.weight(1f)) { Text("导出快照") }
            }
        }
    }
    var rest by rememberSaveable(uiState.settings.restBaseUrl) { mutableStateOf(uiState.settings.restBaseUrl) }
    var wss by rememberSaveable(uiState.settings.wssBaseUrl) { mutableStateOf(uiState.settings.wssBaseUrl) }
    var netMessage by remember { mutableStateOf<String?>(null) }
    var netError by remember { mutableStateOf(false) }
    S23Card("行情端点（高级）") {
        OutlinedTextField(
            value = rest,
            onValueChange = { rest = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("REST Base URL") },
        )
        OutlinedTextField(
            value = wss,
            onValueChange = { wss = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("WSS URL") },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    rest = com.cryptoradar.app.data.local.CryptoRadarSettings.DEFAULT_REST_BASE_URL
                    wss = com.cryptoradar.app.data.local.CryptoRadarSettings.DEFAULT_WSS_BASE_URL
                    onResetNetwork()
                    netError = false
                    netMessage = "已恢复默认端点"
                },
                modifier = Modifier.weight(1f),
            ) { Text("恢复默认") }
            Button(
                onClick = {
                    if (!SettingsSanitizer.isValidRestBaseUrl(rest) || !SettingsSanitizer.isValidWssBaseUrl(wss)) {
                        netError = true
                        netMessage = "端点格式无效"
                    } else {
                        onSaveNetwork(rest.trim(), wss.trim())
                        netError = false
                        netMessage = "端点已保存"
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("保存") }
        }
        netMessage?.let { S23Status(it, netError) }
    }
}

@Composable
private fun HistoryColumn(title: String, h: com.cryptoradar.app.data.local.room.HorizonSummary, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        Text(
            "胜率 " + (h.winRatePercent?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—"),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "盈亏比 " + (h.averageWinLossRatio?.let {
                if (it.isInfinite()) "∞" else String.format(Locale.US, "%.2f", it)
            } ?: "—"),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "已复盘 ${h.resolvedCount} · 待到期 ${h.pendingCount}",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
    }
}

@Composable
private fun AboutSection() {
    S23Card("CryptoRadar ${BuildConfig.VERSION_NAME}") {
        Text(
            "只读工具：不托管资产、不下单、不撤单、不转账、不改账户设置。账户连接只使用 OKX 只读权限。",
            style = MaterialTheme.typography.bodySmall,
            color = RadarTextPrimary,
        )
        Text(
            "交易所凭据经系统 Keystore 加密仅存本机密文，不进入日志、导出或 AI；DeepSeek API Key 单独保存在本机设置中。行情与账户数据默认不上传，只有你主动确认摘要后才会发送给已配置的 AI 服务商。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        Text(
            "参考仓位不是订单；四维评分与 S1+ 仅作观察与控仓参考，不构成投资建议。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
    }
}

private fun fmtMillis(millis: Long?): String =
    if (millis == null || millis <= 0L) "—"
    else SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(millis))
