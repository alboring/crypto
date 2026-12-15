package com.cryptoradar.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cryptoradar.app.R
import com.cryptoradar.app.data.local.ResearchBundle
import com.cryptoradar.app.data.local.ResearchBundleIntegrityReport
import com.cryptoradar.app.data.local.ResearchBundleLoadResult
import com.cryptoradar.app.domain.engine.AdmissionGateEngine
import com.cryptoradar.app.domain.engine.AiTextSanitizer
import com.cryptoradar.app.domain.engine.AiVerdictParser
import com.cryptoradar.app.domain.engine.AiVerdictTone
import com.cryptoradar.app.domain.engine.TermLabels
import com.cryptoradar.app.domain.engine.HistoricalOddsLookup
import com.cryptoradar.app.domain.engine.OddsBucketMatch
import com.cryptoradar.app.domain.model.DriftAssessment
import com.cryptoradar.app.domain.model.DriftStatus
import com.cryptoradar.app.data.local.ResearchHorizon
import com.cryptoradar.app.data.local.ResearchConditionalCell
import com.cryptoradar.app.data.local.ResearchSymbolEntry
import com.cryptoradar.app.ui.components.RadarCardTitle
import com.cryptoradar.app.ui.components.RadarEmptyState
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.components.RadarPill
import com.cryptoradar.app.ui.components.RadarSurface
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarAmberDeep
import com.cryptoradar.app.ui.theme.RadarClay
import com.cryptoradar.app.ui.theme.RadarTextTertiary
import com.cryptoradar.app.ui.theme.RadiusCard
import com.cryptoradar.app.ui.theme.RadiusChip
import com.cryptoradar.app.ui.theme.SpaceLg
import com.cryptoradar.app.ui.theme.SpaceMd
import com.cryptoradar.app.ui.theme.SpaceSm
import com.cryptoradar.app.ui.theme.RadarBackground
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarCardRaised
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarUp
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import org.json.JSONArray
import org.json.JSONObject

/** Tabular numerals for the research console; the app theme already uses tnum. */
private val TnumStyle = TextStyle(fontFeatureSettings = "tnum")

/**
 * Read-only research view (CryptoRadar 2.0 MVP).
 *
 * It renders the frozen research bundle: admission decisions, independent
 * 7/30/90 day predictions, confidence breakdown, data quality, decision and
 * conflict history, and version tracking. It never emits a trading signal and
 * it never changes model rules - the admission banner is part of the layout so
 * a non-admitted model can never be read as a buy recommendation.
 */
/**
 * Human readable reason for a failed research bundle load.
 *
 * A missing asset and a malformed payload are different problems, and the
 * malformed case must show the parser's own summary so the offending field can
 * be found (the historical cause was a bare `NaN` token written by Python).
 */
internal fun describeResearchLoadFailure(result: ResearchBundleLoadResult): String? = when (result) {
    is ResearchBundleLoadResult.Loaded -> null
    is ResearchBundleLoadResult.AssetMissing ->
        "未找到资产 ${result.assetName}。请先运行研究流水线生成并内置研究快照。"
    is ResearchBundleLoadResult.ParseFailed ->
        "JSON 解析失败（${result.assetName}）：${result.detail}\n" +
            "研究数据包必须是严格 RFC 8259 JSON，不得含 NaN / Infinity 等非标准字面量。"
    is ResearchBundleLoadResult.ReadFailed ->
        "资产读取失败（${result.assetName}）：${result.detail}"
}

