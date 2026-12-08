package com.cryptoradar.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.cryptoradar.app.R
import com.cryptoradar.app.domain.model.BottomScoreResult
import com.cryptoradar.app.domain.engine.AiVerdict
import com.cryptoradar.app.domain.engine.AiVerdictParser
import com.cryptoradar.app.domain.engine.AiVerdictTone
import com.cryptoradar.app.domain.engine.CockpitStatusComposer
import com.cryptoradar.app.domain.engine.PositionCapLinker
import com.cryptoradar.app.domain.model.AiAuditRequestContext
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.AiSuggestedTier
import com.cryptoradar.app.domain.model.BatchPlanAuditSnapshot
import com.cryptoradar.app.domain.model.BatchCalculatorMode
import com.cryptoradar.app.domain.model.StructuredRiskAudit
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.TopScoreResult
import com.cryptoradar.app.domain.model.TrendVolPositionCap
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarCardRaised
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarDown
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import com.cryptoradar.app.ui.theme.RadarUp
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val FLASH_ALPHA = 0.22f
private const val FLASH_DURATION_MILLIS = 220

private val priceFormatters: Map<String, DecimalFormat> by lazy {
    listOf("#,##0.00", "#,##0.000", "#,##0.####", "0.########").associateWith { pattern ->
        DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.US))
    }
}

