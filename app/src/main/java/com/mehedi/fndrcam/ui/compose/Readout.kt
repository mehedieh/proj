package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import java.util.Locale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

enum class ReadoutParam { EV, SHUTTER, KELVIN, TINT, ISO, FOCUS }

data class SliderUiState(
    val title: String, val valueLabel: String, val fraction: Float,
    val minLabel: String, val maxLabel: String, val enabled: Boolean = true,
    // Retained for call-site compatibility; the matte design has no coloured panel variant.
    val olive: Boolean = false
)

/**
 * SS and EV pill sliders, reference hierarchy with clear separation:
 * small uppercase label top-centre, large semibold tabular value below it,
 * tick scale as its own thin row UNDER the value (ticks never run through
 * glyphs), muted min/max labels in the bottom corners. Tapping opens the
 * full tick pill slider (SliderPanel) for drag/tap + AUTO reset.
 */
@Composable
fun SsEvPills(
    shutter: String, ev: String, aperture: String, manualSupported: Boolean,
    onParam: (ReadoutParam) -> Unit,
    modifier: Modifier = Modifier
) {
    val (ssMin, ssMax) = shutterScaleLabels(shutter)
    val evValue = ev.removeSuffix(" EV").trim()
    val (evMin, evMax) = evScaleLabels(evValue)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ParamPill(
            label = "SS", value = shutter, sublabel = aperture,
            minLabel = ssMin, maxLabel = ssMax,
            auto = shutter.equals("AUTO", ignoreCase = true),
            enabled = manualSupported, modifier = Modifier.weight(1f)
        ) { onParam(ReadoutParam.SHUTTER) }
        ParamPill(
            label = "EV", value = evValue, minLabel = evMin, maxLabel = evMax,
            auto = evValue.startsWith("0.0") || evValue.startsWith("+0.0") || evValue.startsWith("-0.0"),
            enabled = true, modifier = Modifier.weight(1f)
        ) { onParam(ReadoutParam.EV) }
    }
}

/** Two stops either side of the current speed, like the reference scale window. */
private fun shutterScaleLabels(shutter: String): Pair<String, String> {
    val s = shutter.trim()
    if (s.startsWith("1/")) {
        val d = s.removePrefix("1/").toDoubleOrNull() ?: return "" to ""
        fun fmt(denom: Double): String = when {
            denom >= 1.0 -> "1/" + denom.roundToInt()
            denom > 0.0 -> String.format(Locale.US, "%.1f\"", 1.0 / denom)
            else -> ""
        }
        return fmt(d * 4) to fmt(d / 4)
    }
    val secs = s.removeSuffix("\"").toDoubleOrNull()
    if (secs != null && secs > 0) {
        fun fmt(v: Double): String =
            if (v >= 1.0) String.format(Locale.US, "%.0f\"", v) else "1/" + (1.0 / v).roundToInt()
        return fmt(secs / 4) to fmt(secs * 4)
    }
    return "" to ""
}

private fun evScaleLabels(ev: String): Pair<String, String> {
    val v = ev.toDoubleOrNull() ?: return "-1.0" to "+1.0"
    return String.format(Locale.US, "%+.1f", v - 1.0) to String.format(Locale.US, "%+.1f", v + 1.0)
}

