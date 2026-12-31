package com.mehedi.fndrcam.ui.compose

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Strict reference Action Plates. PRO = wide black professional surface,
 * MIN = bronze physical-camera plate, ADV = low-profile technical outline
 * plate. Every visible control is wired to a real camera function; the
 * preview frame above the deck never changes between plates.
 */
val RefOrange = Color(0xFFF06428)
val RefRed = Color(0xFFE5482E)
val RefBlue = Color(0xFF4A7DFF)
val RefBronze = Color(0xFFB98A56)
val RefBronzeDark = Color(0xFF9A6F40)

@Composable
fun RefShutter(capturing: Boolean, recording: Boolean, size: Dp, onShutter: () -> Unit,
               onLong: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    MatteSurface(modifier.size(size), CircleShape, enabled = true,
        onClick = onShutter, onLongClick = onLong, contentDescription = "Shutter") {
        Box(Modifier.size(size - 18.dp).clip(CircleShape)
            .drawBehind {
                drawCircle(brush = Brush.radialGradient(
                    colors = if (capturing) listOf(Color(0xFFBDBDBD), Color(0xFF8A8A8A))
                    else listOf(CamTokens.ShutterHi, CamTokens.Shutter, CamTokens.ShutterLo),
                    center = Offset(this.size.width * 0.38f, this.size.height * 0.32f),
                    radius = this.size.width * 0.9f))
            }
            .border(3.dp, Color.Black, CircleShape),
            contentAlignment = Alignment.Center) {
            if (recording) Box(Modifier.size(size * 0.30f)
                .clip(RoundedCornerShape(5.dp)).background(RefRed))
        }
    }
}

@Composable
fun TickScale(modifier: Modifier = Modifier, redCentre: Boolean = true) {
    Canvas(modifier.height(12.dp)) {
        val n = 21
        for (i in 0 until n) {
            val x = size.width * i / (n - 1)
            val major = i % 5 == 0
            val centre = i == n / 2
            drawLine(
                when { centre && redCentre -> RefRed; major -> CamTokens.Muted; else -> CamTokens.Faint },
                Offset(x, if (major || centre) 0f else size.height * 0.35f),
                Offset(x, size.height), strokeWidth = if (centre) 2f else 1.2f)
        }
    }
}

@Composable
fun ReadoutTriplet(state: CameraUiState, actions: CameraActions, modifier: Modifier = Modifier,
                   compact: Boolean = false) {
    val ev = state.ev.removeSuffix(" EV").trim()
    // Reference: readout inside ONE leather pill, vertical dividers,
    // value over muted label, centred per cell.
    MatteSurface(modifier.height(if (compact) 48.dp else 52.dp),
        RoundedCornerShape(999.dp), contentDescription = "Exposure readout") {
        Row(Modifier.fillMaxSize().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            ReadoutCell(state.shutter, "SS", compact, Modifier.weight(1f)) { actions.onParam(ReadoutParam.SHUTTER) }
            Box(Modifier.width(1.dp).height(30.dp).background(CamTokens.Border))
            ReadoutCell(ev, "EV", compact, Modifier.weight(1f)) { actions.onParam(ReadoutParam.EV) }
            Box(Modifier.width(1.dp).height(30.dp).background(CamTokens.Border))
            ReadoutCell(state.iso, "ISO", compact, Modifier.weight(1f)) { actions.onParam(ReadoutParam.ISO) }
        }
    }
}

@Composable
private fun ReadoutCell(value: String, label: String, compact: Boolean,
                        modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(interactionSource = remember { MutableInteractionSource() },
        indication = null, onClick = onClick)
        .semantics { contentDescription = "$label $value" }
        .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = CamTokens.Ink, fontSize = if (compact) 14.5.sp else 16.sp,
            lineHeight = if (compact) 17.sp else 18.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1,
            style = androidx.compose.ui.text.TextStyle(fontFamily = CamFontFamily, fontFeatureSettings = TABULAR))
        Text(label, color = CamTokens.Muted, fontSize = 8.5.sp, lineHeight = 10.sp,
            fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp, maxLines = 1)
    }
}

