package com.mehedi.fndrcam.ui.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlin.math.*
import kotlinx.coroutines.launch

enum class DialMode { M, AUTO, WB, EV }

/** Which setting the right dial adjusts. */
enum class DialParam { EV, WB }

val TIMER_STEPS = listOf(0, 3, 5, 10)

/**
 * Self-timer: collapsed matte circle showing the selected time; expanded (1.15x, morphing
 * size) it becomes a vertical roll wheel OFF/3s/5s/10s with fling, snap and haptic ticks.
 * Expansion state is owned by CameraControls (one expanded control at a time).
 */
@Composable
fun TimerControl(
    seconds: Int,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onSelect: (Int) -> Unit,
    onInteract: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val stepPx = with(density) { 44.dp.toPx() }
    val indexFloat = remember { Animatable(TIMER_STEPS.indexOf(seconds).coerceAtLeast(0).toFloat()) }
    var lastTick by remember { mutableIntStateOf(indexFloat.value.roundToInt()) }
    LaunchedEffect(seconds, expanded) {
        if (!expanded) indexFloat.snapTo(TIMER_STEPS.indexOf(seconds).coerceAtLeast(0).toFloat())
    }
    LaunchedEffect(indexFloat.value) {
        val i = indexFloat.value.roundToInt().coerceIn(0, TIMER_STEPS.lastIndex)
        if (i != lastTick) {
            lastTick = i
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    val expandScale by animateFloatAsState(
        if (expanded) 1.15f else 1f, spring(dampingRatio = 0.62f, stiffness = 380f), label = "timerExpand"
    )
    val wheelH by animateFloatAsState(
        if (expanded) 176f else 56f, spring(dampingRatio = 0.72f, stiffness = 380f), label = "timerWheelH"
    )
    val scope = rememberCoroutineScope()
    Box(modifier.size(56.dp).zIndex(if (expanded) 30f else 1f), contentAlignment = Alignment.Center) {
        MatteSurface(
            Modifier
                .offset(y = if (expanded) (-56).dp else 0.dp)
                .size(width = if (expanded) 84.dp else 56.dp, height = wheelH.dp)
                .graphicsLayer { scaleX = expandScale; scaleY = expandScale }
                .pointerInput(expanded) {
                    if (!expanded) return@pointerInput
                    val tracker = VelocityTracker()
                    detectDragGestures(
                        onDragStart = { tracker.resetTracking(); onInteract() },
                        onDragEnd = {
                            val vy = tracker.calculateVelocity().y
                            val target = (indexFloat.value - vy / stepPx * 0.22f)
                                .roundToInt().coerceIn(0, TIMER_STEPS.lastIndex)
                            scope.launch {
                                indexFloat.animateTo(
                                    target.toFloat(),
                                    spring(dampingRatio = 0.78f, stiffness = 420f)
                                )
                                onSelect(TIMER_STEPS[target])
                                onInteract()
                            }
                        },
                        onDragCancel = {
                            val target = indexFloat.value.roundToInt().coerceIn(0, TIMER_STEPS.lastIndex)
                            scope.launch {
                                indexFloat.animateTo(target.toFloat(), spring(dampingRatio = 0.78f, stiffness = 420f))
                                onSelect(TIMER_STEPS[target])
                            }
                        }
                    ) { change, drag ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        onInteract()
                        scope.launch {
                            indexFloat.snapTo(
                                (indexFloat.value - drag.y / stepPx)
                                    .coerceIn(-0.35f, TIMER_STEPS.lastIndex + 0.35f)
                            )
                        }
                    }
                },
            if (expanded) RoundedCornerShape(28.dp) else CircleShape,
            onClick = if (expanded) null else onToggleExpand,
            contentDescription = "Self-timer"
        ) {
            if (!expanded) {
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Icon(CamIcons.Timer, null, Modifier.size(19.dp),
                        tint = if (seconds > 0) CamTokens.Ink else CamTokens.Icon)
                    Text(if (seconds > 0) "${seconds}s" else "TIME",
                        color = if (seconds > 0) CamTokens.Ink else CamTokens.Muted,
                        style = CamType.Micro, maxLines = 1)
                }
            } else {
                Box(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
                    // selection band behind the values
                    Box(Modifier.fillMaxWidth().height(44.dp)
                        .background(CamTokens.SurfaceAlt, RoundedCornerShape(14.dp)).matteGrain())
                    TIMER_STEPS.forEachIndexed { i, sec ->
                        val delta = i - indexFloat.value
                        val selected = delta.roundToInt() == 0
                        Box(
                            Modifier
                                .offset(y = with(density) { (delta * stepPx).toDp() })
                                .size(width = 76.dp, height = 44.dp)
                                .pointerInput(i) {
                                    detectTapGestures {
                                        onInteract()
                                        scope.launch {
                                            indexFloat.animateTo(i.toFloat(), spring(dampingRatio = 0.78f, stiffness = 420f))
                                            onSelect(sec)
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (sec == 0) "OFF" else "${sec}s",
                                color = if (selected) CamTokens.Ink else CamTokens.Muted,
                                style = CamType.Value.copy(
                                    fontSize = if (selected) 19.sp else 15.sp,
                                    lineHeight = if (selected) 22.sp else 18.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold
                                        else FontWeight.Normal
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Right rotary dial (E / WB / AUTO). Collapsed: partly off-screen matte disc.
 * Expanded: 1.3x morph, turns by circular or vertical drag with fling/snap/haptics.
 * Tapping E or WB selects the adjusted setting; AUTO resets it (recessed graphite tag when active).
 */
@Composable
fun ExposureDial(
    param: DialParam,
    valueLabel: String,
    autoActive: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onSelectParam: (DialParam) -> Unit,
    onStep: (Int) -> Unit,
    onAuto: () -> Unit,
    onInteract: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rotation = remember { Animatable(0f) }
    var accumDeg by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val expandScale by animateFloatAsState(
        if (expanded) 1.3f else 1f, spring(dampingRatio = 0.62f, stiffness = 380f), label = "dialExpand"
    )
    val discDp by animateFloatAsState(
        if (expanded) 144f else 112f, spring(dampingRatio = 0.72f, stiffness = 380f), label = "dialSize"
    )

    fun applyDegrees(deg: Float) {
        accumDeg += deg
        val stepDeg = if (param == DialParam.EV) 12f else 24f
        while (abs(accumDeg) >= stepDeg) {
            val dir = if (accumDeg > 0) 1 else -1
            accumDeg -= dir * stepDeg
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onStep(dir)
        }
        scope.launch { rotation.snapTo(rotation.value + deg) }
    }

    Box(modifier.width(56.dp).height(88.dp).zIndex(if (expanded) 30f else 1f),
        contentAlignment = Alignment.CenterStart) {
        // marker triangle
        Canvas(Modifier.size(10.dp)) {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(0f, size.height * 0.25f); lineTo(size.width, size.height / 2f)
                lineTo(0f, size.height * 0.75f); close()
            }
            drawPath(p, Color.White)
        }
        MatteSurface(
            Modifier
                .offset(x = if (expanded) (-4).dp else 24.dp, y = if (expanded) (-28).dp else 0.dp)
                .size(discDp.dp)
                .graphicsLayer { scaleX = expandScale; scaleY = expandScale }
                .pointerInput(expanded, param) {
                    if (!expanded) return@pointerInput
                    var lastAngle: Float? = null
                    var circular = true
                    val tracker = VelocityTracker()
                    detectDragGestures(
                        onDragStart = { offset ->
                            tracker.resetTracking(); onInteract()
                            val c = Offset(size.width / 2f, size.height / 2f)
                            circular = (offset - c).getDistance() > size.width * 0.22f
                            lastAngle = atan2(offset.y - c.y, offset.x - c.x)
                        },
                        onDragEnd = {
                            val vy = tracker.calculateVelocity().y
                            // fling: decay through steps with ticks, then snap
                            scope.launch {
                                var v = -vy * 0.045f // deg per frame-ish
                                while (abs(v) > 1.2f) {
                                    applyDegrees(v)
                                    v *= 0.86f
                                    kotlinx.coroutines.delay(16)
                                }
                                accumDeg = 0f
                                onInteract()
                            }
                            lastAngle = null
                        },
                        onDragCancel = { accumDeg = 0f; lastAngle = null }
                    ) { change, drag ->
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        onInteract()
                        if (circular) {
                            val c = Offset(size.width / 2f, size.height / 2f)
                            val a = atan2(change.position.y - c.y, change.position.x - c.x)
                            val prev = lastAngle
                            if (prev != null) {
                                var d = Math.toDegrees((a - prev).toDouble()).toFloat()
                                if (d > 180f) d -= 360f
                                if (d < -180f) d += 360f
                                applyDegrees(d)
                            }
                            lastAngle = a
                        } else {
                            applyDegrees(-drag.y * 0.55f)
                        }
                    }
                },
            CircleShape,
            onClick = if (expanded) null else onToggleExpand,
            contentDescription = "Exposure and white balance dial"
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val c = center; val r = size.minDimension / 2f
                // knurled rim, rotates with the dial
                for (i in 0 until 72) {
                    val a = Math.toRadians((i * 5f + rotation.value).toDouble())
                    val inner = r - 6.dp.toPx(); val outer = r - 1.5.dp.toPx()
                    drawLine(Color(0xFF4A4A4A),
                        Offset(c.x + inner * cos(a).toFloat(), c.y + inner * sin(a).toFloat()),
                        Offset(c.x + outer * cos(a).toFloat(), c.y + outer * sin(a).toFloat()),
                        strokeWidth = 1.2.dp.toPx())
                }
                drawCircle(CamTokens.Border, r - 9.dp.toPx(), c, style = Stroke(1.dp.toPx()))
                drawCircle(CamTokens.SurfacePressed, r * 0.44f, c)
                drawCircle(CamTokens.Border, r * 0.44f, c, style = Stroke(1.dp.toPx()))
            }
            // E / WB / AUTO labels along the visible arc; each is a 48dp tap target when expanded
            val labels = listOf(
                Triple("E", 52f, param == DialParam.EV),
                Triple("WB", 14f, param == DialParam.WB),
                Triple("AUTO", -30f, autoActive)
            )
            labels.forEach { (text, angle, active) ->
                val a = Math.toRadians((180f + angle).toDouble())
                val radius = discDp.dp * 0.36f
                val x = with(density) { (discDp.dp / 2 + radius * cos(a).toFloat() - 24.dp) }
                val y = with(density) { (discDp.dp / 2 + radius * sin(a).toFloat() - 24.dp) }
                Box(
                    Modifier.offset(x = x, y = y).size(48.dp)
                        .pointerInput(text, expanded) {
                            detectTapGestures {
                                onInteract()
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                if (!expanded) onToggleExpand()
                                when (text) {
                                    "E" -> onSelectParam(DialParam.EV)
                                    "WB" -> onSelectParam(DialParam.WB)
                                    else -> onAuto()
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (text == "AUTO") {
                        AutoTag(active = autoActive)
                    } else {
                        Text(text, color = if (active) CamTokens.Ink else CamTokens.Muted,
                            style = CamType.Code, fontSize = 12.sp, lineHeight = 15.sp,
                            fontWeight = if (active) FontWeight.SemiBold
                                else FontWeight.Medium, maxLines = 1)
                    }
                }
            }
            // centre value (expanded only; collapsed disc stays clean like the reference)
            if (expanded) Text(valueLabel, color = CamTokens.Ink,
                style = CamType.ValueSmall, maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.offset(x = (-discDp * 0.16f).dp)
                    .padding(horizontal = 4.dp))
        }
    }
}

/** Ridged horizontal scroll wheel for fine adjustment; one haptic tick per step. */
@Composable
fun ScrollWheel(onStep: (Int) -> Unit, modifier: Modifier = Modifier) {
    val haptic = LocalHapticFeedback.current
    var accum by remember { mutableFloatStateOf(0f) }
    MatteSurface(modifier.fillMaxWidth().height(48.dp), RoundedCornerShape(CamTokens.PillCorner)) {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp)
            .pointerInput(Unit) {
                detectDragGestures(onDragEnd = { accum = 0f }) { change, drag ->
                    change.consume(); accum += drag.x
                    while (abs(accum) > 18f) {
                        val dir = if (accum > 0) 1 else -1
                        accum -= dir * 18f
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onStep(dir)
                    }
                }
            }) {
            val step = 9.dp.toPx()
            var x = 0f
            while (x < size.width) {
                val centre = abs(x - size.width / 2f) < step / 2
                drawLine(if (centre) Color.White else Color(0xFF3D3D3D),
                    Offset(x, size.height * 0.28f), Offset(x, size.height * 0.72f),
                    strokeWidth = 2.dp.toPx())
                x += step
            }
            // dot grip at the wheel centre, matching the switch thumbs
            for (row in 0 until 3) for (col in 0 until 4) {
                drawCircle(Color(0xFFA8A8A8), 1.05.dp.toPx(),
                    Offset(size.width / 2f + (col - 1.5f) * 7.dp.toPx(),
                        size.height / 2f + (row - 1f) * 7.dp.toPx()))
            }
        }
    }
}

@Preview(name = "MatteTimerDial", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun TimerDialPreview() = CkmraComposeTheme {
    Column(Modifier.matteDeck().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TimerControl(5, expanded = true, {}, {}, {})
            Spacer(Modifier.weight(1f))
            ExposureDial(DialParam.EV, "+0.7 EV", autoActive = false, expanded = true, {}, {}, {}, {}, {})
        }
        ScrollWheel({})
    }
}