@Composable
private fun ParamPill(
    label: String, value: String, auto: Boolean, enabled: Boolean,
    minLabel: String, maxLabel: String, sublabel: String = "",
    modifier: Modifier = Modifier, onClick: () -> Unit
) {
    MatteSurface(
        modifier.height(66.dp), RoundedCornerShape(CamTokens.PillCorner),
        recessed = true, enabled = enabled, onClick = onClick,
        contentDescription = "$label $value"
    ) {
        Box(Modifier.fillMaxSize()) {
            if (auto) AutoTag(true, Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 16.dp))
            Column(
                Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    if (sublabel.isNotBlank()) "$label · $sublabel" else label,
                    color = CamTokens.Muted, fontSize = 8.5.sp, lineHeight = 10.sp,
                    fontWeight = FontWeight.Medium, letterSpacing = 1.4.sp, maxLines = 1
                )
                Text(
                    value, color = CamTokens.Ink, fontSize = 17.sp, lineHeight = 20.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    style = TextStyle(fontFamily = CamFontFamily, fontFeatureSettings = TABULAR)
                )
                Spacer(Modifier.height(3.dp))
                TickScale(Modifier.fillMaxWidth().height(8.dp))
                Row(Modifier.fillMaxWidth()) {
                    Text(minLabel, color = CamTokens.Faint, fontSize = 8.5.sp, lineHeight = 10.sp,
                        maxLines = 1, style = TextStyle(fontFamily = CamFontFamily, fontFeatureSettings = TABULAR))
                    Spacer(Modifier.weight(1f))
                    Text(maxLabel, color = CamTokens.Faint, fontSize = 8.5.sp, lineHeight = 10.sp,
                        maxLines = 1, style = TextStyle(fontFamily = CamFontFamily, fontFeatureSettings = TABULAR))
                }
            }
        }
    }
}

/**
 * Engraved tick row with a white centre notch. It lives in its own band
 * below the value text, so no tick can ever cross a glyph.
 */
@Composable
private fun TickScale(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val ticks = 25
        val inset = 2.dp.toPx()
        val w = size.width - inset * 2f
        for (i in 0 until ticks) {
            val x = inset + w * i / (ticks - 1)
            val centre = i == ticks / 2
            val major = i % 6 == 0 || centre
            val h = when {
                centre -> size.height
                major -> size.height * 0.78f
                else -> size.height * 0.48f
            }
            val y0 = (size.height - h) / 2f
            // engraved: dark cut under the lit tick
            drawLine(
                Color.Black.copy(alpha = 0.6f),
                Offset(x, y0 + 1.dp.toPx()), Offset(x, y0 + h + 1.dp.toPx()),
                strokeWidth = 1.4.dp.toPx()
            )
            drawLine(
                if (centre) Color.White else Color(0xFF4A4A4A),
                Offset(x, y0), Offset(x, y0 + h),
                strokeWidth = if (centre) 2.dp.toPx() else 1.4.dp.toPx()
            )
        }
    }
}

/**
 * Premium AUTO tag: small recessed graphite inset, thin border, inner top
 * shadow, tiny white status dot + letterspaced semibold text. Never a
 * floating white capsule. Inactive: muted text, no dot, no emphasis.
 */
@Composable
fun AutoTag(active: Boolean = true, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(CamTokens.PillCorner)
    Box(
        modifier
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    if (active) listOf(CamTokens.TagTop, CamTokens.TagBottom)
                    else listOf(Color(0xFF1C1C1C), Color(0xFF171717))
                )
            )
            .matteGrain(lightAlpha = 0.020f, darkAlpha = 0.028f)
            .matteInnerEdge(shape, recessed = true)
            .border(1.dp, if (active) CamTokens.TagBorder else CamTokens.BorderSubtle, shape)
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            if (active) {
                Box(Modifier.size(4.dp).clip(CircleShape).background(CamTokens.Ink))
            }
            Text(
                "AUTO",
                color = if (active) CamTokens.Ink else CamTokens.Faint,
                fontSize = 9.sp, lineHeight = 11.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp, maxLines = 1
            )
        }
    }
}

/**
 * Custom SS/EV-style tick pill slider: solid recessed pill track, white ticks
 * up to the value, muted ticks beyond, graphite thumb with a white centre marker.
 * Real drag and tap both set the fraction; haptic tick per step crossed.
 */