private val clockFormat: SimpleDateFormat by lazy { SimpleDateFormat("HH:mm:ss", Locale.CHINA) }

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun MarketCard(
    market: SymbolMarketState,
    bottomAlertThreshold: Int,
    topAlertThreshold: Int,
    batchFirstOrderDiscountPercent: Int,
    batchStepDeclinePercent: Int,
    batchTierCount: Int,
    scoreMode: AiScoreMode,
    onScoreModeChange: (AiScoreMode) -> Unit,
    expanded: Boolean,
    isStale: Boolean,
    onToggle: () -> Unit,
    onLongClick: () -> Unit,
    onDelete: () -> Unit,
    onDeepSeekAudit: (String, AiAuditRequestContext) -> Unit,
    onApplyAiSuggestedTiers: (String, BatchCalculatorMode?, List<AiSuggestedTier>?) -> Unit,
    onUpdateBatchStrategy: (Int, Int, Int) -> Unit,
    /** Local budget / position inputs for the cockpit strip (App 1.0). */
    totalBudgetUsdt: Double? = null,
    positionUsdt: Double? = null,
    positionPercent: Double? = null,
    /** False collapses the AI block into a single hint line. */
    hasDeepSeekKey: Boolean = false,
    onSavePositionBudget: (Double?, Double?) -> Unit = { _, _ -> },
) {
    val flashAlpha = remember(market.symbol) { Animatable(0f) }
    var flashColor by remember(market.symbol) { mutableStateOf(RadarUp) }
    val selectedScoreTab = if (scoreMode == AiScoreMode.BOTTOM) 0 else 1
    var calculatorPlan by remember(market.symbol) { mutableStateOf<BatchPlanAuditSnapshot?>(null) }
    // App 1.0: the "one click into the calculator" request (amount + request id).
    var calculatorPrefill by remember { mutableStateOf<Pair<Long, Double>?>(null) }

    // A single long-lived collector per card. snapshotFlow conflates while animateTo suspends, so
    // the animation always runs to completion instead of being restarted by every 250ms tick.
    LaunchedEffect(market.symbol) {
        var previous: Double? = market.latestPrice
        snapshotFlow { market.latestPrice }.collect { current ->
            val before = previous
            if (before != null && current != null && current != before) {
                flashColor = if (current > before) RadarUp else RadarDown
                flashAlpha.snapTo(FLASH_ALPHA)
                flashAlpha.animateTo(0f, animationSpec = tween(durationMillis = FLASH_DURATION_MILLIS))
            }
            previous = current
        }
    }

    val containerColor = if (flashAlpha.value > 0f) {
        flashColor.copy(alpha = flashAlpha.value).compositeOver(RadarCard)
    } else {
        RadarCard
    }
    val score = market.score?.totalScore ?: 0
    val topScore = market.topScore?.totalScore
    val bottomAlertActive = market.score?.totalScore?.let { it >= bottomAlertThreshold } == true
    val topAlertActive = topScore?.let { it >= topAlertThreshold } == true
    val topIsPrimary = when {
        topAlertActive && !bottomAlertActive -> true
        bottomAlertActive && !topAlertActive -> false
        else -> topScore != null && (market.score == null || topScore >= score)
    }
    val primaryScore = if (topIsPrimary) topScore ?: score else score
    val primaryColor = if (topIsPrimary) {
        topZoneColor(primaryScore, topAlertThreshold)
    } else {
        bottomZoneColor(primaryScore, bottomAlertThreshold)
    }

    val dismissState = rememberSwipeToDismissBoxState()
    // `confirmValueChange` is deprecated; observing the settled anchor keeps the swipe future-proof.
    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            onDelete()
            dismissState.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(RadarCrash.copy(alpha = 0.18f))
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Text(
                    text = stringResource(R.string.swipe_delete_label, market.symbol),
                    color = RadarCrash,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            border = BorderStroke(1.dp, RadarOutline),
            colors = CardDefaults.cardColors(containerColor = containerColor),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = onToggle,
                        onLongClick = onLongClick,
                    )
                    .padding(18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = market.symbol,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text(
                                text = stringResource(R.string.market_quote_suffix),
                                style = MaterialTheme.typography.labelLarge,
                                color = RadarTextSecondary,
                            )
                        }
                        Spacer(modifier = Modifier.height(7.dp))
                        Text(
                            text = market.latestPrice?.let(::formatMarketPrice)
                                ?: stringResource(R.string.value_placeholder),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = RadarTextPrimary,
                        )
                        Spacer(modifier = Modifier.height(7.dp))
                        Change24hBadge(changePercent = market.change24hPercent)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ScoreRing(
                            score = primaryScore,
                            hasScore = market.score != null || market.topScore != null,
                            color = primaryColor,
                            label = stringResource(
                                if (topIsPrimary) R.string.score_ring_top_label else R.string.score_ring_bottom_label,
                            ),
                        )
                        Spacer(modifier = Modifier.height(5.dp))
                        ScoreBadge(
                            text = stringResource(
                                R.string.score_bottom_short,
                                market.score?.totalScore?.toString()
                                    ?: stringResource(R.string.value_placeholder),
                            ),
                            color = RadarEmerald,
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        ScoreBadge(
                            text = stringResource(
                                R.string.score_top_short,
                                market.topScore?.totalScore?.toString()
                                    ?: stringResource(R.string.value_placeholder),
                            ),
                            color = RadarCrash,
                        )
                    }
                }

                market.flashCrash?.let { alert ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        color = RadarCrash.copy(alpha = 0.15f),
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.flash_crash_badge,
                                formatDecimal(alert.dropPercent, 2),
                            ),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                            color = RadarCrash,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }

                // App 1.0: one-line cockpit conclusion (deterministic, local, no AI).
                val cockpitBrief = CockpitStatusComposer.compose(
                    trendUp = market.trendVolPositionCap?.trendUp,
                    capWeight = market.trendVolPositionCap?.targetWeight,
                    bottomScore = market.score?.totalScore,
                    topScore = market.topScore?.totalScore,
                    flashCrashDropPercent = market.flashCrash?.dropPercent,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = cockpitBrief.headline,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (cockpitBrief.isDefensive) RadarAmber else RadarTextPrimary,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.cockpit_disclaimer),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = fundingText(market),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Text(
                        text = if (expanded) {
                            stringResource(R.string.details_collapse)
                        } else {
                            stringResource(R.string.details_expand)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarEmerald,
                    )
                }
                Spacer(modifier = Modifier.height(5.dp))
                Text(
                    text = lastTickText(market, isStale),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isStale) RadarAmber else RadarTextSecondary,
                )
                if (market.score != null || market.topScore != null) {
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = if (topIsPrimary) {
                            market.topScore?.statusLabel.orEmpty()
                        } else {
                            market.score?.statusLabel.orEmpty()
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = primaryColor,
                    )
                }
                market.errorMessage?.let { error ->
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = error,
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarCrash,
                    )
                }

                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    ExpandedMarketDetails(
                        market = market,
                        onDeepSeekAudit = {
                            onDeepSeekAudit(
                                market.symbol,
                                AiAuditRequestContext(
                                    scoreMode = if (selectedScoreTab == 0) AiScoreMode.BOTTOM else AiScoreMode.TOP,
                                    batchPlan = calculatorPlan,
                                ),
                            )
                        },
                        selectedScoreTab = selectedScoreTab,
                        onSelectedScoreTabChange = { onScoreModeChange(if (it == 0) AiScoreMode.BOTTOM else AiScoreMode.TOP) },
                        onApplyAiSuggestedTiers = { tiers ->
                            onApplyAiSuggestedTiers(
                                market.symbol,
                                market.aiAuditCalculatorMode ?: BatchCalculatorMode.ENTRY,
                                tiers,
                            )
                        },
                        firstOrderDiscountPercent = batchFirstOrderDiscountPercent,
                        stepDeclinePercent = batchStepDeclinePercent,
                        tierCount = batchTierCount,
                        calculatorPlan = calculatorPlan,
                        onUpdateBatchStrategy = onUpdateBatchStrategy,
                        onCalculatorPlanChanged = { if (calculatorPlan != it) calculatorPlan = it },
                        onClearAiTiers = {
                            onApplyAiSuggestedTiers(market.symbol, null, null)
                        },
                        totalBudgetUsdt = totalBudgetUsdt,
                        positionUsdt = positionUsdt,
                        positionPercent = positionPercent,
                        hasDeepSeekKey = hasDeepSeekKey,
                        onSavePositionBudget = onSavePositionBudget,
                        calculatorPrefill = calculatorPrefill,
                        onPrefillCalculator = { amount ->
                            calculatorPrefill = System.currentTimeMillis() to amount
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun Change24hBadge(changePercent: Double?) {
    val color = when {
        changePercent == null -> RadarTextSecondary
        changePercent > 0.0 -> RadarUp
        changePercent < 0.0 -> RadarDown
        else -> RadarTextSecondary
    }
    Surface(color = color.copy(alpha = 0.12f), shape = MaterialTheme.shapes.small) {
        Text(
            text = changePercent?.let { stringResource(R.string.change_24h, formatSigned(it, 2)) }
                ?: stringResource(R.string.change_24h_waiting),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            color = color,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ScoreRing(score: Int, hasScore: Boolean, color: Color, label: String) {
    val safeScore = score.coerceIn(0, 100)
    Box(modifier = Modifier.size(82.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 7.dp.toPx()
            drawArc(
                color = RadarOutline,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (hasScore) {
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = safeScore * 3.6f,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            AnimatedContent(
                targetState = safeScore,
                transitionSpec = {
                    (slideInVertically { it / 2 } + fadeIn(tween(160))) togetherWith
                        (slideOutVertically { -it / 2 } + fadeOut(tween(120)))
                },
                label = "score_value_transition",
            ) { animatedScore ->
                Text(
                    text = if (hasScore) animatedScore.toString() else stringResource(R.string.value_placeholder),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = if (hasScore) color else RadarTextSecondary,
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
        }
    }
}

@Composable
private fun ExpandedMarketDetails(
    market: SymbolMarketState,
    onDeepSeekAudit: () -> Unit,
    selectedScoreTab: Int,
    onSelectedScoreTabChange: (Int) -> Unit,
    onApplyAiSuggestedTiers: (List<AiSuggestedTier>) -> Unit,
    firstOrderDiscountPercent: Int,
    stepDeclinePercent: Int,
    tierCount: Int,
    calculatorPlan: BatchPlanAuditSnapshot?,
    onUpdateBatchStrategy: (Int, Int, Int) -> Unit,
    onCalculatorPlanChanged: (BatchPlanAuditSnapshot) -> Unit,
    onClearAiTiers: () -> Unit,
    /** App 1.0: local budget / position inputs. */
    totalBudgetUsdt: Double? = null,
    positionUsdt: Double? = null,
    positionPercent: Double? = null,
    /** False collapses the AI block into a single hint line. */
    hasDeepSeekKey: Boolean = false,
    onSavePositionBudget: (Double?, Double?) -> Unit = { _, _ -> },
    /** App 1.0: the "one click into the calculator" request. */
    calculatorPrefill: Pair<Long, Double>? = null,
    onPrefillCalculator: (Double) -> Unit = {},
) {
    val clipboardManager = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val haptics = LocalHapticFeedback.current
    Column(modifier = Modifier.padding(top = 14.dp)) {
        HorizontalDivider(color = RadarOutline.copy(alpha = 0.6f))
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.section_score_factors),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedScoreTab == 0,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelectedScoreTabChange(0)
                },
                label = { Text(stringResource(R.string.score_tab_bottom)) },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = selectedScoreTab == 1,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelectedScoreTabChange(1)
                },
                label = { Text(stringResource(R.string.score_tab_top)) },
                modifier = Modifier.weight(1f),
            )
        }
        // App 1.0: the four dimension detail grid is collapsed by default.
        var showDimensions by rememberSaveable(market.symbol) { mutableStateOf(false) }
        TextButton(onClick = { showDimensions = !showDimensions }) {
            Text(
                stringResource(
                    if (showDimensions) R.string.cockpit_hide_dimensions
                    else R.string.cockpit_show_dimensions,
                ),
            )
        }
        AnimatedVisibility(visible = showDimensions) {
            when (selectedScoreTab) {
                0 -> market.score?.let { result -> ScoreDimensions(result = result) }
                else -> market.topScore?.let { result -> TopScoreDimensions(result = result) }
            }
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.section_price_structure),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(modifier = Modifier.height(6.dp))
        MarketChart(
            dailyCandles = market.dailyCandles,
            orderLevels = calculatorPlan?.tiers?.map { ChartOrderLevel(it.price, "L${it.level}") }.orEmpty(),
            isDistributionPlan = calculatorPlan?.mode == BatchCalculatorMode.DISTRIBUTION,
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp),
        )
        market.trendVolPositionCap?.let { cap ->
            Spacer(Modifier.height(10.dp))
            TrendVolPositionRow(cap = cap)
        }
        Spacer(Modifier.height(12.dp))
        PositionCapStrip(
            capWeight = market.trendVolPositionCap?.targetWeight,
            totalBudgetUsdt = totalBudgetUsdt,
            positionUsdt = positionUsdt,
            positionPercent = positionPercent,
            onSave = onSavePositionBudget,
            onPrefillCalculator = onPrefillCalculator,
        )
        Spacer(modifier = Modifier.height(14.dp))
        if (!hasDeepSeekKey) {
            // App 1.0: without a key the AI area stays a single quiet line.
            Text(
                text = stringResource(R.string.ai_key_missing_hint),
                style = MaterialTheme.typography.labelMedium,
                color = RadarTextSecondary,
            )
        } else {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = RadarCard,
            shape = MaterialTheme.shapes.large,
            border = BorderStroke(1.dp, RadarOutline),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.ai_audit_button),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (market.aiAuditUsesReasoner) {
                        Surface(color = RadarCrash.copy(alpha = 0.14f), shape = MaterialTheme.shapes.small) {
                            Text(
                                stringResource(R.string.ai_reasoner_badge),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = RadarCrash,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onDeepSeekAudit,
                    enabled = !market.isAiAuditing,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (market.isAiAuditing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.ai_audit_loading))
                    } else {
                        Text(stringResource(R.string.ai_audit_run))
                    }
                }
                market.aiAuditError?.let { error ->
                    Text(error, style = MaterialTheme.typography.bodySmall, color = RadarCrash)
                }
                market.aiAuditResult?.let { auditResult ->
                    val auditText = auditResult.toDisplayText()
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = RadarCardRaised,
                        shape = MaterialTheme.shapes.medium,
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            // App 1.0: verdict + blind spot + (collapsed) reasoning.
                            val verdict = AiVerdictParser.parse(auditResult.disciplineCheck)
                            AiVerdictBlock(verdict = verdict)
                            AiAuditSection(
                                title = stringResource(R.string.ai_risk_blind_spot),
                                body = auditResult.counterEvidence,
                                accent = RadarCrash,
                            )
                            market.aiAuditReasoning?.let { reasoning ->
                                var reasoningExpanded by remember { mutableStateOf(false) }
                                TextButton(onClick = { reasoningExpanded = !reasoningExpanded }) {
                                    Text(
                                        stringResource(
                                            if (reasoningExpanded) R.string.ai_reasoning_hide
                                            else R.string.ai_reasoning_show,
                                        ),
                                    )
                                }
                                AnimatedVisibility(visible = reasoningExpanded) {
                                    Text(
                                        text = reasoning,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = RadarTextSecondary,
                                    )
                                }
                            }
                            if (auditResult.suggestedTiers.isNotEmpty()) {
                            AiAuditSection(
                                title = stringResource(R.string.ai_tier_suggestions),
                                body = if (auditResult.suggestedTiers.isEmpty()) {
                                    stringResource(R.string.ai_no_tier_suggestions)
                                } else {
                                    auditResult.suggestedTiers.mapIndexed { index, tier ->
                                        stringResource(
                                            R.string.ai_suggested_tier_line,
                                            index + 1,
                                            String.format(java.util.Locale.US, "%.1f", tier.discount),
                                            String.format(java.util.Locale.US, "%.1f", tier.weight),
                                        )
                                    }.joinToString("\n")
                                },
                                accent = RadarEmerald,
                            )
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        if (auditResult.suggestedTiers.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onApplyAiSuggestedTiers(auditResult.suggestedTiers)
                                },
                            ) { Text(stringResource(R.string.ai_apply_tiers)) }
                        }
                        TextButton(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                clipboardManager?.setPrimaryClip(
                                    ClipData.newPlainText("CryptoRadar AI audit", auditText),
                                )
                            },
                        ) { Text(stringResource(R.string.ai_audit_copy)) }
                        TextButton(onClick = onDeepSeekAudit, enabled = !market.isAiAuditing) {
                            Text(stringResource(R.string.ai_audit_refresh))
                        }
                    }
                }
            }
        }
        }
        Spacer(modifier = Modifier.height(14.dp))
        BatchCalculatorCard(
            market = market,
            firstOrderDiscountPercent = firstOrderDiscountPercent,
            stepDeclinePercent = stepDeclinePercent,
            tierCount = tierCount,
            onPlanSnapshotChanged = onCalculatorPlanChanged,
            onStrategyChange = onUpdateBatchStrategy,
            onClearAiTiers = onClearAiTiers,
            prefillEntryBudgetUsdt = calculatorPrefill?.second,
            prefillRequestId = calculatorPrefill?.first ?: 0L,
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.hint_delete_symbol),
            modifier = Modifier.align(Alignment.CenterHorizontally),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
    }
}

