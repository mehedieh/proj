package com.mehedi.fndrcam.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Hand-authored geometric icons, 24dp viewport, one consistent 1.5dp stroke
 * with round caps/joins, optically sized to sit on the same ~15dp visual
 * box. Filled only where the reference fills: the WB cloud and the small
 * camera glyph. Everything else is a thin precise outline (dots are index
 * marks, not fills). Tint is applied by the caller via Icon(tint = ...).
 */
private fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

private fun ImageVector.Builder.stroke(width: Float = 1.5f, block: PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color.Transparent), stroke = SolidColor(Color(0xFF9A9A9A)),
        strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        pathFillType = PathFillType.NonZero, pathBuilder = block)
}

private fun ImageVector.Builder.fill(block: PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color(0xFF9A9A9A)), pathBuilder = block)
}

/** Filled silhouette with a punched-out hole (camera lens, video body). */
private fun ImageVector.Builder.fillHole(block: PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color(0xFF9A9A9A)), pathFillType = PathFillType.EvenOdd,
        pathBuilder = block)
}

/** Small filled dot centred at (x, y). */
private fun PathBuilder.dot(x: Float, y: Float, r: Float) {
    moveTo(x - r, y)
    arcTo(r, r, 0f, false, true, x + r, y)
    arcTo(r, r, 0f, false, true, x - r, y)
    close()
}

/** Circle outline centred at (x, y). */
private fun PathBuilder.ring(x: Float, y: Float, r: Float) {
    moveTo(x - r, y)
    arcTo(r, r, 0f, false, true, x + r, y)
    arcTo(r, r, 0f, false, true, x - r, y)
    close()
}

object CamIcons {
    // ---- reference-filled glyphs ----
    val Cloud = icon("cloud") { // WB cloud: filled, flat base, three-lobe top
        fill {
            moveTo(6.8f, 17.6f)
            curveTo(4.6f, 17.6f, 3.2f, 16f, 3.6f, 14.1f)
            curveTo(4f, 12.3f, 5.6f, 11.1f, 7.4f, 11.3f)
            curveTo(8.2f, 8.7f, 10.6f, 6.9f, 13.4f, 7.3f)
            curveTo(16.2f, 7.7f, 18.1f, 9.7f, 18.1f, 12.2f)
            curveTo(19.8f, 12.9f, 20.7f, 14.8f, 19.9f, 16.3f)
            curveTo(19.3f, 17.2f, 18.4f, 17.6f, 17.2f, 17.6f)
            close()
        }
    }
    val CameraSmall = icon("cameraSmall") { // filled body, lens punched out
        fillHole {
            moveTo(3.6f, 8.6f); lineTo(7.8f, 8.6f); lineTo(9.4f, 6.2f)
            lineTo(14.6f, 6.2f); lineTo(16.2f, 8.6f); lineTo(20.4f, 8.6f)
            curveTo(20.9f, 8.6f, 21.2f, 9f, 21.2f, 9.5f); lineTo(21.2f, 17.1f)
            curveTo(21.2f, 17.6f, 20.9f, 18f, 20.4f, 18f); lineTo(3.6f, 18f)
            curveTo(3.1f, 18f, 2.8f, 17.6f, 2.8f, 17.1f); lineTo(2.8f, 9.5f)
            curveTo(2.8f, 9f, 3.1f, 8.6f, 3.6f, 8.6f); close()
            dot(12f, 13.3f, 2.1f)
        }
    }
    val Video = icon("video") { // MO / VIDEO: outline body + wedge
        stroke {
            moveTo(3.4f, 8.2f); lineTo(14.6f, 8.2f)
            curveTo(15.1f, 8.2f, 15.4f, 8.6f, 15.4f, 9.1f); lineTo(15.4f, 14.9f)
            curveTo(15.4f, 15.4f, 15.1f, 15.8f, 14.6f, 15.8f); lineTo(3.4f, 15.8f)
            curveTo(2.9f, 15.8f, 2.6f, 15.4f, 2.6f, 14.9f); lineTo(2.6f, 9.1f)
            curveTo(2.6f, 8.6f, 2.9f, 8.2f, 3.4f, 8.2f); close()
            moveTo(16.6f, 11.2f); lineTo(21f, 8.6f); lineTo(21f, 15.4f)
            lineTo(16.6f, 12.8f); close()
        }
    }
    val Flash = icon("flash") { // precise outline bolt
        stroke {
            moveTo(13.2f, 3.2f); lineTo(5.6f, 13.4f); lineTo(10.9f, 13.4f)
            lineTo(9.8f, 20.8f); lineTo(18.4f, 10.2f); lineTo(12.9f, 10.2f); close()
        }
    }
    val Star = icon("star") {
        stroke {
            moveTo(12f, 3.8f); lineTo(14.6f, 9.3f); lineTo(20.6f, 10.1f)
            lineTo(16.2f, 14.2f); lineTo(17.4f, 20.1f); lineTo(12f, 17.2f)
            lineTo(6.6f, 20.1f); lineTo(7.8f, 14.2f); lineTo(3.4f, 10.1f)
            lineTo(9.4f, 9.3f); close()
        }
    }
    val StarFilled = icon("starFilled") { // selected: outline star + centre dot
        stroke {
            moveTo(12f, 3.8f); lineTo(14.6f, 9.3f); lineTo(20.6f, 10.1f)
            lineTo(16.2f, 14.2f); lineTo(17.4f, 20.1f); lineTo(12f, 17.2f)
            lineTo(6.6f, 20.1f); lineTo(7.8f, 14.2f); lineTo(3.4f, 10.1f)
            lineTo(9.4f, 9.3f); close()
        }
        fill { dot(12f, 12.2f, 1.5f) }
    }

