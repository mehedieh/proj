package com.mehedi.fndrcam.ui.compose

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel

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
    val onClean: () -> Unit
)

@Composable
fun CameraControls(state: CameraUiState, actions: CameraActions, modifier: Modifier = Modifier) {
    CkmraComposeTheme {
        // Only one of timer / dial expanded at a time; outside tap or 2s inactivity collapses.
        var expanded by remember { mutableStateOf<String?>(null) }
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
                    CameraTopBar(state.flashMode, state.flashEnabled, state.flipEnabled, state.formatLabel,
                        state.rawOn, state.rawEnabled, state.gridOn,
                        actions.onFlash, actions.onFlip, actions.onFormat, actions.onRaw,
                        actions.onAspect, actions.onGrid, actions.onFilterLibrary)
                }
                Spacer(Modifier.weight(1f))
                AnimatedVisibility(!state.clean, enter = fadeIn(), exit = fadeOut()) {
                    FocalStrip(state.zoomStops, state.zoomCur, actions.onZoomStop, actions.onZoomSwipe)
                }
                // Transparent deck: Liquid Glass controls float over the GL preview/ambient blur.
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                    AnimatedVisibility(state.showLooks && !state.clean, enter = fadeIn(), exit = fadeOut()) {
                        FilterStrip(state, actions)
                    }
                    if (!state.clean) {
                        if (state.slider != null) {
                            SliderPanel(state.slider, actions.onSliderFraction, actions.onSliderReset, actions.onSliderDone,
                                Modifier.fillMaxWidth())
                            Spacer(Modifier.height(8.dp))
                            ScrollWheel(actions.onWheelStep)
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ReadoutPill(state.ev, state.shutter, state.aperture, state.kelvin, state.tint,
                                    state.iso, state.mode, state.manualSupported, state.wbSupported,
                                    actions.onParam, actions.onModeChip, Modifier.weight(1f))
                                Spacer(Modifier.width(10.dp))
                                TimerControl(state.timerSec, expanded == "timer",
                                    onToggleExpand = { expanded = if (expanded == "timer") null else "timer"; interact() },
                                    onSelect = { actions.onTimerSelect(it); interact() },
                                    onInteract = interact)
                                ExposureDial(state.dialParam, state.dialValueLabel, state.dialAutoActive,
                                    expanded == "dial",
                                    onToggleExpand = { expanded = if (expanded == "dial") null else "dial"; interact() },
                                    onSelectParam = { actions.onDialParam(it); interact() },
                                    onStep = { actions.onDialStep(it); interact() },
                                    onAuto = { actions.onDialAuto(); interact() },
                                    onInteract = interact)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        UtilityRow(state, actions)
                    }
                    BottomRow(state.galleryBitmap, state.shotCount, state.lookName, state.capturing,
                        actions.onGallery, actions.onShutter, actions.onLook, actions.onLookLong)
                }
            }
        }
    }
}

@Composable
private fun FilterStrip(state: CameraUiState, actions: CameraActions) {
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.looks, key = { it.first }) { (id, name) ->
            TactileSurface(Modifier.size(width = 76.dp, height = 64.dp), RoundedCornerShape(CamTokens.Corner),
                selected = id == state.lookId, onClick = { actions.onPickLook(id) },
                onLongClick = actions.onEditLook, contentDescription = name) {
                Text(name, Modifier.padding(8.dp), color = if (id == state.lookId) CamTokens.Accent else CamTokens.Ink,
                    fontSize = 10.sp, maxLines = 3)
            }
        }
    }
}

@Composable
private fun UtilityRow(state: CameraUiState, actions: CameraActions) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TactileIconButton(CamIcons.Gear, "Settings", actions.onSettings, width = 48.dp, height = 48.dp, circle = true)
        TactileIconButton(CamIcons.Centre, "Centre focus", actions.onCentre, width = 48.dp, height = 48.dp, circle = true)
        TactileSurface(Modifier.size(width = 48.dp, height = 48.dp), RoundedCornerShape(CamTokens.Corner),
            onClick = actions.onCustom, onLongClick = actions.onCustomLong, contentDescription = "Custom settings") {
            Text(state.customLabel, color = CamTokens.Ink, fontSize = 11.sp)
        }
        if (state.histOn) {
            Canvas(Modifier.weight(1f).height(26.dp)) {
                if (state.histogram.size > 1) {
                    val path = Path()
                    state.histogram.forEachIndexed { i, v ->
                        val x = size.width * i / (state.histogram.size - 1)
                        val y = size.height * (1f - v.coerceIn(0f, 1f))
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, Color(0xB3FFFFFF), style = Stroke(1.4.dp.toPx()))
                    drawLine(Color(0x40FFFFFF), Offset(0f, size.height - 1f), Offset(size.width, size.height - 1f), 1.dp.toPx())
                }
            }
        } else Spacer(Modifier.weight(1f))
        TactileChip(state.aspectLabel, actions.onAspect)
        TactileIconButton(CamIcons.EyeOff, "Clean view", actions.onClean, width = 48.dp, height = 48.dp,
            circle = true, active = state.clean)
    }
}

@Preview(name = "CameraControls", showBackground = true, backgroundColor = 0xFF0B0B0B, widthDp = 393, heightDp = 873)
@Composable
private fun ControlsPreview() {
    val noop: () -> Unit = {}
    CameraControls(
        CameraUiState(flashMode = 2, formatLabel = "RAW · 12.6MP · 4:3", rawOn = true,
            zoomStops = listOf(0.6f, 1f, 2f, 5f), ev = "+1.0 EV", shutter = "1/250", aperture = "f/2.8",
            kelvin = "5600K", tint = "+0.1 Tint", iso = "400", lookName = "Portra 400"),
        CameraActions(noop, noop, noop, noop, noop, noop, noop, {}, {}, {}, noop, {}, noop, noop,
            noop, {}, {}, {}, {}, {}, {}, noop, noop, noop, noop, {}, noop, noop, noop, noop, noop, noop)
    )
}