@Composable
private fun AiAuditSection(title: String, body: String, accent: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = accent, fontWeight = FontWeight.SemiBold)
        AiBulletList(body = body, accent = accent)
    }
}

/**
 * Renders a multi line audit answer as a spaced bullet list (App 1.1).
 *
 * The AI is asked for short "- " lines; a single line stays a plain paragraph.
 */
@Composable
internal fun AiBulletList(body: String, accent: Color) {
    val items = AiVerdictParser.bulletItems(body)
    if (items.size <= 1) {
        Text(
            text = body.trim(),
            style = MaterialTheme.typography.bodyMedium,
            color = RadarTextPrimary,
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items.forEach { item ->
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    text = "•",
                    style = MaterialTheme.typography.bodyMedium,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodyMedium,
                    color = RadarTextPrimary,
                )
            }
        }
    }
}

private fun StructuredRiskAudit.toDisplayText(): String = buildString {
    appendLine("【纪律校验】")
    appendLine(disciplineCheck)
    appendLine("【核心矛盾与反证】")
    appendLine(counterEvidence)
    if (suggestedTiers.isNotEmpty()) {
        appendLine("【挂单修正建议】")
        suggestedTiers.forEachIndexed { index, tier ->
            appendLine("${index + 1}档：折扣 ${String.format(java.util.Locale.US, "%.1f", tier.discount)}% · 权重 ${String.format(java.util.Locale.US, "%.1f", tier.weight)}%")
        }
    }
}.trim()

