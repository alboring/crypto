package com.cryptoradar.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarCardRaised
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import com.cryptoradar.app.ui.theme.RadarTextTertiary
import com.cryptoradar.app.ui.theme.RadiusCard
import com.cryptoradar.app.ui.theme.RadiusChip
import com.cryptoradar.app.ui.theme.SpaceLg
import com.cryptoradar.app.ui.theme.SpaceMd
import com.cryptoradar.app.ui.theme.SpaceSm
import com.cryptoradar.app.ui.theme.SpaceXl

/**
 * App 1.6: the shared UI kit.
 *
 * One card, one pill, one icon style, one spacing rhythm - the three screens
 * stop being three different designs.
 */

/** The icon vocabulary of the app. All glyphs are drawn, never font based. */
enum class RadarIconKind {
    Alarms, Scan, Position, History, Advanced, Shield, Target, Bell, Clock,
    Chart, Info, Chevron, Back, Spark, Wallet, Ledger,
}

/** A monochrome glyph inside a soft rounded plate. */
@Composable
fun RadarIcon(
    kind: RadarIconKind,
    tint: Color,
    modifier: Modifier = Modifier,
    plate: Boolean = false,
    size: Dp = 20.dp,
) {
    val content: @Composable () -> Unit = {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val stroke = w * 0.1f
            when (kind) {
                RadarIconKind.Alarms -> {
                    val heights = listOf(0.45f, 0.85f, 0.65f)
                    heights.forEachIndexed { index, ratio ->
                        val bar = w * 0.16f
                        val left = w * 0.22f + index * (w * 0.28f)
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(left, h * (1f - ratio)),
                            size = Size(bar, h * ratio),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(bar / 2f),
                        )
                    }
                }
                RadarIconKind.Chart -> {
                    val heights = listOf(0.35f, 0.7f, 0.5f, 0.9f)
                    heights.forEachIndexed { index, ratio ->
                        val bar = w * 0.15f
                        val left = w * 0.14f + index * (w * 0.23f)
                        drawRoundRect(
                            color = tint,
                            topLeft = Offset(left, h * (1f - ratio)),
                            size = Size(bar, h * ratio),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(bar / 2f),
                        )
                    }
                }
                RadarIconKind.Scan, RadarIconKind.Clock -> {
                    drawArc(
                        color = tint,
                        startAngle = -40f,
                        sweepAngle = 280f,
                        useCenter = false,
                        topLeft = Offset(w * 0.15f, h * 0.15f),
                        size = Size(w * 0.7f, h * 0.7f),
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.5f, h * 0.28f),
                        end = Offset(w * 0.5f, h * 0.54f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
                RadarIconKind.Position, RadarIconKind.Wallet -> {
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(w * 0.16f, h * 0.28f),
                        size = Size(w * 0.68f, h * 0.48f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.1f),
                        style = Stroke(width = stroke),
                    )
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.16f, h * 0.44f),
                        end = Offset(w * 0.84f, h * 0.44f),
                        strokeWidth = stroke,
                    )
                }
                RadarIconKind.History -> {
                    drawCircle(
                        color = tint,
                        radius = w * 0.36f,
                        center = Offset(w * 0.5f, h * 0.5f),
                        style = Stroke(width = stroke),
                    )
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.5f, h * 0.5f),
                        end = Offset(w * 0.5f, h * 0.26f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = tint,
                        start = Offset(w * 0.5f, h * 0.5f),
                        end = Offset(w * 0.7f, h * 0.6f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
                RadarIconKind.Advanced -> {
                    drawCircle(
                        color = tint,
                        radius = w * 0.22f,
                        center = Offset(w * 0.5f, h * 0.5f),
                        style = Stroke(width = stroke),
                    )
                    repeat(4) { index ->
                        val angle = Math.toRadians(index * 90.0 + 45.0)
                        drawLine(
                            color = tint,
                            start = Offset(
                                w * 0.5f + kotlin.math.cos(angle).toFloat() * w * 0.34f,
                                h * 0.5f + kotlin.math.sin(angle).toFloat() * h * 0.34f,
                            ),
                            end = Offset(
                                w * 0.5f + kotlin.math.cos(angle).toFloat() * w * 0.46f,
                                h * 0.5f + kotlin.math.sin(angle).toFloat() * h * 0.46f,
                            ),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }
                }
                RadarIconKind.Shield -> {
                    val path = androidx.compose.ui.graphics.Path().apply {
                        moveTo(w * 0.5f, h * 0.12f)
                        lineTo(w * 0.84f, h * 0.26f)
                        lineTo(w * 0.84f, h * 0.52f)
                        quadraticTo(w * 0.84f, h * 0.82f, w * 0.5f, h * 0.9f)
                        quadraticTo(w * 0.16f, h * 0.82f, w * 0.16f, h * 0.52f)
                        lineTo(w * 0.16f, h * 0.26f)
                        close()
                    }
                    drawPath(path, tint, style = Stroke(width = stroke))
                }
                RadarIconKind.Target -> {
                    drawCircle(color = tint, radius = w * 0.4f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(width = stroke))
                    drawCircle(color = tint, radius = w * 0.16f, center = Offset(w * 0.5f, h * 0.5f))
                }
                RadarIconKind.Bell -> {
                    drawArc(
                        color = tint,
                        startAngle = 180f,
                        sweepAngle = 180f,
                        useCenter = false,
                        topLeft = Offset(w * 0.22f, h * 0.18f),
                        size = Size(w * 0.56f, h * 0.56f),
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                    drawLine(tint, Offset(w * 0.16f, h * 0.76f), Offset(w * 0.84f, h * 0.76f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawCircle(color = tint, radius = w * 0.07f, center = Offset(w * 0.5f, h * 0.85f))
                }
                RadarIconKind.Info -> {
                    drawCircle(color = tint, radius = w * 0.4f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(width = stroke))
                    drawLine(tint, Offset(w * 0.5f, h * 0.46f), Offset(w * 0.5f, h * 0.7f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawCircle(color = tint, radius = w * 0.05f, center = Offset(w * 0.5f, h * 0.3f))
                }
                RadarIconKind.Chevron -> {
                    drawLine(tint, Offset(w * 0.36f, h * 0.16f), Offset(w * 0.68f, h * 0.5f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.68f, h * 0.5f), Offset(w * 0.36f, h * 0.84f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                RadarIconKind.Back -> {
                    drawLine(tint, Offset(w * 0.64f, h * 0.16f), Offset(w * 0.32f, h * 0.5f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.32f, h * 0.5f), Offset(w * 0.64f, h * 0.84f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                RadarIconKind.Ledger -> {
                    val line = w * 0.08f
                    val left = w * 0.18f
                    val right = w * 0.82f
                    listOf(0.22f, 0.5f, 0.78f).forEachIndexed { index, ratio ->
                        val y = h * ratio
                        drawCircle(color = tint, radius = line * 0.9f, center = Offset(left, y))
                        drawLine(
                            color = tint,
                            start = Offset(left + w * 0.14f, y),
                            end = Offset(right, y),
                            strokeWidth = line,
                            cap = StrokeCap.Round,
                        )
                    }
                }
                RadarIconKind.Spark -> {
                    drawLine(tint, Offset(w * 0.12f, h * 0.66f), Offset(w * 0.36f, h * 0.42f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.36f, h * 0.42f), Offset(w * 0.58f, h * 0.56f), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(w * 0.58f, h * 0.56f), Offset(w * 0.88f, h * 0.26f), strokeWidth = stroke, cap = StrokeCap.Round)
                }
            }
        }
    }
    if (plate) {
        Box(
            modifier = modifier
                .size(size + 16.dp)
                .background(RadarCardRaised, RoundedCornerShape(RadiusChip + 2.dp)),
            contentAlignment = Alignment.Center,
        ) { content() }
    } else {
        Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) { content() }
    }
}

/**
 * The one card. Zero elevation, one hairline, generous padding - the app has
 * no shadows anywhere, so the border has to carry the separation.
 */
@Composable
fun RadarSurface(
    modifier: Modifier = Modifier,
    borderColor: Color = RadarOutline,
    containerColor: Color = RadarCard,
    contentPadding: Dp = SpaceLg,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RadiusCard),
        border = BorderStroke(1.dp, borderColor),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(SpaceSm),
        ) { content() }
    }
}

/** An eyebrow label above a group. */
@Composable
fun RadarSectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelMedium,
        color = RadarTextTertiary,
        fontWeight = FontWeight.SemiBold,
    )
}

/** A card title. */
@Composable
fun RadarCardTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.titleMedium,
        color = RadarTextPrimary,
        fontWeight = FontWeight.SemiBold,
    )
}

/** A short status pill: a soft plate with the state color. */
@Composable
fun RadarPill(
    text: String,
    tone: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
) {
    Box(
        modifier = modifier
            .background(
                if (filled) tone else tone.copy(alpha = 0.14f),
                RoundedCornerShape(RadiusChip),
            )
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (filled) RadarCard else tone,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** A label / value row; the value is the thing the eye lands on. */
@Composable
fun RadarMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = RadarTextPrimary,
    note: String? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = RadarTextSecondary,
        )
        Spacer(Modifier.weight(1f))
        if (note != null) {
            Text(
                text = note,
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextTertiary,
            )
            Spacer(Modifier.width(SpaceSm))
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = valueColor,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

/** A hairline separator that matches the card border. */
@Composable
fun RadarHairline(modifier: Modifier = Modifier, color: Color = RadarOutline) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color),
    )
}

/** An empty state with an optional action. */
@Composable
fun RadarEmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = SpaceXl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(SpaceSm),
    ) {
        RadarIcon(
            kind = RadarIconKind.Info,
            tint = RadarTextTertiary,
            plate = true,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = RadarTextPrimary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = RadarTextSecondary,
            modifier = Modifier.padding(horizontal = SpaceLg),
        )
        if (action != null) {
            Spacer(Modifier.height(SpaceSm))
            action()
        }
    }
}

/** A tappable row with the app's press feedback. */
@Composable
fun RadarPressable(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    haptic: Boolean = true,
    content: @Composable () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    Box(
        modifier = modifier.clickable {
            if (haptic) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
    ) { content() }
}

/** Small helper so callers do not repeat the unit suffix. */
@Composable
fun RadarUnit(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        color = RadarTextTertiary,
        fontSize = 11.sp,
    )
}
