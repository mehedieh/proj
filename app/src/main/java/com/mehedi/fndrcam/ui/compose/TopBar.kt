package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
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

/** Small LED dot-matrix; lit dots follow flash mode, in reference orange. */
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
            drawCircle(if (on) RefOrange else Color(0xFF2E2E2E),
                radius = size.width / cols * 0.26f, center = Offset(x, y))
        }
    }
}

/**
 * Reference top bar: orange mode pill on the left (look code, e.g. NTRL),
 * then plain mono status segments with no boxes or dividers — file format,
 * resolution, aspect, battery — tight tracking, white/muted hierarchy.
 * Gear (quick settings, long-press all settings) and expand (clean view)
 * stay as quiet matte circles at the edges. 64dp, 16dp side margins.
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
    modifier: Modifier = Modifier,
    onLook: () -> Unit = {},
    /** e.g. "82%"; shown in mono at the end of the status row when non-empty. */
    batteryLabel: String = ""
) {
    val mpLabel = formatLabel.substringBefore("·").trim().ifEmpty { formatLabel }
        .replace("MP", " MP").replace("  ", " ").trim()
    val fileLabel = if (rawOn) "RAW+" + photoFormat else photoFormat
    Row(
        modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MatteIconButton(CamIcons.Gear, "Quick settings", onSettings,
            width = 48.dp, height = 48.dp, onLongClick = onSettingsLong)
        Spacer(Modifier.width(8.dp))
        ModePill(lookCode, onLook)
        Spacer(Modifier.weight(1f))
        StatusSegment(fileLabel, "Format $fileLabel", CamTokens.Ink, onPhotoFormat)
        StatusSegment(mpLabel, "Resolution $mpLabel", CamTokens.Muted, onFormat)
        StatusSegment(aspectLabel, "Aspect ratio $aspectLabel", CamTokens.Ink, onAspect)
        if (batteryLabel.isNotEmpty()) {
            Text(batteryLabel, color = CamTokens.Muted, maxLines = 1,
                style = CamType.ValueSmall,
                modifier = Modifier.semantics { contentDescription = "Battery $batteryLabel" }
                    .padding(start = 12.dp, top = 16.dp, bottom = 16.dp))
        }
        Spacer(Modifier.width(8.dp))
        MatteIconButton(CamIcons.Expand, "Clean view", onClean,
            width = 48.dp, height = 48.dp)
    }
}

/** Orange-red mode pill (NATURAL / BLUR reference), white bold caps. */
@Composable
private fun ModePill(code: String, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val pill = RoundedCornerShape(999.dp)
    Box(
        Modifier.height(38.dp).clip(pill)
            .background(
                Brush.verticalGradient(listOf(Color(0xFFF26A3D), RefRed))
            )
            .matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
            .matteInnerEdge(pill)
            .border(1.dp, Color(0xFF8F2F1D), pill)
            .semantics { contentDescription = "Look $code" }
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
            }
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(code.uppercase(), color = Color.White, style = CamType.Label,
            letterSpacing = 0.6.sp, maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
private fun StatusSegment(text: String, description: String, color: Color, onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    Text(text, color = color, maxLines = 1,
        style = CamType.ValueSmall.copy(fontWeight = FontWeight.SemiBold),
        modifier = Modifier.semantics { contentDescription = description }
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
            }.padding(start = 12.dp, top = 16.dp, bottom = 16.dp))
}

@Preview(name = "MatteTopBar", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun TopBarPreview() = CkmraComposeTheme {
    Box(Modifier.matteGround()) {
        CameraTopBar(
            flashMode = 2, flashEnabled = true,
            formatLabel = "12 MP", aspectLabel = "4:3", rawOn = false, rawEnabled = true,
            onSettings = {}, onSettingsLong = {}, onFlashMode = {},
            onFormat = {}, onAspect = {}, onRaw = {}, onClean = {},
            lookCode = "NATURAL", photoFormat = "HEIF", batteryLabel = "82%"
        )
    }
}
