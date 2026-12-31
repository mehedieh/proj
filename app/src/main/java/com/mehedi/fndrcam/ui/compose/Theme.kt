package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/** Dark tactile hardware-camera tokens (Mehedi's Compose spec). */
object CamTokens {
    val Bg = Color(0xFF0B0B0B)
    val FaceTop = Color(0xFF242424)
    val FaceBottom = Color(0xFF1C1C1C)
    val FacePressedTop = Color(0xFF161616)
    val FacePressedBottom = Color(0xFF1E1E1E)
    val Highlight = Color(0xFF333333)
    val Shadow = Color(0xFF000000)
    val Icon = Color(0xFFFFFFFF) // thin rounded white line icons (Liquid Glass)
    val Ink = Color(0xFFFFFFFF)
    val Muted = Color(0xFF9A968E)
    val Accent = Color(0xFFF2D675)
    val AccentInk = Color(0xFF2A2110)
    val Olive = Color(0xFF26220F)
    val Corner = 14.dp
    val MinTouch = 48.dp
}

@Composable
fun CkmraComposeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = CamTokens.Bg, surface = CamTokens.FaceBottom,
            primary = CamTokens.Accent, onBackground = CamTokens.Ink, onSurface = CamTokens.Ink
        ),
        content = content
    )
}

@Preview(name = "Theme", showBackground = true, backgroundColor = 0xFF0B0B0B)
@Composable
private fun ThemePreview() = CkmraComposeTheme {
    Box(Modifier.background(CamTokens.Bg).padding(16.dp)) { Text("CKMRA", color = CamTokens.Accent) }
}
