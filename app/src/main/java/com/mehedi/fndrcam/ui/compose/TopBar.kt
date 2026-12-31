package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text

/** Small monochromatic LED dot-matrix; lit dots follow flash mode. */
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
            drawCircle(if (on) Color.White else Color(0xFF333333),
                radius = size.width / cols * 0.26f, center = Offset(x, y))
        }
    }
}

/**
 * Kept matte top bar: gear circle left (tap quick settings, long-press all
 * settings), centred readable "12.6MP | 4:3 | JPG" with tappable segments,
 * expand circle right (clean view). 64dp, 16dp side margins matching the
 * preview frame below it.
 */
@Composable
fun CameraTopBar(
    flashMode: Int, flashEnabled: Boolean,
    formatLabel: String, aspectLabel: String, rawOn: Boolean, rawEnabled: Boolean,
    onSettings: () -> Unit, onSettingsLong: () -> Unit,
    onFlashMode: (Int) -> Unit, onFormat: () -> Unit, onAspect: () -> Unit, onRaw: () -> Unit,
    onClean: () -> Unit,
    lookCode: String = "NTRL", photoFormat: String = "JPG",
    onPhotoFormat: () -> Unit = {},
    focusLabel: String = "AF",
    onModeChip: () -> Unit = {}, onFocusToggle: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    Row(
        modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MatteIconButton(CamIcons.Gear, "Quick settings", onSettings,
            width = 52.dp, height = 52.dp, onLongClick = onSettingsLong)
        // Position swap only: the existing Quick Settings bottom row
        // (FLASH | AE/AF LOCK | AF), unchanged, now sits in the top-bar centre.
        Row(Modifier.weight(1f).padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            MatteChip("FLASH", { onFlashMode((flashMode + 1) % 4) },
                icon = CamIcons.Flash, active = flashMode > 0,
                modifier = Modifier.weight(1.05f))
            MatteChip("AE/AF LOCK", onModeChip, icon = CamIcons.Lock,
                modifier = Modifier.weight(1.4f))
            MatteChip(focusLabel, onFocusToggle,
                active = focusLabel == "MF", modifier = Modifier.weight(0.75f))
        }
        MatteIconButton(CamIcons.Expand, "Clean view", onClean,
            width = 52.dp, height = 52.dp)
    }
}

@Composable
fun StatusSegment(text: String, description: String, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Text(text, color = CamTokens.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.3.sp, maxLines = 1,
        modifier = Modifier.semantics { contentDescription = description }
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
            }.padding(horizontal = 6.dp, vertical = 12.dp))
}

@Composable
fun StatusDivider() {
    Box(Modifier.width(1.dp).height(16.dp).background(CamTokens.Border))
}

@Preview(name = "MatteTopBar", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun TopBarPreview() = CkmraComposeTheme {
    Box(Modifier.matteGround()) {
        CameraTopBar(
            flashMode = 2, flashEnabled = true,
            formatLabel = "12.6MP", aspectLabel = "4:3", rawOn = false, rawEnabled = true,
            onSettings = {}, onSettingsLong = {}, onFlashMode = {},
            onFormat = {}, onAspect = {}, onRaw = {}, onClean = {}
        )
    }
}
