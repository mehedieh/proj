package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.*

/** Self-timer squircle: off / 3s / 10s. */
@Composable
fun TimerButton(seconds: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TactileSurface(modifier.size(64.dp), androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
        selected = seconds > 0, onClick = onClick, contentDescription = "Self-timer") {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(CamIcons.Timer, null, Modifier.size(24.dp), tint = if (seconds > 0) CamTokens.Accent else CamTokens.Icon)
            if (seconds > 0) Text("${seconds}s", color = CamTokens.Accent, fontSize = 10.sp)
        }
    }
}

enum class DialMode { M, AUTO, WB, EV }

/** Partly off-screen Canvas rotary dial, snapping to M / AUTO / WB / EV with haptics. */
@Composable
fun ModeDial(selected: DialMode, onSelect: (DialMode) -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    val modes = DialMode.values()
    var dragY by remember { mutableFloatStateOf(0f) }
    Box(modifier.width(64.dp).height(96.dp).clipToBounds(), contentAlignment = Alignment.CenterStart) {
        // marker triangle
        Canvas(Modifier.size(10.dp).offset(x = 0.dp)) {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, size.height * 0.25f); lineTo(size.width, size.height / 2f); lineTo(0f, size.height * 0.75f); close()
            }
            drawPath(p, Color.White)
        }
        Box(Modifier.size(126.dp).offset(x = 30.dp)
            .pointerInput(selected) {
                detectTapGestures { offset ->
                    val idx = ((offset.y / size.height) * modes.size).toInt().coerceIn(0, modes.size - 1)
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelect(modes[idx])
                }
            }
            .pointerInput(selected) {
                detectDragGestures(onDragEnd = { dragY = 0f }) { change, drag ->
                    change.consume(); dragY += drag.y
                    if (abs(dragY) > 42f) {
                        val next = (modes.indexOf(selected) + if (dragY > 0) 1 else -1).coerceIn(0, modes.size - 1)
                        if (modes[next] != selected) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(modes[next])
                        }
                        dragY = 0f
                    }
                }
            }) {
            Canvas(Modifier.fillMaxSize()) {
                val c = center; val r = size.minDimension / 2f
                drawCircle(Color(0xFF1A1A1A), r, c)
                // knurled rim
                for (i in 0 until 60) {
                    val a = i * PI / 30
                    val inner = r - 5.dp.toPx(); val outer = r - 1.dp.toPx()
                    drawLine(Color(0xFF2A2A2A),
                        Offset(c.x + inner * cos(a).toFloat(), c.y + inner * sin(a).toFloat()),
                        Offset(c.x + outer * cos(a).toFloat(), c.y + outer * sin(a).toFloat()),
                        strokeWidth = 1.6.dp.toPx())
                }
                drawCircle(Color(0xFF262626), r - 8.dp.toPx(), c, style = Stroke(1.dp.toPx()))
                drawCircle(Color(0xFF111111), r * 0.42f, c)
                drawCircle(Color(0xFF242424), r * 0.42f, c, style = Stroke(1.dp.toPx()))
            }
            // labels along the visible arc
            val angles = listOf(-52f, -18f, 18f, 52f)
            modes.forEachIndexed { i, mode ->
                val a = Math.toRadians((180f + angles[i]).toDouble())
                val radius = 44.dp
                val density = LocalDensity.current
                val x = with(density) { (63.dp + radius * cos(a).toFloat() - 20.dp) }
                val y = with(density) { (63.dp + radius * sin(a).toFloat() - 12.dp) }
                Box(Modifier.offset(x = x, y = y).width(40.dp).height(24.dp), contentAlignment = Alignment.Center) {
                    if (mode == DialMode.AUTO) {
                        Box(Modifier.background(Color(0xFF111111), androidx.compose.foundation.shape.RoundedCornerShape(999.dp))
                            .padding(horizontal = 7.dp, vertical = 2.dp)) {
                            Text("AUTO", color = if (selected == mode) CamTokens.Accent else CamTokens.Ink,
                                fontSize = 9.sp, fontWeight = FontWeight.Medium)
                        }
                    } else {
                        Text(mode.name, color = if (selected == mode) CamTokens.Accent else CamTokens.Muted,
                            fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

/** Ridged horizontal scroll wheel for fine adjustment; one haptic tick per step. */
@Composable
fun ScrollWheel(onStep: (Int) -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    var accum by remember { mutableFloatStateOf(0f) }
    Box(modifier.fillMaxWidth().height(48.dp)
        .background(Color(0xFF141414), androidx.compose.foundation.shape.RoundedCornerShape(CamTokens.Corner))
        .pointerInput(Unit) {
            detectDragGestures(onDragEnd = { accum = 0f }) { change, drag ->
                change.consume(); accum += drag.x
                while (abs(accum) > 18f) {
                    val dir = if (accum > 0) 1 else -1
                    accum -= dir * 18f
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onStep(dir)
                }
            }
        }) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
            val step = 9.dp.toPx()
            var x = 0f
            while (x < size.width) {
                val centre = abs(x - size.width / 2f) < step / 2
                drawLine(if (centre) CamTokens.Accent else Color(0xFF333333),
                    Offset(x, size.height * 0.28f), Offset(x, size.height * 0.72f),
                    strokeWidth = 2.dp.toPx())
                x += step
            }
        }
    }
}

@Preview(name = "TimerDialWheel", showBackground = true, backgroundColor = 0xFF0B0B0B, widthDp = 393)
@Composable
private fun DialPreview() = CkmraComposeTheme {
    Column(Modifier.background(CamTokens.Bg).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TimerButton(3, {})
            Spacer(Modifier.weight(1f))
            ModeDial(DialMode.AUTO, {})
        }
        ScrollWheel({})
    }
}
