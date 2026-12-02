package com.mehedi.fndrcam

import android.content.Context
import android.graphics.BitmapFactory
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * A 64x64x64 colour lookup table read from a 512x512 LUT PNG (8x8 tiles of 64x64, tile = blue,
 * column = red, row = green). Applies trilinear interpolation on the CPU so full-resolution
 * stills get exactly the same look as the GPU preview.
 */
class LutTable private constructor(private val core: LutCore) {

    /** @param strength 0..1 blend between the original colour and the look. */
    fun apply(px: IntArray, count: Int, strength: Float = 1f) {
        if (count <= 0 || strength <= 0.001f) return
        val s256 = (strength.coerceIn(0f, 1f) * 256f + 0.5f).toInt()
        val parts = THREADS
        val chunk = (count + parts - 1) / parts
        val tasks = ArrayList<Callable<Unit>>(parts)
        for (t in 0 until parts) {
            val start = t * chunk
            val end = minOf(count, start + chunk)
            if (start >= end) break
            tasks.add(Callable { core.applyRange(px, start, end, s256) })
        }
        pool.invokeAll(tasks)
    }

    companion object {
        private val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        private val pool = Executors.newFixedThreadPool(THREADS)
        /**
         * Decoded tables (786 KB each), least recently used dropped first. With ~40 looks the
         * recipe-strip previews touch all of them; keep them all on big heaps, a dozen on small ones.
         */
        private val CAPACITY = if (Runtime.getRuntime().maxMemory() >= (384L shl 20)) 48 else 12
        private val cache = object : LinkedHashMap<String, LutTable>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LutTable>?) = size > CAPACITY
        }

        fun evict(source: String) = synchronized(cache) { cache.remove(source) }

        /** @param source a [Look.source]: "asset:<name>" or "file:<path>". */
        fun load(context: Context, source: String): LutTable = synchronized(cache) {
            cache.getOrPut(source) {
                val bmp = LutLibrary.open(context, source).use { BitmapFactory.decodeStream(it) }
                    ?: throw IllegalStateException("Could not read LUT")
                require(bmp.width >= 512 && bmp.height >= 512) { "LUT image must be 512x512" }
                val w = bmp.width
                val h = bmp.height
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)
                bmp.recycle()
                LutTable(LutCore.fromTiles(px, w))
            }
        }
    }
}