@Composable
private fun ScoreDimensions(result: BottomScoreResult) {
    val mayer = result.mayerDimension
    val rsi = result.rsiDimension
    val funding = result.fundingDimension
    val fearGreed = result.fearGreedDimension
    val placeholder = stringResource(R.string.value_placeholder)
    val maLabel = if (mayer.isPartialSma) {
        stringResource(R.string.ma_partial, mayer.smaPeriodUsed)
    } else {
        stringResource(R.string.ma_full)
    }
    ScoreDimensionGrid(
        listOf(
            FactorPresentation(
                stringResource(R.string.dim_mayer_title),
                stringResource(
                    R.string.mayer_value,
                    formatNullable(mayer.mayerMultiple, 3, placeholder),
                    maLabel,
                    formatPriceNullable(mayer.sma200, placeholder),
                ),
                mayer.score,
                mayer.maxScore,
            ),
            FactorPresentation(
                stringResource(R.string.dim_rsi_title),
                stringResource(
                    R.string.rsi_value,
                    formatNullable(rsi.dailyRsi14, 1, placeholder),
                    formatNullable(rsi.weeklyRsi14, 1, placeholder),
                ),
                rsi.score,
                rsi.maxScore,
            ),
            FactorPresentation(
                stringResource(R.string.dim_funding_title),
                stringResource(
                    R.string.funding_value,
                    formatSigned(funding.fundingRatePercent, 4),
                    if (funding.isFallbackZero) stringResource(R.string.funding_suffix_fallback) else "",
                ),
                funding.score,
                funding.maxScore,
            ),
            FactorPresentation(
                stringResource(R.string.dim_fng_title),
                stringResource(
                    R.string.fng_value,
                    fearGreed.indexValue?.toString() ?: placeholder,
                    fearGreed.classification ?: stringResource(R.string.fng_waiting_data),
                ),
                fearGreed.score,
                fearGreed.maxScore,
            ),
        ),
    )
}

