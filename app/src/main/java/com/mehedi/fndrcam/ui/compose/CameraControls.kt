package com.mehedi.fndrcam.ui.compose

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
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
    val focusLabel: String = "AF", val photoFormat: String = "JPG",
    // Spec main screen: battery strip, parameter tabs/strip, tool rail, look picker, utilities
    val batteryLabel: String = "",
    val selectedParam: SpecParam? = null,
    val paramEnabled: Map<SpecParam, Boolean> = emptyMap(),
    val paramReasons: Map<SpecParam, String> = emptyMap(),
    val levelOn: Boolean = true, val gridLabel: String = "OFF",
    val flashLabel: String = "OFF", val timerLabel: String = "OFF",
    val lookCards: List<LookCard> = emptyList(), val bakedIn: Boolean = true,
    val utilities: UtilitiesState = UtilitiesState(),
    val profileCards: List<ProfileCard> = emptyList()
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
    val onActivateProfile: (String) -> Unit = {}, val onNewProfile: () -> Unit = {},
    val onExposurePriority: (String) -> Unit = {}, val onFocusToggle: () -> Unit = {},
    val onPhotoFormat: () -> Unit = {},
    val onSpecParam: (SpecParam) -> Unit = {}, val onParamDisabled: (SpecParam) -> Unit = {},
    val onLevel: () -> Unit = {},
    val onBakedChange: (Boolean) -> Unit = {}, val onIntensity: (Int) -> Unit = {},
    val onToggleFav: (String) -> Unit = {}, val onImportLook: () -> Unit = {},
    val onUtilitiesFlash: (FlashSetting) -> Unit = {},
    val onUtilitiesTimer: (TimerSetting) -> Unit = {},
    val onUtilitiesProcessing: (ProcessingMode) -> Unit = {},
    val onUtilitiesDre: (DreLevel) -> Unit = {},
    val onUtilitiesDisabled: (String) -> Unit = {}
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
        var showProfile by remember { mutableStateOf(false) }
        var showUtilities by remember { mutableStateOf(false) }
        var railExpanded by remember { mutableStateOf(true) }
        var interactionTick by remember { mutableIntStateOf(0) }
        val interact: () -> Unit = { interactionTick++ }
        LaunchedEffect(expanded, interactionTick) {
            if (expanded != null) { delay(2000); expanded = null }
        }
        BoxWithConstraints(modifier.fillMaxSize()) {
            // Fixed deck height on every plate/mode: preview frame never moves.
            val deckHeight = PreviewFrame.deckHeightDp(maxHeight.value).dp
            // Param tabs (+ open strip) sit flush on the deck; focal pills and
            // zoom/mode/focus keys stack above them with even spacing.
            val paramVisible = !state.clean && !state.showLooks && !showUtilities && !showProfile
            val paramHeight = when {
                !paramVisible -> 0.dp
                state.selectedParam != null && state.slider != null -> 104.dp
                else -> 48.dp
            }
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
                        onRaw = actions.onRaw, onClean = actions.onClean,
                        lookCode = state.lookCode, photoFormat = state.photoFormat,
                        onPhotoFormat = actions.onPhotoFormat,
                        onLook = actions.onLook, batteryLabel = state.batteryLabel
                    )
                }
                Spacer(Modifier.weight(1f))
                // PRO deck (Mehedi v20 two rows, duplicate FVL keys both wired
                // to looks) on the reference Professional field: deep black
                // upper, lighter lower band. MIN/ADV swap in the Action
                // Plates on the flat #171717 base; preview frame never moves.
                Column(Modifier.fillMaxWidth().height(deckHeight)
                    .background(
                        if (state.plateLabel == "MIN" || state.plateLabel == "ADV")
                            CamTokens.Bg else CamTokens.PlateBlack
                    )
                    .padding(horizontal = 12.dp)) {
                    if (!state.clean) {
                        Spacer(Modifier.height(12.dp))
                        if (state.slider != null && state.selectedParam == null) {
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
                        Spacer(Modifier.height(12.dp))
                        when (state.plateLabel) {
                            "MIN" -> PlateBronze(
                                state = state, actions = actions,
                                onShutterLong = { expanded = "timer"; interact() })
                            "ADV" -> PlateTechnical(
                                state = state, actions = actions,
                                onShutterLong = { expanded = "timer"; interact() })
                            else -> {
                                // Reference upper row: FVL orange sweep ring,
                                // hairline divider, WB spectrum ring + value,
                                // plain SS/EV/ISO readout.
                                Row(Modifier.fillMaxWidth().height(52.dp),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    FvlRingKey(state, actions, 52.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Box(Modifier.width(1.dp).height(36.dp)
                                        .background(CamTokens.HairlineSoft))
                                    Spacer(Modifier.width(8.dp))
                                    MatteSurface(Modifier.height(52.dp),
                                        RoundedCornerShape(999.dp),
                                        enabled = state.wbSupported,
                                        onClick = { actions.onParam(ReadoutParam.KELVIN) },
                                        contentDescription =
                                            "White balance ${state.kelvin}") {
                                        Row(Modifier.padding(start = 8.dp, end = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement =
                                                Arrangement.spacedBy(6.dp)) {
                                            Box(Modifier.size(34.dp),
                                                contentAlignment = Alignment.Center) {
                                                Canvas(Modifier.fillMaxSize()) {
                                                    drawArc(
                                                        brush = Brush.sweepGradient(
                                                            listOf(
                                                                RefBlue, Color(0xFF37C978),
                                                                Color(0xFFF2C94C),
                                                                Color(0xFFEB5757),
                                                                Color(0xFF9B51E0), RefBlue
                                                            )
                                                        ),
                                                        startAngle = -90f, sweepAngle = 360f,
                                                        useCenter = false,
                                                        style = Stroke(
                                                            width = 2.dp.toPx(),
                                                            cap = StrokeCap.Round
                                                        )
                                                    )
                                                }
                                                Icon(CamIcons.Cloud, null,
                                                    Modifier.size(16.dp),
                                                    tint = CamTokens.Ink)
                                            }
                                            Column(
                                                verticalArrangement =
                                                    Arrangement.spacedBy(1.dp)
                                            ) {
                                                Text("WB", color = CamTokens.Muted,
                                                    style = CamType.Micro,
                                                    fontSize = 9.sp, lineHeight = 11.sp,
                                                    maxLines = 1)
                                                Text(if (state.kelvin == "AUTO") "AUTO"
                                                     else state.kelvin,
                                                    color = CamTokens.Ink,
                                                    style = CamType.ValueSmall.copy(
                                                        fontWeight = FontWeight.SemiBold
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    ReadoutTriplet(state, actions, Modifier.weight(1f),
                                        compact = true)
                                }
                                Spacer(Modifier.height(12.dp))
                                // Two rows on the lighter lower band:
                                // FVL+timer / gallery | shutter / PHOTO-VIDEO |
                                // flip / M-S-I (Mehedi v20).
                                Box(Modifier.fillMaxWidth().height(144.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Brush.verticalGradient(
                                        listOf(CamTokens.BandTop, CamTokens.BandBottom)
                                    ))
                                    .matteGrain(lightAlpha = 0.045f, darkAlpha = 0.065f)
                                    .border(0.8.dp, CamTokens.HairlineSoft,
                                        RoundedCornerShape(20.dp))
                                    .padding(horizontal = 8.dp, vertical = 6.dp)) {
                                    Column(Modifier.align(Alignment.CenterStart),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(horizontalArrangement =
                                                Arrangement.spacedBy(6.dp)) {
                                            FvlRingKey(state, actions, 48.dp)
                                            MatteIconButton(CamIcons.Timer,
                                                if (state.timerSec > 0)
                                                    "Timer ${state.timerSec} seconds"
                                                else "Timer",
                                                { expanded = "timer"; interact() },
                                                width = 52.dp, height = 52.dp,
                                                active = state.timerSec > 0)
                                        }
                                        GalleryThumb(state.galleryBitmap, state.shotCount,
                                            actions.onGallery, width = 106.dp,
                                            height = 52.dp, pill = true)
                                    }
                                    Column(Modifier.align(Alignment.Center),
                                        horizontalAlignment =
                                            Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        RefShutter(state.capturing, state.recording, 74.dp,
                                            actions.onShutter,
                                            { expanded = "timer"; interact() }, Modifier)
                                        PhotoVideoSwitch(
                                            state.modeCode == "MO" || state.recording,
                                            state.recording) { video ->
                                            actions.onModeCode(if (video) "MO" else "NT")
                                        }
                                    }
                                    Column(Modifier.align(Alignment.CenterEnd),
                                        horizontalAlignment = Alignment.End,
                                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MatteIconButton(CamIcons.Flip, "Switch camera",
                                            actions.onFlip, width = 52.dp, height = 52.dp,
                                            enabled = state.flipEnabled)
                                        MatteSurface(
                                            Modifier.height(52.dp),
                                            RoundedCornerShape(999.dp),
                                            onClick = {
                                                val modes = listOf("A", "M", "S", "I")
                                                actions.onExposurePriority(modes[
                                                    (modes.indexOf(state.exposurePriority) + 1)
                                                        .mod(modes.size)])
                                            },
                                            onLongClick = { showProfile = true },
                                            contentDescription = "Exposure priority " +
                                                "${state.exposurePriority}, " +
                                                "long press profiles",
                                            faceOverride = listOf(
                                                Color(0xFF111111), Color(0xFF0B0B0B)
                                            ),
                                            borderOverride = CamTokens.HairlineSoft,
                                            shadowDp = 1.dp) {
                                            Row(Modifier.padding(horizontal = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement =
                                                    Arrangement.spacedBy(2.dp)) {
                                                listOf("M", "S", "I").forEach { mode ->
                                                    val sel = mode == state.exposurePriority
                                                    Box(
                                                        Modifier.size(32.dp)
                                                            .clip(CircleShape)
                                                            .background(
                                                                if (sel) Brush.verticalGradient(
                                                                    listOf(
                                                                        CamTokens.SelectedPillTop,
                                                                        CamTokens.SelectedPill
                                                                    )
                                                                ) else Brush.verticalGradient(
                                                                    listOf(
                                                                        Color.Transparent,
                                                                        Color.Transparent
                                                                    )
                                                                )
                                                            )
                                                            .matteGrain(
                                                                lightAlpha = if (sel) 0.05f else 0f,
                                                                darkAlpha = if (sel) 0.07f else 0f
                                                            ),
                                                        contentAlignment = Alignment.Center
                                                    ) {
                                                        Text(mode, color =
                                                            if (sel) CamTokens.Ink
                                                            else CamTokens.Muted,
                                                            style = CamType.Code.copy(
                                                                fontSize = 14.sp,
                                                                lineHeight = 17.sp,
                                                                fontWeight = if (sel)
                                                                    FontWeight.SemiBold
                                                                    else FontWeight.Medium
                                                            ),
                                                            maxLines = 1)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // Reference focal strip over the preview bottom: 1x / priority /
            // mm stops / flip / AF, all wired, clear of the deck.
            if (!state.clean && expanded == null && !state.showLooks && !showProfile) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(bottom = deckHeight + paramHeight + 12.dp)) {
                    FocalStrip(
                        state.zoomStops, state.zoomCur, actions.onZoomStop,
                        actions.onZoomSwipe,
                        exposurePriority = state.exposurePriority,
                        focusLabel = state.focusLabel,
                        flipEnabled = state.flipEnabled,
                        onPriority = {
                            val modes = listOf("A", "M", "S", "I")
                            actions.onExposurePriority(modes[
                                (modes.indexOf(state.exposurePriority) + 1)
                                    .mod(modes.size)])
                        },
                        onFocus = actions.onFocusToggle,
                        onFlip = actions.onFlip
                    )
                }
            }
            if (!state.clean) {
                if (state.recording) {
                    Row(Modifier.align(Alignment.TopCenter)
                        .padding(top = 72.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF101010))
                        .border(0.7.dp, CamTokens.Hairline, RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(9.dp).background(RefRed, CircleShape))
                        Text("REC " + state.recLabel, color = CamTokens.Ink,
                            style = CamType.ValueSmall.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1)
                        Text(String.format(java.util.Locale.US, "%.0f dB", state.audioDb),
                            color = CamTokens.Muted, style = CamType.ValueSmall,
                            fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
                    }
                }
            }
            // Spec left tool rail: flash / timer / grid / level / histogram.
            if (!state.clean && !state.showLooks && !showUtilities) {
                ToolRail(
                    flashLabel = state.flashLabel, timerLabel = state.timerLabel,
                    gridLabel = state.gridLabel, levelOn = state.levelOn,
                    histOn = state.histOn, flashEnabled = state.flashEnabled,
                    expanded = railExpanded,
                    onToggleExpand = { railExpanded = !railExpanded },
                    onFlash = actions.onFlash, onTimer = actions.onTimer,
                    onGrid = actions.onGrid, onLevel = actions.onLevel,
                    onHist = actions.onHist,
                    modifier = Modifier.align(Alignment.CenterStart)
                        .padding(start = 10.dp).zIndex(25f)
                )
            }
            // Spec parameter tabs + selected-parameter strip above the plate.
            if (paramVisible) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = 8.dp).padding(bottom = deckHeight).zIndex(24f)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(CamTokens.BgSpec)
                    .border(0.7.dp, CamTokens.Hairline,
                        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))) {
                    val sel = state.selectedParam
                    val sl = state.slider
                    if (sel != null && sl != null) {
                        ParamStrip(sel, sl.valueLabel, sl.fraction,
                            autoActive = sl.valueLabel == "AUTO" || sl.valueLabel == "AF",
                            enabled = sl.enabled,
                            onFraction = actions.onSliderFraction,
                            onReset = actions.onSliderReset)
                    }
                    ParamTabs(sel, state.paramEnabled, state.paramReasons,
                        onSelect = actions.onSpecParam,
                        onDisabled = actions.onParamDisabled)
                }
            }
            if (state.showLooks && !state.clean) {
                LookPickerSheet(
                    looks = state.lookCards, selectedId = state.lookId,
                    bakedIn = state.bakedIn, onBakedChange = actions.onBakedChange,
                    intensity = state.lookIntensity, onIntensity = actions.onIntensity,
                    onPick = actions.onPickLook, onToggleFav = actions.onToggleFav,
                    onImport = actions.onImportLook, onClose = actions.onLook,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                        .padding(horizontal = 8.dp).padding(bottom = deckHeight + 8.dp)
                        .zIndex(36f)
                )
            }
            if (showUtilities && !state.clean) {
                UtilitiesSheet(state.utilities, UtilitiesActions(
                    onFlash = actions.onUtilitiesFlash,
                    onTimer = actions.onUtilitiesTimer,
                    onGrid = actions.onGrid, onLevel = actions.onLevel,
                    onExposure = actions.onHist, onFocus = actions.onFocusToggle,
                    onMonitors = actions.onHist,
                    onProcessing = actions.onUtilitiesProcessing,
                    onDre = actions.onUtilitiesDre,
                    onDisabled = actions.onUtilitiesDisabled,
                    onClose = { showUtilities = false }
                ), modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = 8.dp).padding(bottom = deckHeight + 8.dp)
                    .zIndex(36f))
            }
            if (showProfile && !state.clean) {
                ProfileSheet(state, actions, onClose = { showProfile = false },
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp).padding(bottom = deckHeight + 8.dp)
                        .zIndex(35f))
            }
            // Timer wheel / E-WB-AUTO dial expand above the deck (long-press
            // shutter opens timer; readout/MWB/A open the same parameters).
            if (expanded != null && !state.clean) {
                Row(Modifier.align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = deckHeight + 8.dp).zIndex(30f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom) {
                    TimerControl(state.timerSec, expanded == "timer",
                        onToggleExpand = {
                            expanded = if (expanded == "timer") null else "timer"; interact() },
                        onSelect = { actions.onTimerSelect(it); interact() },
                        onInteract = interact)
                    ExposureDial(state.dialParam, state.dialValueLabel, state.dialAutoActive,
                        expanded == "dial",
                        onToggleExpand = {
                            expanded = if (expanded == "dial") null else "dial"; interact() },
                        onSelectParam = { actions.onDialParam(it); interact() },
                        onStep = { actions.onDialStep(it); interact() },
                        onAuto = { actions.onDialAuto(); interact() },
                        onInteract = interact)
                }
            }
            // Taller-plate content overlays ABOVE the fixed deck (matte panel),
            // never shrinking the preview: waveform (ADV), recipe strip, REC.
            if (!state.clean && (state.recording ||
                    (state.plateLabel == "ADV" && state.waveform.isNotEmpty()))) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .padding(horizontal = 14.dp).padding(bottom = deckHeight + 8.dp)
                    .clip(RoundedCornerShape(18.dp)).matteDeck()
                    .border(0.7.dp, CamTokens.Hairline, RoundedCornerShape(18.dp))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.recording) {
                        Row(verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.size(10.dp).background(Color(0xFFE5482E), CircleShape))
                            Text("REC " + state.recLabel, color = CamTokens.Ink,
                                style = CamType.ValueSmall.copy(
                                    fontWeight = FontWeight.SemiBold
                                ), maxLines = 1)
                            Text(String.format(java.util.Locale.US, "%.0f dB", state.audioDb),
                                color = CamTokens.Muted, style = CamType.ValueSmall,
                                fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1)
                            if (state.clipLabel.isNotEmpty())
                                Text(state.clipLabel, color = CamTokens.Muted,
                                    style = CamType.Secondary, fontSize = 11.sp,
                                    lineHeight = 14.sp, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (state.plateLabel == "ADV" && state.waveform.isNotEmpty())
                        WaveformStrip(state.waveform)
                    
                }
            }
            // Quick settings popover under the settings circle.
            AnimatedVisibility(
                showQuick && !state.clean, enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopStart)
                    .padding(start = 14.dp, top = 72.dp).zIndex(40f)
            ) {
                QuickSettingsPanel(state, actions, onAllSettings = { showQuick = false; actions.onSettings() }, onUtilities = { showQuick = false; showUtilities = true })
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

/** FVL key: dark centre, orange sweep ring with the reference gap. */
@Composable
private fun FvlRingKey(state: CameraUiState, actions: CameraActions, size: androidx.compose.ui.unit.Dp) {
    RingCircle(
        "FVL", null,
        Brush.sweepGradient(
            listOf(
                Color(0xFF8A3B1A), RefOrange, Color(0xFFF5A623),
                RefOrange, Color(0xFF5C2A14)
            )
        ),
        size, "Film looks ${state.lookName}", actions.onLook, actions.onLookLong,
        arcStart = -100f, arcSweep = 300f
    )
}

/** FVL film circle: tap toggles the recipe strip, long-press opens the recipe editor. */
@Composable
private fun FilmCircle(lookName: String, onLook: () -> Unit, onLookLong: () -> Unit) {
    Column(
        Modifier.width(56.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        MatteSurface(
            Modifier.size(48.dp), CircleShape,
            onClick = onLook, onLongClick = onLookLong,
            contentDescription = "Film recipe $lookName"
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Icon(CamIcons.Film, null, Modifier.size(17.dp), tint = CamTokens.Icon)
                Text("FVL", color = CamTokens.Muted, style = CamType.Micro, maxLines = 1)
            }
        }
        Text(
            lookName, color = CamTokens.Muted, style = CamType.Secondary,
            fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** Clear PHOTO/VIDEO switch: mini icon + name, selected tonal graphite.
 *  VIDEO wires to MO mode (record shutter, REC, waveform/audio); PHOTO
 *  returns to NT stills. Disabled while recording so a take is not cut. */
@Composable
private fun PhotoVideoSwitch(video: Boolean, recording: Boolean, onSelect: (Boolean) -> Unit) {
    MatteSurface(Modifier.height(48.dp), RoundedCornerShape(999.dp), recessed = true,
        contentDescription = if (video) "Video mode" else "Photo mode",
        faceOverride = listOf(Color(0xFF0D0D0D), Color(0xFF090909)),
        borderOverride = CamTokens.HairlineSoft, shadowDp = 1.dp) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            listOf(false to "PHOTO", true to "VIDEO").forEach { (isVideo, label) ->
                val sel = video == isVideo
                Row(Modifier.height(40.dp).clip(RoundedCornerShape(999.dp))
                    .background(if (sel) androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF2E2E2E), Color(0xFF242424))) else androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent)))
                    .matteGrain(lightAlpha = if (sel) 0.05f else 0f, darkAlpha = if (sel) 0.07f else 0f)
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null, enabled = !recording) { onSelect(isVideo) }
                    .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(if (isVideo) CamIcons.Video else CamIcons.CameraSmall, null,
                        Modifier.size(14.dp),
                        tint = if (sel) CamTokens.Ink else CamTokens.Muted)
                    Text(label, color = if (sel) CamTokens.Ink else CamTokens.Muted,
                        style = CamType.LabelSmall, fontSize = 10.sp, lineHeight = 12.sp,
                        letterSpacing = 0.4.sp, maxLines = 1)
                }
            }
        }
    }
}

/** RAW/Grid/Histogram/Clean monochromatic switches (settings tap); full settings one more tap. */
@Composable
private fun QuickSettingsPanel(state: CameraUiState, actions: CameraActions, onAllSettings: () -> Unit, onUtilities: () -> Unit = {}) {
    MatteSurface(Modifier.width(300.dp), RoundedCornerShape(22.dp), shadowDp = 4.dp) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Text("QUICK SETTINGS", color = CamTokens.Ink, style = CamType.Caption,
                fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 1.1.sp, maxLines = 1)
            Spacer(Modifier.height(8.dp))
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
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MatteChip("FLASH", { actions.onFlashMode((state.flashMode + 1) % 4) },
                    icon = CamIcons.Flash, active = state.flashMode > 0,
                    modifier = Modifier.weight(1f))
                MatteChip("AE/AF LOCK", actions.onModeChip, icon = CamIcons.Lock,
                    modifier = Modifier.weight(1f))
                MatteChip(state.focusLabel, actions.onFocusToggle,
                    active = state.focusLabel == "MF", modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(6.dp))
            MatteChip("CAPTURE UTILITIES", onUtilities, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text("All settings  ›", color = CamTokens.Ink, style = CamType.Label,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onClick = onAllSettings).padding(vertical = 8.dp))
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
        Row(Modifier.fillMaxSize().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = CamTokens.Ink, style = CamType.Label,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f))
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
                RoundedCornerShape(16.dp),
                selected = active, onClick = { actions.onPickLook(id) },
                onLongClick = actions.onEditLook, contentDescription = name
            ) {
                Column(Modifier.padding(12.dp)) {
                    if (active) {
                        Box(
                            Modifier.size(4.dp)
                                .background(RefOrange, RoundedCornerShape(CamTokens.PillCorner))
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(
                        name,
                        color = if (active) CamTokens.Ink else CamTokens.Muted,
                        style = CamType.Secondary.copy(
                            fontSize = 11.sp, lineHeight = 14.sp,
                            fontWeight = if (active) FontWeight.SemiBold
                                else FontWeight.Normal
                        ),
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
    MatteSurface(Modifier.height(40.dp), RoundedCornerShape(CamTokens.PillCorner),
        selected = active, onClick = onClick, contentDescription = description) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, Modifier.size(16.dp),
                tint = when {
                    active && orangeActive -> Color(0xFFF06428)
                    active -> CamTokens.Ink
                    else -> CamTokens.Muted
                })
            Text(label, color = when {
                    active && orangeActive -> Color(0xFFF06428)
                    active -> CamTokens.Ink
                    else -> CamTokens.Muted
                }, style = CamType.LabelSmall, fontSize = 11.sp, lineHeight = 14.sp,
                maxLines = 1)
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
