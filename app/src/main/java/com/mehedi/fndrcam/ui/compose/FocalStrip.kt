package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
 * Kept matte focal pill inside the preview bottom: dark capsule, focal
 * lengths in mm, selected stop in a white oval with black numerals.
 * Tap a stop or swipe the pill to zoom smoothly.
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
    if (stops.size <= 1) return
    val haptic = LocalHapticFeedback.current
    var lastStop by remember { mutableFloatStateOf(current) }
    val active = stops.indices.minByOrNull { abs(stops[it] - current) } ?: 0
    Row(
        modifier.height(48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xE6111111))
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
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        stops.forEachIndexed { i, s ->
            val selected = i == active
            val mm = (24f * s).roundToInt()
            Box(
                Modifier.height(34.dp).widthIn(min = 44.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (selected) Color.White else Color.Transparent)
                    .semantics { contentDescription = "${mm}mm focal length" }
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStop(s)
                    }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(mm.toString(),
                    color = if (selected) Color.Black else Color(0xFFB8B8B8),
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1)
            }
        }
    }
}

@Preview(name = "MatteFocalPill", showBackground = true, backgroundColor = 0xFF222222, widthDp = 393)
@Composable
private fun FocalPreview() = CkmraComposeTheme {
    Box(Modifier.padding(16.dp), contentAlignment = Alignment.Center) {
        FocalStrip(listOf(0.55f, 1f, 1.17f, 1.46f, 2.08f, 3.2f), 1f, {}, {})
    }
}