@Composable
private fun TopScoreDimensions(result: TopScoreResult) {
    val mayer = result.mayerDimension
    val rsi = result.rsiDimension
    val funding = result.fundingDimension
    val fearGreed = result.fearGreedDimension
    val placeholder = stringResource(R.string.value_placeholder)
    val maLabel = if (mayer.isPartialSma) {
        stringResource(R.string.ma_partial, mayer.smaPeriodUsed)
    } else {
        stringResource(R.string.ma_full)
    }
    ScoreDimensionGrid(
        listOf(
            FactorPresentation(
                stringResource(R.string.dim_mayer_title),
                stringResource(R.string.mayer_value, formatNullable(mayer.mayerMultiple, 3, placeholder), maLabel, formatPriceNullable(mayer.sma200, placeholder)),
                mayer.score,
                mayer.maxScore,
                RadarCrash,
            ),
            FactorPresentation(
                stringResource(R.string.dim_rsi_title),
                stringResource(R.string.rsi_value, formatNullable(rsi.dailyRsi14, 1, placeholder), formatNullable(rsi.weeklyRsi14, 1, placeholder)),
                rsi.score,
                rsi.maxScore,
                RadarCrash,
            ),
            FactorPresentation(
                stringResource(R.string.dim_funding_title),
                stringResource(
                    R.string.funding_value,
                    formatSigned(funding.fundingRatePercent, 4),
                    if (funding.isFallbackZero) stringResource(R.string.funding_suffix_fallback) else "",
                ),
                funding.score,
                funding.maxScore,
                RadarCrash,
            ),
            FactorPresentation(
                stringResource(R.string.dim_fng_title),
                stringResource(R.string.fng_value, fearGreed.indexValue?.toString() ?: placeholder, fearGreed.classification ?: stringResource(R.string.fng_waiting_data)),
                fearGreed.score,
                fearGreed.maxScore,
                RadarCrash,
            ),
        ),
    )
}