@Composable
fun TickPillSlider(
    fraction: Float, enabled: Boolean = true,
    onFraction: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    var lastStep by remember { mutableIntStateOf((fraction.coerceIn(0f, 1f) * 36).roundToInt()) }
    fun emit(f: Float) {
        val clamped = f.coerceIn(0f, 1f)
        val step = (clamped * 36).roundToInt()
        if (step != lastStep) {
            lastStep = step
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        onFraction(clamped)
    }
    Canvas(
        modifier.fillMaxWidth().height(56.dp)
            .semantics { contentDescription = "Slider, ${(fraction.coerceIn(0f, 1f) * 100).roundToInt()} percent" }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset -> emit(offset.x / size.width) }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures { change, _ ->
                    change.consume()
                    emit(change.position.x / size.width)
                }
            }
    ) {
        val radius = size.height / 2f
        // recessed pill well: dark at top, light catches the bottom lip
        drawRoundRect(
            Brush.verticalGradient(
                listOf(CamTokens.TrackTop, CamTokens.TrackBottom),
                startY = 0f, endY = size.height
            ),
            size = size, cornerRadius = CornerRadius(radius)
        )
        // inner top shadow of the well
        drawLine(
            Color.Black.copy(alpha = 0.55f),
            Offset(radius * 0.72f, 1.5.dp.toPx()),
            Offset(size.width - radius * 0.72f, 1.5.dp.toPx()),
            strokeWidth = 2.dp.toPx()
        )
        drawLine(
            Color.White.copy(alpha = 0.07f),
            Offset(radius * 0.72f, size.height - 1.5.dp.toPx()),
            Offset(size.width - radius * 0.72f, size.height - 1.5.dp.toPx()),
            strokeWidth = 1.5.dp.toPx()
        )
        drawRoundRect(
            CamTokens.Border, size = size, cornerRadius = CornerRadius(radius),
            style = Stroke(1.dp.toPx())
        )
        val inset = 18.dp.toPx()
        val trackW = size.width - inset * 2f
        val cy = size.height / 2f
        val ticks = 37
        for (i in 0 until ticks) {
            val x = inset + trackW * i / (ticks - 1)
            val on = i.toFloat() / (ticks - 1) <= fraction.coerceIn(0f, 1f)
            val h = if (i % 6 == 0) 16.dp.toPx() else 9.dp.toPx()
            // engraved tick: dark cut below, lit face above
            drawLine(
                Color.Black.copy(alpha = 0.65f),
                Offset(x, cy - h / 2f + 1.2.dp.toPx()), Offset(x, cy + h / 2f + 1.2.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )
            drawLine(
                if (on) Color.White else Color(0xFF454545),
                Offset(x, cy - h / 2f), Offset(x, cy + h / 2f),
                strokeWidth = 2.dp.toPx()
            )
        }
        // raised graphite thumb, thin border, white centre marker (never a white disc)
        val tx = inset + trackW * fraction.coerceIn(0f, 1f)
        val thumbR = 15.dp.toPx()
        drawCircle(Color.Black.copy(alpha = 0.45f), thumbR, Offset(tx, cy + 2.dp.toPx()))
        drawCircle(
            brush = Brush.verticalGradient(
                if (enabled) listOf(CamTokens.SelectedTop, CamTokens.SelectedBottom)
                else listOf(Color(0xFF242424), Color(0xFF1A1A1A)),
                startY = cy - thumbR, endY = cy + thumbR
            ),
            radius = thumbR, center = Offset(tx, cy)
        )
        drawCircle(
            CamTokens.SelectedBorder, thumbR, Offset(tx, cy),
            style = Stroke(1.dp.toPx())
        )
        drawLine(
            if (enabled) CamTokens.Ink else CamTokens.Faint,
            Offset(tx, cy - 8.dp.toPx()), Offset(tx, cy + 8.dp.toPx()),
            strokeWidth = 2.dp.toPx()
        )
    }
}

