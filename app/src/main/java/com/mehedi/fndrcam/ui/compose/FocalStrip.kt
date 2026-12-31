package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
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
 * Minimal focal-length strip over the preview: millimetres only, in a slim
 * solid charcoal pill. Tap a stop or swipe horizontally to zoom smoothly.
 * mm is the 24mm-equivalent focal length.
 */
@Composable
fun FocalStrip(
    stops: List<Float>, current: Float,
    onStop: (Float) -> Unit, onSwipeZoom: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    if (stops.size <= 1) return
    val haptic = LocalHapticFeedback.current
    var lastStop by remember { mutableFloatStateOf(current) }
    val active = stops.indices.minByOrNull { abs(stops[it] - current) } ?: 0
    Box(modifier.fillMaxWidth().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        MatteSurface(Modifier.height(48.dp), RoundedCornerShape(CamTokens.PillCorner)) {
            Row(
                Modifier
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
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                stops.forEachIndexed { i, s ->
                    val selected = i == active
                    val mm = (24f * s).roundToInt()
                    Column(
                        Modifier.width(48.dp).height(48.dp)
                            .semantics { contentDescription = "${mm}mm, ${trimZoom(s)}x zoom" }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onStop(s)
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(CamTokens.PillCorner))
                                .background(
                                    if (selected) Brush.verticalGradient(
                                        listOf(CamTokens.SelectedTop, CamTokens.SelectedBottom)
                                    ) else Brush.verticalGradient(
                                        listOf(Color.Transparent, Color.Transparent)
                                    )
                                )
                                .border(
                                    1.dp,
                                    if (selected) CamTokens.SelectedBorder else Color.Transparent,
                                    RoundedCornerShape(CamTokens.PillCorner)
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                mm.toString(),
                                color = if (selected) CamTokens.Ink else CamTokens.Muted,
                                fontSize = if (selected) 14.sp else 12.5.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Light,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Box(
                            Modifier.size(width = if (selected) 4.dp else 0.dp, height = 4.dp)
                                .clip(RoundedCornerShape(CamTokens.PillCorner))
                                .background(if (selected) CamTokens.Ink else Color.Transparent)
                        )
                    }
                }
            }
        }
    }
}

private fun trimZoom(s: Float): String =
    if (abs(s - s.roundToInt()) < 0.01f) s.roundToInt().toString() else String.format("%.1f", s)

@Preview(name = "MatteFocalStrip", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun FocalPreview() = CkmraComposeTheme {
    Box(Modifier.matteGround().padding(vertical = 12.dp)) {
        FocalStrip(listOf(0.6f, 1f, 2f, 5f), 1f, {}, {})
    }
}
