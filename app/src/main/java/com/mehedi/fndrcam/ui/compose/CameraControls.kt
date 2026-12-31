package com.mehedi.fndrcam.ui.compose

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.delay

data class CameraUiState(
    val flashMode: Int = 0, val flashEnabled: Boolean = true, val flipEnabled: Boolean = true,
    val formatLabel: String = "JPG", val rawOn: Boolean = false, val rawEnabled: Boolean = true,
    val gridOn: Boolean = false,
    val zoomStops: List<Float> = listOf(1f), val zoomCur: Float = 1f,
    val ev: String = "0.0 EV", val shutter: String = "AUTO", val aperture: String = "",
    val kelvin: String = "AUTO", val tint: String = "+0.0 Tint", val iso: String = "AUTO",
    val mode: String = "AUTO", val manualSupported: Boolean = true, val wbSupported: Boolean = true,
    val slider: SliderUiState? = null, val timerSec: Int = 0, val dialMode: DialMode = DialMode.AUTO,
    val dialParam: DialParam = DialParam.EV, val dialValueLabel: String = "0.0 EV",
    val dialAutoActive: Boolean = true,
    val lookName: String = "Natural", val looks: List<Pair<String, String>> = emptyList(),
    val lookId: String = "", val showLooks: Boolean = false,
    val customLabel: String = "C1", val aspectLabel: String = "4:3", val clean: Boolean = false,
    val histogram: List<Float> = emptyList(), val histOn: Boolean = true,
    val galleryBitmap: Bitmap? = null, val shotCount: Int = 0, val capturing: Boolean = false
)

class CameraControlsViewModel : ViewModel() {
    var state by mutableStateOf(CameraUiState())
        private set
    fun update(next: CameraUiState) { state = next }
}

class CameraActions(
    val onFlash: () -> Unit, val onFlip: () -> Unit, val onFormat: () -> Unit,
    val onRaw: () -> Unit, val onAspect: () -> Unit, val onGrid: () -> Unit,
    val onFilterLibrary: () -> Unit, val onZoomStop: (Float) -> Unit, val onZoomSwipe: (Float) -> Unit,
    val onParam: (ReadoutParam) -> Unit, val onModeChip: () -> Unit,
    val onSliderFraction: (Float) -> Unit, val onSliderReset: () -> Unit, val onSliderDone: () -> Unit,
    val onTimer: () -> Unit, val onDial: (DialMode) -> Unit, val onWheelStep: (Int) -> Unit,
    val onTimerSelect: (Int) -> Unit = {}, val onDialParam: (DialParam) -> Unit = {},
    val onDialStep: (Int) -> Unit = {}, val onDialAuto: () -> Unit = {},
    val onGallery: () -> Unit, val onShutter: () -> Unit, val onLook: () -> Unit, val onLookLong: () -> Unit,
    val onPickLook: (String) -> Unit, val onEditLook: () -> Unit,
    val onSettings: () -> Unit, val onCentre: () -> Unit, val onCustom: () -> Unit, val onCustomLong: () -> Unit,
    val onClean: () -> Unit,
    val onFlashMode: (Int) -> Unit = {}, val onGridSwitch: (Boolean) -> Unit = {},
    val onHist: () -> Unit = {}
)

/**
 * Matte monochromatic camera controls over the preview.
 * Top: settings + flash circles, centred MP | aspect | format pill, expand (clean).
 * Over preview: minimal focal mm pill (tap/swipe).
 * Solid black deck: SS/EV pill sliders, FVL film circle + WB AUTO pill +
 * right SS/EV/ISO readout + timer wheel + E/WB/AUTO dial, utility row
 * (centre, C1/C2, grid, histogram), gallery pill / white shutter / flip / mode.
 */
