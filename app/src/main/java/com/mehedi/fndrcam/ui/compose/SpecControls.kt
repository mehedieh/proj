package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * v19 hardware controls (reference fidelity, presentation only).
 *
 * Language taken from the reference sheets: matte black ground with a
 * barely-there tonal falloff and grain, charcoal cards lit from above,
 * hairline dividers, small-caps muted section labels, mono technical
 * values, and exactly two active treatments — a light off-white face with
 * dark text for committed choices (Baked In, processing, DRE, effect) and
 * reference orange for the single live marker (selected look border, tick
 * centre, rail dot). No teal, no glass, no blur. Every control reports
 * through the same callbacks as v18; disabled controls still take taps so
 * the parent can explain why.
 */

/** The five manual parameters, in tab order. */
enum class SpecParam(val label: String) {
    ISO("ISO"), SHUTTER("Shutter"), EV("EV"), FOCUS("Focus"), WB("WB")
}

// ---- shared hardware surfaces -------------------------------------------

private val GroundBrush get() = Brush.verticalGradient(listOf(CamTokens.BgTop, CamTokens.BgBottom))
private val CardBrush get() = Brush.verticalGradient(listOf(CamTokens.SurfaceTop, CamTokens.SurfaceBottom))
private val RaisedBrush get() = Brush.verticalGradient(listOf(CamTokens.SelectedTop, CamTokens.SelectedBottom))
private val WellBrush get() = Brush.verticalGradient(listOf(CamTokens.TrackTop, CamTokens.TrackBottom))
private val LightBrush get() = Brush.verticalGradient(listOf(CamTokens.PrimaryTop, CamTokens.PrimaryBottom))

@Composable
private fun specClick(description: String, role: Role = Role.Button, onClick: () -> Unit): Modifier {
    val haptic = LocalHapticFeedback.current
    return Modifier
        .semantics { contentDescription = description; this.role = role }
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick()
        }
}

/** Bottom sheet shell: matte ground, grain, inner edge, hairline, grab handle. */
@Composable
private fun HardwareSheet(
    modifier: Modifier = Modifier,
    maxHeight: Dp,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Column(
        modifier.fillMaxWidth().heightIn(max = maxHeight)
            .clip(shape)
            .background(GroundBrush)
            .matteGrain(lightAlpha = 0.022f, darkAlpha = 0.030f)
            .matteInnerEdge(shape)
            .border(1.dp, CamTokens.Border, shape)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Box(
            Modifier.align(Alignment.CenterHorizontally)
                .width(40.dp).height(4.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(CamTokens.Selected).matteGrain()
        )
        content()
        Spacer(Modifier.height(4.dp))
    }
}

/** Small-caps section label, e.g. CAPTURE UTILITIES. */
@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier = modifier, maxLines = 1, color = CamTokens.Muted,
        style = CamType.SectionLabel, overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun Hairline(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(1.dp).background(CamTokens.BorderSubtle))
}

/**
 * Reference segmented pill: recessed charcoal track, selected segment is a
 * raised face (light off-white by default, graphite for utility rows).
 */
