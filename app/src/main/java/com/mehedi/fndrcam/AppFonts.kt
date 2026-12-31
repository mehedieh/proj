package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Typeface

/**
 * App-wide Inter typefaces (SIL Open Font License 1.1; licence in
 * res/raw/inter_license.txt). Inter is the closest freely bundleable
 * SF Pro-like family: SF Pro itself cannot be redistributed in an Android app.
 * Fonts are subset to Latin + the symbols the UI uses to keep the APK lean.
 */
object AppFonts {
    private val cache = HashMap<Int, Typeface>()

    private fun load(ctx: Context, resId: Int): Typeface = synchronized(cache) {
        cache.getOrPut(resId) {
            try {
                ctx.applicationContext.resources.getFont(resId)
            } catch (e: Exception) {
                Typeface.DEFAULT
            }
        }
    }

    fun light(ctx: Context): Typeface = load(ctx, R.font.inter_light)
    fun regular(ctx: Context): Typeface = load(ctx, R.font.inter_regular)
    fun medium(ctx: Context): Typeface = load(ctx, R.font.inter_medium)
    fun semiBold(ctx: Context): Typeface = load(ctx, R.font.inter_semibold)
    fun bold(ctx: Context): Typeface = load(ctx, R.font.inter_bold)
}
