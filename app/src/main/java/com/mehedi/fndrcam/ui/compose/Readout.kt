package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class ReadoutParam { EV, SHUTTER, KELVIN, TINT, ISO, FOCUS }

data class SliderUiState(
    val title: String, val valueLabel: String, val fraction: Float,
    val minLabel: String, val maxLabel: String, val enabled: Boolean = true,
    val olive: Boolean = false
)

@Composable
private fun ReadoutCell(icon: ImageVector?, text: String, dim: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    Row(modifier.heightIn(min = 24.dp)
        .then(if (onClick != null) Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, Modifier.size(14.dp), tint = CamTokens.Icon); Spacer(Modifier.width(5.dp)) }
        Text(text, color = if (dim) CamTokens.Muted else CamTokens.Ink, fontSize = if (dim) 10.5.sp else 11.5.sp, maxLines = 1)
    }
}

/** Wide matte readout pill; tapping a value opens its slider. Aperture is read-only. */
@Composable
fun ReadoutPill(
    ev: String, shutter: String, aperture: String, kelvin: String, tint: String, iso: String, mode: String,
    manualSupported: Boolean, wbSupported: Boolean,
    onParam: (ReadoutParam) -> Unit, onMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    TactileSurface(modifier, RoundedCornerShape(999.dp)) {
        Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1.05f)) {
                ReadoutCell(CamIcons.Ev, ev, false, { onParam(ReadoutParam.EV) })
                ReadoutCell(null, shutter, true, if (manualSupported) ({ onParam(ReadoutParam.SHUTTER) }) else null)
                ReadoutCell(null, aperture, true, null)
            }
            Column(Modifier.weight(1.15f)) {
                ReadoutCell(CamIcons.Bulb, kelvin, false, if (wbSupported) ({ onParam(ReadoutParam.KELVIN) }) else null)
                ReadoutCell(null, tint, true, if (wbSupported) ({ onParam(ReadoutParam.TINT) }) else null)
                ReadoutCell(null, "ISO $iso", true, if (manualSupported) ({ onParam(ReadoutParam.ISO) }) else null)
            }
            TactileChip(mode, onMode, active = mode != "AUTO")
        }
    }
}

/** Segmented slider panel replacing the pill, large amber value, reset-to-auto + done. */
@Composable
fun SliderPanel(
    state: SliderUiState,
    onFraction: (Float) -> Unit, onResetAuto: () -> Unit, onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    Box(modifier.background(if (state.olive) CamTokens.Olive else CamTokens.FaceBottom, RoundedCornerShape(28.dp))
        .padding(horizontal = 20.dp, vertical = 12.dp)) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.title, color = if (state.olive) CamTokens.Accent else CamTokens.Muted, fontSize = 12.sp)
                    Text(state.valueLabel, color = CamTokens.Accent, fontSize = 26.sp, fontWeight = FontWeight.Medium)
                }
                TactileChip("AUTO ↺", onResetAuto)
                Spacer(Modifier.width(8.dp))
                TactileIconButton(CamIcons.Check, "Done", onDone, width = 48.dp, height = 48.dp, circle = true)
            }
            Spacer(Modifier.height(8.dp))
            Canvas(Modifier.fillMaxWidth().height(48.dp)
                .pointerInput(state.enabled) {
                    if (!state.enabled) return@pointerInput
                    detectTapGestures { offset ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onFraction((offset.x / size.width).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(state.enabled) {
                    if (!state.enabled) return@pointerInput
                    detectDragGestures { change, _ ->
                        change.consume()
                        onFraction((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                }) {
                val segments = 36
                val cy = size.height / 2f
                for (i in 0 until segments) {
                    val x = size.width * i / (segments - 1)
                    val on = i.toFloat() / (segments - 1) <= state.fraction
                    val h = if (i % 6 == 0) 14.dp.toPx() else 8.dp.toPx()
                    drawLine(if (on) CamTokens.Accent else Color(0xFF3A3A3A),
                        Offset(x, cy - h / 2), Offset(x, cy + h / 2), strokeWidth = 2.dp.toPx())
                }
                val tx = size.width * state.fraction.coerceIn(0f, 1f)
                drawLine(CamTokens.Accent, Offset(tx - 11.dp.toPx(), cy), Offset(tx + 11.dp.toPx(), cy), strokeWidth = 2.5.dp.toPx())
                drawLine(CamTokens.Accent, Offset(tx, cy - 8.dp.toPx()), Offset(tx, cy + 8.dp.toPx()), strokeWidth = 2.5.dp.toPx())
            }
            Row(Modifier.fillMaxWidth()) {
                Text(state.minLabel, color = CamTokens.Muted, fontSize = 9.sp)
                Spacer(Modifier.weight(1f))
                Text(state.maxLabel, color = CamTokens.Muted, fontSize = 9.sp)
            }
        }
    }
}

@Preview(name = "ReadoutPill", showBackground = true, backgroundColor = 0xFF0B0B0B, widthDp = 393)
@Composable
private fun ReadoutPreview() = CkmraComposeTheme {
    Box(Modifier.background(CamTokens.Bg).padding(14.dp)) {
        ReadoutPill("+1.0 EV", "1/250", "f/2.8", "5600K", "+0.1 Tint", "400", "AUTO", true, true, {}, {})
    }
}

@Preview(name = "SliderPanel", showBackground = true, backgroundColor = 0xFF0B0B0B, widthDp = 393)
@Composable
private fun SliderPreview() = CkmraComposeTheme {
    Box(Modifier.background(CamTokens.Bg).padding(14.dp)) {
        SliderPanel(SliderUiState("Temperature", "5600k", 0.55f, "2300k", "9000k", olive = true), {}, {}, {})
    }
}