@Composable
fun GalleryThumb(bitmap: Bitmap?, count: Int, onGallery: () -> Unit,
                 width: Dp = 52.dp, height: Dp = 52.dp, pill: Boolean = false) {
    val shape = RoundedCornerShape(16.dp) // reference rounded-rect thumb
    MatteSurface(Modifier.size(width, height), shape, onClick = onGallery,
        contentDescription = "Gallery, $count shots") {
        Box(Modifier.fillMaxSize().clip(shape).background(CamTokens.SurfacePressed),
            contentAlignment = Alignment.Center) {
            if (bitmap != null) Image(bitmap.asImageBitmap(), null,
                Modifier.fillMaxSize().clip(shape), contentScale = ContentScale.Crop)
            else Icon(CamIcons.Gallery, null, Modifier.size(18.dp), tint = CamTokens.Muted)
        }
    }
}

@Composable
fun CodeChip(code: String, onClick: () -> Unit, modifier: Modifier = Modifier,
             orange: Boolean = true, description: String = code) {
    MatteSurface(modifier.height(44.dp), RoundedCornerShape(12.dp), onClick = onClick,
        contentDescription = description) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(code, color = if (orange) RefOrange else CamTokens.Ink, fontSize = 17.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp, maxLines = 1)
            Icon(CamIcons.CameraSmall, null, Modifier.size(15.dp),
                tint = if (orange) RefOrange else CamTokens.Muted)
        }
    }
}

@Composable
fun RingCircle(label: String?, icon: ImageVector?, ring: Brush, size: Dp,
               description: String, onClick: () -> Unit, onLong: (() -> Unit)? = null,
               modifier: Modifier = Modifier) {
    MatteSurface(modifier.size(size), CircleShape, onClick = onClick, onLongClick = onLong,
        contentDescription = description) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                drawArc(brush = ring, startAngle = -80f, sweepAngle = 320f, useCenter = false,
                    style = Stroke(width = 2.2.dp.toPx()))
            }
            if (icon != null) Icon(icon, null, Modifier.size(size * 0.38f), tint = CamTokens.Ink)
            else if (label != null) Text(label, color = CamTokens.Ink, fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, maxLines = 1)
        }
    }
}

@Composable
fun SwapCircle(onPlate: () -> Unit, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    MatteIconButton(CamIcons.Swap, "Swap action plate", onPlate,
        modifier = modifier, width = size, height = size)
}

private fun nextMode(code: String): String =
    listOf("NT", "NO", "FM", "MO").let { it[(it.indexOf(code) + 1).mod(it.size)] }

