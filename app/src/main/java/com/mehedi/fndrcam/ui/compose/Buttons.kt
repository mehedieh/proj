package com.mehedi.fndrcam.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Raised tactile face: gradient, 1dp top highlight, soft bottom shadow, press scale 0.95 spring. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TactileSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(CamTokens.Corner),
    selected: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.95f else 1f, spring(dampingRatio = 0.55f, stiffness = 520f), label = "press")
    val haptic = LocalHapticFeedback.current
    val colors = when {
        !enabled -> listOf(Color(0xFF181818), Color(0xFF141414))
        pressed -> listOf(CamTokens.FacePressedTop, CamTokens.FacePressedBottom)
        selected -> listOf(Color(0xFF2E2818), Color(0xFF211C10))
        else -> listOf(CamTokens.FaceTop, CamTokens.FaceBottom)
    }
    var m = modifier
        .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.4f }
        .shadow(if (pressed) 1.dp else 4.dp, shape, ambientColor = CamTokens.Shadow, spotColor = CamTokens.Shadow)
        .clip(shape)
        .background(Brush.verticalGradient(colors))
        .border(1.dp, Brush.verticalGradient(listOf(CamTokens.Highlight.copy(alpha = 0.55f), Color.Transparent)), shape)
    if (contentDescription != null) m = m.semantics { this.contentDescription = contentDescription }
    if (onClick != null) m = m.combinedClickable(interactionSource = interaction, indication = null, enabled = enabled,
        onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() },
        onLongClick = onLongClick?.let { { haptic.performHapticFeedback(HapticFeedbackType.LongPress); it() } })
    Box(m, contentAlignment = Alignment.Center, content = content)
}

@Composable
fun TactileIconButton(
    icon: ImageVector, contentDescription: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, width: Dp = 56.dp, height: Dp = 48.dp,
    active: Boolean = false, enabled: Boolean = true, circle: Boolean = false,
    onLongClick: (() -> Unit)? = null
) {
    TactileSurface(modifier.size(width, height), if (circle) CircleShape else RoundedCornerShape(CamTokens.Corner),
        selected = active, enabled = enabled, onClick = onClick, onLongClick = onLongClick, contentDescription = contentDescription) {
        Icon(icon, null, Modifier.size(21.dp), tint = if (active) CamTokens.Accent else CamTokens.Icon)
    }
}

@Composable
fun TactileChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, active: Boolean = false, enabled: Boolean = true) {
    TactileSurface(modifier.heightIn(min = 48.dp), RoundedCornerShape(999.dp), selected = active, enabled = enabled, onClick = onClick) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = if (active) CamTokens.Accent else CamTokens.Ink, fontSize = 11.sp)
    }
}

@Preview(name = "Buttons", showBackground = true, backgroundColor = 0xFF0B0B0B)
@Composable
private fun ButtonsPreview() = CkmraComposeTheme {
    Row(Modifier.background(CamTokens.Bg).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TactileIconButton(CamIcons.Flash, "Flash", {}, active = true)
        TactileIconButton(CamIcons.Flip, "Flip", {})
        TactileIconButton(CamIcons.Timer, "Timer", {}, width = 64.dp, height = 64.dp)
        TactileChip("48MP RAW", {})
    }
}
