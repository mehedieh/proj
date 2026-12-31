package com.mehedi.fndrcam.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Reusable solid matte surface: raised graphite face with fine grain, thin
 * subtle border, soft inner top highlight / bottom shade. Selected is a
 * tonal step lighter graphite (never a stark white block); [primary] is the
 * refined off-white reserved for the main CTA. Pressed darkens and scales
 * to 0.97. Fully opaque; nothing is drawn behind it by the preview pipeline.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MatteSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(CamTokens.Corner),
    selected: Boolean = false,
    primary: Boolean = false,
    recessed: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    // v19: plate keys may pin an exact face / hairline / shadow depth.
    faceOverride: List<Color>? = null,
    borderOverride: Color? = null,
    shadowDp: Dp = 2.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press by animateFloatAsState(
        if (pressed) 1f else 0f,
        spring(dampingRatio = 0.8f, stiffness = 640f), label = "mattePress"
    )
    val haptic = LocalHapticFeedback.current
    // Matte face: subtle vertical tonal falloff, never a flat fill.
    val face = when {
        faceOverride != null && pressed -> faceOverride.map { it.copy(alpha = 0.82f) }
        faceOverride != null -> faceOverride
        primary && pressed -> listOf(Color(0xFFE8E8E8), Color(0xFFD2D2D2))
        primary -> listOf(CamTokens.PrimaryTop, CamTokens.PrimaryBottom)
        selected && pressed -> listOf(Color(0xFF2E2E2E), Color(0xFF232323))
        selected -> listOf(CamTokens.SelectedTop, CamTokens.SelectedBottom)
        recessed -> listOf(CamTokens.TrackTop, CamTokens.TrackBottom)
        pressed -> listOf(CamTokens.PressedTop, CamTokens.PressedBottom)
        else -> listOf(CamTokens.SurfaceTop, CamTokens.SurfaceBottom)
    }
    val borderColor = when {
        borderOverride != null -> borderOverride
        primary -> CamTokens.PrimaryBorder
        selected -> CamTokens.SelectedBorder
        pressed -> CamTokens.BorderSubtle
        else -> CamTokens.Border
    }
    var m = modifier
        .graphicsLayer {
            val scale = 1f - 0.03f * press
            scaleX = scale; scaleY = scale
            alpha = if (enabled) 1f else 0.38f
        }
        .shadow(shadowDp, shape, ambientColor = Color.Black.copy(alpha = 0.4f), spotColor = Color.Black.copy(alpha = 0.5f))
        .clip(shape)
        .background(Brush.verticalGradient(face))
        .matteGrain(
            lightAlpha = if (primary) 0.012f else MatteTexture.GRAIN_LIGHT_ALPHA,
            darkAlpha = if (primary) 0.018f else MatteTexture.GRAIN_DARK_ALPHA
        )
        .matteInnerEdge(shape, recessed = recessed || pressed, lightFace = primary)
        .border(0.8.dp, borderColor, shape)
    if (contentDescription != null) m = m.semantics { this.contentDescription = contentDescription }
    if (onClick != null) m = m.combinedClickable(
        interactionSource = interaction, indication = null, enabled = enabled,
        onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() },
        onLongClick = onLongClick?.let {
            { haptic.performHapticFeedback(HapticFeedbackType.LongPress); it() }
        }
    )
    Box(m, contentAlignment = Alignment.Center, content = content)
}

/** Circular matte icon button. Active = tonal graphite face, white icon, status dot. */
@Composable
fun MatteIconButton(
    icon: ImageVector, contentDescription: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, width: Dp = 52.dp, height: Dp = 52.dp,
    active: Boolean = false, enabled: Boolean = true, circle: Boolean = true,
    primary: Boolean = false, label: String? = null,
    onLongClick: (() -> Unit)? = null
) {
    MatteSurface(
        modifier.size(width, height),
        if (circle) CircleShape else RoundedCornerShape(CamTokens.Corner),
        selected = active, primary = primary, enabled = enabled,
        onClick = onClick, onLongClick = onLongClick,
        contentDescription = contentDescription
    ) {
        Column(
            Modifier.padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                icon, null, Modifier.size(if (label == null) 21.dp else 17.dp),
                tint = when {
                    primary -> CamTokens.AccentInk
                    active -> CamTokens.Ink
                    else -> CamTokens.Icon
                }
            )
            if (label != null) Text(
                label, color = if (active) CamTokens.Ink else CamTokens.Muted,
                style = CamType.Micro, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
        if (active && !primary && label == null) {
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 5.dp)
                    .size(3.dp).clip(CircleShape).background(CamTokens.Ink)
            )
        }
    }
}

/** Pill button. Active = tonal graphite + white semibold text + status dot; [primary] = off-white CTA. */
@Composable
fun MatteChip(
    text: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, active: Boolean = false, enabled: Boolean = true,
    primary: Boolean = false, icon: ImageVector? = null,
    onLongClick: (() -> Unit)? = null
) {
    MatteSurface(
        modifier.heightIn(min = CamTokens.MinTouch), RoundedCornerShape(CamTokens.PillCorner),
        selected = active, primary = primary, enabled = enabled,
        onClick = onClick, onLongClick = onLongClick,
        contentDescription = text
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(16.dp),
                tint = if (active || primary) CamTokens.Ink else CamTokens.Muted)
            else if (active && !primary) {
                Box(Modifier.size(4.dp).clip(CircleShape).background(CamTokens.Ink))
            }
            Text(
                text,
                color = when {
                    primary -> CamTokens.AccentInk
                    active -> CamTokens.Ink
                    else -> CamTokens.Muted
                },
                style = if (active || primary) CamType.LabelSmall
                    else CamType.LabelSmall.copy(fontWeight = FontWeight.Medium),
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

@Preview(name = "MatteButtons", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun ButtonsPreview() = CkmraComposeTheme {
    Column(Modifier.matteGround().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            MatteIconButton(CamIcons.Flash, "Flash", {}, active = true)
            MatteIconButton(CamIcons.Flip, "Flip", {})
            MatteIconButton(CamIcons.Gear, "Settings", {})
            MatteIconButton(CamIcons.Expand, "Clean view", {})
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            MatteChip("AUTO", {}, active = true)
            MatteChip("48MP · 4:3 · RAW", {})
            MatteChip("C1", {})
            MatteChip("Done", {}, primary = true)
        }
    }
}