@Composable
fun CameraControls(state: CameraUiState, actions: CameraActions, modifier: Modifier = Modifier) {
    CkmraComposeTheme {
        // Only one of timer / dial expanded at a time; outside tap or 2s inactivity collapses.
        var expanded by remember { mutableStateOf<String?>(null) }
        var showQuick by remember { mutableStateOf(false) }
        var interactionTick by remember { mutableIntStateOf(0) }
        val interact: () -> Unit = { interactionTick++ }
        LaunchedEffect(expanded, interactionTick) {
            if (expanded != null) { delay(2000); expanded = null }
        }
        Box(modifier.fillMaxSize()) {
            if (expanded != null) {
                // Outside-tap scrim below the controls column: taps on empty/preview areas
                // collapse; only present while expanded so preview focus is untouched otherwise.
                Box(Modifier.fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { expanded = null } })
            }
            Column(Modifier.fillMaxSize()) {
                AnimatedVisibility(!state.clean, enter = fadeIn(), exit = fadeOut()) {
                    CameraTopBar(
                        flashMode = state.flashMode, flashEnabled = state.flashEnabled,
                        formatLabel = state.formatLabel, aspectLabel = state.aspectLabel,
                        rawOn = state.rawOn, rawEnabled = state.rawEnabled,
                        onSettings = { showQuick = !showQuick; expanded = null },
                        onSettingsLong = actions.onSettings,
                        onFlashMode = actions.onFlashMode,
                        onFormat = actions.onFormat, onAspect = actions.onAspect,
                        onRaw = actions.onRaw, onClean = actions.onClean
                    )
                }
                Spacer(Modifier.weight(1f))
                AnimatedVisibility(!state.clean, enter = fadeIn(), exit = fadeOut()) {
                    FocalStrip(state.zoomStops, state.zoomCur, actions.onZoomStop, actions.onZoomSwipe)
                }
                Spacer(Modifier.height(8.dp))
                // Preview inset shadow where the preview meets the deck.
                Box(Modifier.fillMaxWidth().height(12.dp).background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.38f))
                    )
                ))
                // Solid matte deck: charcoal tonal falloff + fine grain.
                Column(Modifier.fillMaxWidth().matteDeck()) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(CamTokens.BorderSubtle))
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        AnimatedVisibility(state.showLooks && !state.clean, enter = fadeIn(), exit = fadeOut()) {
                            FilterStrip(state, actions)
                        }
                        if (!state.clean) {
                            if (state.slider != null) {
                                SliderPanel(
                                    state.slider, actions.onSliderFraction,
                                    actions.onSliderReset, actions.onSliderDone,
                                    Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                ScrollWheel(actions.onWheelStep)
                            } else {
                                SsEvPills(state.shutter, state.ev, state.aperture, state.manualSupported, actions.onParam)
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    FilmCircle(state.lookName, actions.onLook, actions.onLookLong)
                                    WbPill(
                                        state.kelvin, state.tint, state.wbSupported, actions.onParam,
                                        Modifier.width(106.dp)
                                    )
                                    ExposureReadout(
                                        state.shutter, state.ev, state.iso, state.aperture,
                                        state.manualSupported, actions.onParam,
                                        Modifier.weight(1f)
                                    )
                                    TimerControl(
                                        state.timerSec, expanded == "timer",
                                        onToggleExpand = {
                                            expanded = if (expanded == "timer") null else "timer"; interact()
                                        },
                                        onSelect = { actions.onTimerSelect(it); interact() },
                                        onInteract = interact
                                    )
                                    ExposureDial(
                                        state.dialParam, state.dialValueLabel, state.dialAutoActive,
                                        expanded == "dial",
                                        onToggleExpand = {
                                            expanded = if (expanded == "dial") null else "dial"; interact()
                                        },
                                        onSelectParam = { actions.onDialParam(it); interact() },
                                        onStep = { actions.onDialStep(it); interact() },
                                        onAuto = { actions.onDialAuto(); interact() },
                                        onInteract = interact
                                    )
                                }
                            }
                            Spacer(Modifier.height(8.dp))
                            UtilityRow(state, actions)
                            Spacer(Modifier.height(2.dp))
                        }
                        BottomRow(
                            galleryBitmap = state.galleryBitmap, shotCount = state.shotCount,
                            capturing = state.capturing, mode = state.mode,
                            flipEnabled = state.flipEnabled,
                            onGallery = actions.onGallery, onShutter = actions.onShutter,
                            onFlip = actions.onFlip, onMode = actions.onModeChip
                        )
                    }
                }
            }
            // Quick settings popover under the settings circle.
            AnimatedVisibility(
                showQuick && !state.clean, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 72.dp).zIndex(40f)
            ) {
                QuickSettingsPanel(state, actions, onAllSettings = { showQuick = false; actions.onSettings() })
            }
            // Clean view keeps one way back: the expand circle.
            if (state.clean) {
                MatteIconButton(
                    CamIcons.Expand, "Exit clean view", actions.onClean,
                    modifier = Modifier.align(Alignment.TopEnd).padding(14.dp).zIndex(40f),
                    width = 48.dp, height = 48.dp, active = true
                )
            }
        }
    }
}

