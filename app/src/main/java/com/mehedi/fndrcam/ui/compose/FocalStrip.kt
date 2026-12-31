package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Reference focal row below the preview: 1.0x pill, M circle (exposure
 * priority), focal stops in mm with the selected stop in a dark chip with
 * dots, flip icon, AF/MF pill. Tap a stop or swipe to zoom smoothly.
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
    val active = stops.indices.minByOrNull { abs(stops[it] - current) } ?: 0
    Row(
        modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // 1.0x pill: tap returns to the 1x stop
        MatteSurface(Modifier.height(44.dp), RoundedCornerShape(14.dp),
            onClick = { onStop(1f) },
            contentDescription = "Zoom ${trimZoom(current)}x, tap for 1x") {
            Text(trimZoom(current) + "×", color = CamTokens.Ink, fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 13.dp))
        }
        // M circle: exposure priority
        MatteSurface(Modifier.size(40.dp), CircleShape, onClick = onPriority,
            contentDescription = "Exposure priority $exposurePriority") {
            Text(exposurePriority, color = CamTokens.Ink, fontSize = 12.sp,
                fontWeight = FontWeight.Medium)
        }
        // Focal stops, swipeable
        Row(
            Modifier.pointerInput(stops) {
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
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            stops.forEachIndexed { i, s ->
                val selected = i == active
                val mm = (24f * s).roundToInt()
                Column(
                    Modifier.width(if (selected) 44.dp else 36.dp).height(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (selected) Color(0xFF232323) else Color.Transparent)
                        .semantics { contentDescription = "${mm}mm, ${trimZoom(s)}x zoom" }
                        .clickable(interactionSource = remember { MutableInteractionSource() },
                            indication = null) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onStop(s)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(mm.toString(),
                        color = if (selected) CamTokens.Ink else CamTokens.Muted,
                        fontSize = if (selected) 15.sp else 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1)
                    if (selected) {
                        Text("MM", color = CamTokens.Muted, fontSize = 6.5.sp,
                            fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, maxLines = 1)
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Box(Modifier.size(3.dp).clip(CircleShape).background(CamTokens.Ink))
                            Box(Modifier.size(3.dp).clip(CircleShape).background(CamTokens.Faint))
                        }
                    }
                }
            }
        }
        // Flip
        Box(Modifier.size(44.dp)
            .semantics { contentDescription = "Switch camera" }
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null, enabled = flipEnabled, onClick = onFlip),
            contentAlignment = Alignment.Center) {
            Icon(CamIcons.Flip, null, Modifier.size(19.dp),
                tint = if (flipEnabled) CamTokens.Ink else CamTokens.Faint)
        }
        // AF / MF pill
        MatteSurface(Modifier.height(44.dp), RoundedCornerShape(14.dp),
            selected = focusLabel == "MF", onClick = onFocus,
            contentDescription = "Focus $focusLabel") {
            Text(focusLabel, color = CamTokens.Ink, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp,
                modifier = Modifier.padding(horizontal = 14.dp))
        }
    }
}

private fun trimZoom(s: Float): String =
    if (abs(s - s.roundToInt()) < 0.01f) s.roundToInt().toString() + ".0"
    else String.format(java.util.Locale.US, "%.1f", s)

@Preview(name = "RefFocalStrip", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun FocalPreview() = CkmraComposeTheme {
    Box(Modifier.matteGround().padding(vertical = 12.dp)) {
        FocalStrip(listOf(0.55f, 1f, 4.2f), 1f, {}, {})
    }
}