    // ---- plate / camera glyphs ----
    val Swap = icon("swap") { // plate swap: reference S double-arrow
        stroke(2.3f) {
            moveTo(17.8f, 6.4f)
            curveTo(15.6f, 4.6f, 12.6f, 4.1f, 10.2f, 5.2f)
            curveTo(7.9f, 6.3f, 6.6f, 8.4f, 6.7f, 10.6f)
        }
        stroke(2.3f) {
            moveTo(6.2f, 17.6f)
            curveTo(8.4f, 19.4f, 11.4f, 19.9f, 13.8f, 18.8f)
            curveTo(16.1f, 17.7f, 17.4f, 15.6f, 17.3f, 13.4f)
        }
        stroke(2.3f) {
            moveTo(14.2f, 3.6f); lineTo(18.1f, 6.3f); lineTo(14.6f, 9.4f)
            moveTo(9.8f, 20.4f); lineTo(5.9f, 17.7f); lineTo(9.4f, 14.6f)
        }
    }
    val Flip = icon("flip") { // switch camera: body + opposing arrows
        stroke {
            moveTo(5.6f, 6.2f); lineTo(8.2f, 6.2f); lineTo(9.6f, 4.4f)
            lineTo(14.4f, 4.4f); lineTo(15.8f, 6.2f); lineTo(18.4f, 6.2f)
            curveTo(19.3f, 6.2f, 20f, 6.9f, 20f, 7.8f); lineTo(20f, 17.4f)
            curveTo(20f, 18.3f, 19.3f, 19f, 18.4f, 19f); lineTo(5.6f, 19f)
            curveTo(4.7f, 19f, 4f, 18.3f, 4f, 17.4f); lineTo(4f, 7.8f)
            curveTo(4f, 6.9f, 4.7f, 6.2f, 5.6f, 6.2f); close()
        }
        stroke {
            moveTo(14.9f, 10.1f); curveTo(13.7f, 9f, 11.7f, 9.1f, 10.3f, 10.4f)
            moveTo(10.1f, 8.6f); lineTo(10.2f, 11.1f); lineTo(12.7f, 10.9f)
        }
        stroke {
            moveTo(9.1f, 15.5f); curveTo(10.3f, 16.6f, 12.3f, 16.5f, 13.7f, 15.2f)
            moveTo(13.9f, 17f); lineTo(13.8f, 14.5f); lineTo(11.3f, 14.7f)
        }
    }
    val Gallery = icon("gallery") { // rounded frame, ridge line, sun dot
        stroke {
            moveTo(6.2f, 5f); lineTo(17.8f, 5f)
            curveTo(18.9f, 5f, 19.8f, 5.9f, 19.8f, 7f); lineTo(19.8f, 17f)
            curveTo(19.8f, 18.1f, 18.9f, 19f, 17.8f, 19f); lineTo(6.2f, 19f)
            curveTo(5.1f, 19f, 4.2f, 18.1f, 4.2f, 17f); lineTo(4.2f, 7f)
            curveTo(4.2f, 5.9f, 5.1f, 5f, 6.2f, 5f); close()
        }
        stroke { moveTo(4.2f, 15.8f); lineTo(9.2f, 11.2f); lineTo(12.8f, 14.2f); lineTo(15.4f, 12f); lineTo(19.8f, 15.6f) }
        fill { dot(16.4f, 8.6f, 1.1f) }
    }
    val Folder = icon("folder") { // library / import folder with tab
        stroke {
            moveTo(3.8f, 7.4f)
            curveTo(3.8f, 6.6f, 4.4f, 6f, 5.2f, 6f); lineTo(9.4f, 6f)
            lineTo(11.2f, 8.2f); lineTo(18.8f, 8.2f)
            curveTo(19.6f, 8.2f, 20.2f, 8.8f, 20.2f, 9.6f); lineTo(20.2f, 17f)
            curveTo(20.2f, 17.8f, 19.6f, 18.4f, 18.8f, 18.4f); lineTo(5.2f, 18.4f)
            curveTo(4.4f, 18.4f, 3.8f, 17.8f, 3.8f, 17f); close()
        }
    }
    val Palette = icon("palette") { // look picker: outline + four wells
        stroke {
            moveTo(12f, 3.8f)
            curveTo(7.5f, 3.8f, 3.8f, 7.5f, 3.8f, 12f)
            curveTo(3.8f, 16.5f, 7.5f, 20.2f, 12f, 20.2f)
            curveTo(13.4f, 20.2f, 14.4f, 19.2f, 14.4f, 18f)
            curveTo(14.4f, 17f, 15.2f, 16.2f, 16.2f, 16.2f); lineTo(17.4f, 16.2f)
            curveTo(19f, 16.2f, 20.2f, 14.9f, 20.2f, 13.2f)
            curveTo(20.2f, 8f, 16.5f, 3.8f, 12f, 3.8f); close()
        }
        fill {
            dot(7.9f, 9.3f, 1.15f); dot(12f, 7.4f, 1.15f)
            dot(16.1f, 9.3f, 1.15f); dot(7.3f, 13.7f, 1.15f)
        }
    }
    val Film = icon("film") {
        stroke {
            moveTo(6.8f, 4.2f); lineTo(17.2f, 4.2f)
            curveTo(18.1f, 4.2f, 18.8f, 4.9f, 18.8f, 5.8f); lineTo(18.8f, 18.2f)
            curveTo(18.8f, 19.1f, 18.1f, 19.8f, 17.2f, 19.8f); lineTo(6.8f, 19.8f)
            curveTo(5.9f, 19.8f, 5.2f, 19.1f, 5.2f, 18.2f); lineTo(5.2f, 5.8f)
            curveTo(5.2f, 4.9f, 5.9f, 4.2f, 6.8f, 4.2f); close()
            moveTo(8.8f, 4.2f); lineTo(8.8f, 19.8f)
            moveTo(15.2f, 4.2f); lineTo(15.2f, 19.8f)
            moveTo(5.2f, 8.4f); lineTo(8.8f, 8.4f); moveTo(5.2f, 12f); lineTo(8.8f, 12f)
            moveTo(5.2f, 15.6f); lineTo(8.8f, 15.6f); moveTo(15.2f, 8.4f); lineTo(18.8f, 8.4f)
            moveTo(15.2f, 12f); lineTo(18.8f, 12f); moveTo(15.2f, 15.6f); lineTo(18.8f, 15.6f)
        }
    }
    val Layers = icon("layers") { // profile stack
        stroke { moveTo(12f, 4.2f); lineTo(20f, 8.4f); lineTo(12f, 12.6f); lineTo(4f, 8.4f); close() }
        stroke {
            moveTo(4.8f, 12.6f); lineTo(12f, 16.4f); lineTo(19.2f, 12.6f)
            moveTo(4.8f, 16.2f); lineTo(12f, 20f); lineTo(19.2f, 16.2f)
        }
    }
    val Aperture = icon("aperture") {
        stroke { ring(12f, 12f, 7.2f) }
        stroke {
            moveTo(12f, 4.8f); lineTo(15.7f, 11.1f); moveTo(18.2f, 8.4f); lineTo(13.9f, 13.4f)
            moveTo(18.2f, 15.6f); lineTo(11.3f, 14.7f); moveTo(12f, 19.2f); lineTo(8.3f, 12.9f)
            moveTo(5.8f, 15.6f); lineTo(10.1f, 10.6f); moveTo(5.8f, 8.4f); lineTo(12.7f, 9.3f)
        }
    }
    val Natural = icon("natural") { // NT leaf
        stroke {
            moveTo(5.4f, 18.6f)
            curveTo(5.4f, 11f, 10f, 5.6f, 18.8f, 5.2f)
            curveTo(18.4f, 14f, 13f, 18.6f, 5.4f, 18.6f); close()
            moveTo(5.4f, 18.6f); curveTo(8.6f, 14.4f, 12.4f, 10.6f, 17f, 7.2f)
        }
    }
    val Normal = icon("normal") { // NO plain frame
        stroke {
            moveTo(5f, 7f); lineTo(19f, 7f); lineTo(19f, 17f); lineTo(5f, 17f); close()
        }
        fill { dot(12f, 12f, 1.2f) }
    }
    val Sliders = icon("sliders") { // PRO plate
        stroke {
            moveTo(4f, 7f); lineTo(20f, 7f); moveTo(4f, 12f); lineTo(20f, 12f)
            moveTo(4f, 17f); lineTo(20f, 17f)
        }
        fill { dot(15f, 7f, 1.8f); dot(8f, 12f, 1.8f); dot(16f, 17f, 1.8f) }
    }
    val Minimal = icon("minimal") { // MIN plate: shutter dot in quiet ring
        stroke { ring(12f, 12f, 7.2f) }
        fill { dot(12f, 12f, 1.7f) }
    }
    val Gauge = icon("gauge") { // ADV plate
        stroke { moveTo(4.4f, 17.8f); arcTo(8.4f, 8.4f, 0f, false, true, 19.6f, 17.8f) }
        stroke {
            moveTo(12f, 17.8f); lineTo(16.2f, 10.6f)
            moveTo(5.9f, 14.9f); lineTo(7.5f, 15.9f); moveTo(18.1f, 14.9f); lineTo(16.5f, 15.9f)
            moveTo(12f, 7.8f); lineTo(12f, 9.8f)
        }
        fill { dot(12f, 17.8f, 1.25f) }
    }

