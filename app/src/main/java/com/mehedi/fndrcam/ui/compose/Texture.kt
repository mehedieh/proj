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
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp

/**
 * Button material (Mehedi v24, reference definitive): deep charcoal-black
 * matte finish with fine uniform micro-grain, soft recessed inner shading
 * and gentle edge ambient occlusion on every interactive surface. Raised
 * keys catch a whisper of top light and shade at the bottom; recessed
 * wells invert. No gloss, glass, blur, transparency or plastic sheen.
 * Layout, shapes and typography are untouched — material only.
 */
object MatteTexture {
    /** Tile edge in px; the pattern repeats seamlessly at this period. */
    const val TILE_PX = 256f
    const val GRAIN_LIGHT_ALPHA = 0.055f
    const val GRAIN_DARK_ALPHA = 0.075f
    const val HIGHLIGHT_ALPHA = 0.075f
    const val INNER_SHADOW_ALPHA = 0.34f

    // One fixed tile of grain: (x, y in 0..1, isLight). Same seed everywhere
    // so deck, buttons and sheets share one material.
    val tile: List<Triple<Float, Float, Boolean>> by lazy {
        var s = 0x2F6E2B1
        fun next(): Float {
            s = s * 1103515245 + 12345
            return ((s ushr 16) and 0x7FFF) / 32767f
        }
        List(2600) { i -> Triple(next(), next(), i % 2 == 0) }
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
    // Deterministic micro-grain: one shared tile, repeated at a fixed
    // period so every control carries the identical material. Points are
    // built once per size (cached), drawn as two batches — no per-frame
    // allocation, no random flicker between recompositions.
    val tile = MatteTexture.TILE_PX
    val light = ArrayList<Offset>()
    val dark = ArrayList<Offset>()
    var oy = 0f
    while (oy < size.height) {
        var ox = 0f
        while (ox < size.width) {
            for ((fx, fy, isLight) in MatteTexture.tile) {
                val pt = Offset(ox + fx * tile, oy + fy * tile)
                if (pt.x < size.width && pt.y < size.height) {
                    if (isLight) light.add(pt) else dark.add(pt)
                }
            }
            ox += tile
        }
        oy += tile
    }
    val lightColor = Color.White.copy(alpha = lightAlpha)
    val darkColor = Color.Black.copy(alpha = darkAlpha)
    onDrawWithContent {
        drawContent()
        // ~1px specks: fine enough to read as texture, never as noise.
        drawPoints(light, PointMode.Points, lightColor, strokeWidth = 1.15f, cap = StrokeCap.Round)
        drawPoints(dark, PointMode.Points, darkColor, strokeWidth = 1.15f, cap = StrokeCap.Round)
    }
}

/** Charcoal deck body: deep matte field with micro-grain. */
fun Modifier.matteDeck(): Modifier = this
    .background(Brush.verticalGradient(listOf(CamTokens.DeckTop, CamTokens.DeckBottom)))
    .matteGrain(lightAlpha = 0.040f, darkAlpha = 0.060f)

/**
 * Professional plate field: deep black with a whisper of top light
 * (#101010 -> #070707), clearly darker than the lighter lower band.
 */
fun Modifier.plateField(): Modifier = this
    .background(Brush.verticalGradient(listOf(CamTokens.PlateTop, CamTokens.PlateBottom)))
    .matteGrain(lightAlpha = 0.045f, darkAlpha = 0.065f)

/**
 * Bronze field: warm subtle tonal variation top-to-bottom, no grain,
 * no gloss — machined metal, not a flat sticker and not noisy.
 */
fun Modifier.bronzeField(): Modifier = this
    .background(
        Brush.verticalGradient(
            listOf(CamTokens.BronzeHi, CamTokens.BronzeMid, CamTokens.BronzeLo)
        )
    )
    .matteGrain(lightAlpha = 0.035f, darkAlpha = 0.050f)

/** Deep matte ground, same micro-grain material as the controls. */
fun Modifier.matteGround(): Modifier = this
    .background(Brush.verticalGradient(listOf(CamTokens.BgTop, CamTokens.BgBottom)))
    .matteGrain(lightAlpha = 0.035f, darkAlpha = 0.055f)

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
    val stroke = Stroke(0.8.dp.toPx())
    val topColor = when {
        recessed -> Color.Black.copy(alpha = MatteTexture.INNER_SHADOW_ALPHA)
        lightFace -> Color.White.copy(alpha = 0.45f)
        else -> Color.White.copy(alpha = MatteTexture.HIGHLIGHT_ALPHA)
    }
    val bottomColor = when {
        recessed -> Color.White.copy(alpha = MatteTexture.HIGHLIGHT_ALPHA)
        lightFace -> Color.Black.copy(alpha = 0.13f)
        else -> Color.Black.copy(alpha = 0.26f)
    }
    val band = minOf(size.height * 0.34f, 14.dp.toPx())
    clipRect(top = 0f, bottom = band) { strokeOutline(outline, topColor, stroke) }
    clipRect(top = size.height - band, bottom = size.height) {
        strokeOutline(outline, bottomColor, stroke)
    }
    // Gentle ambient occlusion: two further inset strokes fading inward,
    // so the edge reads as a soft recessed shadow, not a hard outline.
    val ao = if (lightFace) 0.10f else 0.20f
    for (i in 1..2) {
        val inset = i * 1.6.dp.toPx()
        if (size.width <= inset * 2 || size.height <= inset * 2) break
        val inner = shape.createOutline(
            Size(size.width - inset * 2, size.height - inset * 2), layoutDirection, this
        )
        val fade = ao * (1f - i * 0.38f)
        clipRect(left = inset, top = inset, right = size.width - inset, bottom = size.height - inset) {
            // translate via nested clip approximation: stroke offset outline
            withTransform({ translate(inset, inset) }) {
                strokeOutline(inner, Color.Black.copy(alpha = fade), Stroke(1.4.dp.toPx()))
            }
        }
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
