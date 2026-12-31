package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Reference focal strip over the preview: separate dark pills in one row —
 * 1x, circled exposure priority (A/M/S/I, tap cycles), focal stops in mm
 * (the selected stop is one tonal step lighter with MM + index dots under
 * the number, as in the reference 24 MM pill), flip (swap glyph) and AF/MF.
 * Every pill is wired; tap a stop or swipe across the row to zoom. Pills
 * shrink together on narrow screens / with many stops so nothing clips.
 */
@Composable
fun FocalStrip(
    stops: List<Float>, current: Float,
    onStop: (Float) -> Unit, onSwipeZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
    exposurePriority: String = "A", focusLabel: String = "AF",
    flipEnabled: Boolean = true,
    onPriority: () -> Unit = {}, onFocus: () -> Unit = {}, onFlip: () -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current
    var lastStop by remember { mutableFloatStateOf(current) }
    val active = if (stops.isEmpty()) -1
        else stops.indices.minByOrNull { abs(stops[it] - current) } ?: 0
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        val gap = 6.dp
        val cells = stops.size + 4 // 1x, priority, flip, AF
        val available = if (maxWidth == Dp.Infinity) 360.dp else maxWidth
        val pillWidth = ((available - gap * (cells - 1)) / cells)
            .coerceIn(40.dp, 56.dp)
        Row(
            Modifier.fillMaxWidth()
                .pointerInput(stops) {
                    detectHorizontalDragGestures { change, dragAmount ->
                        change.consume()
                        onSwipeZoom(exp(dragAmount / 260f))
                        val nearest = stops.minByOrNull { abs(it - current) } ?: current
                        if (abs(nearest - lastStop) > 0.01f) {
                            lastStop = nearest
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally)
        ) {
            // 1x reset
            FocalPill(pillWidth, abs(current - 1f) < 0.02f, "Zoom 1x", onClick = { onStop(1f) }) {
                Text(
                    "1\u00D7", color = CamTokens.Ink, style = CamType.Label,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            // Circled exposure priority, tap cycles A -> M -> S -> I
            FocalPill(
                pillWidth, exposurePriority != "A",
                "Exposure priority $exposurePriority, tap to change", onClick = onPriority
            ) {
                Box(
                    Modifier.size(30.dp).border(1.2.dp, CamTokens.Muted, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        exposurePriority, color = CamTokens.Ink,
                        style = CamType.LabelSmall, maxLines = 1
                    )
                }
            }
            // Focal stops
            stops.forEachIndexed { i, s ->
                val selected = i == active
                val mm = (24f * s).roundToInt()
                FocalPill(pillWidth, selected, "${mm}mm focal length", onClick = { onStop(s) }) {
                    Column(
                        Modifier.padding(horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            mm.toString(),
                            color = if (selected) CamTokens.Ink else CamTokens.Muted,
                            style = CamType.Value.copy(
                                fontWeight = if (selected) FontWeight.SemiBold
                                    else FontWeight.Medium
                            ),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        if (selected) {
                            Text(
                                "MM", color = CamTokens.Muted, style = CamType.Micro,
                                fontSize = 7.sp, lineHeight = 8.sp, maxLines = 1
                            )
                            Spacer(Modifier.height(2.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Box(Modifier.size(3.dp).clip(CircleShape)
                                    .background(CamTokens.Ink))
                                Box(Modifier.size(3.dp).clip(CircleShape)
                                    .background(CamTokens.Faint))
                            }
                        }
                    }
                }
            }
            // Flip camera (reference swap glyph)
            FocalPill(
                pillWidth, false, "Switch camera",
                enabled = flipEnabled, onClick = onFlip
            ) {
                Icon(
                    CamIcons.Swap, null, Modifier.size(20.dp),
                    tint = if (flipEnabled) CamTokens.Ink else CamTokens.Faint
                )
            }
            // AF / MF
            FocalPill(
                pillWidth, focusLabel == "MF",
                "Focus mode $focusLabel, tap to toggle", onClick = onFocus
            ) {
                Text(
                    focusLabel, color = CamTokens.Ink, style = CamType.Code,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** One dark focal pill: tonal step + hairline, pressed state via MatteSurface. */
@Composable
private fun FocalPill(
    width: Dp, selected: Boolean, description: String,
    enabled: Boolean = true, onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    MatteSurface(
        Modifier.width(width).height(52.dp), shape,
        selected = selected, enabled = enabled, onClick = onClick,
        contentDescription = description,
        faceOverride = if (selected)
            listOf(androidx.compose.ui.graphics.Color(0xFF333333),
                androidx.compose.ui.graphics.Color(0xFF2A2A2A))
            else listOf(androidx.compose.ui.graphics.Color(0xFF1C1C1C),
                androidx.compose.ui.graphics.Color(0xFF141414)),
        borderOverride = if (selected) CamTokens.SelectedBorder else CamTokens.Hairline,
        shadowDp = 2.dp,
        content = content
    )
}

@Preview(name = "MatteFocalStrip", showBackground = true, backgroundColor = 0xFF222222, widthDp = 393)
@Composable
private fun FocalPreview() = CkmraComposeTheme {
    Box(Modifier.padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
        FocalStrip(
            listOf(0.75f, 1f, 2.9f), 1f, {}, {},
            exposurePriority = "M", focusLabel = "AF"
        )
    }
}
