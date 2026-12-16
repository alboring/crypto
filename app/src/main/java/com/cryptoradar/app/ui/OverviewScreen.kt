package com.cryptoradar.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cryptoradar.app.domain.engine.PortfolioAiContextBuilder
import com.cryptoradar.app.domain.model.AccountAnalysisOverallStatus
import com.cryptoradar.app.domain.model.AccountAnalysisPreview
import com.cryptoradar.app.domain.model.AccountAnalysisResult
import com.cryptoradar.app.domain.model.AccountAnalysisState
import com.cryptoradar.app.domain.model.AccountConnectionState
import com.cryptoradar.app.domain.model.AccountDataQualityStatus
import com.cryptoradar.app.domain.model.AccountFreshness
import com.cryptoradar.app.domain.model.AccountRiskReport
import com.cryptoradar.app.domain.model.AccountRiskState
import com.cryptoradar.app.domain.model.AiKeyFindingV2
import com.cryptoradar.app.domain.model.AnalysisConfidence
import com.cryptoradar.app.domain.model.AnalysisEvidenceItem
import com.cryptoradar.app.domain.model.AnalysisSeverity
import com.cryptoradar.app.domain.model.EvidenceRegistry
import com.cryptoradar.app.domain.model.RiskAction
import com.cryptoradar.app.ui.components.RadarCardTitle
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.components.RadarPill
import com.cryptoradar.app.ui.components.RadarSurface
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun fmtUsdt(value: Double): String = String.format(Locale.US, "%,.2f", value)
private fun fmtPct(value: Double?): String =
    value?.let { String.format(Locale.US, "%.1f%%", it * 100.0) } ?: "—"
private fun fmtSignedPct(value: Double?): String =
    value?.let { String.format(Locale.US, "%+.1f%%", it * 100.0) } ?: "—"
private fun fmtQty(value: Double): String = when {
    value >= 1000.0 -> String.format(Locale.US, "%,.2f", value)
    value >= 1.0 -> String.format(Locale.US, "%.4f", value)
    else -> String.format(Locale.US, "%.6f", value)
}
private fun fmtTime(millis: Long?): String =
    if (millis == null || millis <= 0L) "—"
    else SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(millis))

private fun statusTone(status: AccountAnalysisOverallStatus) = when (status) {
    AccountAnalysisOverallStatus.NORMAL -> RadarEmerald
    AccountAnalysisOverallStatus.ATTENTION -> RadarAmber
    AccountAnalysisOverallStatus.HIGH_RISK -> RadarCrash
    AccountAnalysisOverallStatus.DATA_HOLD -> RadarAmber
}

private fun severityTone(severity: AnalysisSeverity) = when (severity) {
    AnalysisSeverity.CRITICAL, AnalysisSeverity.HIGH -> RadarCrash
    AnalysisSeverity.MEDIUM -> RadarAmber
    AnalysisSeverity.LOW -> RadarTextSecondary
}