private data class FactorPresentation(
    val title: String,
    val value: String,
    val score: Int,
    val maxScore: Int,
    val color: Color = RadarEmerald,
)

@Composable
private fun ScoreDimensionGrid(items: List<FactorPresentation>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(2).forEach { rowItems ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { item ->
                    ScoreDimensionRow(
                        title = item.title,
                        value = item.value,
                        score = item.score,
                        maxScore = item.maxScore,
                        color = item.color,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun ScoreDimensionRow(
    title: String,
    value: String,
    score: Int,
    maxScore: Int,
    color: Color = RadarEmerald,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = RadarCardRaised,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, RadarOutline),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    text = stringResource(R.string.dim_score_fraction, score, maxScore),
                    style = MaterialTheme.typography.labelMedium,
                    color = color,
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(text = value, style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { if (maxScore > 0) score.toFloat() / maxScore else 0f },
                modifier = Modifier.fillMaxWidth().height(5.dp),
                color = color,
                trackColor = RadarOutline,
                strokeCap = StrokeCap.Round,
            )
        }
    }
}

private fun bottomZoneColor(score: Int, alertThreshold: Int): Color = when {
    score >= alertThreshold -> RadarEmerald
    score >= 50 -> RadarAmber
    else -> RadarTextSecondary
}

private fun topZoneColor(score: Int, alertThreshold: Int): Color = when {
    score >= alertThreshold -> RadarCrash
    score >= 50 -> RadarAmber
    else -> RadarTextSecondary
}

@Composable
private fun ScoreBadge(text: String, color: Color) {
    Surface(color = color.copy(alpha = 0.13f), shape = MaterialTheme.shapes.small) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun fundingText(market: SymbolMarketState): String {
    val rate = market.fundingRate ?: return stringResource(R.string.funding_waiting)
    val suffix = if (market.isFundingFallbackZero) {
        stringResource(R.string.funding_suffix_fallback)
    } else {
        stringResource(R.string.funding_suffix_realtime)
    }
    return stringResource(R.string.funding_value, formatSigned(rate * 100.0, 4), suffix)
}

@Composable
private fun lastTickText(market: SymbolMarketState, isStale: Boolean): String {
    val receivedAt = market.lastTickReceivedAtMillis
        ?: return stringResource(R.string.last_tick_waiting)
    val clock = remember { clockFormat }
    val formatted = clock.format(Date(receivedAt))
    return if (isStale) {
        stringResource(R.string.connection_stale) + " · " + stringResource(R.string.last_tick, formatted)
    } else {
        stringResource(R.string.last_tick, formatted)
    }
}

internal fun formatMarketPrice(value: Double): String {
    if (!value.isFinite()) return "--"
    val pattern = when {
        kotlin.math.abs(value) >= 1_000.0 -> "#,##0.00"
        kotlin.math.abs(value) >= 100.0 -> "#,##0.000"
        kotlin.math.abs(value) >= 1.0 -> "#,##0.####"
        else -> "0.########"
    }
    return priceFormatters.getValue(pattern).format(value)
}

private fun formatPriceNullable(value: Double?, placeholder: String): String =
    value?.let(::formatMarketPrice) ?: placeholder

private fun formatNullable(value: Double?, decimals: Int, placeholder: String): String =
    value?.takeIf { it.isFinite() }?.let { formatDecimal(it, decimals) } ?: placeholder

private fun formatSigned(value: Double, decimals: Int): String =
    if (value > 0.0) "+${formatDecimal(value, decimals)}" else formatDecimal(value, decimals)

internal fun formatDecimal(value: Double, decimals: Int): String =
    String.format(Locale.US, "%.${decimals}f", value)

/**
 * Read-only S1_EMA reference position cap (App 0.6).
 *
 * A position-sizing reference for an asset that is ALREADY held: it never feeds
 * the four dimension score, never produces an entry signal and never triggers a
 * notification.
 */
@Composable
private fun TrendVolPositionRow(cap: TrendVolPositionCap) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.trend_vol_cap_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (cap.trendUp) {
                stringResource(
                    R.string.trend_vol_cap_up,
                    formatDecimal(cap.rv30 * 100.0, 0) + "%",
                    formatDecimal(cap.targetWeight * 100.0, 0) + "%",
                )
            } else {
                stringResource(R.string.trend_vol_cap_down, "0%")
            },
            style = MaterialTheme.typography.bodySmall,
            color = RadarTextSecondary,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.trend_vol_cap_disclaimer),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
    }
}
/**
 * Local position strip (App 1.0).
 *
 * The budget and the position amount are typed by the user and stored locally;
 * the card only compares them with the read-only S1_EMA reference cap. It never
 * changes a score, never triggers an alert and never places an order.
 */