    // ---- tool rail / utilities ----
    val Timer = icon("timer") { // stopwatch
        stroke { moveTo(9.6f, 2.8f); lineTo(14.4f, 2.8f); moveTo(12f, 2.8f); lineTo(12f, 5.6f) }
        stroke { ring(12f, 13.6f, 6.9f); moveTo(12f, 13.6f); lineTo(12f, 9.8f); moveTo(12f, 13.6f); lineTo(14.8f, 15.2f) }
    }
    val Clock = icon("clock") {
        stroke { ring(12f, 12f, 7.6f); moveTo(12f, 7.4f); lineTo(12f, 12f); lineTo(15.4f, 13.9f) }
    }
    val Grid = icon("grid") { // thirds, no outer box
        stroke {
            moveTo(9f, 4.4f); lineTo(9f, 19.6f); moveTo(15f, 4.4f); lineTo(15f, 19.6f)
            moveTo(4.4f, 9f); lineTo(19.6f, 9f); moveTo(4.4f, 15f); lineTo(19.6f, 15f)
        }
    }
    val GridLines = icon("gridLines") { // thirds overlay in a frame
        stroke {
            moveTo(6f, 4.6f); lineTo(18f, 4.6f)
            curveTo(18.8f, 4.6f, 19.4f, 5.2f, 19.4f, 6f); lineTo(19.4f, 18f)
            curveTo(19.4f, 18.8f, 18.8f, 19.4f, 18f, 19.4f); lineTo(6f, 19.4f)
            curveTo(5.2f, 19.4f, 4.6f, 18.8f, 4.6f, 18f); lineTo(4.6f, 6f)
            curveTo(4.6f, 5.2f, 5.2f, 4.6f, 6f, 4.6f); close()
            moveTo(9.6f, 4.6f); lineTo(9.6f, 19.4f); moveTo(14.4f, 4.6f); lineTo(14.4f, 19.4f)
            moveTo(4.6f, 9.6f); lineTo(19.4f, 9.6f); moveTo(4.6f, 14.4f); lineTo(19.4f, 14.4f)
        }
    }
    val Level = icon("level") { // horizon line + centre bubble
        stroke {
            moveTo(3.4f, 12f); lineTo(8.2f, 12f); moveTo(15.8f, 12f); lineTo(20.6f, 12f)
            moveTo(12f, 5.8f); lineTo(12f, 8.4f); moveTo(12f, 15.6f); lineTo(12f, 18.2f)
        }
        stroke { ring(12f, 12f, 2.9f) }
        fill { dot(12f, 12f, 0.85f) }
    }
    val Histogram = icon("histogram") { // thin bars on a baseline, no blocks
        stroke {
            moveTo(3.8f, 20f); lineTo(20.2f, 20f)
            moveTo(6.4f, 20f); lineTo(6.4f, 15.4f); moveTo(9.6f, 20f); lineTo(9.6f, 9.4f)
            moveTo(12.8f, 20f); lineTo(12.8f, 12.2f); moveTo(16f, 20f); lineTo(16f, 6.8f)
            moveTo(19f, 20f); lineTo(19f, 14.6f)
        }
    }
    val Gear = icon("gear") { // true cog outline, 8 teeth, centre bore
        stroke {
            val teeth = 8
            val rOut = 7.9f; val rIn = 6.2f
            for (t in 0 until teeth) {
                val a = t * (Math.PI * 2 / teeth) - Math.PI / 2
                val pts = listOf(
                    -0.30 to rIn, -0.17 to rIn, -0.11 to rOut,
                    0.11 to rOut, 0.17 to rIn, 0.30 to rIn
                )
                for ((da, r) in pts) {
                    val x = 12f + (r * cos(a + da)).toFloat()
                    val y = 12f + (r * sin(a + da)).toFloat()
                    if (t == 0 && da == -0.30) moveTo(x, y) else lineTo(x, y)
                }
            }
            close()
        }
        stroke { ring(12f, 12f, 3.1f) }
    }
    val Wb = icon("wb") { // thermometer
        stroke {
            moveTo(10.1f, 4.8f); arcTo(1.9f, 1.9f, 0f, false, true, 13.9f, 4.8f)
            lineTo(13.9f, 14.4f); arcTo(3.7f, 3.7f, 0f, false, true, 10.1f, 14.4f); close()
            moveTo(12f, 16.2f); lineTo(12f, 9.2f)
            moveTo(16.8f, 7f); lineTo(19.2f, 7f); moveTo(16.8f, 10.4f); lineTo(19.2f, 10.4f)
        }
        fill { dot(12f, 17.7f, 1.45f) }
    }
    val Centre = icon("centre") {
        stroke {
            moveTo(12f, 3.2f); lineTo(12f, 6.8f); moveTo(12f, 17.2f); lineTo(12f, 20.8f)
            moveTo(3.2f, 12f); lineTo(6.8f, 12f); moveTo(17.2f, 12f); lineTo(20.8f, 12f)
        }
        stroke { ring(12f, 12f, 3.6f) }
    }
    val EyeOff = icon("eyeOff") {
        stroke {
            moveTo(3.2f, 12f)
            curveTo(6f, 6.8f, 9f, 5f, 12f, 5f)
            curveTo(15f, 5f, 18f, 6.8f, 20.8f, 12f)
            curveTo(18f, 17.2f, 15f, 19f, 12f, 19f)
            curveTo(9f, 19f, 6f, 17.2f, 3.2f, 12f); close()
        }
        stroke { moveTo(4.6f, 4.6f); lineTo(19.4f, 19.4f) }
    }
    val Bulb = icon("bulb") {
        stroke {
            moveTo(12f, 3.2f)
            curveTo(8.8f, 3.2f, 6.2f, 5.8f, 6.2f, 9f)
            curveTo(6.2f, 11.3f, 7.5f, 12.7f, 8.7f, 14.1f)
            curveTo(9.4f, 14.9f, 9.7f, 15.7f, 9.7f, 16.5f); lineTo(14.3f, 16.5f)
            curveTo(14.3f, 15.7f, 14.6f, 14.9f, 15.3f, 14.1f)
            curveTo(16.5f, 12.7f, 17.8f, 11.3f, 17.8f, 9f)
            curveTo(17.8f, 5.8f, 15.2f, 3.2f, 12f, 3.2f); close()
            moveTo(9.4f, 19.2f); lineTo(14.6f, 19.2f)
            moveTo(10.4f, 21.4f); lineTo(13.6f, 21.4f)
        }
    }
    val Ev = icon("ev") { // exposure triangle in a frame
        stroke {
            moveTo(4.4f, 5f); lineTo(19.6f, 5f); lineTo(19.6f, 19f); lineTo(4.4f, 19f); close()
            moveTo(4.4f, 19f); lineTo(19.6f, 5f)
        }
        fill { moveTo(7f, 8f); lineTo(11.2f, 8f); lineTo(7f, 12.2f); close() }
    }
    val Check = icon("check") { stroke { moveTo(4.6f, 12.6f); lineTo(9.6f, 17.6f); lineTo(19.4f, 6.6f) } }
    val Close = icon("close") {
        stroke { moveTo(5.8f, 5.8f); lineTo(18.2f, 18.2f); moveTo(18.2f, 5.8f); lineTo(5.8f, 18.2f) }
    }
    val Plus = icon("plus") {
        stroke { moveTo(12f, 5.2f); lineTo(12f, 18.8f); moveTo(5.2f, 12f); lineTo(18.8f, 12f) }
    }
    val Expand = icon("expand") {
        stroke {
            moveTo(9f, 4.2f); lineTo(4.2f, 4.2f); lineTo(4.2f, 9f)
            moveTo(15f, 4.2f); lineTo(19.8f, 4.2f); lineTo(19.8f, 9f)
            moveTo(9f, 19.8f); lineTo(4.2f, 19.8f); lineTo(4.2f, 15f)
            moveTo(15f, 19.8f); lineTo(19.8f, 19.8f); lineTo(19.8f, 15f)
        }
    }
    val Hexagon = icon("hexagon") {
        stroke {
            moveTo(12f, 3.8f); lineTo(18.9f, 7.9f); lineTo(18.9f, 16.1f)
            lineTo(12f, 20.2f); lineTo(5.1f, 16.1f); lineTo(5.1f, 7.9f); close()
        }
        fill { dot(12f, 12f, 1.25f) }
    }
    val Lock = icon("lock") {
        stroke {
            moveTo(6.2f, 11f); lineTo(17.8f, 11f); lineTo(17.8f, 19.8f); lineTo(6.2f, 19.8f); close()
            moveTo(8.8f, 11f); lineTo(8.8f, 8.2f)
            curveTo(8.8f, 6.1f, 10.2f, 4.4f, 12f, 4.4f)
            curveTo(13.8f, 4.4f, 15.2f, 6.1f, 15.2f, 8.2f); lineTo(15.2f, 11f)
        }
        fill { dot(12f, 15.4f, 1.25f) }
    }
    val Cube = icon("cube") {
        stroke {
            moveTo(12f, 3.8f); lineTo(19.2f, 8f); lineTo(19.2f, 16f)
            lineTo(12f, 20.2f); lineTo(4.8f, 16f); lineTo(4.8f, 8f); close()
            moveTo(4.8f, 8f); lineTo(12f, 12.2f); lineTo(19.2f, 8f)
            moveTo(12f, 12.2f); lineTo(12f, 20.2f)
        }
    }
    val TripleCircles = icon("tripleCircles") {
        stroke { ring(12f, 9.4f, 3.7f) }
        stroke { ring(8.2f, 15.8f, 3.7f) }
        stroke { ring(15.8f, 15.8f, 3.7f) }
    }
    val Ring = icon("ring") { stroke { ring(12f, 12f, 5.8f) } }
    val ChevronRight = icon("chevronRight") {
        stroke { moveTo(9.6f, 5.2f); lineTo(15.8f, 12f); lineTo(9.6f, 18.8f) }
    }
    val ChevronLeft = icon("chevronLeft") {
        stroke { moveTo(14.4f, 5.2f); lineTo(8.2f, 12f); lineTo(14.4f, 18.8f) }
    }

