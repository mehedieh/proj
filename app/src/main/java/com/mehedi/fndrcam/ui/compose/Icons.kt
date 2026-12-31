package com.mehedi.fndrcam.ui.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Original hand-authored icons, 24dp viewport, neutral grey stroke, white/dark via tint when active. */
private fun icon(name: String, filled: Boolean = false, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

private fun ImageVector.Builder.stroke(block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color.Transparent), stroke = SolidColor(Color(0xFF9A9A9A)),
        strokeLineWidth = 1.55f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        pathFillType = PathFillType.NonZero, pathBuilder = block)
}
private fun ImageVector.Builder.fill(block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) {
    path(fill = SolidColor(Color(0xFF9A9A9A)), pathBuilder = block)
}

object CamIcons {
    val Flash = icon("flash", true) { fill { moveTo(13.2f,2.8f); lineTo(5.2f,13.4f); lineTo(10.8f,13.4f); lineTo(9.6f,21.2f); lineTo(18.8f,10.2f); lineTo(13f,10.2f); close() } }
    val Flip = icon("flip") {
        stroke { moveTo(4f,8.2f); curveTo(4f,7.2f,4.8f,6.4f,5.8f,6.4f); lineTo(8f,6.4f); lineTo(9.4f,4.6f); lineTo(14.6f,4.6f); lineTo(16f,6.4f); lineTo(18.2f,6.4f); curveTo(19.2f,6.4f,20f,7.2f,20f,8.2f); lineTo(20f,17.2f); curveTo(20f,18.2f,19.2f,19f,18.2f,19f); lineTo(5.8f,19f); curveTo(4.8f,19f,4f,18.2f,4f,17.2f); close() }
        stroke { moveTo(15.4f,10.2f); curveTo(13.8f,8.6f,11.2f,8.8f,9.6f,10.6f); moveTo(9.2f,8.6f); lineTo(9.4f,11.6f); lineTo(12.3f,11.4f) }
        stroke { moveTo(8.6f,15.4f); curveTo(10.2f,17f,12.8f,16.8f,14.4f,15f); moveTo(14.8f,15.4f); lineTo(14.6f,12.4f); lineTo(11.7f,12.6f) }
    }
    val Grid = icon("grid", true) { for (r in 0..2) for (c in 0..2) { val x=6f+c*6f; val y=6f+r*6f; fill { moveTo(x-0.9f,y); arcTo(0.9f,0.9f,0f,false,true,x+0.9f,y); arcTo(0.9f,0.9f,0f,false,true,x-0.9f,y); close() } } }
    val Film = icon("film") {
        stroke { moveTo(7f,4.2f); lineTo(17f,4.2f); curveTo(18f,4.2f,18.8f,5f,18.8f,6f); lineTo(18.8f,18f); curveTo(18.8f,19f,18f,19.8f,17f,19.8f); lineTo(7f,19.8f); curveTo(6f,19.8f,5.2f,19f,5.2f,18f); lineTo(5.2f,6f); curveTo(5.2f,5f,6f,4.2f,7f,4.2f); close() }
        stroke { moveTo(8.6f,4.2f); lineTo(8.6f,19.8f); moveTo(15.4f,4.2f); lineTo(15.4f,19.8f) }
        fill { for (y in listOf(7f,10f,13f,16f)) { moveTo(6.2f,y); arcTo(0.55f,0.55f,0f,false,true,7.3f,y); arcTo(0.55f,0.55f,0f,false,true,6.2f,y); close(); moveTo(16.7f,y); arcTo(0.55f,0.55f,0f,false,true,17.8f,y); arcTo(0.55f,0.55f,0f,false,true,16.7f,y); close() } }
    }
    val Timer = icon("timer") {
        stroke { moveTo(9.4f,2.8f); lineTo(14.6f,2.8f); moveTo(12f,2.8f); lineTo(12f,5.4f) }
        stroke { moveTo(5f,13.4f); arcTo(7f,7f,0f,false,true,19f,13.4f); arcTo(7f,7f,0f,false,true,5f,13.4f); close(); moveTo(12f,13.4f); lineTo(12f,9.6f) }
    }
    val Gear = icon("gear") {
        stroke { moveTo(12f,8.2f); arcTo(3.8f,3.8f,0f,false,true,12f,15.8f); arcTo(3.8f,3.8f,0f,false,true,12f,8.2f); close() }
        stroke { for (a in 0 until 8) { val t=a*Math.PI/4; val x1=12f+6.4f*Math.cos(t).toFloat(); val y1=12f+6.4f*Math.sin(t).toFloat(); val x2=12f+8.2f*Math.cos(t).toFloat(); val y2=12f+8.2f*Math.sin(t).toFloat(); moveTo(x1,y1); lineTo(x2,y2) } }
    }
    val Centre = icon("centre") {
        stroke { moveTo(12f,3f); lineTo(12f,7f); moveTo(12f,17f); lineTo(12f,21f); moveTo(3f,12f); lineTo(7f,12f); moveTo(17f,12f); lineTo(21f,12f) }
        stroke { moveTo(8.5f,12f); arcTo(3.5f,3.5f,0f,false,true,15.5f,12f); arcTo(3.5f,3.5f,0f,false,true,8.5f,12f); close() }
    }
    val EyeOff = icon("eyeOff") {
        stroke { moveTo(3f,12f); curveTo(6f,6.5f,9f,4.8f,12f,4.8f); curveTo(15f,4.8f,18f,6.5f,21f,12f); curveTo(18f,17.5f,15f,19.2f,12f,19.2f); curveTo(9f,19.2f,6f,17.5f,3f,12f); close() }
        stroke { moveTo(4.5f,4.5f); lineTo(19.5f,19.5f) }
    }
    val Bulb = icon("bulb") {
        stroke { moveTo(9f,18f); lineTo(15f,18f); moveTo(10f,21f); lineTo(14f,21f) }
        stroke { moveTo(12f,3f); curveTo(8.7f,3f,6f,5.7f,6f,9f); curveTo(6f,11.4f,7.4f,12.8f,8.6f,14.2f); curveTo(9.3f,15f,9.6f,15.8f,9.6f,16.6f); lineTo(14.4f,16.6f); curveTo(14.4f,15.8f,14.7f,15f,15.4f,14.2f); curveTo(16.6f,12.8f,18f,11.4f,18f,9f); curveTo(18f,5.7f,15.3f,3f,12f,3f); close() }
    }
    val Ev = icon("ev") {
        stroke { moveTo(4f,5f); lineTo(20f,5f); lineTo(20f,19f); lineTo(4f,19f); close(); moveTo(4f,19f); lineTo(20f,5f) }
        fill { moveTo(7f,8f); lineTo(11f,8f); lineTo(7f,12f); close() }
    }
    val Check = icon("check") { stroke { moveTo(4.5f,12.5f); lineTo(9.5f,17.5f); lineTo(19.5f,6.5f) } }
    // Premium mini icons: same 1.55 stroke, round caps, 24 viewport.
    val Wb = icon("wb") { // thermometer
        stroke { moveTo(10f,4.6f); arcTo(2f,2f,0f,false,true,14f,4.6f); lineTo(14f,14.6f); arcTo(3.6f,3.6f,0f,false,true,10f,14.6f); close() }
        fill { moveTo(10.6f,17.8f); arcTo(1.4f,1.4f,0f,false,true,13.4f,17.8f); arcTo(1.4f,1.4f,0f,false,true,10.6f,17.8f); close() }
        stroke { moveTo(12f,16.4f); lineTo(12f,9f); moveTo(16.8f,7f); lineTo(19.4f,7f); moveTo(16.8f,10.4f); lineTo(19.4f,10.4f) }
    }
    val Sliders = icon("sliders") { // PRO plate
        stroke { moveTo(4f,7f); lineTo(20f,7f); moveTo(4f,12f); lineTo(20f,12f); moveTo(4f,17f); lineTo(20f,17f) }
        fill { for ((x,y) in listOf(15f to 7f, 8f to 12f, 16f to 17f)) { moveTo(x-1.7f,y); arcTo(1.7f,1.7f,0f,false,true,x+1.7f,y); arcTo(1.7f,1.7f,0f,false,true,x-1.7f,y); close() } }
    }
    val Minimal = icon("minimal") { // MIN plate: shutter dot in quiet ring
        stroke { moveTo(5f,12f); arcTo(7f,7f,0f,false,true,19f,12f); arcTo(7f,7f,0f,false,true,5f,12f); close() }
        fill { moveTo(10.4f,12f); arcTo(1.6f,1.6f,0f,false,true,13.6f,12f); arcTo(1.6f,1.6f,0f,false,true,10.4f,12f); close() }
    }
    val Gauge = icon("gauge") { // ADV plate
        stroke { moveTo(4.4f,17.6f); arcTo(8.4f,8.4f,0f,false,true,19.6f,17.6f) }
        stroke { moveTo(12f,17.6f); lineTo(16.2f,10.4f); moveTo(5.8f,14.8f); lineTo(7.4f,15.8f); moveTo(18.2f,14.8f); lineTo(16.6f,15.8f); moveTo(12f,7.6f); lineTo(12f,9.6f) }
        fill { moveTo(10.8f,17.6f); arcTo(1.2f,1.2f,0f,false,true,13.2f,17.6f); arcTo(1.2f,1.2f,0f,false,true,10.8f,17.6f); close() }
    }
    val Aperture = icon("aperture") { // NT / mode
        stroke { moveTo(5f,12f); arcTo(7f,7f,0f,false,true,19f,12f); arcTo(7f,7f,0f,false,true,5f,12f); close() }
        stroke { moveTo(12f,5f); lineTo(15.6f,11.2f); moveTo(18.1f,8.5f); lineTo(13.8f,13.4f); moveTo(18.1f,15.5f); lineTo(11.4f,14.6f); moveTo(12f,19f); lineTo(8.4f,12.8f); moveTo(5.9f,15.5f); lineTo(10.2f,10.6f); moveTo(5.9f,8.5f); lineTo(12.6f,9.4f) }
    }
    val Natural = icon("natural") { // NT leaf
        stroke { moveTo(5.4f,18.6f); curveTo(5.4f,11f,10f,5.6f,18.8f,5.2f); curveTo(18.4f,14f,13f,18.6f,5.4f,18.6f); close() }
        stroke { moveTo(5.4f,18.6f); curveTo(8.6f,14.4f,12.4f,10.6f,17f,7.2f) }
    }
    val Normal = icon("normal") { // NO plain frame
        stroke { moveTo(5f,7f); lineTo(19f,7f); lineTo(19f,17f); lineTo(5f,17f); close() }
        fill { moveTo(10.8f,12f); arcTo(1.2f,1.2f,0f,false,true,13.2f,12f); arcTo(1.2f,1.2f,0f,false,true,10.8f,12f); close() }
    }
    val Video = icon("video") { // MO
        stroke { moveTo(4f,8f); lineTo(15f,8f); lineTo(15f,16f); lineTo(4f,16f); close() }
        stroke { moveTo(15f,11.4f); lineTo(20f,8.4f); lineTo(20f,15.6f); lineTo(15f,12.6f) }
    }
    val Gallery = icon("gallery") {
        stroke { moveTo(4.6f,6f); lineTo(19.4f,6f); lineTo(19.4f,18f); lineTo(4.6f,18f); close() }
        stroke { moveTo(4.6f,15.6f); lineTo(9.4f,11.4f); lineTo(13f,14.4f); lineTo(15.6f,12.2f); lineTo(19.4f,15.4f) }
        fill { moveTo(15.8f,9.2f); arcTo(1.1f,1.1f,0f,false,true,18f,9.2f); arcTo(1.1f,1.1f,0f,false,true,15.8f,9.2f); close() }
    }
    val Layers = icon("layers") { // profile
        stroke { moveTo(12f,4.4f); lineTo(20f,8.6f); lineTo(12f,12.8f); lineTo(4f,8.6f); close() }
        stroke { moveTo(4.6f,12.8f); lineTo(12f,16.6f); lineTo(19.4f,12.8f); moveTo(4.6f,16.4f); lineTo(12f,20.2f); lineTo(19.4f,16.4f) }
    }
    val Expand = icon("expand") {
        stroke { moveTo(9f,4f); lineTo(4f,4f); lineTo(4f,9f); moveTo(15f,4f); lineTo(20f,4f); lineTo(20f,9f) }
        stroke { moveTo(9f,20f); lineTo(4f,20f); lineTo(4f,15f); moveTo(15f,20f); lineTo(20f,20f); lineTo(20f,15f) }
    }
    val Swap = icon("swap") { // action plate swap: two opposing arcs
        stroke { moveTo(19f,8f); curveTo(16f,5f,8f,5f,5f,8f); moveTo(5f,5.4f); lineTo(5f,8.6f); lineTo(8.2f,8.6f) }
        stroke { moveTo(5f,16f); curveTo(8f,19f,16f,19f,19f,16f); moveTo(19f,18.6f); lineTo(19f,15.4f); lineTo(15.8f,15.4f) }
    }
    val Cloud = icon("cloud", true) { fill { moveTo(7f,18f); curveTo(4.8f,18f,3.4f,16.4f,3.8f,14.4f); curveTo(4.2f,12.4f,6f,11.2f,8f,11.4f); curveTo(8.8f,8.6f,11.2f,6.8f,14f,7.2f); curveTo(16.8f,7.6f,18.6f,9.8f,18.4f,12.4f); curveTo(20.2f,13.2f,21f,15.4f,20f,16.8f); curveTo(19.4f,17.6f,18.4f,18f,17.2f,18f); close() } }
    val Hexagon = icon("hexagon") {
        stroke { moveTo(12f,3.6f); lineTo(19f,7.8f); lineTo(19f,16.2f); lineTo(12f,20.4f); lineTo(5f,16.2f); lineTo(5f,7.8f); close() }
        fill { moveTo(10.8f,12f); arcTo(1.2f,1.2f,0f,false,true,13.2f,12f); arcTo(1.2f,1.2f,0f,false,true,10.8f,12f); close() }
    }
    val Lock = icon("lock") {
        stroke { moveTo(6f,11f); lineTo(18f,11f); lineTo(18f,20f); lineTo(6f,20f); close() }
        stroke { moveTo(8.6f,11f); lineTo(8.6f,8f); curveTo(8.6f,5.8f,10.2f,4.2f,12f,4.2f); curveTo(13.8f,4.2f,15.4f,5.8f,15.4f,8f); lineTo(15.4f,11f) }
    }
    val Cube = icon("cube") {
        stroke { moveTo(12f,3.8f); lineTo(19.4f,8f); lineTo(19.4f,16f); lineTo(12f,20.2f); lineTo(4.6f,16f); lineTo(4.6f,8f); close() }
        stroke { moveTo(4.6f,8f); lineTo(12f,12.2f); lineTo(19.4f,8f); moveTo(12f,12.2f); lineTo(12f,20.2f) }
    }
    val CameraSmall = icon("cameraSmall") {
        stroke { moveTo(4f,8.4f); lineTo(8f,8.4f); lineTo(9.6f,6.2f); lineTo(14.4f,6.2f); lineTo(16f,8.4f); lineTo(20f,8.4f); lineTo(20f,18f); lineTo(4f,18f); close() }
        fill { moveTo(10.2f,13.2f); arcTo(1.8f,1.8f,0f,false,true,13.8f,13.2f); arcTo(1.8f,1.8f,0f,false,true,10.2f,13.2f); close() }
    }
    val TripleCircles = icon("tripleCircles") { // reference oval button: three interlocking rings
        stroke { moveTo(8.4f,9.6f); arcTo(3.6f,3.6f,0f,false,true,15.6f,9.6f); arcTo(3.6f,3.6f,0f,false,true,8.4f,9.6f); close() }
        stroke { moveTo(4.8f,15.6f); arcTo(3.6f,3.6f,0f,false,true,12f,15.6f); arcTo(3.6f,3.6f,0f,false,true,4.8f,15.6f); close() }
        stroke { moveTo(12f,15.6f); arcTo(3.6f,3.6f,0f,false,true,19.2f,15.6f); arcTo(3.6f,3.6f,0f,false,true,12f,15.6f); close() }
    }
    val Clock = icon("clock") { // reference timer: plain clock face, hands to ~4
        stroke { moveTo(4.6f,12f); arcTo(7.4f,7.4f,0f,false,true,19.4f,12f); arcTo(7.4f,7.4f,0f,false,true,4.6f,12f); close() }
        stroke { moveTo(12f,7.6f); lineTo(12f,12f); lineTo(15.4f,13.8f) }
    }
    val Ring = icon("ring") { // reference flip circle: single white ring
        stroke { moveTo(6.4f,12f); arcTo(5.6f,5.6f,0f,false,true,17.6f,12f); arcTo(5.6f,5.6f,0f,false,true,6.4f,12f); close() }
    }
}