@Composable
fun ResearchScreen(
    bundle: ResearchBundle?,
    loadError: String? = null,
    /** App 1.1: live bottom scores so the odds card can pick the matching score band. */
    liveBottomScores: Map<String, Int> = emptyMap(),
    driftAssessments: List<DriftAssessment> = emptyList(),
    onExportSnapshots: (() -> Unit)? = null,
    driftReviewText: String? = null,
    onDriftReview: ((String) -> Unit)? = null,
    admissionFacts: String = "",
    isAuditing: Boolean,
    auditText: String?,
    auditIsError: Boolean,
    onResearchAudit: (String, String, String) -> Unit,
    /** App 2.2: bundle integrity / provenance / freshness report. */
    integrityReport: ResearchBundleIntegrityReport? = null,
    modifier: Modifier = Modifier,
) {
    if (bundle == null) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(RadarBackground)
                .padding(16.dp),
        ) {
            UnavailableAdmissionBanner()
            RadarEmptyState(
                title = "研究快照不可用",
                description = loadError
                    ?: "未找到 research_bundle.json 资产。请先运行研究流水线生成并内置研究快照。",
            )
        }
        return
    }

    // App 1.8: the coin and the horizon are a screen level choice. The odds
    // card and the AI audit share it, so "生成只读审计" always audits the coin
    // and the period the user is actually looking at.
    var selectedSymbol by remember {
        mutableStateOf(bundle.symbols.firstOrNull()?.symbol ?: "BTC")
    }
    var selectedHorizon by remember { mutableStateOf(HistoricalOddsLookup.DEFAULT_HORIZON_DAYS) }

    LazyColumn(
        modifier = modifier
            .fillMaxWidth()
            .background(RadarBackground),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { AdmissionBanner(bundle, integrityReport) }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val report = integrityReport
                if (report != null) {
                    Text(
                        text = "快照校验：" + (if (report.isValid) "通过" else "失败（BUNDLE_INVALID）") +
                            " · " + report.freshnessLabel +
                            " · SHA-256 " + (report.sha256?.take(16) ?: "—"),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (report.isValid && report.freshness ==
                            com.cryptoradar.app.domain.model.ResearchFreshness.FRESH
                        ) RadarTextSecondary else RadarAmber,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = report.provenanceText,
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                    if (report.violations.isNotEmpty()) {
                        Text(
                            text = "校验问题：" + report.violations.joinToString("；"),
                            style = MaterialTheme.typography.labelSmall,
                            color = RadarCrash,
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.research_tilt_closed),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
            }
        }
        item {
            ResearchSummaryCard(
                bundle = bundle,
                liveBottomScores = liveBottomScores,
                driftAssessments = driftAssessments,
            )
        }
        item {
            HistoricalOddsCard(
                bundle = bundle,
                liveBottomScores = liveBottomScores,
                selectedSymbol = selectedSymbol,
                onSymbolChange = { selectedSymbol = it },
                selectedHorizon = selectedHorizon,
                onHorizonChange = { selectedHorizon = it },
            )
        }
        item {
            DriftTrafficLightCard(
                assessments = driftAssessments,
                onExportSnapshots = onExportSnapshots,
                reviewSymbol = selectedSymbol,
                onDriftReview = { symbol -> onDriftReview?.invoke(symbol) },
            )
        }
        item {
            AiAuditCard(
                isAuditing = isAuditing,
                auditText = auditText,
                auditIsError = auditIsError,
                targetSymbol = selectedSymbol,
                targetHorizonDays = selectedHorizon,
                targetOptions = bundle.symbols.map { it.symbol },
                onTargetSymbolChange = { selectedSymbol = it },
                onTargetHorizonChange = { selectedHorizon = it },
                onAudit = {
                    // The ViewModel owns the coroutine; navigation cannot cancel it.
                    onResearchAudit(
                        buildAuditSnapshot(
                            bundle,
                            selectedSymbol,
                            selectedHorizon,
                            liveBottomScores[selectedSymbol],
                        ),
                        admissionFacts,
                        describeAuditTarget(
                            bundle,
                            selectedSymbol,
                            selectedHorizon,
                            liveBottomScores[selectedSymbol],
                        ),
                    )
                },
            )
        }
        item {
            // App 1.0: the professional ledger is collapsed by default.
            var ledgerExpanded by remember { mutableStateOf(false) }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    onClick = { ledgerExpanded = !ledgerExpanded },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(
                            if (ledgerExpanded) R.string.research_ledger_hide else R.string.research_ledger_show,
                        ),
                    )
                }
                if (ledgerExpanded) {
                    DriftMonitorCard(
                        assessments = driftAssessments,
                        onExportSnapshots = onExportSnapshots,
                        driftReviewText = driftReviewText,
                        reviewSymbol = selectedSymbol,
                        onDriftReview = onDriftReview,
                    )
                    VersionCard(bundle)
                    bundle.symbols.forEach { symbolEntry ->
                        SymbolResearchCard(bundle, symbolEntry)
                    }
                    FrozenDecisionCard(bundle)
                    AdmissionTableCard(bundle)
                    OosCard(bundle)
                    HistoryCard(bundle)
                }
            }
        }
    }
}

@Composable
private fun UnavailableAdmissionBanner() {
    RadarSurface(borderColor = RadarCrash.copy(alpha = 0.38f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadarIcon(kind = RadarIconKind.Shield, tint = RadarCrash, plate = true)
            Spacer(Modifier.width(SpaceSm))
            Text(
                "研究观察状态：未准入 - 不产生买入信号",
                color = RadarCrash,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "研究快照不可用；当前页面不提供准入或买入信号。",
            color = RadarTextSecondary,
            fontSize = 11.sp,
        )
    }
}

/**
 * App 1.6: the one card that answers "what does the research say right now".
 *
 * Three rows, one per coin: the market state, the historical odds of the
 * score band the user is actually in, and the drift state. Everything else on
 * this page is the evidence behind these three lines.
 */
@Composable
private fun ResearchSummaryCard(
    bundle: ResearchBundle,
    liveBottomScores: Map<String, Int>,
    driftAssessments: List<DriftAssessment>,
) {
    RadarSurface {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadarIcon(kind = RadarIconKind.Target, tint = RadarClay, plate = true)
            Spacer(Modifier.width(SpaceSm))
            RadarCardTitle("当前结论速览")
        }
        Text(
            "一行一个币：当前市场状态下的历史表现与漂移状态；口径见下方各卡片。",
            style = MaterialTheme.typography.bodySmall,
            color = RadarTextSecondary,
        )
        bundle.symbols.forEach { entry ->
            val regime = entry.marketRegimeV2.ifBlank { entry.marketRegime }
            val liveScore = liveBottomScores[entry.symbol]
            val odds = remember(bundle, entry.symbol, regime, liveScore) {
                HistoricalOddsLookup.lookup(
                    bundle = bundle,
                    symbol = entry.symbol,
                    regime = regime,
                    bottomScore = liveScore,
                )
            }
            val drift = driftAssessments
                .filter { it.symbol == entry.symbol }
                .maxByOrNull { it.samples }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = entry.symbol,
                    style = MaterialTheme.typography.titleMedium,
                    color = RadarTextPrimary,
                    modifier = Modifier.width(48.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = TermLabels.regime(regime),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Text(
                        text = odds?.let {
                            "历史上涨概率 " + percentText(it.rate) +
                                "（" + it.cell.nEff.toInt() + " 个独立事件）"
                        } ?: "该状态下暂无足够历史样本",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextTertiary,
                    )
                }
                drift?.let { RadarPill(it.status.label, driftTone(it.status)) }
            }
        }
    }
}

