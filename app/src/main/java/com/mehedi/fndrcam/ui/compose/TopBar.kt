package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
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
 * Reference top bar: tiny settings gear left (tap quick settings, long-press
 * all settings), centred status text with real values
 * "LOOK · FORMAT · MP · ASPECT" (each segment tappable), tiny hexagon
 * right for all settings. Flash lives on the preview edge, as referenced.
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
    modifier: Modifier = Modifier
) {
    val mpLabel = formatLabel.substringBefore("·").trim().ifEmpty { formatLabel }
        .replace("MP", " MP")
    val fileLabel = if (rawOn) "RAW+" + photoFormat else photoFormat
    Row(
        modifier.fillMaxWidth().height(44.dp).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(44.dp)
            .semantics { contentDescription = "Quick settings" }
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onSettings),
            contentAlignment = Alignment.Center) {
            Icon(CamIcons.Gear, null, Modifier.size(17.dp), tint = CamTokens.Ink)
            Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp)
                .size(4.dp).background(RefOrange, RoundedCornerShape(999.dp)))
        }
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically) {
            StatusSegment(lookCode, "Look $lookCode", onSettings)
            StatusDot()
            StatusSegment(fileLabel, "Format $fileLabel", onPhotoFormat)
            StatusDot()
            StatusSegment(mpLabel, "Resolution $mpLabel", onFormat)
            StatusDot()
            StatusSegment(aspectLabel, "Aspect ratio $aspectLabel", onAspect)
        }
        Box(Modifier.size(44.dp)
            .semantics { contentDescription = "All settings" }
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onSettingsLong),
            contentAlignment = Alignment.Center) {
            Icon(CamIcons.Hexagon, null, Modifier.size(17.dp), tint = CamTokens.Ink)
        }
    }
}

@Composable
private fun StatusSegment(text: String, description: String, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Text(text, color = CamTokens.Ink, fontSize = 10.5.sp, fontWeight = FontWeight.Medium,
        letterSpacing = 0.5.sp, maxLines = 1,
        modifier = Modifier.semantics { contentDescription = description }
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
            }.padding(horizontal = 3.dp, vertical = 10.dp))
}

@Composable
private fun StatusDot() {
    Text("·", color = CamTokens.Muted, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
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
