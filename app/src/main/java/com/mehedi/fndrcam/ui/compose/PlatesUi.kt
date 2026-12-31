package com.mehedi.fndrcam.ui.compose

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Reference Action Plates, hardware fidelity: PRO = wide black professional
 * plate with a sculpted lower band, MIN = fine-grain bronze plate, ADV =
 * low-profile technical plate with thin coloured corner brackets. Every
 * visible control is wired to a real camera function; the preview frame
 * above the deck never changes between plates.
 */
val RefOrange = CamTokens.OrangeKey
val RefRed = CamTokens.RedKey
val RefBlue = Color(0xFF4A7DFF)
val RefBronze = CamTokens.BronzeMid
val RefBronzeDark = CamTokens.BronzeLo

private val PlateShape = RoundedCornerShape(
    topStart = 20.dp, topEnd = 20.dp, bottomStart = 28.dp, bottomEnd = 28.dp
)

/**
 * Big silver shutter: dark seating ring, radial silver disc lit from the
 * upper left, fine inner hairline. No generic card surface behind it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RefShutter(capturing: Boolean, recording: Boolean, size: Dp, onShutter: () -> Unit,
               onLong: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val press by animateFloatAsState(
        if (pressed) 1f else 0f,
        spring(dampingRatio = 0.8f, stiffness = 640f), label = "shutterPress"
    )
    val haptic = LocalHapticFeedback.current
    Box(
        modifier.size(size)
            .graphicsLayer {
                val s = 1f - 0.035f * press
                scaleX = s; scaleY = s
            }
            .clip(CircleShape)
            .background(Color.Black)
            .combinedClickable(
                interactionSource = interaction, indication = null,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onShutter()
                },
                onLongClick = onLong?.let {
                    { haptic.performHapticFeedback(HapticFeedbackType.LongPress); it() }
                }
            )
            .semantics { contentDescription = "Shutter" },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.fillMaxSize().padding(3.dp).clip(CircleShape)
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = if (capturing)
                                listOf(Color(0xFFC4C4C4), Color(0xFF9E9E9E), Color(0xFF828282))
                            else listOf(
                                CamTokens.SilverHi, CamTokens.SilverMid, CamTokens.SilverLo
                            ),
                            center = Offset(this.size.width * 0.40f, this.size.height * 0.34f),
                            radius = this.size.width * 0.98f
                        )
                    )
                    // Machined inner hairline, inset from the rim.
                    drawCircle(
                        color = CamTokens.SilverEdge.copy(alpha = 0.55f),
                        radius = this.size.width * 0.5f - 2.5.dp.toPx(),
                        style = Stroke(width = 0.7.dp.toPx())
                    )
                }
                .matteGrain(lightAlpha = 0.010f, darkAlpha = 0.020f)
                .matteInnerEdge(CircleShape, lightFace = true),
            contentAlignment = Alignment.Center
        ) {
            if (recording) Box(
                Modifier.size(size * 0.28f)
                    .clip(RoundedCornerShape(5.dp)).background(RefRed)
            )
        }
    }
}

/** Fine tick ruler, red centre index, as engraved above the shutter. */
@Composable
fun TickScale(modifier: Modifier = Modifier, redCentre: Boolean = true) {
    Canvas(modifier.height(11.dp)) {
        val n = 25
        val inset = 1.dp.toPx()
        for (i in 0 until n) {
            val x = inset + (size.width - inset * 2) * i / (n - 1)
            val major = i % 6 == 0
            val centre = i == n / 2
            val top = when {
                centre -> 0f
                major -> size.height * 0.18f
                else -> size.height * 0.48f
            }
            drawLine(
                when {
                    centre && redCentre -> RefRed
                    major -> CamTokens.Muted
                    else -> CamTokens.Faint.copy(alpha = 0.75f)
                },
                Offset(x, top), Offset(x, size.height),
                strokeWidth = if (centre) 1.4.dp.toPx() else 0.9.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Reference readout: plain value-over-label columns on the plate field,
 * each value underlined by a hairline. No pill, no card.
 */
@Composable
fun ReadoutTriplet(state: CameraUiState, actions: CameraActions, modifier: Modifier = Modifier,
                   compact: Boolean = false) {
    val ev = state.ev.removeSuffix(" EV").trim()
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 12.dp else 16.dp),
        verticalAlignment = Alignment.Top
    ) {
        PlainReadoutCell(state.shutter, "SS", compact, Alignment.Start) {
            actions.onParam(ReadoutParam.SHUTTER)
        }
        PlainReadoutCell(ev, "EV", compact, Alignment.CenterHorizontally) {
            actions.onParam(ReadoutParam.EV)
        }
        PlainReadoutCell(state.iso, "ISO", compact, Alignment.End) {
            actions.onParam(ReadoutParam.ISO)
        }
    }
}

@Composable
private fun PlainReadoutCell(
    value: String, label: String, compact: Boolean,
    align: Alignment.Horizontal, onClick: () -> Unit
) {
    // Fixed column width: value, hairline and label share one baseline grid
    // across SS / EV / ISO whatever the digits do (tabular figures).
    Column(
        Modifier.width(if (compact) 52.dp else 58.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onClick)
            .semantics { contentDescription = "$label $value" }
            .padding(vertical = 4.dp),
        horizontalAlignment = align
    ) {
        Text(
            value, color = CamTokens.ReadoutInk,
            style = if (compact) CamType.ValueSmall.copy(fontSize = 14.sp, lineHeight = 17.sp)
                else CamType.Value,
            maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(CamTokens.Hairline))
        Spacer(Modifier.height(4.dp))
        Text(
            label, color = CamTokens.ReadoutMuted, style = CamType.Micro,
            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1
        )
    }
}

/** Side-rail readout: small muted label over the value, right aligned. */
@Composable
private fun RailReadoutCell(value: String, label: String, onClick: () -> Unit) {
    Column(
        Modifier.widthIn(min = 48.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onClick)
            .semantics { contentDescription = "$label $value" }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            label, color = CamTokens.ReadoutMuted, style = CamType.Micro,
            fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1
        )
        Text(
            value, color = CamTokens.ReadoutInk, style = CamType.Value,
            fontSize = 14.sp, lineHeight = 17.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun GalleryThumb(bitmap: Bitmap?, count: Int, onGallery: () -> Unit,
                 width: Dp = 52.dp, height: Dp = 52.dp, pill: Boolean = false) {
    // Reference: rounded-rect thumb on PRO, vertical capsule on MIN/ADV.
    val shape = if (pill) RoundedCornerShape(999.dp) else RoundedCornerShape(13.dp)
    MatteSurface(
        Modifier.size(width, height), shape, onClick = onGallery,
        contentDescription = "Gallery, $count shots",
        faceOverride = listOf(CamTokens.KeyBlackTop, CamTokens.KeyBlackBottom),
        borderOverride = CamTokens.Hairline, shadowDp = 1.dp
    ) {
        Box(
            Modifier.fillMaxSize().clip(shape).background(CamTokens.SurfacePressed).matteGrain(),
            contentAlignment = Alignment.Center
        ) {
            if (bitmap != null) Image(
                bitmap.asImageBitmap(), null,
                Modifier.fillMaxSize().clip(shape), contentScale = ContentScale.Crop
            )
            else Icon(CamIcons.Gallery, null, Modifier.size(18.dp), tint = CamTokens.Muted)
        }
    }
}

/**
 * SK / profile key: black rounded key, bold orange code, camera glyph in a
 * small dark chip at its right, exactly as the reference key.
 */
@Composable
fun CodeChip(code: String, onClick: () -> Unit, modifier: Modifier = Modifier,
             orange: Boolean = true, description: String = code) {
    MatteSurface(
        modifier.height(52.dp), RoundedCornerShape(16.dp), onClick = onClick,
        contentDescription = description,
        faceOverride = listOf(Color(0xFF111111), Color(0xFF0A0A0A)),
        borderOverride = CamTokens.HairlineSoft, shadowDp = 1.dp
    ) {
        Row(
            Modifier.padding(start = 14.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                code, color = if (orange) RefOrange else CamTokens.Ink,
                style = CamType.Code.copy(
                    fontSize = 18.sp, lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp
                ),
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Box(
                Modifier.size(24.dp).clip(CircleShape)
                    .background(if (orange) CamTokens.ChipDark else CamTokens.SurfaceAlt),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    CamIcons.CameraSmall, null, Modifier.size(14.dp),
                    tint = if (orange) Color(0xFFF2C4B2) else CamTokens.Muted
                )
            }
        }
    }
}

/**
 * Ring key: dark centre, faint full track, coloured arc with round caps.
 * [dots] adds the reference white index dots at 9 and 3 o'clock (WB ring).
 */
@Composable
fun RingCircle(label: String?, icon: ImageVector?, ring: Brush, size: Dp,
               description: String, onClick: () -> Unit, onLong: (() -> Unit)? = null,
               modifier: Modifier = Modifier,
               arcStart: Float = -95f, arcSweep: Float = 288f, dots: Boolean = false) {
    MatteSurface(
        modifier.size(size), CircleShape, onClick = onClick, onLongClick = onLong,
        contentDescription = description,
        faceOverride = listOf(CamTokens.KeyBlackTop, CamTokens.KeyBlackBottom),
        borderOverride = Color.Transparent, shadowDp = 0.dp
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                val stroke = 2.2.dp.toPx()
                drawArc(
                    color = CamTokens.HairlineSoft, startAngle = 0f, sweepAngle = 360f,
                    useCenter = false, style = Stroke(width = stroke)
                )
                drawArc(
                    brush = ring, startAngle = arcStart, sweepAngle = arcSweep,
                    useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                if (dots) {
                    // White index dots at 9 and 3 o'clock, centred ON the ring.
                    val r = this.size.width / 2f
                    val inset = stroke / 2f
                    drawCircle(Color.White, radius = 1.9.dp.toPx(),
                        center = Offset(inset, r))
                    drawCircle(
                        Color.White, radius = 1.9.dp.toPx(),
                        center = Offset(this.size.width - inset, r)
                    )
                }
            }
            if (icon != null) Icon(icon, null, Modifier.size(size * 0.42f), tint = CamTokens.Ink)
            else if (label != null) Text(
                label, color = CamTokens.Ink, style = CamType.Code,
                fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1
            )
        }
    }
}

/** Dark circle with the precise swap glyph (PRO band, right end). */
@Composable
fun SwapCircle(onPlate: () -> Unit, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    MatteSurface(
        modifier.size(size), CircleShape, onClick = onPlate,
        contentDescription = "Swap action plate",
        faceOverride = listOf(Color(0xFF181818), Color(0xFF101010)),
        borderOverride = CamTokens.Hairline, shadowDp = 1.dp
    ) {
        Icon(CamIcons.Swap, null, Modifier.size(size * 0.48f), tint = CamTokens.Muted)
    }
}

/** Bare swap glyph with a full touch target (MIN/ADV left rail). */
@Composable
private fun SwapGlyph(onPlate: () -> Unit) {
    Box(
        Modifier.size(48.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() },
                indication = null, onClick = onPlate)
            .semantics { contentDescription = "Swap action plate" },
        contentAlignment = Alignment.Center
    ) {
        Icon(CamIcons.Swap, null, Modifier.size(20.dp), tint = CamTokens.Muted)
    }
}

private fun nextMode(code: String): String =
    listOf("NT", "NO", "FM", "MO").let { it[(it.indexOf(code) + 1).mod(it.size)] }

/**
 * Lower-band shape with a sculpted concave notch scooped out of its top
 * edge at the centre, seating the shutter. Layered-shape approach: the
 * band is clipped to this outline, the shutter's black ring sits in the
 * scoop, so the falloff reads as machined, not pasted on.
 */
private class BandNotchShape(
    private val notchRadius: Dp,
    private val topCorner: Dp = 18.dp,
    private val bottomCorner: Dp = 28.dp
) : Shape {
    override fun createOutline(
        size: Size, layoutDirection: LayoutDirection, density: Density
    ): Outline {
        val r = with(density) { notchRadius.toPx() }
        val tc = with(density) { topCorner.toPx() }
        val bc = with(density) { bottomCorner.toPx() }
        val cx = size.width / 2f
        val depth = r * 0.86f
        val path = Path().apply {
            moveTo(0f, tc)
            quadraticBezierTo(0f, 0f, tc, 0f)
            lineTo(cx - r, 0f)
            // Concave scoop: ellipse arc dipping into the band.
            arcTo(
                rect = Rect(cx - r, -depth, cx + r, depth),
                startAngleDegrees = 180f, sweepAngleDegrees = -180f,
                forceMoveTo = false
            )
            lineTo(size.width - tc, 0f)
            quadraticBezierTo(size.width, 0f, size.width, tc)
            lineTo(size.width, size.height - bc)
            quadraticBezierTo(size.width, size.height, size.width - bc, size.height)
            lineTo(bc, size.height)
            quadraticBezierTo(0f, size.height, 0f, size.height - bc)
            close()
        }
        return Outline.Generic(path)
    }
}

/** Plate 1 — Professional: FVL/WB rings, tick ruler, plain readout, inset band. */
@Composable
fun PlateProfessional(state: CameraUiState, actions: CameraActions, onShutterLong: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(178.dp)
            .clip(PlateShape).plateField()
            .border(0.7.dp, CamTokens.HairlineSoft, PlateShape)
    ) {
        // Left cluster: FVL ring, hairline divider, WB spectrum ring.
        Row(
            Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RingCircle(
                "FVL", null,
                Brush.sweepGradient(
                    listOf(
                        Color(0xFF8A3B1A), RefOrange, Color(0xFFF5A623),
                        RefOrange, Color(0xFF5C2A14)
                    )
                ),
                54.dp, "Film looks ${state.lookName}", actions.onLook, actions.onLookLong,
                arcStart = -100f, arcSweep = 300f
            )
            Spacer(Modifier.width(10.dp))
            Box(Modifier.width(1.dp).height(38.dp).background(CamTokens.HairlineSoft))
            Spacer(Modifier.width(10.dp))
            RingCircle(
                null, CamIcons.Cloud,
                Brush.sweepGradient(
                    listOf(
                        RefBlue, Color(0xFF37C978), Color(0xFFF2C94C),
                        Color(0xFFEB5757), Color(0xFF9B51E0), RefBlue
                    )
                ),
                54.dp, "White balance ${state.kelvin}",
                { actions.onParam(ReadoutParam.KELVIN) },
                arcStart = -90f, arcSweep = 360f, dots = true
            )
        }
        // Engraved tick ruler centred above the shutter.
        TickScale(Modifier.align(Alignment.TopCenter).padding(top = 15.dp).width(54.dp))
        // Plain SS / EV / ISO readout, top right.
        ReadoutTriplet(
            state, actions,
            Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 13.dp),
            compact = true
        )
        // Lower inset band, slightly lighter, notched around the shutter.
        val bandShape = BandNotchShape(notchRadius = 51.dp)
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(90.dp)
                .clip(bandShape)
                .background(
                    Brush.verticalGradient(listOf(CamTokens.BandTop, CamTokens.BandBottom))
                )
                .matteGrain(lightAlpha = 0.022f, darkAlpha = 0.030f)
                .border(0.7.dp, CamTokens.HairlineSoft, bandShape)
        ) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GalleryThumb(state.galleryBitmap, state.shotCount, actions.onGallery,
                    width = 50.dp, height = 50.dp)
                Spacer(Modifier.width(10.dp))
                CodeChip(state.profileCode.ifEmpty { "SK" }, actions.onProfile,
                    description = "Profile ${state.profileName}")
                Spacer(Modifier.weight(1f))
                // M / S / I exposure-priority pill, selected light-grey circle.
                MatteSurface(
                    Modifier.height(50.dp), RoundedCornerShape(999.dp),
                    contentDescription = "Exposure priority",
                    faceOverride = listOf(Color(0xFF111111), Color(0xFF0B0B0B)),
                    borderOverride = CamTokens.HairlineSoft, shadowDp = 1.dp
                ) {
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        listOf("M", "S", "I").forEach { p ->
                            val sel = state.exposurePriority == p
                            Box(
                                Modifier.size(38.dp).clip(CircleShape)
                                    .background(
                                        if (sel) Brush.verticalGradient(
                                            listOf(
                                                CamTokens.SelectedPillTop,
                                                CamTokens.SelectedPill
                                            )
                                        ) else Brush.verticalGradient(
                                            listOf(Color.Transparent, Color.Transparent)
                                        )
                                    )
                                    .matteGrain(
                                        lightAlpha = if (sel) 0.05f else 0f,
                                        darkAlpha = if (sel) 0.07f else 0f
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null
                                    ) { actions.onExposurePriority(p) }
                                    .semantics { contentDescription = "Priority $p" },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    p, color = if (sel) CamTokens.Ink else CamTokens.Muted,
                                    style = CamType.Code.copy(
                                        fontSize = 15.sp, lineHeight = 18.sp,
                                        fontWeight = if (sel) FontWeight.SemiBold
                                            else FontWeight.Medium
                                    ),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.width(10.dp))
                SwapCircle(actions.onPlate, size = 48.dp)
            }
        }
        // Shutter seated in the notch, overlapping band and field.
        RefShutter(
            state.capturing, state.recording, 88.dp, actions.onShutter, onShutterLong,
            Modifier.align(Alignment.Center).offset(y = (-3).dp)
        )
    }
}