/** Plate 1 — Professional: wide black surface, FVL/MWB rings, readout, inset band. */
@Composable
fun PlateProfessional(state: CameraUiState, actions: CameraActions, onShutterLong: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(178.dp)
        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 30.dp, bottomEnd = 30.dp))
        .background(Color(0xFF0A0A0A)).matteGrain()
        .border(1.dp, CamTokens.BorderSubtle,
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 30.dp, bottomEnd = 30.dp))) {
        // Top row
        Row(Modifier.align(Alignment.TopStart).fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            RingCircle("FVL", null,
                Brush.sweepGradient(listOf(RefOrange, Color(0xFF7A3A1E), RefOrange)),
                56.dp, "Film looks ${state.lookName}", actions.onLook, actions.onLookLong)
            Spacer(Modifier.width(14.dp))
            Box(Modifier.width(1.dp).height(40.dp).background(CamTokens.BorderSubtle))
            Spacer(Modifier.width(14.dp))
            RingCircle(null, CamIcons.Cloud,
                Brush.sweepGradient(listOf(RefBlue, Color(0xFF37C978), Color(0xFFF2C94C),
                    Color(0xFFEB5757), RefBlue)),
                56.dp, "White balance ${state.kelvin}",
                { actions.onParam(ReadoutParam.KELVIN) })
            Spacer(Modifier.weight(1f))
            Column(horizontalAlignment = Alignment.End) {
                TickScale(Modifier.width(86.dp))
                Spacer(Modifier.height(4.dp))
                ReadoutTriplet(state, actions)
            }
        }
        // Lower inset band
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(92.dp)
            .clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp,
                bottomStart = 30.dp, bottomEnd = 30.dp))
            .background(Color(0xFF141414)).matteGrain()) {
            Row(Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically) {
                GalleryThumb(state.galleryBitmap, state.shotCount, actions.onGallery)
                Spacer(Modifier.width(12.dp))
                CodeChip(state.profileCode.ifEmpty { "SK" }, actions.onProfile,
                    description = "Profile ${state.profileName}")
                Spacer(Modifier.weight(1f))
                // M S I exposure priority pill, selected in lighter circle
                MatteSurface(Modifier.height(48.dp), RoundedCornerShape(999.dp),
                    contentDescription = "Exposure priority") {
                    Row(Modifier.fillMaxSize().padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        listOf("M", "S", "I").forEach { p ->
                            val sel = state.exposurePriority == p
                            Box(Modifier.size(36.dp).clip(CircleShape)
                                .background(if (sel) CamTokens.Selected else Color.Transparent)
                                .clickable(interactionSource = remember { MutableInteractionSource() },
                                    indication = null) { actions.onExposurePriority(p) },
                                contentAlignment = Alignment.Center) {
                                Text(p, color = if (sel) CamTokens.Ink else CamTokens.Muted,
                                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                Spacer(Modifier.width(12.dp))
                SwapCircle(actions.onPlate)
            }
        }
        RefShutter(state.capturing, state.recording, 92.dp, actions.onShutter, onShutterLong,
            Modifier.align(Alignment.Center))
    }
}

/** Plate 2 — Minimal physical: bronze central area, corner circles, side readouts. */
@Composable
fun PlateBronze(state: CameraUiState, actions: CameraActions, onShutterLong: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(178.dp)
        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 30.dp, bottomEnd = 30.dp))
        .background(Color(0xFF0A0A0A)).matteGrain()
        .border(1.dp, CamTokens.BorderSubtle,
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 30.dp, bottomEnd = 30.dp))) {
        // Left rail: gallery pill + swap
        Column(Modifier.align(Alignment.CenterStart).padding(start = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            GalleryThumb(state.galleryBitmap, state.shotCount, actions.onGallery,
                width = 36.dp, height = 58.dp, pill = true)
            Icon(CamIcons.Swap, null, Modifier.size(18.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() },
                    indication = null, onClick = actions.onPlate)
                .semantics { contentDescription = "Swap action plate" },
                tint = CamTokens.Muted)
        }
        // Bronze central area
        Box(Modifier.align(Alignment.Center).fillMaxWidth(0.72f).height(150.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFFC79A63), RefBronze, RefBronzeDark)))
            .matteGrain(lightAlpha = 0.02f, darkAlpha = 0.03f)) {
            MatteIconButton(CamIcons.Cloud, "White balance ${state.kelvin}",
                { actions.onParam(ReadoutParam.KELVIN) },
                modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                width = 48.dp, height = 48.dp)
            // S: shutter priority / shutter speed
            MatteSurface(Modifier.align(Alignment.TopEnd).padding(12.dp).size(48.dp), CircleShape,
                onClick = { actions.onExposurePriority("S") },
                onLongClick = { actions.onParam(ReadoutParam.SHUTTER) },
                contentDescription = "Shutter priority, ${state.shutter}") {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                        drawArc(color = RefRed, startAngle = -60f, sweepAngle = 70f,
                            useCenter = false, style = Stroke(2.dp.toPx()))
                    }
                    Text("S", color = CamTokens.Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            RingCircle("FVL", null,
                Brush.sweepGradient(listOf(RefRed, Color(0xFF3A3A3A), RefRed)),
                48.dp, "Film looks ${state.lookName}", actions.onLook, actions.onLookLong,
                Modifier.align(Alignment.BottomStart).padding(12.dp))
            MatteIconButton(CamIcons.CameraSmall, "Mode ${state.modeCode}, tap for next",
                { actions.onModeCode(nextMode(state.modeCode)) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                width = 48.dp, height = 48.dp)
            TickScale(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp).width(64.dp))
            RefShutter(state.capturing, state.recording, 88.dp, actions.onShutter, onShutterLong,
                Modifier.align(Alignment.TopCenter).padding(top = 8.dp))
        }
        // Right rail readouts
        Column(Modifier.align(Alignment.CenterEnd).padding(end = 14.dp),
            horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ReadoutCell(state.ev.removeSuffix(" EV").trim(), "EV", true) {
                actions.onParam(ReadoutParam.EV) }
            ReadoutCell(state.shutter, "SS", true) { actions.onParam(ReadoutParam.SHUTTER) }
        }
    }
}