@Composable
private fun AdmissionBanner(
    bundle: ResearchBundle,
    report: ResearchBundleIntegrityReport? = null,
) {
    val invalid = report?.isValid == false
    val accent = if (invalid) RadarCrash else RadarAmber
    RadarSurface(borderColor = accent.copy(alpha = 0.38f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadarIcon(kind = RadarIconKind.Shield, tint = accent, plate = true)
            Spacer(Modifier.width(SpaceSm))
            Text(
                text = if (invalid) {
                    "研究快照无效（BUNDLE_INVALID）- 研究参考停用，不产生买入信号"
                } else {
                    "研究观察状态：未准入 - 不产生买入信号"
                },
                color = accent,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "任务级原始通过 " + (report?.taskRawPassCount ?: bundle.taskRawPassCount) +
                "（" + (report?.taskRawPassNames?.joinToString("、").orEmpty().ifBlank { "无" }) + "）" +
                " · 拒绝 " + (report?.taskFailCount ?: bundle.taskFailCount) +
                " · 证据不足 " + (report?.taskInsufficientEvidenceCount ?: bundle.taskInsufficientEvidenceCount) +
                "\n整体策略判定 " + (report?.strategyDecision ?: bundle.strategyDecision ?: "-") +
                " · 策略门禁准入模型数 " + (report?.modelAdmittedCount ?: bundle.modelAdmittedCount) +
                " · signals_enabled=" + (report?.signalsEnabled ?: bundle.signalsEnabled) +
                " · auto_trading=" + (report?.autoTradingEnabled ?: bundle.autoTradingEnabled),
            color = RadarTextPrimary,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            style = TnumStyle,
        )
        Spacer(Modifier.height(4.dp))
        if (report != null) {
            Text(
                text = "状态：" + report.statusLabel + "\n时效：" + report.freshnessLabel +
                    (report.ageDays?.let { "（已生成 $it 天）" } ?: "") +
                    "\n生成时间：" + report.generatedAtUtc,
                color = RadarTextSecondary,
                fontSize = 11.sp,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            bundle.disclaimer,
            color = RadarTextSecondary,
            fontSize = 11.sp,
        )
    }
}

/**
 * Read-only drift monitor (A-06.2): the app's own snapshots versus the research
 * expectation. It never writes research parameters and never emits a signal.
 */
@Composable
private fun DriftMonitorCard(
    assessments: List<DriftAssessment>,
    onExportSnapshots: (() -> Unit)?,
    driftReviewText: String?,
    reviewSymbol: String,
    onDriftReview: ((String) -> Unit)?,
) {
    ResearchCard(title = "实盘漂移监控（A-06.2 · 只读观察）") {
        Text(
            "研究期望来自历史条件概率表（底部评分 ≥ 50 分的合并段），本机实测来自已回填的实盘信号快照。" +
                "状态阈值固定为预注册值，不随实测调整。",
            color = RadarTextSecondary,
            fontSize = 11.sp,
        )
        Text(
            stringResource(R.string.research_drift_expect_hint),
            color = RadarTextSecondary,
            fontSize = 11.sp,
        )
        Text(
            "regime 归属：研究快照的 market_regime_v2（研究快照日），非本机实时计算；" +
                "因此 regime 条件是近似归属。",
            color = RadarTextSecondary,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(6.dp))
        if (assessments.isEmpty()) {
            Text(
                "尚无漂移观测：需要 bottom 模式 score≥50 的实盘快照（每币每日最多一条）。",
                color = RadarTextSecondary,
                fontSize = 11.sp,
            )
        } else {
            assessments.forEach { assessment ->
                DriftRow(assessment)
                Spacer(Modifier.height(6.dp))
            }
        }
        if (onDriftReview != null) {
            TextButton(onClick = { onDriftReview(reviewSymbol) }) {
                Text(
                    stringResource(R.string.research_drift_review_target, reviewSymbol),
                    color = RadarAmber,
                    fontSize = 12.sp,
                )
            }
        }
        if (!driftReviewText.isNullOrBlank()) {
            Text(AiTextSanitizer.sanitize(driftReviewText), color = RadarTextPrimary, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
        }
        if (onExportSnapshots != null) {
            TextButton(onClick = { onExportSnapshots() }) {
                Text("导出本机快照 CSV / JSON（供离线对照）", color = RadarAmber, fontSize = 12.sp)
            }
        }
        Text(
            "研究观察状态 · 仅作观察，不产生买入信号。",
            color = RadarCrash,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

/**
 * The real admission state of the research bundle, injected into the read-only
 * research audit prompt so it never claims that every model is unadmitted.
 */
internal fun buildAdmissionFacts(bundle: ResearchBundle?): String {
    if (bundle == null) return ""
    val rawPassed = bundle.tasks.filter { it.decision.equals("PASS", ignoreCase = true) }
    val bottom = rawPassed.count { it.task.endsWith("bottom_opportunity") }
    return buildString {
        appendLine("研究状态：" + bundle.researchStatus + "（研究观察，不产生交易许可）")
        appendLine("任务级原始门禁通过 " + rawPassed.size + " 项：" +
            rawPassed.joinToString("、") { it.task }.ifBlank { "无" } +
            "（单任务原始通过，不代表整体策略准入）")
        appendLine("整体策略判定：" + (bundle.strategyDecision ?: "-") +
            "；策略门禁准入模型数：" + bundle.modelAdmittedCount +
            "；产品信号开关 signals_enabled=" + bundle.signalsEnabled)
        appendLine("其中底部机会方向原始通过数：" + bottom + "（产品策略准入模型数仍为 " +
            bundle.modelAdmittedCount + "）")
        appendLine("研究快照时间：" + bundle.generatedAtUtc + "；原始任务失败 " +
            bundle.taskFailCount + "、证据不足 " + bundle.taskInsufficientEvidenceCount)
    }
}

private fun pct(value: Double?): String {
    if (value == null || !value.isFinite()) return "-"
    return String.format(java.util.Locale.US, "%.2f%%", value * 100.0)
}

@Composable
private fun DriftRow(assessment: DriftAssessment) {
    val color = driftTone(assessment.status)
    Column(Modifier.fillMaxWidth()) {
        Text(
            assessment.symbol + " · " + assessment.horizonDays + "d · " +
                (if (assessment.regime.isBlank()) "未知 regime" else assessment.regime),
            color = RadarTextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            style = TnumStyle,
        )
        Text(
            "状态 " + assessment.status.label + " · 样本 " + assessment.sampleSizeLabel,
            color = color,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            style = TnumStyle,
        )
        InfoLine(
            "实测命中率 / 平均收益",
            pct(assessment.observedHitRate) + " / " + pct(assessment.observedAverageReturn),
        )
        InfoLine(
            "期望 / 95% CI",
            pct(assessment.expectedRate) + " / " +
                pct(assessment.expectedCiLo) + "~" + pct(assessment.expectedCiHi),
        )
        InfoLine("期望样本量", assessment.expectedSampleSize.toString())
        Text(
            assessment.reason,
            color = RadarTextSecondary,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun VersionCard(bundle: ResearchBundle) {
    ResearchCard(title = "版本追踪") {
        InfoLine("生成时间 (UTC)", bundle.generatedAtUtc)
        InfoLine("规则版本", bundle.ruleVersion)
        InfoLine("数据快照", bundle.dataSnapshotId)
        InfoLine("数据快照 SHA", shortSha(bundle.versionDataSha))
        InfoLine("研究配置 SHA", shortSha(bundle.versionConfigSha))
        InfoLine("预注册 SHA", shortSha(bundle.versionPreregSha))
        InfoLine("信号输出", if (bundle.signalsEnabled) "开启" else "关闭")
        InfoLine("自动交易", if (bundle.autoTradingEnabled) "开启" else "关闭")
    }
}

@Composable
private fun SymbolResearchCard(bundle: ResearchBundle, entry: ResearchSymbolEntry) {
    ResearchCard(title = entry.symbol + "  " + entry.date) {
        InfoLine("市场状态", entry.marketRegime)
        InfoLine("四维底部基线分", entry.baselineBottomScore.toString())
        InfoLine("四维顶部基线分", entry.baselineTopScore.toString())
        InfoLine("数据质量", if (entry.dataQualityOk) "合格" else "不合格（不产生信号）")
        InfoLine("周期方向一致度", fmt(entry.horizonAgreement))
        Spacer(Modifier.height(6.dp))
        Text("Confidence 分解", color = RadarAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        InfoLine("数据完整度", fmt(entry.confidence.dataCompleteness))
        InfoLine("概率校准置信度", fmt(entry.confidence.calibrationConfidence))
        InfoLine("模型不确定性", fmt(entry.confidence.modelUncertainty))
        InfoLine("模型确定性", fmt(entry.confidence.modelCertainty))
        InfoLine("市场状态支持度", fmt(entry.confidence.regimeSupport))
        InfoLine("综合置信度", fmt(entry.confidence.combined))
        Spacer(Modifier.height(6.dp))
        entry.horizons.forEach { horizon ->
            HorizonRow(horizon)
            Spacer(Modifier.height(4.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "历史条件概率（按当前 regime）",
            color = RadarAmber,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        ConditionalBlock(bundle, entry)
    }
}

@Composable
private fun ConditionalBlock(bundle: ResearchBundle, entry: ResearchSymbolEntry) {
    val regime = entry.marketRegimeV2.ifBlank { entry.marketRegime }
    if (regime.isBlank()) {
        Text("当前 regime 不可用", color = RadarTextSecondary, fontSize = 11.sp)
        return
    }
    Text(
        "市场状态：" + TermLabels.regime(regime),
        color = RadarTextSecondary,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        style = TnumStyle,
    )
    val cells = bundle.conditional.filter { it.symbol == entry.symbol && it.regime == regime }
    if (cells.isEmpty()) {
        Text(
            "该 regime 下历史样本不足，条件概率不可用",
            color = RadarTextSecondary,
            fontSize = 11.sp,
        )
        return
    }
    listOf(7, 30).forEach { horizon ->
        val bottom = cells.filter { it.horizonDays == horizon && it.side == "bottom" }
            .sortedBy { it.bucket }
        if (bottom.isEmpty()) return@forEach
        Text(
            horizon.toString() + " 天 · 底部四维分 → 未来净收益为正的历史概率",
            color = RadarTextSecondary,
            fontSize = 10.sp,
        )
        bottom.forEach { cell ->
            Text(
                "  " + TermLabels.bucket(cell.bucket) + "：" + percentText(cell.rate) +
                    "  n_eff " + cell.nEff.toInt() +
                    cell.qualityLabel() +
                    "  95%CI " + ciText(cell),
                color = RadarTextPrimary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                style = TnumStyle,
            )
        }
    }
    val top = cells.filter { it.side == "top" && it.horizonDays == 7 }.sortedBy { it.bucket }
    if (top.isNotEmpty()) {
        Text(
            "7 天 · 顶部四维分 → 未来净收益为负的历史概率",
            color = RadarTextSecondary,
            fontSize = 10.sp,
        )
        top.forEach { cell ->
            Text(
                "  " + TermLabels.bucket(cell.bucket) + "：" + percentText(cell.rate) +
                    "  n_eff " + cell.nEff.toInt() +
                    cell.qualityLabel() +
                    "  95%CI " + ciText(cell),
                color = RadarTextPrimary,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                style = TnumStyle,
            )
        }
    }
    Text(
        "条件概率来自历史样本，不是预测保证；n_eff 为重叠标签折算后的独立事件数，样本越少越不可信。",
        color = RadarTextSecondary,
        fontSize = 10.sp,
    )
}

private fun ResearchConditionalCell.qualityLabel(): String =
    if (!nEff.isFinite() || nEff < ResearchConditionalCell.MIN_CONCLUSION_N_EFF) "（偏薄，不单独作结论）" else ""

private fun percentText(value: Double?): String {
    if (value == null || !value.isFinite()) return "-"
    return String.format(java.util.Locale.US, "%.0f%%", value * 100.0)
}

private fun ciText(cell: com.cryptoradar.app.data.local.ResearchConditionalCell): String {
    val lo = cell.ciLo
    val hi = cell.ciHi
    if (lo == null || hi == null) return "-"
    return String.format(java.util.Locale.US, "%.0f%%~%.0f%%", lo * 100.0, hi * 100.0)
}

@Composable
private fun HorizonRow(horizon: ResearchHorizon) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(RadarCard, RoundedCornerShape(8.dp))
            .padding(10.dp),
    ) {
        Text(
            horizon.horizonDays.toString() + " 天预测",
            color = RadarTextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            style = TnumStyle,
        )
        Spacer(Modifier.height(4.dp))
        InfoLine("P_positive", fmt(horizon.pPositive))
        InfoLine("P_negative", fmt(horizon.pNegative))
        InfoLine("预期净收益", fmt(horizon.expectedReturn))
        InfoLine("预期回撤", fmt(horizon.expectedDrawdown))
        InfoLine("尾部风险", fmt(horizon.tailRisk))
        InfoLine("概率口径", horizon.probabilityLabel ?: "-")
        InfoLine("模型", horizon.model ?: "-")
        InfoLine("准入判定", horizon.decision ?: "-")
        InfoLine("OOS Brier / 基准", fmt(horizon.oosBrier) + " / " + fmt(horizon.oosBrierBaseline))
        InfoLine("OOS 有效独立事件", fmt(horizon.neffOos))
    }
}

@Composable
private fun FrozenDecisionCard(bundle: ResearchBundle) {
    ResearchCard(title = "冻结决策层（研究用，非交易指令）") {
        InfoLine("分批方案", bundle.frozenBatchPlan ?: "-")
        InfoLine("仓位权重", bundle.frozenPositionWeights ?: "-")
        InfoLine("风险预算", bundle.frozenRiskBudget ?: "-")
    }
}

@Composable
private fun AdmissionTableCard(bundle: ResearchBundle) {
    ResearchCard(title = "准入结果总览（18 个独立任务）") {
        bundle.tasks.forEach { task ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .width(4.dp)
                        .height(28.dp)
                        .background(decisionColor(task.decision), RoundedCornerShape(2.dp)),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        task.task,
                        color = RadarTextPrimary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        style = TnumStyle,
                    )
                    Text(
                        "模型 " + (task.model ?: "-") + " | OOS Brier " + fmt(task.oosBrier) +
                            " vs 基准 " + fmt(task.m0Brier) + " | ECE " + fmt(task.oosEce),
                        color = RadarTextSecondary,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        style = TnumStyle,
                    )
                }
                Text(
                    task.decision,
                    color = decisionColor(task.decision),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                )
            }
            HorizontalDivider(color = RadarOutline)
        }
    }
}

@Composable
private fun OosCard(bundle: ResearchBundle) {
    ResearchCard(title = "样本外结果（一次性正式评估）") {
        bundle.strategyRows.forEach { row ->
            InfoLine(
                row.name,
                "收益 " + fmt(row.totalReturn) + " | 回撤 " + fmt(row.maxDrawdown) +
                    " | Sharpe " + fmt(row.sharpe) + " | 成交 " + row.nOrders +
                    " | 违规 " + row.constraintViolations,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text("成本敏感性", color = RadarAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        bundle.costSensitivity.forEach { line -> InfoLine("情景", line) }
    }
}

@Composable
private fun HistoryCard(bundle: ResearchBundle) {
    ResearchCard(title = "信号与决策历史（最近记录）") {
        bundle.history.takeLast(12).forEach { row ->
            InfoLine(
                row.date + " " + row.symbol,
                "P_pos30 " + fmt(row.pPositive30) + " | 基线 " + row.baselineBottomScore +
                    "/" + row.baselineTopScore + " | " + row.marketRegime,
            )
        }
        if (bundle.decisions.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("决策记录", color = RadarAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            bundle.decisions.takeLast(6).forEach { row ->
                InfoLine(
                    row.date + " " + row.symbol + " " + row.side,
                    row.status + " | " + row.reason + " | " + fmt(row.notional),
                )
            }
        }
        if (bundle.conflicts.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("冲突处理", color = RadarAmber, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            bundle.conflicts.takeLast(4).forEach { row ->
                InfoLine(row.date + " " + row.symbol, row.type + " -> " + row.resolution)
            }
        }
    }
}

@Composable
private fun AiAuditCard(
    isAuditing: Boolean,
    auditText: String?,
    auditIsError: Boolean,
    targetSymbol: String,
    targetHorizonDays: Int,
    targetOptions: List<String>,
    onTargetSymbolChange: (String) -> Unit,
    onTargetHorizonChange: (Int) -> Unit,
    onAudit: () -> Unit,
) {
    ResearchCard(title = "AI 只读审计（可选）", icon = RadarIconKind.Spark, iconTint = RadarClay) {
        Text(
            text = stringResource(R.string.research_audit_target, targetSymbol, targetHorizonDays),
            style = MaterialTheme.typography.labelMedium,
            color = RadarTextTertiary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            targetOptions.forEach { symbol ->
                val active = symbol == targetSymbol
                Surface(
                    color = if (active) RadarEmerald.copy(alpha = 0.18f) else RadarCardRaised,
                    shape = RoundedCornerShape(RadiusChip),
                    modifier = Modifier.clickable { onTargetSymbolChange(symbol) },
                ) {
                    Text(
                        text = symbol,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) RadarEmerald else RadarTextSecondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HistoricalOddsLookup.supportedHorizons().forEach { days ->
                val active = days == targetHorizonDays
                Surface(
                    color = if (active) RadarEmerald.copy(alpha = 0.18f) else RadarCardRaised,
                    shape = RoundedCornerShape(RadiusChip),
                    modifier = Modifier.clickable { onTargetHorizonChange(days) },
                ) {
                    Text(
                        text = days.toString() + " 天",
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) RadarEmerald else RadarTextSecondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Text(
            "AI 只能读取本快照、解释指标、检查数据异常与逻辑冲突，并提出待研究假设。" +
                "它不能修改预测、不能修改用户仓位、不能修改模型权重与阈值，也不能下单。",
            color = RadarTextSecondary,
            fontSize = 11.sp,
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onAudit,
            enabled = !isAuditing,
            colors = ButtonDefaults.buttonColors(
                containerColor = RadarCardRaised,
                contentColor = RadarEmerald,
            ),
            shape = RoundedCornerShape(8.dp),
        ) {
            Text(if (isAuditing) "审计中..." else "生成只读审计")
        }
        if (!auditText.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            if (auditIsError) {
                Text(
                    AiTextSanitizer.sanitize(auditText),
                    color = RadarCrash,
                    fontSize = 11.sp,
                )
            } else {
                // App 1.1: the verdict becomes a badge plus short bullet points.
                val verdict = AiVerdictParser.parse(AiTextSanitizer.sanitize(auditText))
                Text(
                    text = verdict.label +
                        (if (verdict.detail.isBlank()) "" else "：" + verdict.detail),
                    color = when (verdict.tone) {
                        AiVerdictTone.APPROVED -> RadarEmerald
                        AiVerdictTone.CAUTION -> RadarAmber
                        AiVerdictTone.REJECTED -> RadarCrash
                        AiVerdictTone.UNKNOWN -> RadarTextPrimary
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (verdict.bullets.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    AiBulletList(body = verdict.bullets.joinToString("\n"), accent = RadarTextSecondary)
                }
            }
        }
    }
}

@Composable
private fun ResearchCard(
    title: String,
    icon: RadarIconKind? = null,
    iconTint: androidx.compose.ui.graphics.Color = RadarTextSecondary,
    content: @Composable () -> Unit,
) {
    RadarSurface {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                RadarIcon(kind = icon, tint = iconTint, plate = true)
                Spacer(Modifier.width(SpaceSm))
            }
            RadarCardTitle(title)
        }
        content()
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
    ) {
        Text(
            label,
            color = RadarTextSecondary,
            fontSize = 11.sp,
            modifier = Modifier.width(112.dp),
        )
        Text(
            value,
            color = RadarTextPrimary,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            style = TnumStyle,
        )
    }
}

/**
 * App 1.6: one tone per drift state, shared by the traffic light card and the
 * summary so the same state never shows two colors.
 */
private fun driftTone(status: DriftStatus): androidx.compose.ui.graphics.Color = when (status) {
    DriftStatus.NORMAL -> RadarEmerald
    DriftStatus.WATCH -> RadarAmber
    DriftStatus.DEGRADED -> RadarAmberDeep
    DriftStatus.PAUSED -> RadarCrash
    DriftStatus.NO_BASELINE -> RadarTextSecondary
}

private fun decisionColor(decision: String?): androidx.compose.ui.graphics.Color = when (decision) {
    "PASS" -> RadarEmerald
    "FAIL" -> RadarCrash
    else -> RadarAmber
}

private fun fmt(value: Double?): String {
    if (value == null || !value.isFinite()) return "-"
    return String.format(java.util.Locale.US, "%.4f", value)
}

private fun shortSha(sha: String?): String {
    if (sha.isNullOrBlank()) return "-"
    return sha.take(16) + "..."
}

/**
 * App 1.8: the one line that tells the model what it is auditing.
 *
 * Without it the model picks whichever coin it likes from the snapshot, which
 * is what made the audit feel like it was always talking about Bitcoin.
 */
private fun describeAuditTarget(
    bundle: ResearchBundle,
    symbol: String,
    horizonDays: Int,
    liveScore: Int?,
): String {
    val entry = bundle.symbols.firstOrNull { it.symbol == symbol }
    val regime = entry?.marketRegimeV2?.takeIf { it.isNotBlank() } ?: entry?.marketRegime.orEmpty()
    val odds = HistoricalOddsLookup.lookup(
        bundle = bundle,
        symbol = symbol,
        regime = regime,
        bottomScore = liveScore,
        horizonDays = horizonDays,
    )
    val parts = mutableListOf<String>()
    parts += symbol
    if (regime.isNotBlank()) parts += TermLabels.regime(regime)
    parts += "$horizonDays 天"
    odds?.let {
        parts += "命中「" + TermLabels.bucket(it.bucket) + "」"
        it.rate?.let { rate ->
            parts += String.format(java.util.Locale.US, "历史上涨概率 %.1f%%", rate * 100.0)
        }
        parts += it.cell.nEff.toInt().toString() + " 个独立事件"
    }
    return parts.joinToString(" · ")
}

private fun buildAuditSnapshot(
    bundle: ResearchBundle,
    symbol: String,
    horizonDays: Int,
    liveScore: Int?,
): String {
    val symbols = JSONArray()
    bundle.symbols.forEach { entry ->
        val obj = JSONObject()
        obj.put("symbol", entry.symbol)
        obj.put("date", entry.date)
        obj.put("market_regime", entry.marketRegime)
        obj.put("baseline_bottom_score", entry.baselineBottomScore)
        obj.put("baseline_top_score", entry.baselineTopScore)
        val horizons = JSONArray()
        entry.horizons.forEach { horizon ->
            val h = JSONObject()
            h.put("horizon_days", horizon.horizonDays)
            h.put("p_positive", horizon.pPositive ?: JSONObject.NULL)
            h.put("p_negative", horizon.pNegative ?: JSONObject.NULL)
            h.put("expected_return", horizon.expectedReturn ?: JSONObject.NULL)
            h.put("expected_drawdown", horizon.expectedDrawdown ?: JSONObject.NULL)
            h.put("tail_risk", horizon.tailRisk ?: JSONObject.NULL)
            h.put("probability_label", horizon.probabilityLabel)
            h.put("model", horizon.model)
            h.put("admission_decision", horizon.decision)
            horizons.put(h)
        }
        obj.put("horizons", horizons)
        symbols.put(obj)
    }
    val admission = JSONObject()
    admission.put("admitted", bundle.admitted)
    admission.put("failed", bundle.failed)
    admission.put("insufficient_evidence", bundle.insufficientEvidence)
    admission.put("strategy_decision", bundle.strategyDecision)
    val root = JSONObject()
    // App 1.8: the audit is about ONE coin and ONE period. The target block is
    // the first thing the model reads, so it cannot wander off to another coin.
    val target = JSONObject()
    val entry = bundle.symbols.firstOrNull { it.symbol == symbol }
    val regime = entry?.marketRegimeV2?.takeIf { it.isNotBlank() } ?: entry?.marketRegime.orEmpty()
    val odds = HistoricalOddsLookup.lookup(
        bundle = bundle,
        symbol = symbol,
        regime = regime,
        bottomScore = liveScore,
        horizonDays = horizonDays,
    )
    target.put("symbol", symbol)
    target.put("horizon_days", horizonDays)
    target.put("market_regime", regime)
    target.put("market_regime_cn", TermLabels.regime(regime))
    target.put("current_bottom_score", liveScore ?: JSONObject.NULL)
    target.put("score_band_cn", odds?.let { TermLabels.bucket(it.bucket) } ?: JSONObject.NULL)
    target.put("historical_up_probability", odds?.rate ?: JSONObject.NULL)
    target.put("historical_up_probability_n_eff", odds?.cell?.nEff ?: JSONObject.NULL)
    target.put("historical_up_probability_ci_low", odds?.cell?.ciLo ?: JSONObject.NULL)
    target.put("historical_up_probability_ci_high", odds?.cell?.ciHi ?: JSONObject.NULL)
    target.put("note", "只审计这个币种在这个周期下的状态；其他币种只能作为对照")
    root.put("audit_target", target)
    root.put("research_status", bundle.researchStatus)
    root.put("rule_version", bundle.ruleVersion)
    root.put("data_snapshot_id", bundle.dataSnapshotId)
    root.put("admission", admission)
    root.put("symbols", symbols)
    root.put("audit_scope", "read_only_explanation_no_trading_actions")
    return root.toString()
}

/**
 * App 1.0 plain language cards for the research page.
 *
 * The numbers come from the frozen research bundle (read-only). The card only
 * re-packages them for a non-technical reader; nothing here produces a signal.
 */

/** Card 1: how often a similar state was followed by a 30 day gain. */
@Composable
private fun HistoricalOddsCard(
    bundle: ResearchBundle,
    liveBottomScores: Map<String, Int>,
    selectedSymbol: String,
    onSymbolChange: (String) -> Unit,
    selectedHorizon: Int,
    onHorizonChange: (Int) -> Unit,
) {
    // App 1.8: the symbol and the horizon live on the screen, not in this
    // card, so the AI audit below can audit exactly what the user is looking
    // at instead of always talking about the first coin.
    // App 1.4: the card can show the 7 / 30 / 90 day odds of the same score
    // band. A horizon is only offered when the selected symbol and regime
    // actually have cells for it.
    val entry = bundle.symbols.firstOrNull { it.symbol == selectedSymbol }
    val regime = entry?.marketRegimeV2?.takeIf { it.isNotBlank() }
    // App 1.1: three level lookup (score band -> score>=50 -> regime ALL).
    val liveScore = liveBottomScores[selectedSymbol]
    val availableHorizons = remember(bundle, selectedSymbol, regime) {
        bundle.conditional
            .filter {
                it.symbol == selectedSymbol &&
                    it.regime == regime &&
                    it.side == HistoricalOddsLookup.SIDE &&
                    it.rate != null
            }
            .map { it.horizonDays }
            .distinct()
            .sorted()
    }
    val horizon = when {
        selectedHorizon in availableHorizons -> selectedHorizon
        HistoricalOddsLookup.DEFAULT_HORIZON_DAYS in availableHorizons ->
            HistoricalOddsLookup.DEFAULT_HORIZON_DAYS
        else -> availableHorizons.firstOrNull() ?: HistoricalOddsLookup.DEFAULT_HORIZON_DAYS
    }
    val odds = remember(bundle, selectedSymbol, liveScore, horizon) {
        HistoricalOddsLookup.lookup(
            bundle = bundle,
            symbol = selectedSymbol,
            regime = regime ?: "",
            bottomScore = liveScore,
            horizonDays = horizon,
        )
    }
    val cell = odds?.cell
    val rate = odds?.rate
    // Keep the shared selection aligned with what this card can actually show.
    LaunchedEffect(horizon, selectedHorizon) {
        if (horizon != selectedHorizon) onHorizonChange(horizon)
    }
    ResearchCard(
        title = stringResource(R.string.research_odds_title),
        icon = RadarIconKind.Chart,
        iconTint = RadarClay,
    ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                bundle.symbols.forEach { symbolEntry ->
                    val active = symbolEntry.symbol == selectedSymbol
                    Surface(
                        color = if (active) RadarEmerald.copy(alpha = 0.18f) else RadarCardRaised,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.clickable { onSymbolChange(symbolEntry.symbol) },
                    ) {
                        Text(
                            text = symbolEntry.symbol,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (active) RadarEmerald else RadarTextSecondary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (availableHorizons.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.research_odds_horizon_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = RadarTextSecondary,
                    )
                    availableHorizons.forEach { days ->
                        val active = days == horizon
                        Surface(
                            color = if (active) RadarEmerald.copy(alpha = 0.18f) else RadarCardRaised,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.clickable { onHorizonChange(days) },
                        ) {
                            Text(
                                text = days.toString() + " 天",
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (active) RadarEmerald else RadarTextSecondary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
            if (rate == null) {
                Text(
                    text = stringResource(R.string.research_odds_no_cell),
                    style = MaterialTheme.typography.bodyMedium,
                    color = RadarTextSecondary,
                )
            } else {
                Text(
                    text = stringResource(R.string.research_odds_up_probability, horizon),
                    style = MaterialTheme.typography.labelLarge,
                    color = RadarTextSecondary,
                )
                Text(
                    text = String.format(java.util.Locale.US, "%.1f%%", rate * 100.0),
                    style = MaterialTheme.typography.displaySmall,
                    color = RadarEmerald,
                    fontWeight = FontWeight.Bold,
                )
                LinearProgressIndicator(
                    progress = { rate.toFloat().coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = RadarEmerald,
                )
                Text(
                    text = if (cell != null && cell.nEff >= 30.0) {
                        stringResource(R.string.research_odds_sample_ok, cell.nEff.toInt())
                    } else {
                        stringResource(
                            R.string.research_odds_sample_low,
                            cell?.nEff?.toInt() ?: 0,
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = RadarTextPrimary,
                )
                val caliber = when {
                    odds.match == OddsBucketMatch.SCORE_BAND -> stringResource(
                        R.string.research_odds_bucket_band,
                        TermLabels.bucket(odds.bucket),
                        odds.cell.n,
                    )
                    odds.match == OddsBucketMatch.SCORE_50_PLUS -> stringResource(
                        R.string.research_odds_bucket_50plus,
                        TermLabels.bucket(odds.bucket),
                        odds.cell.n,
                    )
                    odds.match == OddsBucketMatch.POOLED_SCORE_BAND -> stringResource(
                        R.string.research_odds_bucket_pooled_band,
                        TermLabels.bucket(odds.bucket),
                        odds.cell.n,
                    )
                    odds.match == OddsBucketMatch.POOLED_SCORE_50_PLUS -> stringResource(
                        R.string.research_odds_bucket_pooled_50plus,
                        TermLabels.bucket(odds.bucket),
                        odds.cell.n,
                    )
                    odds.match == OddsBucketMatch.POOLED_REGIME_ALL -> stringResource(
                        R.string.research_odds_bucket_pooled_all,
                        odds.cell.n,
                    )
                    else -> stringResource(R.string.research_odds_bucket_all, odds.cell.n)
                }
                Text(
                    text = stringResource(
                        R.string.research_odds_regime,
                        TermLabels.regime(regime ?: ""),
                    ) + " · " + caliber,
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
                Text(
                    text = stringResource(R.string.research_odds_explain),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextTertiary,
                )
                Text(
                    text = stringResource(
                        R.string.research_odds_detail,
                        cell?.nEff?.let { String.format(java.util.Locale.US, "%.0f", it) } ?: "-",
                        cell?.ciLo?.let { String.format(java.util.Locale.US, "%.2f", it * 100.0) } ?: "-",
                        cell?.ciHi?.let { String.format(java.util.Locale.US, "%.2f", it * 100.0) } ?: "-",
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
            }
    }
}

/** Card 2: the live drift traffic light (A-06.2). */
@Composable
private fun DriftTrafficLightCard(
    assessments: List<DriftAssessment>,
    onExportSnapshots: (() -> Unit)?,
    reviewSymbol: String,
    onDriftReview: (String) -> Unit,
) {
    ResearchCard(
        title = stringResource(R.string.research_drift_title),
        icon = RadarIconKind.Clock,
    ) {
            if (assessments.isEmpty()) {
                Text(
                    text = stringResource(R.string.research_drift_accumulating),
                    style = MaterialTheme.typography.bodyMedium,
                    color = RadarTextSecondary,
                )
            }
            assessments.forEach { assessment ->
                val color = driftTone(assessment.status)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(color = color.copy(alpha = 0.18f), shape = MaterialTheme.shapes.small) {
                            Text(
                                text = assessment.status.label,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = color,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            text = assessment.symbol + " · " +
                                TermLabels.regime(assessment.regime) + " · " +
                                assessment.horizonDays + " 天",
                            style = MaterialTheme.typography.titleSmall,
                            color = RadarTextPrimary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = stringResource(R.string.research_drift_samples, assessment.samples),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Text(
                        text = stringResource(
                            R.string.research_drift_compare,
                            assessment.observedHitRate?.let { String.format(java.util.Locale.US, "%.1f%%", it * 100.0) } ?: "-",
                            assessment.expectedRate?.let { String.format(java.util.Locale.US, "%.1f%%", it * 100.0) } ?: "-",
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = RadarTextPrimary,
                    )
                }
            if (onExportSnapshots != null) {
                OutlinedButton(onClick = onExportSnapshots, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.research_drift_export))
                }
            }
            // App 1.8: the drift review is scoped to the coin the user picked.
            OutlinedButton(
                onClick = { onDriftReview(reviewSymbol) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(R.string.research_drift_review_target, reviewSymbol),
                    color = RadarAmber,
                )
            }
        }
    }
}
