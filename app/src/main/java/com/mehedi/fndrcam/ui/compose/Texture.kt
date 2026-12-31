package com.mehedi.fndrcam.ui.compose

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp

/**
 * Reference matte texture: deep-black / charcoal surfaces are never flat.
 * A very fine, deterministic, tileable grain (static, cached per size, drawn
 * as two point batches) sits over a subtle vertical tonal falloff. Raised
 * controls get a soft inner top highlight and bottom shadow; recessed wells
 * invert that. No gloss, no blur, no translucency, no colour.
 */
object MatteTexture {
    /** Tile edge in px; the pattern repeats seamlessly at this period. */
    const val TILE_PX = 256f
    const val GRAIN_LIGHT_ALPHA = 0.045f
    const val GRAIN_DARK_ALPHA = 0.055f
    const val HIGHLIGHT_ALPHA = 0.13f
    const val INNER_SHADOW_ALPHA = 0.42f

    // One fixed tile of grain: (x, y in 0..1, isLight). Same seed everywhere
    // so deck, buttons and sheets share one material.
    val tile: List<Triple<Float, Float, Boolean>> by lazy {
        var s = 0x2F6E2B1
        fun next(): Float {
            s = s * 1103515245 + 12345
            return ((s ushr 16) and 0x7FFF) / 32767f
        }
        List(1100) { i -> Triple(next(), next(), i % 2 == 0) }
    }
}

/**
 * Fine matte grain over the surface painted before this modifier.
 * Caller clips to the control shape first. Points are cached per size;
 * drawing is two drawPoints batches, so there is no per-frame allocation.
 */
fun Modifier.matteGrain(
    lightAlpha: Float = MatteTexture.GRAIN_LIGHT_ALPHA,
    darkAlpha: Float = MatteTexture.GRAIN_DARK_ALPHA
): Modifier = drawWithCache {
    val tile = MatteTexture.TILE_PX
    val light = ArrayList<Offset>()
    val dark = ArrayList<Offset>()
    var ty = 0f
    while (ty < size.height + tile) {
        var tx = 0f
        while (tx < size.width + tile) {
            for ((fx, fy, isLight) in MatteTexture.tile) {
                val p = Offset(tx + fx * tile, ty + fy * tile)
                if (p.x <= size.width && p.y <= size.height) {
                    if (isLight) light.add(p) else dark.add(p)
                }
            }
            tx += tile
        }
        ty += tile
    }
    val lightColor = Color.White.copy(alpha = lightAlpha)
    val darkColor = Color.Black.copy(alpha = darkAlpha)
    val w = 1.05f
    onDrawBehind {
        if (dark.isNotEmpty()) drawPoints(dark, PointMode.Points, darkColor, w, StrokeCap.Round)
        if (light.isNotEmpty()) drawPoints(light, PointMode.Points, lightColor, w, StrokeCap.Round)
    }
}

/** Charcoal deck body: subtle vertical falloff + grain, like the reference phone body. */
fun Modifier.matteDeck(): Modifier = this
    .background(Brush.verticalGradient(listOf(CamTokens.DeckTop, CamTokens.DeckBottom)))
    .matteGrain()

/** Deep-black ground with grain (never flat pure black). */
fun Modifier.matteGround(): Modifier = this
    .background(Brush.verticalGradient(listOf(CamTokens.BgTop, CamTokens.BgBottom)))
    .matteGrain(lightAlpha = 0.022f, darkAlpha = 0.030f)

/**
 * Physical edge treatment inside [shape]: raised controls catch a soft
 * highlight along the top inner edge and shade at the bottom; recessed
 * wells shadow at the top and catch light at the bottom. Light faces
 * (selected / shutter) use dark shading instead of white.
 */
fun Modifier.matteInnerEdge(
    shape: Shape,
    recessed: Boolean = false,
    lightFace: Boolean = false
): Modifier = drawWithContent {
    drawContent()
    if (size.width <= 0f || size.height <= 0f) return@drawWithContent
    val outline = shape.createOutline(size, layoutDirection, this)
    val stroke = Stroke(1.4.dp.toPx())
    val topColor = when {
        recessed -> Color.Black.copy(alpha = MatteTexture.INNER_SHADOW_ALPHA)
        lightFace -> Color.White.copy(alpha = 0.55f)
        else -> Color.White.copy(alpha = MatteTexture.HIGHLIGHT_ALPHA)
    }
    val bottomColor = when {
        recessed -> Color.White.copy(alpha = MatteTexture.HIGHLIGHT_ALPHA)
        lightFace -> Color.Black.copy(alpha = 0.16f)
        else -> Color.Black.copy(alpha = 0.34f)
    }
    val band = minOf(size.height * 0.34f, 14.dp.toPx())
    clipRect(top = 0f, bottom = band) { strokeOutline(outline, topColor, stroke) }
    clipRect(top = size.height - band, bottom = size.height) {
        strokeOutline(outline, bottomColor, stroke)
    }
}

/** Stroke a shape [Outline] (DrawScope has no drawOutline in this Compose version). */
private fun DrawScope.strokeOutline(outline: Outline, color: Color, stroke: Stroke) {
    when (outline) {
        is Outline.Rectangle -> drawRect(color, outline.rect.topLeft, outline.rect.size, style = stroke)
        is Outline.Rounded -> drawRoundRect(
            color,
            Offset(outline.roundRect.left, outline.roundRect.top),
            Size(outline.roundRect.width, outline.roundRect.height),
            outline.roundRect.topLeftCornerRadius,
            style = stroke
        )
        is Outline.Generic -> drawPath(outline.path, color, style = stroke)
    }
}