/** App 2.3 AI v2 overview: equity, risk summary, allocation, validated account analysis, exceptions only. */
@Composable
fun OverviewScreen(
    uiState: RadarUiState,
    researchIssue: String? = null,
    onRefreshAccount: () -> Unit,
    onConnectAccountEntry: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onPrepareAccountAnalysis: ((AccountAnalysisPreview?, String?) -> Unit) -> Unit = { ready -> ready(null, "分析入口不可用") },
    onConfirmAccountAnalysis: (String) -> Unit = {},
    onCancelAccountAnalysisPreview: () -> Unit = {},
    onOpenSymbol: (String) -> Unit,
    onClearAccountHistory: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val report = uiState.accountRiskReport
    val snapshot = uiState.accountSnapshot
    val connected = uiState.accountHasCredentials
    val freshness = uiState.accountFreshness
    var preview by remember { mutableStateOf<AccountAnalysisPreview?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "overview_header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "总览",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = RadarTextPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (connected) {
                    if (uiState.accountConnectionState == AccountConnectionState.AUTH_ERROR) {
                        TextButton(onClick = onConnectAccountEntry) { Text("重新连接") }
                    } else {
                        TextButton(onClick = onRefreshAccount) { Text("刷新") }
                    }
                }
            }
        }

        // A. Account header
        item(key = "account_header") {
            RadarSurface {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadarIcon(
                        kind = RadarIconKind.Wallet,
                        tint = if (connected) RadarEmerald else RadarTextSecondary,
                        plate = true,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (connected) "OKX 账户 · ${uiState.accountAlias.ifBlank { "只读" }}" else "未连接交易所",
                            style = MaterialTheme.typography.titleSmall,
                            color = RadarTextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (connected) {
                                "${uiState.accountConnectionState.label} · ${freshness.label} · 更新 ${fmtTime(uiState.accountLastSuccessAtMillis)}"
                            } else {
                                "本地输入模式 · 数据仅来自手动录入"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarTextSecondary,
                        )
                    }
                    RadarPill(
                        text = if (connected) freshness.label else "未连接",
                        tone = when {
                            !connected -> RadarTextSecondary
                            freshness == AccountFreshness.LIVE && uiState.accountConnectionState == AccountConnectionState.CONNECTED_LIVE -> RadarEmerald
                            freshness == AccountFreshness.STALE || uiState.accountConnectionState == AccountConnectionState.AUTH_ERROR -> RadarCrash
                            else -> RadarAmber
                        },
                    )
                }
                if (connected) {
                    Text(
                        text = if (snapshot != null) {
                            "已估值 ${fmtUsdt(snapshot.pricedEquityUsdt)} USDT" +
                                if (snapshot.unpricedAssetCount > 0) " · 另有 ${snapshot.unpricedAssetCount} 项未估值" else ""
                        } else {
                            "同步中…"
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = RadarTextPrimary,
                    )
                    snapshot?.notice?.let { notice ->
                        Text(
                            notice + " · 未估值资产不按 0 计，已估值合计不代表完整净值",
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarAmber,
                        )
                    }
                    uiState.accountError?.let { error ->
                        Text("同步错误：$error", style = MaterialTheme.typography.labelSmall, color = RadarCrash)
                    }
                    if (uiState.accountConnectionState == AccountConnectionState.AUTH_ERROR) {
                        Text(
                            "认证或权限已失效，自动同步已停止。请到账户连接页断开并删除凭据，再重新连接仅勾选「读取」的 Key。",
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarAmber,
                        )
                    }
                    OutlinedButton(onClick = onConnectAccountEntry) { Text("账户连接") }
                } else {
                    Text(
                        "连接只读 API Key 后自动同步真实现货资产；未连接时仅使用本地输入，不会伪装为实时账户。",
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Button(onClick = onConnectAccountEntry, modifier = Modifier.fillMaxWidth()) {
                        Text("连接 OKX 只读账户")
                    }
                }
            }
        }

        // A2. Local account trajectory: recorded only on this device, honest about unpriced/fees/flows.
        if (connected || uiState.accountHistory.isNotEmpty()) {
            item(key = "account_history") {
                AccountHistoryCard(
                    snapshots = uiState.accountHistory,
                    nowMillis = uiState.nowMillis,
                    connected = connected,
                    onClearHistory = onClearAccountHistory,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // B. Portfolio risk summary
        item(key = "risk_summary") {
            val state = report?.riskState
            val stateColor = when (state) {
                AccountRiskState.NORMAL -> RadarEmerald
                AccountRiskState.ATTENTION -> RadarAmber
                AccountRiskState.REDUCE_ONLY -> RadarCrash
                AccountRiskState.DATA_HOLD -> RadarAmber
                null -> RadarTextSecondary
            }
            RadarSurface {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadarCardTitle("组合风险", modifier = Modifier.weight(1f))
                    RadarPill(text = state?.label ?: "暂无数据", tone = stateColor)
                }
                Text(
                    "数据来源：${report?.dataSource?.label ?: uiState.accountDataSource.label}",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
                if (report != null) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RiskMetric("实际投入", fmtPct(report.actualInvestedWeight), Modifier.weight(1f))
                        RiskMetric("参考投入", fmtPct(report.targetInvestedWeight), Modifier.weight(1f))
                        RiskMetric("现金/稳定币", fmtPct(report.cashReserveWeight), Modifier.weight(1f))
                    }
                    Text(
                        "实际 ${fmtPct(report.actualInvestedWeight)} · 参考 ${fmtPct(report.targetInvestedWeight)} · 差额 ${fmtSignedPct(report.portfolioDelta)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RadarTextPrimary,
                    )
                    Text(
                        report.primaryReason,
                        style = MaterialTheme.typography.labelMedium,
                        color = stateColor,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "参考仓位，不是订单。差额仅为模型参考，未扣交易成本。",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                } else {
                    Text(
                        if (connected) "账户快照同步中，暂不输出调仓方向。" else "尚未录入本地持仓；可在设置 → 风险偏好中填写预算与持仓，或连接只读账户。",
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                }
            }
        }

        // C. Asset allocation list
        item(key = "allocation_header") {
            Text("资产配置", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = RadarTextPrimary)
        }
        if (report == null || report.assets.isEmpty()) {
            item(key = "allocation_empty") {
                RadarSurface {
                    Text(
                        if (connected) "暂无已同步资产。" else "未连接账户且无本地持仓数据。",
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                }
            }
        } else {
            items(items = report.assets, key = { it.symbol }) { row ->
                val asset = snapshot?.assets?.firstOrNull { it.symbol.uppercase() == row.symbol }
                val actionColor = when (row.action) {
                    RiskAction.ADD_BLOCKED -> RadarAmber
                    RiskAction.REDUCE_ONLY -> RadarCrash
                    RiskAction.DATA_HOLD -> RadarAmber
                    RiskAction.ADD_REFERENCE -> RadarEmerald
                    RiskAction.HOLD -> RadarTextSecondary
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenSymbol(row.symbol) }
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(row.symbol, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = RadarTextPrimary)
                            Spacer(Modifier.width(8.dp))
                            if (row.isCashReserve) {
                                RadarPill("现金/稳定币", RadarTextSecondary)
                            } else if (asset != null) {
                                Text(fmtQty(asset.quantity), style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
                            }
                        }
                        Text(
                            if (row.valueUsdt != null) {
                                "${fmtUsdt(row.valueUsdt)} USDT · 实际 ${fmtPct(row.actualWeight)} · 参考 ${fmtPct(row.targetWeight)} · 偏差 ${fmtSignedPct(row.deltaWeight)}"
                            } else {
                                "未估值 · 已保留数量 ${asset?.let { fmtQty(it.quantity) } ?: "—"}"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarTextSecondary,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        PortfolioAiContextBuilder.uiActionLabel(row),
                        style = MaterialTheme.typography.labelSmall,
                        color = actionColor,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // D. AI v2 account analysis
        item(key = "account_analysis") {
            AccountAnalysisCard(
                state = uiState.accountAnalysis,
                currentSnapshotId = uiState.accountSnapshotId,
                report = report,
                connected = connected,
                consent = uiState.settings.accountAiConsent,
                hasApiKey = uiState.settings.deepseekApiKey.isNotBlank(),
                stale = freshness == AccountFreshness.STALE || report?.stale == true,
                externalError = previewError,
                onOpenAiSettings = onOpenAiSettings,
                onAnalyze = {
                    previewError = null
                    onPrepareAccountAnalysis { prepared, error ->
                        if (prepared != null) {
                            preview = prepared
                        } else {
                            previewError = error
                        }
                    }
                },
            )
        }

        // E. Exceptions only when present
        val exceptions = buildList {
            if (uiState.accountError != null) add("账户同步：${uiState.accountError}")
            if (uiState.errorMessage != null) add("行情扫描：${uiState.errorMessage}")
            if (uiState.subscriptionError != null) add("行情推送：${uiState.subscriptionError}")
            if (uiState.staleSymbols.isNotEmpty()) add("行情延迟：${uiState.staleSymbols.joinToString("、")}")
            if (researchIssue != null) add("研究快照：$researchIssue")
        }
        if (exceptions.isNotEmpty()) {
            item(key = "exceptions") {
                RadarSurface(borderColor = RadarAmber.copy(alpha = 0.35f)) {
                    RadarCardTitle("异常")
                    exceptions.forEach { line ->
                        Text(line, style = MaterialTheme.typography.labelSmall, color = RadarAmber)
                    }
                }
            }
        }
    }

    preview?.let { prepared ->
        AlertDialog(
            onDismissRequest = {
                preview = null
                onCancelAccountAnalysisPreview()
            },
            title = { Text(if (prepared.dataQualityStatus == AccountDataQualityStatus.HOLD) "确认发送受限摘要" else "确认发送账户摘要") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        "以下摘要将发送给你配置的 AI 服务商；不含 API Key、账户 UID、Secret、Passphrase、别名或订单号。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    prepared.previewLines.forEach { line ->
                        Text(line, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp))
                    }
                    if (prepared.requiresPartialConfirm) {
                        Text(
                            if (prepared.dataQualityStatus == AccountDataQualityStatus.HOLD)
                                "数据质量暂停：AI 只能说明数据限制与盲区，不得给出确定性组合结论。"
                            else "数据不完整（含未估值资产/历史或联动样本不足）：AI 结论将受限，不构成确定性方向。",
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarAmber,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    preview = null
                    onConfirmAccountAnalysis(prepared.previewId)
                }) { Text(if (prepared.requiresPartialConfirm) "仍要发送（受限数据）" else "确认发送") }
            },
            dismissButton = {
                TextButton(onClick = {
                    preview = null
                    onCancelAccountAnalysisPreview()
                }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun RiskMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = RadarTextPrimary)
    }
}

@Composable
private fun AccountAnalysisCard(
    state: AccountAnalysisState,
    currentSnapshotId: String?,
    report: AccountRiskReport?,
    connected: Boolean,
    consent: Boolean,
    hasApiKey: Boolean,
    stale: Boolean,
    externalError: String?,
    onOpenAiSettings: () -> Unit,
    onAnalyze: () -> Unit,
) {
    var expandedFindingId by remember { mutableStateOf<String?>(null) }
    var showFullDetail by remember { mutableStateOf(false) }
    val result = state.result
    // A restored result is only "current" when a connected account still has the exact
    // snapshot it was bound to. Without a snapshot (disconnected/local mode) it is history.
    val outdated = result != null && (currentSnapshotId == null || result.inputSnapshotId != currentSnapshotId)
    RadarSurface {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadarIcon(kind = RadarIconKind.Spark, tint = RadarClayAccent, plate = true)
            Spacer(Modifier.width(8.dp))
            RadarCardTitle("账户分析", modifier = Modifier.weight(1f))
            result?.let {
                if (outdated) {
                    RadarPill("旧结论", RadarAmber)
                } else {
                    RadarPill(it.overallStatus.label, statusTone(it.overallStatus))
                }
            }
        }
        Text(
            "只解释结构、变化、联动、压力与盲区；不修改模型、不控制账户、不执行交易。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        val errorText = externalError ?: state.error
        when {
            !consent -> {
                Text("未开启账户分析授权，默认不上传任何账户数据。", style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
                OutlinedButton(onClick = onOpenAiSettings, modifier = Modifier.fillMaxWidth()) { Text("去开启授权") }
            }
            !hasApiKey -> {
                Text("尚未配置 AI 服务 API Key。", style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
                OutlinedButton(onClick = onOpenAiSettings, modifier = Modifier.fillMaxWidth()) { Text("去配置 AI 服务") }
            }
            state.isAnalyzing -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在分析账户…", style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
                }
                errorText?.let { Text("分析失败：$it", style = MaterialTheme.typography.bodySmall, color = RadarCrash) }
            }
            result != null -> {
                when {
                    !connected -> {
                        Text(
                            "历史结论：账户未连接或暂无账户凭据，以下仅为本机保存的旧分析，不代表当前状态。",
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarAmber,
                        )
                    }
                    outdated -> {
                        Text(
                            if (currentSnapshotId == null) {
                                "旧结论：当前暂无可用账户快照，以下仅为本机保存的旧分析，不代表当前状态。"
                            } else {
                                "旧结论：分析绑定快照 ${fmtTime(result.snapshotAtMillis)} 早于当前账户快照，不代表当前状态。"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarAmber,
                        )
                    }
                }
                Text(
                    result.executiveSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = RadarTextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                result.keyFindings.take(3).forEach { finding ->
                    val expanded = expandedFindingId == finding.findingId
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadarPill("${finding.severity.label} · ${finding.confidence.label}置信", severityTone(finding.severity))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                finding.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = RadarTextPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { expandedFindingId = if (expanded) null else finding.findingId }) {
                                Text(if (expanded) "收起依据" else "查看依据", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text(finding.claim, style = MaterialTheme.typography.bodySmall, color = RadarTextPrimary)
                        if (expanded) {
                            EvidenceDetailBlock(finding, result.evidenceRegistry)
                        }
                    }
                }
                result.correctionNotes.firstOrNull()?.let { note ->
                    Text("置信度校正：$note", style = MaterialTheme.typography.labelSmall, color = RadarAmber)
                }
                Text(
                    "说明：仅基于本次快照的本地指标与证据解读，不修改评分、权重、风险预算或风控状态；样本不足或未估值维度按未知处理，不输出确定性结论。",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
                val limitationsLine = result.dataLimitations.take(2)
                if (limitationsLine.isNotEmpty()) {
                    Text(
                        "数据限制：" + limitationsLine.joinToString("；") +
                            if (result.dataLimitations.size > 2) " 等 ${result.dataLimitations.size} 项" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                }
                errorText?.let { Text("分析失败：$it", style = MaterialTheme.typography.bodySmall, color = RadarCrash) }
                if (stale) {
                    Text("账户数据陈旧，暂停账户 AI 分析。", style = MaterialTheme.typography.labelSmall, color = RadarAmber)
                }
                Text(
                    "数据状态 ${result.dataQualityStatus.label} · 快照 ${fmtTime(result.snapshotAtMillis)} · 分析 ${fmtTime(result.generatedAtMillis)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showFullDetail = true }, modifier = Modifier.weight(1f)) { Text("查看完整分析") }
                    OutlinedButton(
                        onClick = onAnalyze,
                        enabled = connected && currentSnapshotId != null && !stale,
                        modifier = Modifier.weight(1f),
                    ) { Text("重新分析") }
                }
            }
            else -> {
                errorText?.let { Text("分析失败：$it", style = MaterialTheme.typography.bodySmall, color = RadarCrash) }
                if (!connected || report == null || stale) {
                    Text(
                        when {
                            stale -> "账户数据陈旧，暂停账户 AI 分析。"
                            !connected -> "连接 OKX 只读账户后可分析真实账户快照。"
                            else -> "暂无可分析的账户快照。"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarAmber,
                    )
                } else {
                    Text("先展示将发送的摘要，经你确认后才调用 AI；输出会经本地契约与证据校验。", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
                    Button(onClick = onAnalyze, modifier = Modifier.fillMaxWidth(), enabled = !stale) { Text("分析账户") }
                }
            }
        }
    }
    if (showFullDetail && result != null) {
        AccountAnalysisDetailDialog(result = result, onDismiss = { showFullDetail = false })
    }
}

@Composable
private fun EvidenceDetailBlock(finding: AiKeyFindingV2, registry: EvidenceRegistry) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("风险路径：${finding.riskPath}", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        finding.evidenceIds.forEach { id ->
            val item = registry.find(id)
            if (item != null) EvidenceLine(item)
        }
        finding.counterEvidenceIds.forEach { id ->
            val item = registry.find(id)
            if (item != null) {
                Text(
                    "反证：${item.label} ${item.valueDisplay} · ${fmtTime(item.asOfMillis)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarEmerald,
                )
            }
        }
        Text("观察条件：${finding.whatToWatch}", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        Text("失效条件：${finding.invalidatedIf}", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
    }
}

@Composable
private fun EvidenceLine(item: AnalysisEvidenceItem) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
            "证据：${item.label} · ${item.valueDisplay}" +
                (if (item.unit.isNotBlank() && item.unit !in setOf("ratio", "USDT", "count")) " · ${item.unit}" else "") +
                " · ${fmtTime(item.asOfMillis)} · ${item.source}",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextPrimary,
        )
        if (item.method.isNotBlank()) {
            Text("口径：${item.method}", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        }
    }
}

@Composable
private fun AccountAnalysisDetailDialog(result: AccountAnalysisResult, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("账户完整分析") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadarPill(result.overallStatus.label, statusTone(result.overallStatus))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "数据状态 ${result.dataQualityStatus.label} · 快照 ${fmtTime(result.snapshotAtMillis)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                }
                Text(result.executiveSummary, style = MaterialTheme.typography.bodyMedium, color = RadarTextPrimary, fontWeight = FontWeight.SemiBold)
                if (result.correctionNotes.isNotEmpty()) {
                    DetailSectionTitle("本地校正")
                    result.correctionNotes.forEach { Text("· $it", style = MaterialTheme.typography.labelSmall, color = RadarAmber) }
                }
                DetailSectionTitle("关键风险")
                result.keyFindings.forEach { finding ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "${finding.title}（${finding.severity.label} · ${finding.confidence.label}置信）",
                            style = MaterialTheme.typography.labelLarge,
                            color = RadarTextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(finding.claim, style = MaterialTheme.typography.bodySmall, color = RadarTextPrimary)
                        EvidenceDetailBlock(finding, result.evidenceRegistry)
                    }
                }
                DetailSectionTitle("账户结构")
                Text(result.readthrough.structure, style = MaterialTheme.typography.bodySmall, color = RadarTextPrimary)
                DetailSectionTitle("历史变化")
                Text(result.readthrough.history, style = MaterialTheme.typography.bodySmall, color = RadarTextPrimary)
                result.comparison?.let { cmp ->
                    Text(cmp.note, style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
                    if (cmp.comparable) {
                        if (cmp.newFindingTitles.isNotEmpty()) Text("新增发现：${cmp.newFindingTitles.joinToString("、")}", style = MaterialTheme.typography.labelSmall, color = RadarAmber)
                        if (cmp.resolvedFindingTitles.isNotEmpty()) Text("已缓解/移除：${cmp.resolvedFindingTitles.joinToString("、")}", style = MaterialTheme.typography.labelSmall, color = RadarEmerald)
                        if (cmp.severityChanges.isNotEmpty()) Text("等级变化：${cmp.severityChanges.joinToString("；")}", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
                    }
                } ?: Text("暂无更早分析可比较", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
                DetailSectionTitle("资产联动")
                Text(result.readthrough.correlation, style = MaterialTheme.typography.bodySmall, color = RadarTextPrimary)
                DetailSectionTitle("市场环境")
                Text(result.readthrough.market, style = MaterialTheme.typography.bodySmall, color = RadarTextPrimary)
                DetailSectionTitle("压力情景")
                Text(result.readthrough.stress, style = MaterialTheme.typography.bodySmall, color = RadarTextPrimary)
                if (result.counterEvidenceIds(registry = result.evidenceRegistry).isNotEmpty()) {
                    DetailSectionTitle("反面证据")
                    result.counterEvidenceIds(result.evidenceRegistry).forEach { item ->
                        Text("· ${item.label}：${item.valueDisplay} · ${fmtTime(item.asOfMillis)}", style = MaterialTheme.typography.labelSmall, color = RadarEmerald)
                    }
                }
                DetailSectionTitle("数据限制与盲区")
                result.blindSpots.forEach { Text("· 盲区：$it", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary) }
                result.dataLimitations.forEach { Text("· 限制：$it", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary) }
                DetailSectionTitle("结果说明")
                Text(
                    "本结果由只读账户分析基于本次快照的本地指标与证据生成：未知、未估值或样本不足的维度不按 0 计算，也不输出趋势或相关性结论；压力情景为静态假设，不是预测、最大损失或 VaR；AI 不修改四维评分、目标权重、风险预算或刹车状态，也不执行任何交易。若与本地数据质量或风险引擎不一致，均以本地计算结果为准。",
                    style = MaterialTheme.typography.bodySmall,
                    color = RadarTextSecondary,
                )
                Text(
                    "分析时间 ${fmtTime(result.generatedAtMillis)}；本结果只读，不修改评分、权重、预算或刹车状态。",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

@Composable
private fun DetailSectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = RadarTextPrimary)
}

private fun AccountAnalysisResult.counterEvidenceIds(registry: EvidenceRegistry): List<AnalysisEvidenceItem> =
    keyFindings.flatMap { it.counterEvidenceIds }.distinct().mapNotNull { registry.find(it) }

private val RadarClayAccent = com.cryptoradar.app.ui.theme.RadarClay
