package com.mehedi.fndrcam.ui.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** Skeuomorphic sliding-switch palette (reference: recessed track, raised dot-grip thumb, white ON). */
object SkeuoTokens {
    val TrackTop = Color(0xFF0D0D0D)
    val TrackBottom = Color(0xFF1A1A1A)
    val ThumbTop = Color(0xFF2E2E2E)
    val ThumbBottom = Color(0xFF191919)
    val OnWhite = Color(0xFFFFFFFF)
    val OffGrey = Color(0xFF777777)
    val Dot = Color(0xFFA8A8A8)
}

@Composable
private fun DotGrip(modifier: Modifier = Modifier, cols: Int = 4, rows: Int = 4) {
    Canvas(modifier) {
        val r = minOf(size.width / (cols * 3.6f), size.height / (rows * 3.6f))
        for (row in 0 until rows) for (col in 0 until cols) {
            val c = Offset(size.width * (col + 0.5f) / cols, size.height * (row + 0.5f) / rows)
            drawCircle(Color.Black.copy(alpha = 0.45f), r, c + Offset(0f, r * 0.5f))
            drawCircle(SkeuoTokens.Dot.copy(alpha = 0.78f), r, c)
        }
    }
}

@Composable
private fun TrackTexture(modifier: Modifier = Modifier) {
    // Same fine matte grain as every other surface (shared seed/tile).
    Box(modifier.matteGrain())
}

/**
 * Reusable skeuomorphic ON/OFF sliding switch. Recessed track with inner shadow and faint
 * bottom highlight, raised charcoal thumb with 4x4 dot grip, OFF muted / ON white
 * inside the track opposite the thumb. Tap or drag; thumb springs and snaps, haptic on toggle.
 * Track ~2.2:1, thumb ~45% of track width, small grey dot grip (reference proportions).
 */
@Composable
fun SkeuoSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    compact: Boolean = false,
    contentDescription: String? = null
) {
    val width = if (compact) 74.dp else 88.dp
    val visualH = if (compact) 34.dp else 40.dp // ~2.2:1 track
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var target by remember { mutableStateOf(checked) }
    LaunchedEffect(checked) { target = checked }
    var dragPx by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val thumbW = width * 0.45f
    val travelPx = with(density) { (width - thumbW - 4.dp).toPx() }
    val animated by animateFloatAsState(
        if (target) 1f else 0f,
        spring(dampingRatio = 0.72f, stiffness = 520f), label = "skeuoThumb"
    )
    val fraction = if (dragging) {
        ((if (target) travelPx else 0f) + dragPx).coerceIn(0f, travelPx) / travelPx
    } else animated

    fun commit(next: Boolean) {
        if (next != target) {
            target = next
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onCheckedChange(next)
        }
    }

    Box(
        modifier.size(width = width, height = 48.dp)
            .alpha(if (enabled) 1f else 0.38f)
            .semantics {
                role = Role.Switch
                if (contentDescription != null) this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(width, visualH)
                .clip(RoundedCornerShape(11.dp))
                .background(Brush.verticalGradient(listOf(SkeuoTokens.TrackTop, SkeuoTokens.TrackBottom))).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
                .border(1.dp, Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.85f), Color.White.copy(alpha = 0.08f))
                ), RoundedCornerShape(11.dp))
                .draggable(
                    state = rememberDraggableState { delta -> dragPx += delta },
                    orientation = Orientation.Horizontal, enabled = enabled,
                    onDragStarted = { dragging = true; dragPx = 0f },
                    onDragStopped = {
                        val end = ((if (target) travelPx else 0f) + dragPx) / travelPx
                        dragging = false; dragPx = 0f
                        commit(end > 0.5f)
                    }
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null, enabled = enabled
                ) { if (!dragging) commit(!target) }
        ) {
            TrackTexture(Modifier.fillMaxSize())
            // inner top shadow + faint bottom highlight
            Box(Modifier.fillMaxWidth().height(9.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent))))
            Box(Modifier.fillMaxWidth().height(7.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.10f)))))
            // ON (left, revealed when thumb right) / OFF (right, revealed when thumb left)
            Text(
                "ON", Modifier.align(Alignment.CenterStart).padding(start = if (compact) 7.dp else 11.dp)
                    .alpha(fraction),
                color = SkeuoTokens.OnWhite, fontSize = if (compact) 9.sp else 11.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp
            )
            Text(
                "OFF", Modifier.align(Alignment.CenterEnd).padding(end = if (compact) 5.dp else 8.dp)
                    .alpha(1f - fraction),
                color = SkeuoTokens.OffGrey, fontSize = if (compact) 8.sp else 10.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp
            )
            // raised thumb
            Box(
                Modifier
                    .offset { IntOffset((2.dp.toPx() + fraction * travelPx).roundToInt(), 0) }
                    .align(Alignment.CenterStart)
                    .size(width = thumbW, height = visualH - 4.dp)
                    .shadow(4.dp, RoundedCornerShape(8.dp),
                        ambientColor = Color.Black.copy(alpha = 0.55f), spotColor = Color.Black.copy(alpha = 0.55f))
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.verticalGradient(listOf(SkeuoTokens.ThumbTop, SkeuoTokens.ThumbBottom))).matteGrain()
                    .border(1.dp, Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.20f), Color.Black.copy(alpha = 0.55f))
                    ), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.fillMaxWidth().height(8.dp).align(Alignment.TopCenter)
                    .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.09f), Color.Transparent))))
                DotGrip(Modifier.size(width = if (compact) 17.dp else 19.dp, height = if (compact) 16.dp else 18.dp))
            }
        }
    }
}