@Composable
private fun SpecSegmented(
    options: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    descriptionPrefix: String,
    lightSelected: Boolean = true,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val pill = RoundedCornerShape(999.dp)
    Row(
        modifier.clip(pill)
            .background(WellBrush).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
            .matteInnerEdge(pill, recessed = true)
            .border(1.dp, CamTokens.BorderSubtle, pill)
            .padding(4.dp)
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = index == selectedIndex
            Box(
                Modifier.weight(1f).height(42.dp)
                    .clip(pill)
                    .then(
                        when {
                            isSelected && lightSelected ->
                                Modifier.background(LightBrush).matteGrain(0.012f, 0.03f).matteInnerEdge(pill, lightFace = true)
                            isSelected ->
                                Modifier.background(RaisedBrush).matteGrain().matteInnerEdge(pill)
                                    .border(1.dp, CamTokens.SelectedBorder, pill)
                            else -> Modifier
                        }
                    )
                    .then(specClick("$descriptionPrefix $option", Role.Tab) { onSelect(index) }),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    option, maxLines = 1, textAlign = TextAlign.Center,
                    color = when {
                        isSelected && lightSelected -> CamTokens.AccentInk
                        isSelected -> CamTokens.Ink
                        enabled -> CamTokens.Muted
                        else -> CamTokens.Faint.copy(alpha = 0.6f)
                    },
                    style = CamType.Label.copy(
                        fontWeight = if (isSelected) FontWeight.SemiBold
                            else FontWeight.Medium
                    ),
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---- parameter tabs / strip / rail ---------------------------------------

/**
 * Five parameter tabs on the matte deck. Selected is white with a short
 * orange marker beneath; inactive is muted small-caps; disabled is faint
 * and taps route to [onDisabled] so the parent can give the reason.
 */
@Composable
fun ParamTabs(
    selected: SpecParam?,
    enabled: Map<SpecParam, Boolean>,
    disabledReason: Map<SpecParam, String>,
    onSelect: (SpecParam) -> Unit,
    onDisabled: (SpecParam) -> Unit = {},
    modifier: Modifier = Modifier
) {
    Column(modifier.fillMaxWidth().background(GroundBrush).matteGrain(0.018f, 0.026f)) {
        Hairline()
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 8.dp)) {
            SpecParam.values().forEach { param ->
                val isEnabled = enabled[param] ?: true
                val isSelected = param == selected
                val reason = disabledReason[param].orEmpty()
                val desc = when {
                    !isEnabled && reason.isNotEmpty() -> "${param.label} unavailable. $reason"
                    !isEnabled -> "${param.label} unavailable"
                    isSelected -> "${param.label}, selected"
                    else -> param.label
                }
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .then(specClick(desc, Role.Tab) {
                            if (isEnabled) onSelect(param) else onDisabled(param)
                        }),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        param.label.uppercase(), maxLines = 1,
                        color = when {
                            !isEnabled -> CamTokens.Faint.copy(alpha = 0.55f)
                            isSelected -> CamTokens.Ink
                            else -> CamTokens.Muted
                        },
                        style = CamType.LabelSmall.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold
                                else FontWeight.Medium
                        ),
                        letterSpacing = 0.8.sp, overflow = TextOverflow.Ellipsis
                    )
                    if (isSelected) {
                        Box(
                            Modifier.align(Alignment.BottomCenter)
                                .padding(bottom = 6.dp)
                                .width(24.dp).height(3.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(RefOrange).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Adjustment strip for the selected parameter: label + mono value left,
 * tick-ruler slider with orange centre mark, AUTO pill right (light face
 * when auto is active). Fixed height so the deck never moves.
 */
@Composable
fun ParamStrip(
    param: SpecParam,
    valueLabel: String,
    fraction: Float,
    autoActive: Boolean,
    enabled: Boolean,
    onFraction: (Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)
            .height(68.dp)
            .clip(shape)
            .background(WellBrush).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
            .matteInnerEdge(shape, recessed = true)
            .border(1.dp, CamTokens.BorderSubtle, shape)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(Modifier.width(72.dp)) {
            Text(
                param.label.uppercase(), maxLines = 1, color = CamTokens.Faint,
                style = CamType.Caption, overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Text(
                valueLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (enabled) CamTokens.Ink else CamTokens.Muted,
                style = CamType.UtilityTile.copy(fontSize = 17.sp, lineHeight = 20.sp)
            )
        }
        TickSlider(
            fraction = fraction, enabled = enabled,
            description = "${param.label} $valueLabel",
            onFraction = onFraction,
            modifier = Modifier.weight(1f)
        )
        val pill = RoundedCornerShape(999.dp)
        Box(
            Modifier.height(42.dp).clip(pill)
                .then(
                    if (autoActive) Modifier.background(LightBrush).matteGrain(0.012f, 0.03f).matteInnerEdge(pill, lightFace = true)
                    else Modifier.border(1.dp, CamTokens.Border, pill)
                )
                .then(specClick("Auto ${param.label}") { onReset() })
                .padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "AUTO", maxLines = 1,
                color = if (autoActive) CamTokens.AccentInk else CamTokens.Muted,
                style = CamType.LabelSmall, letterSpacing = 0.6.sp
            )
        }
    }
}

/**
 * Tick-ruler slider (BLUR/TRAILS duration language): fine ticks, taller
 * white centre tick with an orange marker at the centre position, white
 * thumb. Tap + drag, haptic detents.
 */
@Composable
private fun TickSlider(
    fraction: Float,
    enabled: Boolean,
    description: String,
    onFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val clamped = fraction.coerceIn(0f, 1f)
    var lastStep by remember { mutableIntStateOf((clamped * 40).roundToInt()) }
    fun emit(f: Float) {
        val c = f.coerceIn(0f, 1f)
        val step = (c * 40).roundToInt()
        if (step != lastStep) {
            lastStep = step
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        onFraction(c)
    }
    Canvas(
        modifier.height(48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics {
                contentDescription = "$description, ${(clamped * 100).roundToInt()} percent"
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val inset = 12.dp.toPx()
                    emit((offset.x - inset) / (size.width - inset * 2f).coerceAtLeast(1f))
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures { change, _ ->
                    change.consume()
                    val inset = 12.dp.toPx()
                    emit((change.position.x - inset) / (size.width - inset * 2f).coerceAtLeast(1f))
                }
            }
    ) {
        val inset = 12.dp.toPx()
        val trackW = (size.width - inset * 2f).coerceAtLeast(1f)
        val cy = size.height / 2f
        val ticks = 25
        for (i in 0 until ticks) {
            val x = inset + trackW * i / (ticks - 1)
            val centre = i == ticks / 2
            val major = i % 6 == 0 || centre
            val half = (if (major) 9.dp else 5.5.dp).toPx()
            drawLine(
                when {
                    centre -> RefOrange
                    major -> CamTokens.Muted
                    else -> CamTokens.Faint.copy(alpha = 0.7f)
                },
                Offset(x, cy - half), Offset(x, cy + half),
                strokeWidth = (if (centre) 2.5.dp else 1.5.dp).toPx(),
                cap = StrokeCap.Round
            )
        }
        val thumbX = inset + clamped * trackW
        drawCircle(Color.Black.copy(alpha = 0.45f), radius = 10.dp.toPx(),
            center = Offset(thumbX, cy + 1.5.dp.toPx()))
        drawCircle(CamTokens.Ink, radius = 10.dp.toPx(), center = Offset(thumbX, cy))
        drawCircle(CamTokens.Faint, radius = 10.dp.toPx(), center = Offset(thumbX, cy),
            style = Stroke(1.dp.toPx()))
    }
}

/** Thick white intensity slider with a big thumb (look-picker reference). */
@Composable
private fun ThickSlider(
    fraction: Float,
    enabled: Boolean,
    description: String,
    onFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val clamped = fraction.coerceIn(0f, 1f)
    var lastStep by remember { mutableIntStateOf((clamped * 50).roundToInt()) }
    fun emit(f: Float) {
        val c = f.coerceIn(0f, 1f)
        val step = (c * 50).roundToInt()
        if (step != lastStep) {
            lastStep = step
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        onFraction(c)
    }
    Canvas(
        modifier.height(48.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics {
                contentDescription = "$description, ${(clamped * 100).roundToInt()} percent"
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val inset = 14.dp.toPx()
                    emit((offset.x - inset) / (size.width - inset * 2f).coerceAtLeast(1f))
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures { change, _ ->
                    change.consume()
                    val inset = 14.dp.toPx()
                    emit((change.position.x - inset) / (size.width - inset * 2f).coerceAtLeast(1f))
                }
            }
    ) {
        val inset = 14.dp.toPx()
        val trackW = (size.width - inset * 2f).coerceAtLeast(1f)
        val cy = size.height / 2f
        val thumbX = inset + clamped * trackW
        drawLine(CamTokens.Selected, Offset(inset, cy), Offset(size.width - inset, cy),
            strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
        drawLine(CamTokens.Ink, Offset(inset, cy), Offset(thumbX, cy),
            strokeWidth = 6.dp.toPx(), cap = StrokeCap.Round)
        drawCircle(Color.Black.copy(alpha = 0.5f), radius = 13.dp.toPx(),
            center = Offset(thumbX, cy + 2.dp.toPx()))
        drawCircle(CamTokens.Ink, radius = 13.dp.toPx(), center = Offset(thumbX, cy))
    }
}

/**
 * Left tool rail: slim matte column, thin icons over tiny caps labels,
 * hairline dividers between cells, active = white icon + orange dot and
 * label. Collapsed it is just the expand chevron. A disabled flash cell is
 * faint but still calls [onFlash] so the parent can explain.
 */
@Composable
fun ToolRail(
    flashLabel: String,
    timerLabel: String,
    gridLabel: String,
    levelOn: Boolean,
    histOn: Boolean,
    flashEnabled: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onFlash: () -> Unit,
    onTimer: () -> Unit,
    onGrid: () -> Unit,
    onLevel: () -> Unit,
    onHist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.width(56.dp)
            .clip(shape)
            .background(CardBrush).matteGrain()
            .matteGrain(0.03f, 0.04f)
            .matteInnerEdge(shape)
            .border(1.dp, CamTokens.Border, shape)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RailCell(
            icon = if (expanded) CamIcons.ChevronLeft else CamIcons.ChevronRight,
            label = "", active = false, enabled = true,
            description = if (expanded) "Collapse tools" else "Expand tools",
            onClick = onToggleExpand
        )
        if (expanded) {
            RailDivider()
            RailCell(
                CamIcons.Flash, flashLabel,
                active = flashEnabled && !flashLabel.equals("OFF", ignoreCase = true),
                enabled = flashEnabled,
                description = if (flashEnabled) "Flash $flashLabel" else "Flash unavailable",
                onClick = onFlash
            )
            RailDivider()
            RailCell(
                CamIcons.Timer, timerLabel,
                active = !timerLabel.equals("OFF", ignoreCase = true), enabled = true,
                description = "Timer $timerLabel", onClick = onTimer
            )
            RailDivider()
            RailCell(
                CamIcons.GridLines, gridLabel,
                active = !gridLabel.equals("OFF", ignoreCase = true), enabled = true,
                description = "Grid $gridLabel", onClick = onGrid
            )
            RailDivider()
            RailCell(
                CamIcons.Level, if (levelOn) "ON" else "OFF",
                active = levelOn, enabled = true,
                description = "Level ${if (levelOn) "on" else "off"}", onClick = onLevel
            )
            RailDivider()
            RailCell(
                CamIcons.Histogram, if (histOn) "ON" else "OFF",
                active = histOn, enabled = true,
                description = "Histogram ${if (histOn) "on" else "off"}", onClick = onHist
            )
        }
    }
}

@Composable
private fun RailDivider() {
    Box(Modifier.width(32.dp).height(1.dp).background(CamTokens.BorderSubtle))
}

@Composable
private fun RailCell(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean,
    description: String,
    onClick: () -> Unit
) {
    Box(
        Modifier.fillMaxWidth().height(52.dp)
            .then(specClick(description) { onClick() }),
        contentAlignment = Alignment.Center
    ) {
        if (active) {
            Box(
                Modifier.align(Alignment.CenterStart).padding(start = 6.dp)
                    .size(5.dp).clip(CircleShape).background(RefOrange).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
            )
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                icon, null, Modifier.size(20.dp),
                tint = when {
                    !enabled -> CamTokens.Faint.copy(alpha = 0.55f)
                    active -> CamTokens.Ink
                    else -> CamTokens.Muted
                }
            )
            if (label.isNotEmpty()) {
                Text(
                    label.uppercase(), maxLines = 1,
                    color = when {
                        !enabled -> CamTokens.Faint.copy(alpha = 0.55f)
                        active -> RefOrange
                        else -> CamTokens.Faint
                    },
                    style = CamType.Micro, fontSize = 9.sp, lineHeight = 11.sp,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---- look picker ----------------------------------------------------------

/** One look in the picker. [category] is "USER", "EXAMPLES" or "FV" (favourites derive from [favourite]). */
data class LookCard(
    val id: String,
    val name: String,
    val code: String,
    val favourite: Boolean,
    val category: String,
    val dots: List<Color>
)

enum class LookTab(val label: String) {
    FAVORITES("FAVORITES"), USER("USER"), EXAMPLES("EXAMPLES"), FV("FV")
}

/**
 * Look picker sheet, reference layout: Preview Only / Baked In segmented
 * pill, divided look bar (intensity ring, large name, category small-caps
 * with chevron, palette / star / X cells) over a thick white intensity
 * slider, preset cards with colour capsules and an orange selected border,
 * and the FAVORITES / USER / EXAMPLES / FV tab row along the bottom with
 * an import (folder +) cell at the right. Tab state is internal unless the
 * parent passes [tab] + [onTabChange].
 */
@Composable
fun LookPickerSheet(
    looks: List<LookCard>,
    selectedId: String?,
    bakedIn: Boolean,
    onBakedChange: (Boolean) -> Unit,
    intensity: Int,
    onIntensity: (Int) -> Unit,
    onPick: (String) -> Unit,
    onToggleFav: (String) -> Unit,
    onImport: () -> Unit,
    onClose: () -> Unit,
    tab: LookTab? = null,
    onTabChange: ((LookTab) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var internalTab by remember { mutableStateOf(LookTab.USER) }
    val currentTab = tab ?: internalTab
    fun setTab(t: LookTab) {
        if (onTabChange != null) onTabChange(t) else internalTab = t
    }
    val current = looks.firstOrNull { it.id == selectedId }
    val visible = when (currentTab) {
        LookTab.FAVORITES -> looks.filter { it.favourite }
        LookTab.USER -> looks.filter { it.category.equals("USER", ignoreCase = true) }
        LookTab.EXAMPLES -> looks.filter { it.category.equals("EXAMPLES", ignoreCase = true) }
        LookTab.FV -> looks.filter { it.category.equals("FV", ignoreCase = true) }
    }
    val clampedIntensity = intensity.coerceIn(0, 100)

    HardwareSheet(modifier, maxHeight = 600.dp) {
        // Preview Only / Baked In: selected = light pill, dark text.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            SpecSegmented(
                options = listOf("Preview Only", "Baked In"),
                selectedIndex = if (bakedIn) 1 else 0,
                enabled = true,
                descriptionPrefix = "Look application",
                onSelect = { onBakedChange(it == 1) },
                modifier = Modifier.width(288.dp)
            )
        }

        // Divided look bar + intensity slider in one charcoal card.
        val barShape = RoundedCornerShape(18.dp)
        Column(
            Modifier.fillMaxWidth()
                .clip(barShape)
                .background(CardBrush).matteGrain()
                .matteInnerEdge(barShape)
                .border(1.dp, CamTokens.Border, barShape)
        ) {
            Row(
                Modifier.fillMaxWidth().height(76.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Intensity ring with % centre.
                Box(
                    Modifier.padding(start = 16.dp).size(54.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(Modifier.size(54.dp)) {
                        val stroke = 3.5.dp.toPx()
                        val inset = stroke / 2f
                        drawArc(
                            CamTokens.Selected, startAngle = -90f, sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = androidx.compose.ui.geometry.Size(
                                size.width - stroke, size.height - stroke
                            ),
                            style = Stroke(stroke, cap = StrokeCap.Round)
                        )
                        if (clampedIntensity > 0) {
                            drawArc(
                                CamTokens.Ink, startAngle = -90f,
                                sweepAngle = 360f * clampedIntensity / 100f,
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = androidx.compose.ui.geometry.Size(
                                    size.width - stroke, size.height - stroke
                                ),
                                style = Stroke(stroke, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Text(
                        "$clampedIntensity%", maxLines = 1, color = CamTokens.Ink,
                        style = CamType.ValueSmall.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        (current?.name ?: "No look selected").uppercase(), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = CamTokens.Ink,
                        style = CamType.Headline
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        if (current != null) current.category.uppercase() + "  ›" else "—",
                        maxLines = 1, color = CamTokens.Muted, style = CamType.SectionLabel,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // Palette cycles the category tabs; star favourites; X closes.
                BarCellDivider()
                Box(
                    Modifier.width(56.dp).fillMaxHeight()
                        .then(specClick("Browse look categories, now ${currentTab.label}") {
                            val tabs = LookTab.values()
                            setTab(tabs[(currentTab.ordinal + 1) % tabs.size])
                        }),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(CamIcons.Palette, null, Modifier.size(22.dp), tint = CamTokens.Ink)
                }
                if (current != null) {
                    BarCellDivider()
                    Box(
                        Modifier.width(56.dp).fillMaxHeight()
                            .then(specClick(
                                if (current.favourite) "Remove ${current.name} from favorites"
                                else "Add ${current.name} to favorites"
                            ) { onToggleFav(current.id) }),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (current.favourite) CamIcons.StarFilled else CamIcons.Star, null,
                            Modifier.size(22.dp),
                            tint = if (current.favourite) RefOrange else CamTokens.Ink
                        )
                    }
                }
                BarCellDivider()
                Box(
                    Modifier.width(56.dp).fillMaxHeight()
                        .then(specClick("Close look picker") { onClose() }),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(CamIcons.Close, null, Modifier.size(20.dp), tint = CamTokens.Ink)
                }
            }
            Hairline()
            ThickSlider(
                fraction = clampedIntensity / 100f, enabled = current != null,
                description = "Look intensity",
                onFraction = { onIntensity((it * 100).roundToInt()) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)
            )
        }

        // Preset cards (3 across) + import card as the final cell.
        if (visible.isEmpty()) {
            Text(
                when (currentTab) {
                    LookTab.FAVORITES -> "No favorite looks yet. Star a look to pin it here."
                    LookTab.USER -> "No imported looks yet."
                    LookTab.EXAMPLES -> "No example looks."
                    LookTab.FV -> "No FV looks yet."
                },
                color = CamTokens.Muted, style = CamType.Body,
                modifier = Modifier.padding(vertical = 8.dp)
            )
        }
        val cells: List<LookCard?> = visible + listOf(null) // null = import card
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            cells.chunked(3).forEach { rowCells ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    rowCells.forEach { card ->
                        if (card == null) {
                            ImportCard(onImport, Modifier.weight(1f))
                        } else {
                            LookCardCell(
                                card = card, selected = card.id == selectedId,
                                onPick = { onPick(card.id) },
                                onToggleFav = { onToggleFav(card.id) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                    repeat(3 - rowCells.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        // Bottom tab row (screenshot): tabs left, folder+ import at right.
        // Selected = white semibold, inactive = muted medium, same 13sp.
        Row(
            Modifier.fillMaxWidth().height(52.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LookTab.values().forEach { t ->
                val isSelected = t == currentTab
                Box(
                    Modifier.weight(1f).fillMaxHeight()
                        .then(specClick("${t.label} looks", Role.Tab) { setTab(t) }),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        t.label, maxLines = 1,
                        color = if (isSelected) CamTokens.Ink else CamTokens.Faint,
                        style = if (isSelected) CamType.Tab else CamType.TabInactive,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Box(
                Modifier.size(52.dp).then(specClick("Import look") { onImport() }),
                contentAlignment = Alignment.Center
            ) {
                Icon(CamIcons.FolderPlus, null, Modifier.size(25.dp),
                    tint = CamTokens.Muted)
            }
        }
    }
}

@Composable
private fun BarCellDivider() {
    Box(Modifier.width(1.dp).fillMaxHeight().background(CamTokens.BorderSubtle))
}

@Composable
private fun LookCardCell(
    card: LookCard,
    selected: Boolean,
    onPick: () -> Unit,
    onToggleFav: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier.height(104.dp)
            .clip(shape)
            .background(CardBrush).matteGrain()
            .matteInnerEdge(shape)
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) RefOrange else CamTokens.Border,
                shape
            )
            .then(specClick("Look ${card.name}, ${card.code}${if (selected) ", selected" else ""}") { onPick() })
            .padding(12.dp)
    ) {
        // Colour capsules, top-right (reference dots are vertical pills).
        Row(
            Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            card.dots.take(4).forEach { dot ->
                Box(
                    Modifier.width(8.dp).height(17.dp)
                        .clip(RoundedCornerShape(999.dp)).background(dot)
                )
            }
        }
        Box(
            Modifier.align(Alignment.TopStart).size(40.dp)
                .then(specClick(
                    if (card.favourite) "Remove ${card.name} from favorites"
                    else "Add ${card.name} to favorites"
                ) { onToggleFav() }),
            contentAlignment = Alignment.TopStart
        ) {
            Icon(
                if (card.favourite) CamIcons.StarFilled else CamIcons.Star, null,
                Modifier.size(16.dp),
                tint = if (card.favourite) RefOrange else CamTokens.Faint
            )
        }
        // Screenshot: code only, bottom-left, muted when unselected.
        Text(
            card.code, maxLines = 1,
            color = if (selected) CamTokens.Ink else CamTokens.Muted,
            style = CamType.LookCode, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart)
        )
    }
}

@Composable
private fun ImportCard(onImport: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.height(104.dp)
            .clip(shape)
            .background(CardBrush).matteGrain()
            .matteInnerEdge(shape)
            .border(1.dp, CamTokens.Border, shape)
            .then(specClick("Import look") { onImport() }),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(CamIcons.Plus, null, Modifier.size(24.dp), tint = CamTokens.Muted)
    }
}

// ---- utilities ------------------------------------------------------------

enum class FlashSetting(val label: String) {
    OFF("OFF"), AUTO("AUTO"), ON("ON"), TORCH("TORCH")
}

enum class TimerSetting(val label: String, val seconds: Int) {
    OFF("OFF", 0), S3("3s", 3), S5("5s", 5), S10("10s", 10)
}

enum class ProcessingMode(val label: String, val sub: String) {
    NATURAL("NATURAL", "MINIMAL PROCESSING"),
    STANDARD("STANDARD", "FULL PROCESSING"),
    RAW("RAW", "FAST (BAYER)")
}

enum class DreLevel(val label: String) {
    OFF("Off"), LIGHT("Light"), MEDIUM("Medium"), STRONG("Strong")
}

/**
 * Utilities sheet state. Value labels are parent-formatted (e.g. grid
 * "THIRDS", exposure "1% · 90%", focus "PEAK 4x", monitors "ON"); the *On
 * flags drive the active treatment. Disabled sections carry a reason that
 * is handed to [UtilitiesActions.onDisabled] on tap.
 *
 * [effect] ("BLUR" / "TRAILS") is optional: the EFFECT + DURATION section
 * only renders once the parent wires multi-exposure state into the sheet,
 * so the sheet never shows a dead control.
 */
data class UtilitiesState(
    val flash: FlashSetting = FlashSetting.OFF,
    val flashEnabled: Boolean = true,
    val flashDisabledReason: String = "",
    val timer: TimerSetting = TimerSetting.OFF,
    val gridLabel: String = "OFF", val gridOn: Boolean = false,
    val levelLabel: String = "OFF", val levelOn: Boolean = false,
    val exposureLabel: String = "OFF", val exposureOn: Boolean = false,
    val focusLabel: String = "OFF", val focusOn: Boolean = false,
    val monitorsLabel: String = "OFF", val monitorsOn: Boolean = false,
    val processing: ProcessingMode = ProcessingMode.NATURAL,
    val processingEnabled: Boolean = true,
    val processingDisabledReason: String = "",
    val dre: DreLevel = DreLevel.OFF,
    val dreEnabled: Boolean = true,
    val dreDisabledReason: String = "",
    val effect: String? = null,
    val effectDurationLabel: String = "",
    val effectFraction: Float = 0f
)

data class UtilitiesActions(
    val onFlash: (FlashSetting) -> Unit,
    val onTimer: (TimerSetting) -> Unit,
    val onGrid: () -> Unit,
    val onLevel: () -> Unit,
    val onExposure: () -> Unit,
    val onFocus: () -> Unit,
    val onMonitors: () -> Unit,
    val onProcessing: (ProcessingMode) -> Unit,
    val onDre: (DreLevel) -> Unit,
    /** Called with the reason when a disabled section is tapped. */
    val onDisabled: (String) -> Unit = {},
    val onClose: () -> Unit = {},
    /** "BLUR" / "TRAILS"; only used when [UtilitiesState.effect] is set. */
    val onEffect: (String) -> Unit = {},
    val onEffectFraction: (Float) -> Unit = {}
)

/**
 * Capture utilities sheet, reference layout: CAPTURE UTILITIES flash/timer
 * segmented rows, VIEWFINDER TOOLS tiles, PROCESSING cards (selected =
 * light face), DYNAMIC RANGE ENHANCER pills (selected = light), and —
 * when wired — EFFECT BLUR/TRAILS cards with a duration tick slider.
 */
@Composable
fun UtilitiesSheet(
    state: UtilitiesState,
    actions: UtilitiesActions,
    modifier: Modifier = Modifier
) {
    HardwareSheet(modifier, maxHeight = 680.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel("CAPTURE UTILITIES", Modifier.weight(1f))
            Box(
                Modifier.size(48.dp).then(specClick("Close utilities") { actions.onClose() }),
                contentAlignment = Alignment.Center
            ) {
                Icon(CamIcons.Close, null, Modifier.size(20.dp), tint = CamTokens.Muted)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            UtilityRow(
                icon = CamIcons.Flash, label = "FLASH",
                options = FlashSetting.values().map { it.label },
                selectedIndex = state.flash.ordinal,
                enabled = state.flashEnabled,
                onSelect = { actions.onFlash(FlashSetting.values()[it]) },
                onDisabledTap = { actions.onDisabled(state.flashDisabledReason) }
            )
            UtilityRow(
                icon = CamIcons.Timer, label = "TIMER",
                options = TimerSetting.values().map { it.label },
                selectedIndex = state.timer.ordinal,
                enabled = true,
                onSelect = { actions.onTimer(TimerSetting.values()[it]) },
                onDisabledTap = {}
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionLabel("VIEWFINDER TOOLS")
            Text(
                "Tap a cell to change it.",
                color = CamTokens.Faint, style = CamType.Secondary, maxLines = 1
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ToolCell("GRID", state.gridLabel, state.gridOn, CamTokens.Ink,
                    actions.onGrid, Modifier.weight(1f))
                ToolCell("LEVEL", state.levelLabel, state.levelOn, CamTokens.Ink,
                    actions.onLevel, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ToolCell("EXPOSURE", state.exposureLabel, state.exposureOn, RefOrange,
                    actions.onExposure, Modifier.weight(1f))
                ToolCell("FOCUS", state.focusLabel, state.focusOn, Color(0xFF7ED957),
                    actions.onFocus, Modifier.weight(1f))
                ToolCell("MONITORS", state.monitorsLabel, state.monitorsOn, CamTokens.Ink,
                    actions.onMonitors, Modifier.weight(1f))
            }
        }

        if (state.effect != null) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionLabel("EFFECT")
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf("BLUR", "TRAILS").forEach { name ->
                        val isSelected = state.effect.equals(name, ignoreCase = true)
                        val shape = RoundedCornerShape(14.dp)
                        Box(
                            Modifier.weight(1f).height(56.dp)
                                .clip(shape)
                                .then(
                                    if (isSelected)
                                        Modifier.background(LightBrush).matteGrain(0.012f, 0.03f).matteInnerEdge(shape, lightFace = true)
                                    else
                                        Modifier.background(CardBrush).matteGrain().matteInnerEdge(shape)
                                            .border(1.dp, CamTokens.Border, shape)
                                )
                                .then(specClick("Effect $name") { actions.onEffect(name) }),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                name, maxLines = 1,
                                color = if (isSelected) CamTokens.AccentInk else CamTokens.Muted,
                                style = CamType.UtilityTile, letterSpacing = 0.6.sp,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                SectionLabel("DURATION")
                val shape = RoundedCornerShape(999.dp)
                Row(
                    Modifier.fillMaxWidth().height(56.dp)
                        .clip(shape)
                        .background(WellBrush).matteGrain(lightAlpha = 0.04f, darkAlpha = 0.06f)
                        .matteInnerEdge(shape, recessed = true)
                        .border(1.dp, CamTokens.BorderSubtle, shape)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        state.effectDurationLabel, maxLines = 1, color = CamTokens.Ink,
                        style = CamType.UtilityTile.copy(fontSize = 16.sp, lineHeight = 19.sp),
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(56.dp)
                    )
                    TickSlider(
                        fraction = state.effectFraction, enabled = true,
                        description = "Effect duration ${state.effectDurationLabel}",
                        onFraction = actions.onEffectFraction,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(CamIcons.Bulb, null, Modifier.size(20.dp), tint = CamTokens.Muted)
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionLabel("PROCESSING")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProcessingCard(ProcessingMode.NATURAL, state, actions, Modifier.weight(1f))
                ProcessingCard(ProcessingMode.STANDARD, state, actions, Modifier.weight(1f))
            }
            ProcessingCard(ProcessingMode.RAW, state, actions, Modifier.fillMaxWidth())
        }

        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("DYNAMIC RANGE ENHANCER", Modifier.weight(1f))
                Box(
                    Modifier.size(48.dp)
                        .then(specClick("About dynamic range enhancer") {
                            actions.onDisabled(
                                "Dynamic range enhancer lifts shadows and protects highlights"
                            )
                        }),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.size(20.dp).clip(CircleShape)
                            .background(CamTokens.Ink),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("?", color = CamTokens.AccentInk, style = CamType.LabelSmall,
                            maxLines = 1)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DreLevel.values().forEach { level ->
                    val isSelected = level == state.dre
                    val pill = RoundedCornerShape(999.dp)
                    Box(
                        Modifier.weight(1f).height(48.dp)
                            .clip(pill)
                            .then(
                                when {
                                    isSelected && state.dreEnabled ->
                                        Modifier.background(LightBrush).matteGrain(0.012f, 0.03f).matteInnerEdge(pill, lightFace = true)
                                    else -> Modifier.border(1.dp, CamTokens.Border, pill)
                                }
                            )
                            .then(specClick(
                                if (state.dreEnabled) "Dynamic range enhancer ${level.label}"
                                else "Dynamic range enhancer unavailable. ${state.dreDisabledReason}"
                            ) {
                                if (state.dreEnabled) actions.onDre(level)
                                else actions.onDisabled(state.dreDisabledReason)
                            }),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            level.label, maxLines = 1,
                            color = when {
                                isSelected && state.dreEnabled -> CamTokens.AccentInk
                                state.dreEnabled -> CamTokens.Muted
                                else -> CamTokens.Faint.copy(alpha = 0.6f)
                            },
                            style = CamType.Label.copy(
                                fontSize = 14.sp, lineHeight = 17.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold
                                    else FontWeight.Medium
                            ), overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessingCard(
    mode: ProcessingMode,
    state: UtilitiesState,
    actions: UtilitiesActions,
    modifier: Modifier = Modifier
) {
    val isSelected = mode == state.processing
    val light = isSelected && state.processingEnabled
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier.height(76.dp)
            .clip(shape)
            .then(
                if (light) Modifier.background(LightBrush).matteGrain(0.012f, 0.03f).matteInnerEdge(shape, lightFace = true)
                else Modifier.background(CardBrush).matteGrain().matteInnerEdge(shape)
                    .border(1.dp, CamTokens.Border, shape)
            )
            .then(specClick(
                if (state.processingEnabled) "Processing ${mode.label}"
                else "Processing unavailable. ${state.processingDisabledReason}"
            ) {
                if (state.processingEnabled) actions.onProcessing(mode)
                else actions.onDisabled(state.processingDisabledReason)
            })
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            mode.label, maxLines = 1,
            color = when {
                light -> CamTokens.AccentInk
                state.processingEnabled -> CamTokens.Ink
                else -> CamTokens.Faint.copy(alpha = 0.6f)
            },
            style = CamType.Headline,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            mode.sub, maxLines = 1,
            color = if (light) CamTokens.AccentInk.copy(alpha = 0.65f) else CamTokens.Muted,
            style = CamType.Caption, overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Icon + label left, plain options right; the selected option sits on a
 * raised graphite pill (reference FLASH / TIMER rows).
 */
@Composable
private fun UtilityRow(
    icon: ImageVector,
    label: String,
    options: List<String>,
    selectedIndex: Int,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
    onDisabledTap: () -> Unit
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().height(60.dp)
            .clip(shape)
            .background(CardBrush).matteGrain()
            .matteInnerEdge(shape)
            .border(1.dp, CamTokens.BorderSubtle, shape)
            .padding(start = 16.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon, null, Modifier.size(20.dp),
            tint = if (enabled) CamTokens.Ink else CamTokens.Faint.copy(alpha = 0.6f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label, maxLines = 1,
            color = if (enabled) CamTokens.Muted else CamTokens.Faint.copy(alpha = 0.6f),
            style = CamType.SectionLabel,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(64.dp)
        )
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            options.forEachIndexed { index, option ->
                val isSelected = index == selectedIndex
                val pill = RoundedCornerShape(12.dp)
                Box(
                    Modifier.weight(1f).height(44.dp)
                        .clip(pill)
                        .then(
                            if (isSelected)
                                Modifier.background(RaisedBrush).matteGrain().matteInnerEdge(pill)
                                    .border(1.dp, CamTokens.SelectedBorder, pill)
                            else Modifier
                        )
                        .then(specClick("$label $option", Role.Tab) {
                            if (enabled) onSelect(index) else onDisabledTap()
                        }),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        option, maxLines = 1,
                        color = when {
                            isSelected -> CamTokens.Ink
                            enabled -> CamTokens.Muted
                            else -> CamTokens.Faint.copy(alpha = 0.6f)
                        },
                        style = CamType.Label.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold
                                else FontWeight.Medium
                        ), overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Viewfinder tile: label top-left, gear top-right, big value bottom-left. */
@Composable
private fun ToolCell(
    label: String,
    valueLabel: String,
    active: Boolean,
    accent: Color,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier.height(84.dp)
            .clip(shape)
            .background(CardBrush).matteGrain()
            .matteInnerEdge(shape)
            .border(1.dp, CamTokens.BorderSubtle, shape)
            .then(specClick("$label $valueLabel") { onTap() })
            .padding(16.dp)
    ) {
        Text(
            label, maxLines = 1, color = CamTokens.Muted, style = CamType.SectionLabel,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart)
        )
        Icon(
            CamIcons.Gear, null, Modifier.size(16.dp).align(Alignment.TopEnd),
            tint = CamTokens.Faint
        )
        Text(
            valueLabel, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (active) accent else CamTokens.Muted,
            style = CamType.Headline,
            modifier = Modifier.align(Alignment.BottomStart).padding(end = 20.dp)
        )
    }
}

@Preview(name = "SpecControls", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun SpecControlsPreview() = CkmraComposeTheme {
    Column(Modifier.background(CamTokens.Bg)) {
        ParamStrip(SpecParam.ISO, "400", 0.35f, autoActive = false, enabled = true, {}, {})
        ParamTabs(
            selected = SpecParam.ISO,
            enabled = mapOf(SpecParam.FOCUS to false),
            disabledReason = mapOf(SpecParam.FOCUS to "Focus is locked in this mode"),
            onSelect = {}
        )
        Row(Modifier.padding(16.dp)) {
            ToolRail(
                flashLabel = "AUTO", timerLabel = "OFF", gridLabel = "3×3",
                levelOn = true, histOn = false, flashEnabled = true, expanded = true,
                onToggleExpand = {}, onFlash = {}, onTimer = {}, onGrid = {},
                onLevel = {}, onHist = {}
            )
        }
    }
}

@Preview(name = "SpecSheets", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun SpecSheetsPreview() = CkmraComposeTheme {
    Column(Modifier.background(CamTokens.Bg)) {
        LookPickerSheet(
            looks = listOf(
                LookCard(
                    "mw", "Muted Warmth", "MW", favourite = true, category = "USER",
                    dots = listOf(Color(0xFF4A9ED6), Color(0xFFF06428), Color(0xFFF2D675), Color(0xFF7FB5B0))
                ),
                LookCard(
                    "omf", "Old Movie Fade", "OMF", favourite = false, category = "USER",
                    dots = listOf(Color(0xFFD8E2E6), Color(0xFFC9A27A), Color(0xFFE8DCC0), Color(0xFF7FB5B0))
                )
            ),
            selectedId = "mw", bakedIn = true, onBakedChange = {},
            intensity = 100, onIntensity = {},
            onPick = {}, onToggleFav = {}, onImport = {}, onClose = {}
        )
        UtilitiesSheet(
            state = UtilitiesState(
                gridLabel = "THIRDS", gridOn = true,
                exposureLabel = "1% · 90%", exposureOn = true,
                focusLabel = "PEAK 4x", monitorsLabel = "ON", monitorsOn = true,
                dre = DreLevel.STRONG,
                effect = "BLUR", effectDurationLabel = "0.5s", effectFraction = 0.3f
            ),
            actions = UtilitiesActions({}, {}, {}, {}, {}, {}, {}, {}, {})
        )
    }
}
