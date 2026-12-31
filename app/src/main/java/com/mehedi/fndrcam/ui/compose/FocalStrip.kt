package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** Focal stops over the preview: tap a stop or swipe to zoom smoothly. mm is 24mm-equivalent. */
@Composable
fun FocalStrip(
    stops: List<Float>, current: Float,
    onStop: (Float) -> Unit, onSwipeZoom: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    if (stops.size <= 1) return
    val haptic = LocalHapticFeedback.current
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var lastStop by remember { mutableFloatStateOf(current) }
    LiquidGlassSurface(modifier.padding(horizontal = 18.dp), RoundedCornerShape(999.dp)) {
    Row(
        Modifier.fillMaxWidth()
            .pointerInput(stops) {
                detectHorizontalDragGestures(
                    onDragEnd = { dragAccum = 0f },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccum += dragAmount
                        onSwipeZoom(kotlin.math.exp(dragAmount / 260f))
                        val nearest = stops.minByOrNull { abs(it - current) } ?: current
                        if (abs(nearest - lastStop) > 0.01f) {
                            lastStop = nearest
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }
                )
            }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Bottom
    ) {
        val active = stops.indices.minByOrNull { abs(stops[it] - current) } ?: 0
        stops.forEachIndexed { i, s ->
            val selected = i == active
            Column(
                Modifier.width(52.dp).heightIn(min = 48.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onStop(s)
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom
            ) {
                Box(Modifier.size(width = if (selected) 14.dp else 0.dp, height = 2.dp)
                    .background(if (selected) Color.White else Color.Transparent))
                Spacer(Modifier.height(3.dp))
                Text((24f * s).roundToInt().toString(),
                    color = if (selected) Color.White else Color(0xB3EDEAE4),
                    fontSize = if (selected) 15.sp else 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                Text(if (s < 1f) ".${(s * 10).roundToInt()}x" else if (s == 1f) "1x" else "${trimZoom(s)}x",
                    color = Color(0x99EDEAE4), fontSize = 8.sp)
                Text("MM", color = Color(0x80EDEAE4), fontSize = 7.sp)
            }
        }
    }
    }
}

private fun trimZoom(s: Float): String =
    if (abs(s - s.roundToInt()) < 0.01f) s.roundToInt().toString() else String.format("%.1f", s)

@Preview(name = "FocalStrip", showBackground = true, backgroundColor = 0xFF0B0B0B, widthDp = 393)
@Composable
private fun FocalPreview() = CkmraComposeTheme {
    Box(Modifier.background(CamTokens.Bg)) { FocalStrip(listOf(0.6f, 1f, 2f, 5f), 1f, {}, {}) }
}
