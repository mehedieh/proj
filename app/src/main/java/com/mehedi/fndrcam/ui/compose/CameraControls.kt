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
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.ViewModel
import com.mehedi.fndrcam.PreviewFrame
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
    val galleryBitmap: Bitmap? = null, val shotCount: Int = 0, val capturing: Boolean = false,
    // CKMRA pro: action plate, NT/NO/FM/MO mode, profile, video + monitors
    val plateLabel: String = "PRO", val modeCode: String = "NT", val profileName: String = "",
    val recording: Boolean = false, val recLabel: String = "", val audioDb: Float = -60f,
    val waveform: List<Float> = emptyList(), val clipLabel: String = "",
    // Reference blueprint fields (real values only)
    val lookCode: String = "NTRL", val lookIntensity: Int = 100,
    val profileCode: String = "SK", val exposurePriority: String = "A",
    val focusLabel: String = "AF", val photoFormat: String = "JPG"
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
    val onHist: () -> Unit = {},
    val onPlate: () -> Unit = {}, val onPlateSelect: (String) -> Unit = {}, val onModeCode: (String) -> Unit = {},
    val onProfile: () -> Unit = {},
    val onExposurePriority: (String) -> Unit = {}, val onFocusToggle: () -> Unit = {},
    val onPhotoFormat: () -> Unit = {}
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
        BoxWithConstraints(modifier.fillMaxSize()) {
            // Full screen: preview runs behind top pills and deck.
            // Controls keep clear of notch/status (top) and gesture bar
            // (bottom); bars are hidden, so these are usually cutout /
            // gesture insets only.
            val density = LocalDensity.current
            val layoutDirection = LocalLayoutDirection.current
            val topInset = with(density) {
                maxOf(WindowInsets.statusBars.getTop(density),
                    WindowInsets.displayCutout.getTop(density)).toDp()
            }
            val bottomInset = with(density) {
                WindowInsets.navigationBars.getBottom(density).toDp()
            }
            // Side safe insets: in immersive full screen the window extends
            // under the display cutout / curved edges, so the top bar must
            // add the cutout/system-bar side insets to its own 16dp margin
            // or the gear/expand circles are cut at the screen edge.
            val leftInset = with(density) {
                maxOf(WindowInsets.displayCutout.getLeft(density, layoutDirection),
                    WindowInsets.systemBars.getLeft(density, layoutDirection)).toDp()
            }
            val rightInset = with(density) {
                maxOf(WindowInsets.displayCutout.getRight(density, layoutDirection),
                    WindowInsets.systemBars.getRight(density, layoutDirection)).toDp()
            }
            // Deck height on every plate/mode: at least the exact content
            // height (PreviewFrame.DECK_CONTENT_DP) plus the gesture inset,
            // so the SS/EV pills at the deck's top edge can never be
            // squeezed or clipped. The deck is anchored to the bottom of
            // the screen (not laid out in a Column under the top bar), so
            // top inset + top bar can never steal height from it either;
            // if content is taller (slider panel) the deck grows upward.
            val deckHeight = PreviewFrame.deckHeightDp(maxHeight.value).dp + bottomInset
            // Actual measured deck height: the focal strip and overlays sit
            // above THIS, so they are fully clear of the deck at any
            // aspect ratio, inset, or deck content height.
            var measuredDeckHeight by remember { mutableStateOf<Dp?>(null) }
            val effectiveDeckHeight = measuredDeckHeight ?: deckHeight
            Box(Modifier.fillMaxSize()) {
              Column(Modifier.align(Alignment.TopCenter).fillMaxWidth()
                    .padding(start = leftInset, end = rightInset)) {
                // At least 4dp so the pills' 8dp shadow is never clipped
                // by the top edge when the hidden bars report no inset.
                Spacer(Modifier.height(maxOf(topInset, 4.dp)))
                AnimatedVisibility(!state.clean, enter = fadeIn(), exit = fadeOut()) {
                    CameraTopBar(
                        flashMode = state.flashMode, flashEnabled = state.flashEnabled,
                        formatLabel = state.formatLabel, aspectLabel = state.aspectLabel,
                        rawOn = state.rawOn, rawEnabled = state.rawEnabled,
                        onSettings = { showQuick = !showQuick; expanded = null },
                        onSettingsLong = actions.onSettings,
                        onFlashMode = actions.onFlashMode,
                        onFormat = actions.onFormat, onAspect = actions.onAspect,
                        onRaw = actions.onRaw, onClean = actions.onClean,
                        lookCode = state.lookCode, photoFormat = state.photoFormat,
                        onPhotoFormat = actions.onPhotoFormat,
                        focusLabel = state.focusLabel,
                        onModeChip = actions.onModeChip,
                        onFocusToggle = actions.onFocusToggle
                    )
                }
              }
                // Kept matte deck (reference UI) on every plate/mode. Pro
                // features (plates/profiles/modes) live in quick settings;
                // the deck look never changes.
                // Original solid matte deck, unchanged; anchored to the
                // bottom edge in full screen, content padded clear of the
                // gesture bar by bottomInset. heightIn(min = ...) instead
                // of a fixed height: the deck wraps its content and grows
                // upward when taller (slider panel), so no row — SS/EV
                // pills included — is ever clipped at the deck edge.
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .heightIn(min = deckHeight)
                    .onSizeChanged {
                        measuredDeckHeight = with(density) { it.height.toDp() }
                    }
                    .background(Color(0xFF060606))
                    .padding(start = 16.dp + leftInset, end = 16.dp + rightInset)
                    .padding(bottom = bottomInset)) {
                    if (!state.clean) {
                        Spacer(Modifier.height(10.dp))
                        if (state.slider != null) {
                            SliderPanel(state.slider, actions.onSliderFraction,
                                actions.onSliderReset, actions.onSliderDone,
                                Modifier.fillMaxWidth())
                            Spacer(Modifier.height(6.dp))
                            ScrollWheel(actions.onWheelStep)
                        } else {
                            SsEvPills(state.shutter,
                                state.ev, state.aperture, state.manualSupported,
                                actions.onParam)
                        }
                        Spacer(Modifier.height(10.dp))
                        // FVL circle + WB AUTO pill | SS EV ISO readout
                        Row(Modifier.fillMaxWidth().height(50.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            // Reference oval triple-circles button (film looks)
                            MatteSurface(Modifier.size(width = 62.dp, height = 50.dp),
                                RoundedCornerShape(999.dp),
                                onClick = actions.onLook, onLongClick = actions.onLookLong,
                                contentDescription = "Film looks ${state.lookName}") {
                                Icon(CamIcons.TripleCircles, null, Modifier.size(24.dp),
                                    tint = CamTokens.Ink)
                            }
                            Spacer(Modifier.width(10.dp))
                            MatteSurface(Modifier.height(50.dp), RoundedCornerShape(999.dp),
                                enabled = state.wbSupported,
                                onClick = { actions.onParam(ReadoutParam.KELVIN) },
                                contentDescription = "White balance ${state.kelvin}") {
                                Row(Modifier.padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("WB", color = CamTokens.Muted, fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                                    Text(if (state.kelvin == "AUTO") "AUTO" else state.kelvin,
                                        color = CamTokens.Ink, fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp,
                                        maxLines = 1)
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            ReadoutTriplet(state, actions, Modifier.weight(1f), compact = true)
                        }
                        Spacer(Modifier.height(12.dp))
                        // FVL + timer | white shutter (red centre recording) | flip
                        Box(Modifier.fillMaxWidth().height(78.dp)) {
                            Row(Modifier.align(Alignment.CenterStart),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                MatteSurface(Modifier.size(50.dp), CircleShape,
                                    onClick = actions.onLook, onLongClick = actions.onLookLong,
                                    contentDescription = "Film looks ${state.lookName}") {
                                    Text("FVL", color = CamTokens.Ink, fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                                }
                                // Self-timer: stopwatch icon + label/state,
                                // tap cycles OFF -> 3s -> 5s -> 10s.
                                MatteIconButton(CamIcons.Timer,
                                    if (state.timerSec > 0)
                                        "Self timer ${state.timerSec} seconds, tap to change"
                                    else "Self timer off, tap to set",
                                    actions.onTimer,
                                    width = 50.dp, height = 50.dp,
                                    active = state.timerSec > 0,
                                    label = if (state.timerSec > 0) "${state.timerSec}s"
                                            else "TIMER")
                            }
                            RefShutter(state.capturing, state.recording, 74.dp,
                                actions.onShutter,
                                actions.onTimer,
                                Modifier.align(Alignment.Center))
                            // Switch camera: camera + swap arrows + FLIP label.
                            MatteIconButton(CamIcons.Flip, "Switch camera", actions.onFlip,
                                modifier = Modifier.align(Alignment.CenterEnd),
                                width = 50.dp, height = 50.dp, enabled = state.flipEnabled,
                                label = "FLIP")
                        }
                        Spacer(Modifier.height(10.dp))
                        // Gallery pill | PHOTO/VIDEO switch | M AUTO pill
                        Row(Modifier.fillMaxWidth().height(50.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            GalleryThumb(state.galleryBitmap, state.shotCount,
                                actions.onGallery, width = 68.dp, height = 50.dp, pill = true)
                            Spacer(Modifier.weight(1f))
                            PhotoVideoSwitch(state.modeCode == "MO" || state.recording,
                                state.recording) { video ->
                                actions.onModeCode(if (video) "MO" else "NT")
                            }
                            Spacer(Modifier.weight(1f))
                            MatteSurface(Modifier.height(50.dp), RoundedCornerShape(999.dp),
                                onClick = {
                                    actions.onExposurePriority(
                                        listOf("A", "M", "S", "I").let {
                                            it[(it.indexOf(state.exposurePriority) + 1)
                                                .mod(it.size)] })
                                },
                                onLongClick = actions.onProfile,
                                contentDescription =
                                    "Exposure priority ${state.exposurePriority}, long press profiles") {
                                Row(Modifier.padding(horizontal = 16.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(state.exposurePriority, color = CamTokens.Muted,
                                        fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(if (state.exposurePriority == "A") "AUTO"
                                         else state.modeCode,
                                        color = CamTokens.Ink, fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                                }
                            }
                        }
                        // Bottom pad matching the 10dp top pad, so the
                        // last row is never flush with / clipped by the
                        // deck's bottom edge (part of DECK_CONTENT_DP);
                        // the gesture inset is added below this.
                        Spacer(Modifier.height(10.dp))
                    }
                }
            }
            // Focal pill inside the preview bottom, centred, fully clear
            // above the actual (measured) deck top edge — never cropped
            // by the deck at any aspect ratio or gesture inset.
            if (!state.clean) {
                // 20dp clear gap above the deck (was 14dp): the deck pills'
                // 8dp shadow plus the strip itself need the room, otherwise
                // the strip's bottom edge merges into / is cut by the deck.
                // Horizontal padding keeps the strip off the screen edges.
                Box(Modifier.align(Alignment.BottomCenter)
                    .padding(start = 16.dp + leftInset, end = 16.dp + rightInset,
                        bottom = effectiveDeckHeight + 20.dp)) {
                    FocalStrip(state.zoomStops, state.zoomCur, actions.onZoomStop,
                        actions.onZoomSwipe)
                }
                if (state.recording) {
                    Row(Modifier.align(Alignment.TopCenter)
                        .padding(top = 72.dp + topInset)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xE6111111))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.size(9.dp).background(RefRed, CircleShape))
                        Text("REC " + state.recLabel, color = CamTokens.Ink,
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(String.format(java.util.Locale.US, "%.0f dB", state.audioDb),
                            color = CamTokens.Muted, fontSize = 11.sp)
                    }
                }
            }
            // Taller-plate content overlays ABOVE the fixed deck (matte panel),
            // never shrinking the preview: waveform (ADV), recipe strip, REC.
            if (!state.clean && (state.showLooks || state.recording ||
                    (state.plateLabel == "ADV" && state.waveform.isNotEmpty()))) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(start = 14.dp + leftInset, end = 14.dp + rightInset).padding(bottom = effectiveDeckHeight + 8.dp)
                    .matteDeck().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.recording) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(10.dp).background(Color(0xFFE5482E), CircleShape))
                            Text("REC " + state.recLabel, color = CamTokens.Ink,
                                fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(String.format(java.util.Locale.US, "%.0f dB", state.audioDb),
                                color = CamTokens.Muted, fontSize = 11.sp)
                            if (state.clipLabel.isNotEmpty())
                                Text(state.clipLabel, color = CamTokens.Muted, fontSize = 10.sp)
                        }
                    }
                    if (state.plateLabel == "ADV" && state.waveform.isNotEmpty())
                        WaveformStrip(state.waveform)
                    if (state.showLooks) FilterStrip(state, actions)
                }
            }
            // Quick settings popover under the settings circle.
            AnimatedVisibility(
                showQuick && !state.clean, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopStart)
                    .padding(start = 14.dp + leftInset, top = 72.dp + maxOf(topInset, 4.dp)).zIndex(40f)
            ) {
                QuickSettingsPanel(state, actions, onAllSettings = { showQuick = false; actions.onSettings() })
            }
            // Clean view keeps one way back: the expand circle.
            if (state.clean) {
                MatteIconButton(
                    CamIcons.Expand, "Exit clean view", actions.onClean,
                    modifier = Modifier.align(Alignment.TopEnd)
                        .padding(end = 14.dp + rightInset, top = 14.dp + maxOf(topInset, 4.dp)).zIndex(40f),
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

/** Clear PHOTO/VIDEO switch: mini icon + name, selected tonal graphite.
 *  VIDEO wires to MO mode (record shutter, REC, waveform/audio); PHOTO
 *  returns to NT stills. Disabled while recording so a take is not cut. */
@Composable
private fun PhotoVideoSwitch(video: Boolean, recording: Boolean, onSelect: (Boolean) -> Unit) {
    MatteSurface(Modifier.height(50.dp), RoundedCornerShape(999.dp), recessed = true,
        contentDescription = if (video) "Video mode" else "Photo mode") {
        Row(Modifier.padding(2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically) {
            listOf(false to "PHOTO", true to "VIDEO").forEach { (isVideo, label) ->
                val sel = video == isVideo
                Row(Modifier.height(46.dp).clip(RoundedCornerShape(999.dp))
                    .background(if (sel) androidx.compose.ui.graphics.Brush.verticalGradient(listOf(CamTokens.SelectedTop, CamTokens.SelectedBottom)) else androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent)))
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null, enabled = !recording) { onSelect(isVideo) }
                    .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(if (isVideo) CamIcons.Video else CamIcons.CameraSmall, null,
                        Modifier.size(13.dp),
                        tint = if (sel) CamTokens.Ink else CamTokens.Muted)
                    Text(label, color = if (sel) CamTokens.Ink else CamTokens.Muted,
                        fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.8.sp, maxLines = 1)
                }
            }
        }
    }
}

/** RAW/Grid/Histogram/Clean monochromatic switches (settings tap); full settings one more tap. */
@Composable
private fun QuickSettingsPanel(state: CameraUiState, actions: CameraActions, onAllSettings: () -> Unit) {
    MatteSurface(Modifier.width(292.dp), RoundedCornerShape(CamTokens.PanelCorner)) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            Text("QUICK SETTINGS", color = CamTokens.Ink, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 1.6.sp)
            Spacer(Modifier.height(6.dp))
            QuickSwitchRow("RAW", state.rawOn, state.rawEnabled) { if (it != state.rawOn) actions.onRaw() }
            QuickSwitchRow("Grid", state.gridOn, true) { actions.onGridSwitch(it) }
            QuickSwitchRow("Histogram", state.histOn, true) { if (it != state.histOn) actions.onHist() }
            QuickSwitchRow("Clean view", state.clean, true, last = true) { if (it != state.clean) actions.onClean() }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("PRO", "MIN", "ADV").forEach { label ->
                    MatteChip(label, { actions.onPlateSelect(label) },
                        active = state.plateLabel == label, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("NT", "NO", "FM", "MO").forEach { code ->
                    MatteChip(code, { actions.onModeCode(code) },
                        active = state.modeCode == code, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MatteChip(state.customLabel, actions.onCustom, modifier = Modifier.weight(1f),
                    onLongClick = actions.onCustomLong)
                MatteChip("CENTRE", actions.onCentre, modifier = Modifier.weight(1f))
                MatteChip("PROFILE", actions.onProfile, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            // Position swap only: the existing top-bar format info
            // ("12.6MP | 4:3 | JPG"), unchanged, now sits in this row.
            val mpLabel = state.formatLabel.substringBefore("·").trim()
                .ifEmpty { state.formatLabel }.replace(" MP", "MP")
            val fileLabel = if (state.rawOn) "RAW+" + state.photoFormat else state.photoFormat
            Row(Modifier.fillMaxWidth().height(48.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically) {
                StatusSegment(mpLabel, "Resolution $mpLabel", actions.onFormat)
                StatusDivider()
                StatusSegment(state.aspectLabel, "Aspect ratio ${state.aspectLabel}", actions.onAspect)
                StatusDivider()
                StatusSegment(fileLabel, "Format $fileLabel", actions.onPhotoFormat)
            }
            Spacer(Modifier.height(8.dp))
            Text("All settings  ›", color = CamTokens.Ink, fontSize = 13.sp,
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
    // Reference leather pill row: label left, premium switch right, soft shadow
    MatteSurface(Modifier.fillMaxWidth().height(52.dp), RoundedCornerShape(999.dp),
        contentDescription = label) {
        Row(Modifier.fillMaxSize().padding(start = 18.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = CamTokens.Ink, fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            SkeuoSwitch(checked, onCheckedChange, enabled = enabled, compact = true, contentDescription = label)
        }
    }
    if (!last) Spacer(Modifier.height(8.dp))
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
            width = 48.dp, height = 48.dp, label = "FOCUS"
        )
        MatteChip(
            state.customLabel, actions.onCustom, icon = CamIcons.Layers,
            active = state.customLabel == "C2", onLongClick = actions.onCustomLong
        )
        MatteIconButton(
            CamIcons.Grid, "Grid", actions.onGrid,
            width = 48.dp, height = 48.dp, active = state.gridOn, label = "GRID"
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

/** Premium mini icon + name pill (thin icon, Inter semibold label). */
@Composable
private fun IconLabelPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
    active: Boolean, orangeActive: Boolean = false, description: String,
    onClick: () -> Unit
) {
    MatteSurface(Modifier.height(36.dp), RoundedCornerShape(CamTokens.PillCorner),
        selected = active, onClick = onClick, contentDescription = description) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(14.dp),
                tint = when {
                    active && orangeActive -> Color(0xFFF06428)
                    active -> CamTokens.Ink
                    else -> CamTokens.Muted
                })
            Text(label, color = when {
                    active && orangeActive -> Color(0xFFF06428)
                    active -> CamTokens.Ink
                    else -> CamTokens.Muted
                }, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp, maxLines = 1)
        }
    }
}

/** NT/NO/FM/MO modes + PRO/MIN/ADV plates: mini icon + name each, orange mode active. */
@Composable
private fun ProModeRow(state: CameraUiState, actions: CameraActions) {
    Row(verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(
            "NT" to CamIcons.Natural, "NO" to CamIcons.Normal,
            "FM" to CamIcons.Film, "MO" to CamIcons.Video
        ).forEach { (code, icon) ->
            IconLabelPill(icon, code, state.modeCode == code, orangeActive = true,
                "Mode $code") { actions.onModeCode(code) }
        }
        Spacer(Modifier.weight(1f))
        if (state.profileName.isNotEmpty()) {
            MatteIconButton(CamIcons.Layers, "Profile ${state.profileName}", actions.onProfile,
                width = 36.dp, height = 36.dp, active = true)
        }
        listOf(
            "PRO" to CamIcons.Sliders, "MIN" to CamIcons.Minimal, "ADV" to CamIcons.Gauge
        ).forEach { (label, icon) ->
            IconLabelPill(icon, label, state.plateLabel == label,
                description = "Action plate $label") { actions.onPlateSelect(label) }
        }
    }
}

@Composable
private fun WaveformStrip(wave: List<Float>) {
    MatteSurface(Modifier.fillMaxWidth().height(44.dp), RoundedCornerShape(CamTokens.Corner),
        contentDescription = "Waveform monitor") {
        Canvas(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 5.dp)) {
            val step = size.width / wave.size.coerceAtLeast(1)
            wave.forEachIndexed { i, v ->
                val x = i * step + step / 2
                drawLine(Color.White.copy(alpha = 0.75f),
                    Offset(x, size.height), Offset(x, size.height * (1f - v.coerceIn(0f, 1f))),
                    strokeWidth = step * 0.55f)
            }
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
