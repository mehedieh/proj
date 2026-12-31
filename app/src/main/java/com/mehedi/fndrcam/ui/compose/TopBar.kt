package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties

/** Small monochromatic LED dot-matrix; lit dots follow flash mode (0 off, 1 auto, 2 on, 3 torch). */
@Composable
fun LedGrid(flashMode: Int, modifier: Modifier = Modifier) {
    Canvas(modifier.size(width = 15.dp, height = 27.dp)) {
        val cols = 4; val rows = 6
        val lit = when (flashMode) { 0 -> 0; 1 -> 12; else -> 24 }
        var i = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            val x = size.width * (c + 0.5f) / cols
            val y = size.height * (r + 0.5f) / rows
            val on = i < lit; i++
            drawCircle(
                if (on) Color.White else Color(0xFF333333),
                radius = size.width / cols * 0.26f, center = Offset(x, y)
            )
        }
    }
}

/**
 * Matte top bar: settings circle (tap = quick settings, long-press = all settings),
 * flash circle opening a solid popover with the monochromatic 4-stop switch,
 * centred tappable MP | aspect | format pill (real values: resolution cycles,
 * aspect cycles, format toggles RAW), expand circle for clean view.
 */
@Composable
fun CameraTopBar(
    flashMode: Int, flashEnabled: Boolean,
    formatLabel: String, aspectLabel: String, rawOn: Boolean, rawEnabled: Boolean,
    onSettings: () -> Unit, onSettingsLong: () -> Unit,
    onFlashMode: (Int) -> Unit, onFormat: () -> Unit, onAspect: () -> Unit, onRaw: () -> Unit,
    onClean: () -> Unit,
    modifier: Modifier = Modifier
) {
    var flashOpen by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val modeLabel = listOf("OFF", "AUTO", "ON", "TORCH").getOrElse(flashMode) { "OFF" }
    // formatLabel is the real capture label, e.g. "12.6MP · RAW" or "48MP".
    val mpLabel = formatLabel.substringBefore("·").trim().ifEmpty { formatLabel }
    val fileLabel = if (rawOn) "RAW" else "JPG"
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MatteIconButton(
            CamIcons.Gear, "Quick settings", onSettings,
            width = 48.dp, height = 48.dp, onLongClick = onSettingsLong
        )
        Box {
            MatteIconButton(
                CamIcons.Flash, "Flash mode, $modeLabel", { flashOpen = !flashOpen },
                width = 48.dp, height = 48.dp, active = flashMode > 0, enabled = flashEnabled
            )
            if (flashOpen) {
                Popup(
                    alignment = Alignment.TopStart,
                    offset = IntOffset(0, with(density) { 56.dp.roundToPx() }),
                    onDismissRequest = { flashOpen = false },
                    properties = PopupProperties(focusable = true)
                ) {
                    MatteSurface(Modifier.width(252.dp), RoundedCornerShape(CamTokens.PanelCorner)) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "FLASH", color = CamTokens.Muted, fontSize = 9.sp,
                                    fontWeight = FontWeight.Medium, letterSpacing = 1.6.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                LedGrid(flashMode)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    modeLabel, color = if (flashMode > 0) CamTokens.Ink else CamTokens.Muted,
                                    fontSize = 10.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            SkeuoMultiSwitch(
                                listOf("OFF", "AUTO", "ON", "TORCH"), flashMode,
                                onSelect = { onFlashMode(it) },
                                enabled = flashEnabled, width = 220.dp,
                                contentDescription = "Flash mode"
                            )
                        }
                    }
                }
            }
        }
        // Centred real MP | aspect | format pill; each segment is its own tap target.
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            MatteSurface(Modifier.height(48.dp), RoundedCornerShape(CamTokens.PillCorner)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TopSegment(mpLabel, "Resolution $mpLabel", true, onFormat)
                    TopDivider()
                    TopSegment(aspectLabel, "Aspect ratio $aspectLabel", false, onAspect)
                    TopDivider()
                    TopSegment(fileLabel, "Format $fileLabel", rawOn, onRaw, enabled = rawEnabled)
                }
            }
        }
        MatteIconButton(
            CamIcons.Expand, "Clean view", onClean,
            width = 48.dp, height = 48.dp
        )
    }
}

@Composable
private fun TopSegment(
    text: String, description: String, emphasised: Boolean,
    onClick: () -> Unit, enabled: Boolean = true
) {
    val haptic = LocalHapticFeedback.current
    Box(
        Modifier.height(48.dp)
            .semantics { contentDescription = description }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null, enabled = enabled
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
            }
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text,
            color = when {
                !enabled -> CamTokens.Faint
                emphasised -> CamTokens.Ink
                else -> CamTokens.Muted
            },
            fontSize = 11.sp,
            fontWeight = if (emphasised) FontWeight.Medium else FontWeight.Normal,
            letterSpacing = 0.4.sp, maxLines = 1
        )
    }
}

@Composable
private fun TopDivider() {
    Box(Modifier.width(1.dp).height(18.dp).background(CamTokens.Border))
}

@Preview(name = "MatteTopBar", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun TopBarPreview() = CkmraComposeTheme {
    Box(Modifier.matteGround()) {
        CameraTopBar(
            flashMode = 2, flashEnabled = true,
            formatLabel = "12.6MP · RAW", aspectLabel = "4:3", rawOn = true, rawEnabled = true,
            onSettings = {}, onSettingsLong = {}, onFlashMode = {},
            onFormat = {}, onAspect = {}, onRaw = {}, onClean = {}
        )
    }
}
