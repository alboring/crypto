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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cryptoradar.app.domain.engine.PortfolioAiContextBuilder
import com.cryptoradar.app.domain.model.AccountConnectionState
import com.cryptoradar.app.domain.model.AccountDataSource
import com.cryptoradar.app.domain.model.AccountFreshness
import com.cryptoradar.app.domain.model.AccountRiskReport
import com.cryptoradar.app.domain.model.AccountRiskState
import com.cryptoradar.app.domain.model.PortfolioAiContext
import com.cryptoradar.app.domain.model.PortfolioOpinionState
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
    else SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(Date(millis))

/** App 2.3 overview: account equity, portfolio risk, allocation, AI opinion, exceptions only. */
@Composable
fun OverviewScreen(
    uiState: RadarUiState,
    researchIssue: String? = null,
    onRefreshAccount: () -> Unit,
    onConnectAccountEntry: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onRequestPortfolioOpinion: (PortfolioAiContext) -> Unit,
    onOpenSymbol: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val report = uiState.accountRiskReport
    val snapshot = uiState.accountSnapshot
    val connected = uiState.accountHasCredentials
    val freshness = uiState.accountFreshness
    var previewContext by remember { mutableStateOf<PortfolioAiContext?>(null) }
    var showEvidence by rememberSaveable { mutableStateOf(false) }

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
                    TextButton(onClick = onRefreshAccount) { Text("刷新") }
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
                    if (snapshot != null && snapshot.unpricedAssetCount == 0 && snapshot.completeness ==
                        com.cryptoradar.app.domain.model.ValuationCompleteness.COMPLETE && !snapshot.hasExcludedParts
                    ) {
                        Text(
                            "24h 变化：—（需累计 24 小时快照）",
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarTextSecondary,
                        )
                    }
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onConnectAccountEntry) { Text("账户连接") }
                        if (!connected) {
                            Button(onClick = onRefreshAccount) { Text("刷新行情") }
                        }
                    }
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
                    RadarPill(
                        text = state?.label ?: "暂无数据",
                        tone = stateColor,
                    )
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
            Text(
                "资产配置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = RadarTextPrimary,
            )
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
                            Text(
                                row.symbol,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = RadarTextPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                            if (row.isCashReserve) {
                                RadarPill("现金/稳定币", RadarTextSecondary)
                            } else if (asset != null) {
                                Text(
                                    fmtQty(asset.quantity),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RadarTextSecondary,
                                )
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

        // D. AI portfolio opinion
        item(key = "portfolio_ai") {
            PortfolioOpinionCard(
                opinionState = uiState.portfolioOpinion,
                report = report,
                consent = uiState.settings.accountAiConsent,
                hasApiKey = uiState.settings.deepseekApiKey.isNotBlank(),
                stale = report?.stale == true,
                onOpenAiSettings = onOpenAiSettings,
                onAnalyze = {
                    val context = PortfolioAiContextBuilder.build(snapshot, report, System.currentTimeMillis())
                    if (context != null) previewContext = context
                },
                showEvidence = showEvidence,
                onToggleEvidence = { showEvidence = !showEvidence },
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

    previewContext?.let { context ->
        val incomplete = context.unpricedAssetCount > 0 || report?.riskState == AccountRiskState.DATA_HOLD
        AlertDialog(
            onDismissRequest = { previewContext = null },
            title = { Text("确认发送组合摘要") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "以下摘要将发送给你配置的 AI 服务商；不含 API Key、账户 UID、Secret、Passphrase 或订单 ID。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    context.previewLines.forEach { line ->
                        Text(line, style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp))
                    }
                    if (incomplete) {
                        Text(
                            "数据不完整（存在未估值资产或数据暂停），AI 结论只作限制说明，不构成加仓方向。",
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarAmber,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    previewContext = null
                    onRequestPortfolioOpinion(context)
                }) { Text(if (incomplete) "仍要发送（部分数据）" else "确认发送") }
            },
            dismissButton = { TextButton(onClick = { previewContext = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun RiskMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        Text(
            value,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = RadarTextPrimary,
        )
    }
}

@Composable
private fun PortfolioOpinionCard(
    opinionState: PortfolioOpinionState,
    report: AccountRiskReport?,
    consent: Boolean,
    hasApiKey: Boolean,
    stale: Boolean,
    onOpenAiSettings: () -> Unit,
    onAnalyze: () -> Unit,
    showEvidence: Boolean,
    onToggleEvidence: () -> Unit,
) {
    RadarSurface {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadarIcon(kind = RadarIconKind.Spark, tint = RadarClayAccent, plate = true)
            Spacer(Modifier.width(8.dp))
            RadarCardTitle("AI 组合意见", modifier = Modifier.weight(1f))
        }
        Text(
            "只解释组合风险，不修改模型、不控制账户、不执行交易。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        when {
            !consent -> {
                Text("未开启账户分析授权，默认不上传任何账户数据。", style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
                OutlinedButton(onClick = onOpenAiSettings, modifier = Modifier.fillMaxWidth()) { Text("去开启授权") }
            }
            !hasApiKey -> {
                Text("尚未配置 AI 服务 API Key。", style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
                OutlinedButton(onClick = onOpenAiSettings, modifier = Modifier.fillMaxWidth()) { Text("去配置 AI 服务") }
            }
            opinionState.isAnalyzing -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.height(16.dp).width(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在分析组合…", style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
                }
            }
            opinionState.opinion != null -> {
                val opinion = opinionState.opinion
                val outdated = report != null && opinionState.inputSnapshotAtMillis != report.snapshotAtMillis
                if (outdated) {
                    Text(
                        "旧结论：输入快照时间 ${fmtTime(opinionState.inputSnapshotAtMillis)} 早于当前账户快照 ${fmtTime(report?.snapshotAtMillis)}，不代表当前状态。",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarAmber,
                    )
                }
                Text(
                    opinion.overallAssessment,
                    style = MaterialTheme.typography.bodyMedium,
                    color = RadarTextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
                opinion.topRisks.take(3).forEach { risk ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "· ${risk.claim}（${risk.severity}）",
                            style = MaterialTheme.typography.labelMedium,
                            color = RadarAmber,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (showEvidence) {
                            Text(
                                "依据：${risk.reasoning} · 证据字段：${risk.evidenceFields.joinToString("、")} · 改变条件：${risk.whatWouldChangeThisView}",
                                style = MaterialTheme.typography.labelSmall,
                                color = RadarTextSecondary,
                            )
                        }
                    }
                }
                if (showEvidence) {
                    (opinion.allocationObservations + opinion.counterEvidence + opinion.dataLimitations).forEach { line ->
                        Text("· $line", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "模型 ${opinionState.model.ifBlank { "AI" }} · 生成 ${fmtTime(opinionState.generatedAtMillis)} · 输入快照 ${fmtTime(opinionState.inputSnapshotAtMillis)} · 置信度 ${opinion.confidence}",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onToggleEvidence) { Text(if (showEvidence) "收起证据" else "查看证据") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onAnalyze, enabled = !stale) { Text("重新分析") }
                }
                if (stale) {
                    Text("账户数据陈旧，暂停账户 AI 分析。", style = MaterialTheme.typography.labelSmall, color = RadarAmber)
                }
            }
            else -> {
                opinionState.error?.let { error ->
                    Text("分析失败：$error", style = MaterialTheme.typography.bodySmall, color = RadarCrash)
                }
                if (report == null || stale) {
                    Text(
                        if (stale) "账户数据陈旧，暂停账户 AI 分析。" else "暂无可分析的组合快照。",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarAmber,
                    )
                } else {
                    Text("点击后先展示将发送的摘要，经你确认才会调用 AI。", style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
                    Button(onClick = onAnalyze, modifier = Modifier.fillMaxWidth(), enabled = !stale) {
                        Text("分析组合")
                    }
                }
            }
        }
    }
}

private val RadarClayAccent = com.cryptoradar.app.ui.theme.RadarClay
