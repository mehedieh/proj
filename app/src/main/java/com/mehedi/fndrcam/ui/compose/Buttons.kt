package com.mehedi.fndrcam.ui.compose

import android.os.Build
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mehedi.fndrcam.GlassRegions

/** True when the GL Liquid Glass pass runs (Android 13+); below that a translucent fallback is drawn. */
val liquidGlassSupported: Boolean get() = Build.VERSION.SDK_INT >= 33

private fun Shape.cornerRadiusPx(size: Size, density: Density): Float {
    val outline = createOutline(size, LayoutDirection.Ltr, density)
    return when (outline) {
        is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
        is Outline.Generic -> minOf(size.width, size.height) / 2f
        is Outline.Rectangle -> 0f
    }
}

/**
 * Reusable Liquid Glass surface. On Android 13+ the face is transparent in Compose and the
 * GL pipeline draws blurred/refracted preview behind the registered bounds (see CameraGLView);
 * Compose adds the 1dp gradient rim (bright top-left / bottom-right), inner highlight and
 * press brightening. Older Android: translucent dark fill + rim fallback.
 * Press: spring scale to 1.1x, brighter highlight, light haptic.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(CamTokens.Corner),
    selected: Boolean = false,
    enabled: Boolean = true,
    amber: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press by animateFloatAsState(if (pressed) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = 420f), label = "glassPress")
    val scale = 1f + 0.1f * press
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val glassId = remember { GlassRegions.nextId() }
    if (liquidGlassSupported) {
        DisposableEffect(glassId) { onDispose { GlassRegions.remove(glassId) } }
    }
    val rim = Brush.linearGradient(
        listOf(
            Color.White.copy(alpha = 0.55f + 0.35f * press),
            Color.White.copy(alpha = 0.10f),
            Color.White.copy(alpha = 0.08f),
            Color.White.copy(alpha = 0.45f + 0.35f * press)
        ),
        start = Offset.Zero, end = Offset.Infinite
    )
    var m = modifier
        .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.4f }
        .shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = 0.45f), spotColor = Color.Black.copy(alpha = 0.45f))
        .clip(shape)
    m = if (liquidGlassSupported) {
        // Transparent face: GL draws the glass. A whisper of tint keeps text readable if a
        // region is briefly unregistered during layout.
        m.background(
            when {
                amber -> Color(0x33F2D675)
                selected -> Color(0x26F2D675)
                else -> Color(0x14000000)
            }
        )
    } else {
        m.background(
            Brush.verticalGradient(
                when {
                    amber -> listOf(Color(0xCCF6E3AC), Color(0xCCF0D79A))
                    selected -> listOf(Color(0xB32E2818), Color(0xB3211C10))
                    pressed -> listOf(Color(0xB3242424), Color(0xB31C1C1C))
                    else -> listOf(Color(0x99242424), Color(0x99141414))
                }
            )
        )
    }
    m = m.border(1.dp, rim, shape)
        // soft inner highlight along the top edge
        .background(
            Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.10f + 0.14f * press), Color.Transparent),
                startY = 0f, endY = with(density) { 18.dp.toPx() }
            )
        )
    if (liquidGlassSupported) {
        m = m.onGloballyPositioned { coords ->
            val pos = coords.positionInWindow()
            val size = coords.size
            // graphicsLayer scale is about the centre: expand bounds to match what's on screen
            val w = size.width * scale
            val h = size.height * scale
            GlassRegions.upsert(
                GlassRegions.Region(
                    id = glassId,
                    x = pos.x - (w - size.width) / 2f,
                    y = pos.y - (h - size.height) / 2f,
                    w = w, h = h,
                    radius = shape.cornerRadiusPx(Size(size.width.toFloat(), size.height.toFloat()), density) * scale,
                    press = press,
                    amber = amber
                )
            )
        }
    }
    if (contentDescription != null) m = m.semantics { this.contentDescription = contentDescription }
    if (onClick != null) m = m.combinedClickable(interactionSource = interaction, indication = null, enabled = enabled,
        onClick = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() },
        onLongClick = onLongClick?.let { { haptic.performHapticFeedback(HapticFeedbackType.LongPress); it() } })
    Box(m, contentAlignment = Alignment.Center, content = content)
}

/** Back-compat name: every existing control now renders as Liquid Glass. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TactileSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(CamTokens.Corner),
    selected: Boolean = false,
    enabled: Boolean = true,
    amber: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit
) = LiquidGlassSurface(modifier, shape, selected, enabled, amber, onClick, onLongClick, contentDescription, content)

@Composable
fun TactileIconButton(
    icon: ImageVector, contentDescription: String, onClick: () -> Unit,
    modifier: Modifier = Modifier, width: Dp = 56.dp, height: Dp = 48.dp,
    active: Boolean = false, enabled: Boolean = true, circle: Boolean = false,
    onLongClick: (() -> Unit)? = null
) {
    LiquidGlassSurface(modifier.size(width, height), if (circle) CircleShape else RoundedCornerShape(CamTokens.Corner),
        selected = active, enabled = enabled, onClick = onClick, onLongClick = onLongClick, contentDescription = contentDescription) {
        Icon(icon, null, Modifier.size(21.dp), tint = if (active) CamTokens.Accent else Color.White)
    }
}

@Composable
fun TactileChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, active: Boolean = false, enabled: Boolean = true) {
    LiquidGlassSurface(modifier.heightIn(min = 48.dp), RoundedCornerShape(999.dp), selected = active, enabled = enabled, onClick = onClick) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = if (active) CamTokens.Accent else Color.White, fontSize = 11.sp)
    }
}

@Preview(name = "LiquidGlassButtons", showBackground = true, backgroundColor = 0xFF224466)
@Composable
private fun ButtonsPreview() = CkmraComposeTheme {
    Row(Modifier.background(Color(0xFF224466)).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TactileIconButton(CamIcons.Flash, "Flash", {}, active = true)
        TactileIconButton(CamIcons.Flip, "Flip", {})
        TactileIconButton(CamIcons.Timer, "Timer", {}, width = 64.dp, height = 64.dp, circle = true)
        TactileChip("48MP RAW", {})
    }
}