/** FVL film circle: tap toggles the recipe strip, long-press opens the recipe editor. */
@Composable
private fun FilmCircle(lookName: String, onLook: () -> Unit, onLookLong: () -> Unit) {
    Column(
        Modifier.width(56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        MatteSurface(
            Modifier.size(48.dp), CircleShape,
            onClick = onLook, onLongClick = onLookLong,
            contentDescription = "Film recipe $lookName"
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(CamIcons.Film, null, Modifier.size(16.dp), tint = CamTokens.Icon)
                Text("FVL", color = CamTokens.Muted, fontSize = 7.sp,
                    fontWeight = FontWeight.Medium, letterSpacing = 1.sp, maxLines = 1)
            }
        }
        Text(
            lookName, color = CamTokens.Muted, fontSize = 8.5.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** RAW/Grid/Histogram/Clean monochromatic switches (settings tap); full settings one more tap. */
@Composable
private fun QuickSettingsPanel(state: CameraUiState, actions: CameraActions, onAllSettings: () -> Unit) {
    MatteSurface(Modifier.width(292.dp), RoundedCornerShape(CamTokens.PanelCorner)) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text("QUICK SETTINGS", color = CamTokens.Muted, fontSize = 9.sp,
                fontWeight = FontWeight.Medium, letterSpacing = 1.6.sp)
            Spacer(Modifier.height(6.dp))
            QuickSwitchRow("RAW", state.rawOn, state.rawEnabled) { if (it != state.rawOn) actions.onRaw() }
            QuickSwitchRow("Grid", state.gridOn, true) { actions.onGridSwitch(it) }
            QuickSwitchRow("Histogram", state.histOn, true) { if (it != state.histOn) actions.onHist() }
            QuickSwitchRow("Clean view", state.clean, true, last = true) { if (it != state.clean) actions.onClean() }
            Spacer(Modifier.height(8.dp))
            Text("All settings  ›", color = CamTokens.Ink, fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onClick = onAllSettings).padding(vertical = 6.dp))
        }
    }
}

@Composable
private fun QuickSwitchRow(
    label: String, checked: Boolean, enabled: Boolean, last: Boolean = false,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = CamTokens.Ink, fontSize = 12.sp, fontWeight = FontWeight.Light,
            modifier = Modifier.weight(1f))
        SkeuoSwitch(checked, onCheckedChange, enabled = enabled, contentDescription = label)
    }
    if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(CamTokens.BorderSubtle))
}