/** Plate 3 — Technical: low-profile black panel, thin coloured outline accents. */
@Composable
fun PlateTechnical(state: CameraUiState, actions: CameraActions, onShutterLong: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(178.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(140.dp)
            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp,
                bottomStart = 28.dp, bottomEnd = 28.dp))
            .background(Color(0xFF0A0A0A)).matteGrain()
            .border(1.dp, CamTokens.BorderSubtle,
                RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp,
                    bottomStart = 28.dp, bottomEnd = 28.dp))) {
            Column(Modifier.align(Alignment.CenterStart).padding(start = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                GalleryThumb(state.galleryBitmap, state.shotCount, actions.onGallery,
                    width = 34.dp, height = 52.dp, pill = true)
                Icon(CamIcons.Swap, null, Modifier.size(17.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = actions.onPlate)
                    .semantics { contentDescription = "Swap action plate" },
                    tint = CamTokens.Muted)
            }
            // AWB corner (blue outline accent)
            Box(Modifier.align(Alignment.TopStart).padding(start = 62.dp, top = 12.dp)
                .width(92.dp).height(44.dp)
                .border(1.dp, RefBlue.copy(alpha = 0.65f),
                    RoundedCornerShape(topStart = 14.dp, topEnd = 4.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() },
                    indication = null) { actions.onParam(ReadoutParam.KELVIN) }
                .semantics { contentDescription = "White balance ${state.kelvin}" }
                .padding(8.dp)) {
                Text(if (state.kelvin == "AUTO") "AWB" else state.kelvin,
                    color = CamTokens.Muted, fontSize = 10.sp, fontWeight = FontWeight.Medium,
                    letterSpacing = 0.8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // FVL corner (orange outline accent)
            Box(Modifier.align(Alignment.BottomStart).padding(start = 62.dp, bottom = 12.dp)
                .width(92.dp).height(44.dp)
                .border(1.dp, RefOrange.copy(alpha = 0.7f),
                    RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 14.dp, bottomEnd = 4.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() },
                    indication = null, onClick = actions.onLook)
                .semantics { contentDescription = "Film looks ${state.lookName}" }
                .padding(8.dp), contentAlignment = Alignment.BottomStart) {
                Text("FVL", color = CamTokens.Muted, fontSize = 10.sp,
                    fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp)
            }
            TickScale(Modifier.align(Alignment.TopCenter).padding(top = 8.dp).width(70.dp))
            RefShutter(state.capturing, state.recording, 82.dp, actions.onShutter, onShutterLong,
                Modifier.align(Alignment.Center))
            Text("S", color = CamTokens.Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 76.dp, top = 14.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) { actions.onParam(ReadoutParam.SHUTTER) }
                    .semantics { contentDescription = "Shutter speed ${state.shutter}" })
            Row(Modifier.align(Alignment.BottomEnd).padding(end = 70.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                Text(state.modeCode, color = RefOrange, fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null) { actions.onModeCode(nextMode(state.modeCode)) }
                        .semantics { contentDescription = "Mode ${state.modeCode}" })
                Icon(CamIcons.CameraSmall, null, Modifier.size(13.dp), tint = RefOrange)
            }
            // Stacked EV / SS / ISO right rail with red accents
            Column(Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                ReadoutCell(state.ev.removeSuffix(" EV").trim(), "EV", true) {
                    actions.onParam(ReadoutParam.EV) }
                ReadoutCell(state.shutter, "SS", true) { actions.onParam(ReadoutParam.SHUTTER) }
                Box(Modifier.border(1.dp, RefRed.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) { actions.onParam(ReadoutParam.ISO) }
                    .semantics { contentDescription = "ISO ${state.iso}" }
                    .padding(horizontal = 7.dp, vertical = 3.dp)) {
                    Text("ISO", color = CamTokens.Muted, fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                }
            }
        }
    }
}