    // ---- v23 premium spec-row / slot / import glyphs (same 1.5dp system) ----
    val CameraOutline = icon("cameraOutline") { // slot-key camera: outline, lens ring
        stroke {
            moveTo(4.6f, 8.8f); lineTo(8f, 8.8f); lineTo(9.7f, 6.4f)
            lineTo(14.3f, 6.4f); lineTo(16f, 8.8f); lineTo(19.4f, 8.8f)
            curveTo(20.2f, 8.8f, 20.8f, 9.4f, 20.8f, 10.2f); lineTo(20.8f, 16.6f)
            curveTo(20.8f, 17.4f, 20.2f, 18f, 19.4f, 18f); lineTo(4.6f, 18f)
            curveTo(3.8f, 18f, 3.2f, 17.4f, 3.2f, 16.6f); lineTo(3.2f, 10.2f)
            curveTo(3.2f, 9.4f, 3.8f, 8.8f, 4.6f, 8.8f); close()
        }
        stroke { ring(12f, 13.4f, 2.9f) }
        fill { dot(12f, 13.4f, 0.95f) }
    }
    val FilmReel = icon("filmReel") { // look spec: reel with four windows
        stroke { ring(12f, 12f, 7.4f) }
        stroke {
            ring(12f, 8.2f, 1.65f); ring(12f, 15.8f, 1.65f)
            ring(8.2f, 12f, 1.65f); ring(15.8f, 12f, 1.65f)
        }
        fill { dot(12f, 12f, 0.9f) }
    }
    val Sun = icon("sun") { // EV spec: disc + eight precise rays
        stroke { ring(12f, 12f, 3.4f) }
        stroke {
            moveTo(12f, 3.4f); lineTo(12f, 5.6f); moveTo(12f, 18.4f); lineTo(12f, 20.6f)
            moveTo(3.4f, 12f); lineTo(5.6f, 12f); moveTo(18.4f, 12f); lineTo(20.6f, 12f)
            moveTo(5.9f, 5.9f); lineTo(7.5f, 7.5f); moveTo(16.5f, 16.5f); lineTo(18.1f, 18.1f)
            moveTo(18.1f, 5.9f); lineTo(16.5f, 7.5f); moveTo(7.5f, 16.5f); lineTo(5.9f, 18.1f)
        }
    }
    val Lens = icon("lens") { // focal spec: concentric rings + index dot
        stroke { ring(12f, 12f, 7.4f) }
        stroke { ring(12f, 12f, 4.1f) }
        fill { dot(12f, 12f, 1.35f) }
    }
    val Library = icon("library") { // file spec: rounded frame + plus
        stroke {
            moveTo(6f, 5.4f); lineTo(18f, 5.4f)
            curveTo(18.9f, 5.4f, 19.6f, 6.1f, 19.6f, 7f); lineTo(19.6f, 17f)
            curveTo(19.6f, 17.9f, 18.9f, 18.6f, 18f, 18.6f); lineTo(6f, 18.6f)
            curveTo(5.1f, 18.6f, 4.4f, 17.9f, 4.4f, 17f); lineTo(4.4f, 7f)
            curveTo(4.4f, 6.1f, 5.1f, 5.4f, 6f, 5.4f); close()
            moveTo(12f, 9.2f); lineTo(12f, 14.8f); moveTo(9.2f, 12f); lineTo(14.8f, 12f)
        }
    }
    val FolderPlus = icon("folderPlus") { // import: folder + plus badge
        stroke {
            moveTo(3.6f, 7.6f)
            curveTo(3.6f, 6.7f, 4.3f, 6f, 5.2f, 6f); lineTo(9.2f, 6f)
            lineTo(11f, 8.2f); lineTo(18.6f, 8.2f)
            curveTo(19.5f, 8.2f, 20.2f, 8.9f, 20.2f, 9.8f); lineTo(20.2f, 16.8f)
            curveTo(20.2f, 17.7f, 19.5f, 18.4f, 18.6f, 18.4f); lineTo(5.2f, 18.4f)
            curveTo(4.3f, 18.4f, 3.6f, 17.7f, 3.6f, 16.8f); close()
        }
        stroke {
            moveTo(17.6f, 2.8f); lineTo(17.6f, 6.4f)
            moveTo(15.8f, 4.6f); lineTo(19.4f, 4.6f)
        }
    }
}