/** Black corner circle on the bronze field, optional small coloured arc. */
@Composable
private fun BronzeCorner(
    label: String?, icon: ImageVector?, arcColor: Color?,
    arcStart: Float, description: String,
    onClick: () -> Unit, onLong: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    MatteSurface(
        modifier.size(48.dp), CircleShape, onClick = onClick, onLongClick = onLong,
        contentDescription = description,
        faceOverride = listOf(Color(0xFF101010), Color(0xFF060606)),
        borderOverride = Color.Black, shadowDp = 1.dp
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (arcColor != null) Canvas(Modifier.fillMaxSize().padding(2.dp)) {
                drawArc(
                    color = arcColor, startAngle = arcStart, sweepAngle = 78f,
                    useCenter = false,
                    style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                )
            }
            if (icon != null) Icon(icon, null, Modifier.size(21.dp), tint = CamTokens.Ink)
            else if (label != null) Text(
                label, color = CamTokens.Ink, style = CamType.Code,
                fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1
            )
        }
    }
}

/** Plate 2 — Minimal: fine-grain bronze field, black corner circles, side rails. */
@Composable
fun PlateBronze(state: CameraUiState, actions: CameraActions, onShutterLong: () -> Unit) {
    Box(
        Modifier.fillMaxWidth().height(178.dp)
            .clip(PlateShape).plateField()
            .border(0.7.dp, CamTokens.HairlineSoft, PlateShape)
    ) {
        // Left black rail: capsule gallery thumb over the swap glyph.
        Column(
            Modifier.align(Alignment.CenterStart).padding(start = 13.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            GalleryThumb(state.galleryBitmap, state.shotCount, actions.onGallery,
                width = 36.dp, height = 58.dp, pill = true)
            SwapGlyph(actions.onPlate)
        }
        // Bronze central field.
        Box(
            Modifier.align(Alignment.Center).fillMaxWidth(0.66f).height(152.dp)
                .clip(RoundedCornerShape(18.dp)).bronzeField()
                .matteInnerEdge(RoundedCornerShape(18.dp))
                .border(0.7.dp, CamTokens.BronzeEdge, RoundedCornerShape(18.dp))
        ) {
            BronzeCorner(
                null, CamIcons.Cloud, null, 0f,
                "White balance ${state.kelvin}",
                { actions.onParam(ReadoutParam.KELVIN) },
                modifier = Modifier.align(Alignment.TopStart).padding(12.dp)
            )
            BronzeCorner(
                "S", null, RefRed, -62f,
                "Shutter priority, ${state.shutter}",
                { actions.onExposurePriority("S") },
                onLong = { actions.onParam(ReadoutParam.SHUTTER) },
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)
            )
            BronzeCorner(
                "FVL", null, RefRed, -118f,
                "Film looks ${state.lookName}",
                actions.onLook, onLong = actions.onLookLong,
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp)
            )
            BronzeCorner(
                null, CamIcons.CameraSmall, Color(0xFFE8E8E8), 18f,
                "Mode ${state.modeCode}, tap for next",
                { actions.onModeCode(nextMode(state.modeCode)) },
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)
            )
            // Black tick tab scooped into the bronze bottom edge.
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .width(78.dp).height(21.dp)
                    .clip(RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp))
                    .background(Color(0xFF0A0A0A)),
                contentAlignment = Alignment.Center
            ) {
                TickScale(Modifier.width(58.dp).padding(top = 2.dp))
            }
        }
        // Shutter overlapping the top of the bronze field.
        RefShutter(
            state.capturing, state.recording, 86.dp, actions.onShutter, onShutterLong,
            Modifier.align(Alignment.TopCenter).padding(top = 9.dp)
        )
        // Right black rail: EV over SS, label over value.
        Column(
            Modifier.align(Alignment.CenterEnd).padding(end = 15.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            RailReadoutCell(state.ev.removeSuffix(" EV").trim(), "EV") {
                actions.onParam(ReadoutParam.EV)
            }
            RailReadoutCell(state.shutter, "SS") { actions.onParam(ReadoutParam.SHUTTER) }
        }
    }
}