/** Recipe strip: charcoal cards, tonal graphite card + dot for the active recipe. */
@Composable
private fun FilterStrip(state: CameraUiState, actions: CameraActions) {
    LazyRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(state.looks, key = { it.first }) { (id, name) ->
            val active = id == state.lookId
            MatteSurface(
                Modifier.size(width = 76.dp, height = 60.dp),
                RoundedCornerShape(CamTokens.Corner),
                selected = active, onClick = { actions.onPickLook(id) },
                onLongClick = actions.onEditLook, contentDescription = name
            ) {
                Column(Modifier.padding(8.dp)) {
                    if (active) {
                        Box(
                            Modifier.size(4.dp)
                                .background(CamTokens.Ink, RoundedCornerShape(CamTokens.PillCorner))
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        name,
                        color = if (active) CamTokens.Ink else CamTokens.Muted,
                        fontSize = 9.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Light,
                        maxLines = 3, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Centre focus, C1/C2 custom pill, grid toggle, live histogram pill (tap toggles it). */
@Composable
private fun UtilityRow(state: CameraUiState, actions: CameraActions) {
    Row(
        Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MatteIconButton(
            CamIcons.Centre, "Centre focus", actions.onCentre,
            width = 48.dp, height = 48.dp
        )
        MatteChip(
            state.customLabel, actions.onCustom,
            active = state.customLabel == "C2", onLongClick = actions.onCustomLong
        )
        MatteIconButton(
            CamIcons.Grid, "Grid", actions.onGrid,
            width = 48.dp, height = 48.dp, active = state.gridOn
        )
        if (state.histOn) {
            MatteSurface(
                Modifier.weight(1f).height(40.dp), RoundedCornerShape(CamTokens.PillCorner),
                onClick = actions.onHist, contentDescription = "Histogram"
            ) {
                Canvas(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
                    if (state.histogram.size > 1) {
                        val path = Path()
                        state.histogram.forEachIndexed { i, v ->
                            val x = size.width * i / (state.histogram.size - 1)
                            val y = size.height * (1f - v.coerceIn(0f, 1f))
                            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(path, Color.White, style = Stroke(1.2.dp.toPx()))
                        drawLine(
                            CamTokens.Border, Offset(0f, size.height - 1f),
                            Offset(size.width, size.height - 1f), 1.dp.toPx()
                        )
                    }
                }
            }
        } else {
            MatteChip("HIST", actions.onHist, modifier = Modifier.weight(1f))
        }
    }
}

@Preview(name = "MatteCameraControls", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393, heightDp = 873)
@Composable
private fun ControlsPreview() {
    val noop: () -> Unit = {}
    CameraControls(
        CameraUiState(
            flashMode = 2, formatLabel = "12.6MP · RAW", rawOn = true, aspectLabel = "4:3",
            zoomStops = listOf(0.6f, 1f, 2f, 5f), ev = "+1.0 EV", shutter = "1/250", aperture = "f/2.8",
            kelvin = "AUTO", tint = "+0.0 Tint", iso = "400", lookName = "Portra 400",
            histogram = listOf(0.1f, 0.4f, 0.8f, 0.5f, 0.9f, 0.3f, 0.1f)
        ),
        CameraActions(noop, noop, noop, noop, noop, noop, noop, {}, {}, {}, noop, {}, noop, noop,
            noop, {}, {}, {}, {}, {}, {}, noop, noop, noop, noop, {}, noop, noop, noop, noop, noop, noop)
    )
}

@Preview(name = "MatteCameraControlsSlider", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393, heightDp = 873)
@Composable
private fun ControlsSliderPreview() {
    val noop: () -> Unit = {}
    CameraControls(
        CameraUiState(
            formatLabel = "48MP", zoomStops = listOf(0.6f, 1f, 2f, 5f),
            shutter = "1/250", ev = "0.0 EV", lookName = "Natural",
            slider = SliderUiState("Shutter", "1/250", 0.55f, "30\"", "1/8000")
        ),
        CameraActions(noop, noop, noop, noop, noop, noop, noop, {}, {}, {}, noop, {}, noop, noop,
            noop, {}, {}, {}, {}, {}, {}, noop, noop, noop, noop, {}, noop, noop, noop, noop, noop, noop)
    )
}