/**
 * Multi-stop variant of the same switch (e.g. flash OFF/AUTO/ON/TORCH): one raised dot-grip
 * thumb sliding between labelled stops in a recessed track, selected label white.
 */
@Composable
fun SkeuoMultiSwitch(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    width: Dp = 132.dp,
    contentDescription: String? = null
) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var target by remember { mutableIntStateOf(selectedIndex) }
    LaunchedEffect(selectedIndex) { target = selectedIndex }
    var dragPx by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val segPx = with(density) { (width / labels.size).toPx() }
    val animated by animateFloatAsState(
        target.toFloat(), spring(dampingRatio = 0.72f, stiffness = 520f), label = "skeuoMultiThumb"
    )
    val pos = if (dragging) (target + dragPx / segPx).coerceIn(0f, (labels.size - 1).toFloat()) else animated

    fun commit(next: Int) {
        val n = next.coerceIn(0, labels.size - 1)
        if (n != target) {
            target = n
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSelect(n)
        }
    }

    Box(
        modifier.size(width = width, height = 48.dp)
            .alpha(if (enabled) 1f else 0.38f)
            .semantics {
                role = Role.Switch
                if (contentDescription != null) this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(width, 38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(Brush.verticalGradient(listOf(SkeuoTokens.TrackTop, SkeuoTokens.TrackBottom))).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
                .border(1.dp, Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.85f), Color.White.copy(alpha = 0.08f))
                ), RoundedCornerShape(11.dp))
                .draggable(
                    state = rememberDraggableState { delta -> dragPx += delta },
                    orientation = Orientation.Horizontal, enabled = enabled,
                    onDragStarted = { dragging = true; dragPx = 0f },
                    onDragStopped = {
                        val end = target + dragPx / segPx
                        dragging = false; dragPx = 0f
                        commit(end.roundToInt())
                    }
                )
        ) {
            TrackTexture(Modifier.fillMaxSize())
            Box(Modifier.fillMaxWidth().height(9.dp)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.75f), Color.Transparent))))
            // raised thumb over the selected stop; grip dots show through the label row edges
            Box(
                Modifier
                    .offset { IntOffset((2.dp.toPx() + pos * segPx).roundToInt(), 0) }
                    .align(Alignment.CenterStart)
                    .size(width = width / labels.size - 4.dp, height = 34.dp)
                    .shadow(4.dp, RoundedCornerShape(8.dp),
                        ambientColor = Color.Black.copy(alpha = 0.55f), spotColor = Color.Black.copy(alpha = 0.55f))
                    .clip(RoundedCornerShape(8.dp))
                    .background(Brush.verticalGradient(listOf(
                        SkeuoTokens.ThumbTop, SkeuoTokens.ThumbBottom)))
                    .border(1.dp, Brush.verticalGradient(
                        listOf(Color.White.copy(alpha = 0.20f), Color.Black.copy(alpha = 0.55f))
                    ), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                DotGrip(Modifier.size(width = 15.dp, height = 8.dp).align(Alignment.BottomCenter).padding(bottom = 3.dp), cols = 4, rows = 2)
            }
            Row(Modifier.fillMaxSize()) {
                labels.forEachIndexed { i, label ->
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null, enabled = enabled
                            ) { commit(i) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            label,
                            color = if (i == target) SkeuoTokens.OnWhite else SkeuoTokens.OffGrey,
                            fontSize = 8.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp, maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "SkeuoSwitch", showBackground = true, backgroundColor = 0xFF1A1A1A)
@Composable
private fun SkeuoSwitchPreview() = CkmraComposeTheme {
    Column(
        Modifier.matteDeck().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SkeuoSwitch(checked = false, onCheckedChange = {})
        SkeuoSwitch(checked = true, onCheckedChange = {})
        SkeuoSwitch(checked = true, onCheckedChange = {}, compact = true)
        SkeuoSwitch(checked = false, onCheckedChange = {}, enabled = false)
        SkeuoMultiSwitch(listOf("OFF", "AUTO", "ON", "TORCH"), 2, {})
    }
}