/** Thin coloured corner bracket (two edges + rounded corner), technical plate. */
@Composable
private fun CornerBracket(
    color: Color, top: Boolean, start: Boolean, modifier: Modifier = Modifier
) {
    Canvas(modifier) {
        val r = 13.dp.toPx()
        val w = size.width; val h = size.height
        val path = Path()
        if (top && start) {
            path.moveTo(w, 0f); path.lineTo(r, 0f)
            path.quadraticBezierTo(0f, 0f, 0f, r); path.lineTo(0f, h)
        } else if (!top && start) {
            path.moveTo(0f, 0f); path.lineTo(0f, h - r)
            path.quadraticBezierTo(0f, h, r, h); path.lineTo(w, h)
        } else if (top && !start) {
            path.moveTo(0f, 0f); path.lineTo(w - r, 0f)
            path.quadraticBezierTo(w, 0f, w, r); path.lineTo(w, h)
        } else {
            path.moveTo(w, 0f); path.lineTo(w, h - r)
            path.quadraticBezierTo(w, h, w - r, h); path.lineTo(0f, h)
        }
        drawPath(path, color, style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round))
    }
}

/** Plate 3 — Technical: thin coloured brackets, right rail, red ISO chip. */
@Composable
fun PlateTechnical(state: CameraUiState, actions: CameraActions, onShutterLong: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(178.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxWidth().height(152.dp)
                .clip(PlateShape).plateField()
                .border(0.7.dp, CamTokens.HairlineSoft, PlateShape)
        ) {
            // Left rail: capsule thumb over swap glyph.
            Column(
                Modifier.align(Alignment.CenterStart).padding(start = 13.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                GalleryThumb(state.galleryBitmap, state.shotCount, actions.onGallery,
                    width = 34.dp, height = 54.dp, pill = true)
                SwapGlyph(actions.onPlate)
            }
            // AWB corner: blue bracket, label inside its top-left.
            Box(
                Modifier.align(Alignment.TopStart).padding(start = 60.dp, top = 12.dp)
                    .width(98.dp).height(48.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) { actions.onParam(ReadoutParam.KELVIN) }
                    .semantics { contentDescription = "White balance ${state.kelvin}" }
            ) {
                CornerBracket(RefBlue.copy(alpha = 0.8f), top = true, start = true,
                    Modifier.fillMaxSize())
                Text(
                    if (state.kelvin == "AUTO") "AWB" else state.kelvin,
                    color = CamTokens.Muted, style = CamType.Code,
                    fontSize = 11.sp, lineHeight = 14.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 12.dp, top = 8.dp)
                )
            }
            // FVL corner: orange bracket, label inside its bottom-left.
            Box(
                Modifier.align(Alignment.BottomStart).padding(start = 60.dp, bottom = 12.dp)
                    .width(98.dp).height(48.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = actions.onLook)
                    .semantics { contentDescription = "Film looks ${state.lookName}" },
                contentAlignment = Alignment.BottomStart
            ) {
                CornerBracket(RefOrange.copy(alpha = 0.85f), top = false, start = true,
                    Modifier.fillMaxSize())
                Text(
                    "FVL", color = CamTokens.Muted, style = CamType.Code,
                    fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
                    modifier = Modifier.padding(start = 12.dp, bottom = 8.dp)
                )
            }
            // Right inner brackets: S top, NT + camera glyph bottom.
            Box(
                Modifier.align(Alignment.TopEnd).padding(end = 62.dp, top = 12.dp)
                    .width(64.dp).height(48.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) { actions.onParam(ReadoutParam.SHUTTER) }
                    .semantics { contentDescription = "Shutter speed ${state.shutter}" },
                contentAlignment = Alignment.TopEnd
            ) {
                CornerBracket(CamTokens.Hairline, top = true, start = false,
                    Modifier.fillMaxSize())
                // Orange index tick on the bracket's vertical edge.
                Box(
                    Modifier.align(Alignment.CenterEnd).width(1.2.dp).height(16.dp)
                        .background(RefOrange)
                )
                Text(
                    "S", color = CamTokens.Muted, style = CamType.Code,
                    fontSize = 11.sp, lineHeight = 14.sp, maxLines = 1,
                    modifier = Modifier.padding(end = 12.dp, top = 8.dp)
                )
            }
            Box(
                Modifier.align(Alignment.BottomEnd).padding(end = 62.dp, bottom = 12.dp)
                    .width(64.dp).height(48.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null) { actions.onModeCode(nextMode(state.modeCode)) }
                    .semantics { contentDescription = "Mode ${state.modeCode}" },
                contentAlignment = Alignment.BottomEnd
            ) {
                CornerBracket(RefBlue.copy(alpha = 0.45f), top = false, start = false,
                    Modifier.fillMaxSize())
                Box(
                    Modifier.align(Alignment.CenterEnd).width(1.2.dp).height(16.dp)
                        .background(RefOrange)
                )
                Row(
                    Modifier.padding(end = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        state.modeCode, color = RefOrange, style = CamType.Code,
                        fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1
                    )
                    Icon(CamIcons.CameraSmall, null, Modifier.size(14.dp), tint = RefOrange)
                }
            }
            TickScale(Modifier.align(Alignment.TopCenter).padding(top = 9.dp).width(66.dp))
            RefShutter(
                state.capturing, state.recording, 82.dp, actions.onShutter, onShutterLong,
                Modifier.align(Alignment.Center)
            )
            // Right rail: EV / SS label-over-value, ISO in a red-outline chip.
            Column(
                Modifier.align(Alignment.CenterEnd).padding(end = 13.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                RailReadoutCell(state.ev.removeSuffix(" EV").trim(), "EV") {
                    actions.onParam(ReadoutParam.EV)
                }
                // Hatched separator, as engraved on the reference rail.
                Canvas(Modifier.width(34.dp).height(5.dp)) {
                    var x = 0f
                    while (x < size.width) {
                        drawLine(
                            CamTokens.Faint.copy(alpha = 0.6f),
                            Offset(x, size.height), Offset(x + 3.dp.toPx(), 0f),
                            strokeWidth = 0.8.dp.toPx()
                        )
                        x += 4.5.dp.toPx()
                    }
                }
                RailReadoutCell(state.shutter, "SS") { actions.onParam(ReadoutParam.SHUTTER) }
                Box(
                    Modifier.border(1.dp, RefRed.copy(alpha = 0.75f), RoundedCornerShape(7.dp))
                        .clickable(interactionSource = remember { MutableInteractionSource() },
                            indication = null) { actions.onParam(ReadoutParam.ISO) }
                        .semantics { contentDescription = "ISO ${state.iso}" }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            state.iso, color = CamTokens.ReadoutInk,
                            style = CamType.ValueSmall.copy(
                                fontSize = 12.sp, lineHeight = 14.sp
                            ),
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "ISO", color = CamTokens.ReadoutMuted, style = CamType.Micro,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