@Composable
private fun PositionCapStrip(
    capWeight: Double?,
    totalBudgetUsdt: Double?,
    positionUsdt: Double?,
    positionPercent: Double?,
    onSave: (Double?, Double?) -> Unit,
    onPrefillCalculator: (Double) -> Unit,
) {
    var budgetInput by remember { mutableStateOf(totalBudgetUsdt?.let { formatDecimal(it, 2) } ?: "") }
    var positionInput by remember { mutableStateOf(positionUsdt?.let { formatDecimal(it, 2) } ?: "") }
    val link = remember(totalBudgetUsdt, positionUsdt, positionPercent, capWeight) {
        PositionCapLinker.link(totalBudgetUsdt, positionUsdt, positionPercent, capWeight)
    }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.cockpit_position_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = budgetInput,
                onValueChange = { budgetInput = it },
                label = { Text(stringResource(R.string.cockpit_budget_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = positionInput,
                onValueChange = { positionInput = it },
                label = { Text(stringResource(R.string.cockpit_position_amount_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = {
                    onSave(
                        budgetInput.trim().toDoubleOrNull(),
                        positionInput.trim().toDoubleOrNull(),
                    )
                },
            ) { Text(stringResource(R.string.cockpit_position_save)) }
            TextButton(
                onClick = {
                    budgetInput = ""
                    positionInput = ""
                    onSave(null, null)
                },
            ) { Text(stringResource(R.string.cockpit_position_clear)) }
        }
        val gapWeight = link.gapWeight
        val gapText = when {
            link.positionWeight == null || link.capWeight == null ->
                stringResource(R.string.cockpit_position_no_data)
            link.isOverCap -> stringResource(
                R.string.cockpit_position_over,
                formatDecimal((-(gapWeight ?: 0.0)) * 100.0, 1) + "%",
            )
            else -> stringResource(
                R.string.cockpit_position_under,
                link.gapUsdt?.let { formatDecimal(it, 0) + " USDT" }
                    ?: (formatDecimal((gapWeight ?: 0.0) * 100.0, 1) + "%"),
            )
        }
        Text(
            text = gapText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (link.isOverCap) RadarCrash else RadarEmerald,
        )
        val space = link.gapUsdt?.takeIf { it > 0.0 }
        if (space != null) {
            OutlinedButton(onClick = { onPrefillCalculator(space) }) {
                Text(stringResource(R.string.cockpit_prefill_calculator))
            }
        }
    }
}

/** Verdict block of the AI audit card (App 1.0): a badge plus the reason. */
@Composable
private fun AiVerdictBlock(verdict: AiVerdict) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(R.string.ai_verdict_title),
            style = MaterialTheme.typography.labelLarge,
            color = RadarTextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        val accent = when (verdict.tone) {
            AiVerdictTone.APPROVED -> RadarEmerald
            AiVerdictTone.CAUTION -> RadarAmber
            AiVerdictTone.REJECTED -> RadarCrash
            AiVerdictTone.UNKNOWN -> RadarTextSecondary
        }
        Surface(
            color = accent.copy(alpha = 0.16f),
            shape = MaterialTheme.shapes.small,
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = verdict.label,
                    style = MaterialTheme.typography.titleMedium,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                )
                if (verdict.detail.isNotBlank()) {
                    Text(
                        text = verdict.detail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = RadarTextPrimary,
                    )
                }
                if (verdict.bullets.isNotEmpty()) {
                    AiBulletList(body = verdict.bullets.joinToString("\n"), accent = accent)
                }
            }
        }
    }
}