/** Open slider panel: title, large white value, AUTO reset, done, tick pill slider. */
@Composable
fun SliderPanel(
    state: SliderUiState,
    onFraction: (Float) -> Unit, onResetAuto: () -> Unit, onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    MatteSurface(modifier, RoundedCornerShape(CamTokens.PanelCorner)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(state.title.uppercase(), color = CamTokens.Muted, fontSize = 9.sp,
                        fontWeight = FontWeight.Medium, letterSpacing = 1.6.sp, maxLines = 1)
                    Text(state.valueLabel, color = CamTokens.Ink, fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold, maxLines = 1,
                        style = TextStyle(fontFamily = CamFontFamily, fontFeatureSettings = TABULAR))
                }
                MatteChip("AUTO", onResetAuto, active = state.valueLabel.equals("AUTO", ignoreCase = true))
                Spacer(Modifier.width(8.dp))
                MatteIconButton(CamIcons.Check, "Done", onDone, width = 48.dp, height = 48.dp, primary = true)
            }
            Spacer(Modifier.height(10.dp))
            TickPillSlider(state.fraction, state.enabled, onFraction)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                Text(state.minLabel, color = CamTokens.Muted, fontSize = 9.sp, maxLines = 1, style = TextStyle(fontFamily = CamFontFamily, fontFeatureSettings = TABULAR))
                Spacer(Modifier.weight(1f))
                Text(state.maxLabel, color = CamTokens.Muted, fontSize = 9.sp, maxLines = 1, style = TextStyle(fontFamily = CamFontFamily, fontFeatureSettings = TABULAR))
            }
        }
    }
}

/** WB AUTO pill: bulb, Kelvin value and tint; tapping opens the WB slider. */
@Composable
fun WbPill(
    kelvin: String, tint: String, wbSupported: Boolean,
    onParam: (ReadoutParam) -> Unit,
    modifier: Modifier = Modifier
) {
    val auto = kelvin.equals("AUTO", ignoreCase = true)
    MatteSurface(
        modifier.height(56.dp), RoundedCornerShape(CamTokens.PillCorner),
        enabled = wbSupported, onClick = { onParam(ReadoutParam.KELVIN) },
        contentDescription = "White balance $kelvin, $tint"
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(CamIcons.Bulb, null, Modifier.size(15.dp), tint = CamTokens.Icon)
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("WB", color = CamTokens.Muted, fontSize = 8.5.sp,
                        fontWeight = FontWeight.Medium, letterSpacing = 1.2.sp)
                    if (auto) AutoTag(true)
                }
                Text(
                    if (auto) tint else kelvin,
                    color = CamTokens.Ink, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1
                )
                if (!auto) Text(tint, color = CamTokens.Muted, fontSize = 9.sp, maxLines = 1)
            }
        }
    }
}

/** Right-side SS / EV / ISO readout; each row tappable. Aperture shows in the SS pill. */
@Composable
fun ExposureReadout(
    shutter: String, ev: String, iso: String, aperture: String,
    manualSupported: Boolean,
    onParam: (ReadoutParam) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        ReadoutRow("SS", shutter) { if (manualSupported) onParam(ReadoutParam.SHUTTER) }
        ReadoutRow("EV", ev) { onParam(ReadoutParam.EV) }
        ReadoutRow("ISO", iso) {
            if (manualSupported) onParam(ReadoutParam.ISO)
        }
    }
}

@Composable
private fun ReadoutRow(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 20.dp)
            .semantics { contentDescription = "$label $value" }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = CamTokens.Faint, fontSize = 8.5.sp,
            fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp, modifier = Modifier.width(23.dp))
        Text(value, color = CamTokens.Ink, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, textAlign = TextAlign.End, modifier = Modifier.weight(1f),
            style = TextStyle(fontFamily = CamFontFamily, fontFeatureSettings = TABULAR))
    }
}

@Preview(name = "MatteSsEvPills", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun SsEvPreview() = CkmraComposeTheme {
    Box(Modifier.matteDeck().padding(14.dp)) {
        SsEvPills("1/250", "+1.0 EV", "f/2.8", true, {})
    }
}

@Preview(name = "MatteSliderPanel", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun SliderPreview() = CkmraComposeTheme {
    Box(Modifier.matteDeck().padding(14.dp)) {
        SliderPanel(SliderUiState("Shutter", "1/250", 0.55f, "30\"", "1/8000"), {}, {}, {})
    }
}

@Preview(name = "MatteWbReadout", showBackground = true, backgroundColor = 0xFF060606, widthDp = 393)
@Composable
private fun WbReadoutPreview() = CkmraComposeTheme {
    Row(
        Modifier.matteDeck().padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        WbPill("AUTO", "+0.0 Tint", true, {}, Modifier.width(118.dp))
        ExposureReadout("1/250", "+1.0 EV", "400", "f/2.8", true, {}, Modifier.weight(1f))
    }
}
