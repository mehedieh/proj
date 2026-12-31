package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/** Glowing LED dot-matrix: brightness follows flash mode (0 off, 1 auto, 2 on, 3 torch). */
@Composable
fun LedGrid(flashMode: Int, modifier: Modifier = Modifier) {
    Canvas(modifier.size(width = 24.dp, height = 42.dp)) {
        val cols = 4; val rows = 6
        val lit = when (flashMode) { 0 -> 0; 1 -> 12; 2 -> 24; else -> 24 }
        val base = if (flashMode == 0) Color(0xFF3A3A3A) else Color(0xFFFFF3D6)
        var i = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            val x = size.width * (c + 0.5f) / cols
            val y = size.height * (r + 0.5f) / rows
            val on = i < lit; i++
            if (on) drawCircle(base.copy(alpha = 0.22f), radius = size.width / cols * 0.52f, center = Offset(x, y))
            drawCircle(if (on) base else Color(0xFF2E2E2E), radius = size.width / cols * 0.30f, center = Offset(x, y))
        }
    }
}

@Composable
fun CameraTopBar(
    flashMode: Int, flashEnabled: Boolean, flipEnabled: Boolean,
    formatLabel: String, rawOn: Boolean, rawEnabled: Boolean, gridOn: Boolean,
    onFlash: () -> Unit, onFlip: () -> Unit, onFormat: () -> Unit, onRaw: () -> Unit,
    onAspect: () -> Unit, onGrid: () -> Unit, onFilterLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        LiquidGlassSurface(shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp)) {
            Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TactileIconButton(CamIcons.Flash, "Flash", onFlash, active = flashMode != 0, enabled = flashEnabled)
                Spacer(Modifier.width(2.dp))
                LedGrid(flashMode)
                Spacer(Modifier.width(2.dp))
                TactileIconButton(CamIcons.Flip, "Switch camera", onFlip, enabled = flipEnabled)
            }
        }
        Spacer(Modifier.weight(1f))
        TactileChip(formatLabel, onFormat, active = rawOn, enabled = true)
        Spacer(Modifier.width(8.dp))
        TactileIconButton(CamIcons.Grid, "Frame guides", onGrid, width = 48.dp, active = gridOn, circle = true)
        Spacer(Modifier.width(8.dp))
        TactileIconButton(CamIcons.Film, "Filter library", onFilterLibrary, width = 48.dp, circle = true)
    }
}

@Preview(name = "TopBar", showBackground = true, backgroundColor = 0xFF0B0B0B, widthDp = 393)
@Composable
private fun TopBarPreview() = CkmraComposeTheme {
    Box(Modifier.background(CamTokens.Bg)) {
        CameraTopBar(2, true, true, "RAW · 12.6MP · 4:3", true, true, false, {}, {}, {}, {}, {}, {}, {})
    }
}
