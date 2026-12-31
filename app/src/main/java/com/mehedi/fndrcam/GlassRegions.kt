package com.mehedi.fndrcam

import java.util.concurrent.atomic.AtomicInteger

/**
 * Registry of Liquid Glass control bounds, written by Compose (window coordinates, px)
 * and read by the GL renderer each frame. The snapshot is an immutable list swapped
 * atomically on change, so the GL thread never locks and never allocates per frame.
 * Screen-only: capture never reads this.
 */
object GlassRegions {
    data class Region(
        val id: Int,
        val x: Float, val y: Float, val w: Float, val h: Float,
        val radius: Float,
        val press: Float = 0f,
        val amber: Boolean = false
    )

    private val ids = AtomicInteger(1)
    private val lock = Any()
    private val byId = LinkedHashMap<Int, Region>()

    @Volatile var snapshot: List<Region> = emptyList()
        private set

    /** Window position of the GL surface's top-left corner, set by MainActivity on layout. */
    @Volatile var originX = 0f
    @Volatile var originY = 0f

    fun nextId(): Int = ids.getAndIncrement()

    fun upsert(region: Region) {
        synchronized(lock) {
            val old = byId[region.id]
            if (old != null &&
                kotlin.math.abs(old.x - region.x) < 1f && kotlin.math.abs(old.y - region.y) < 1f &&
                kotlin.math.abs(old.w - region.w) < 1f && kotlin.math.abs(old.h - region.h) < 1f &&
                kotlin.math.abs(old.radius - region.radius) < 1f &&
                kotlin.math.abs(old.press - region.press) < 0.04f && old.amber == region.amber
            ) return
            byId[region.id] = region
            // Cap regions for the shader uniform budget; last registered (topmost) win.
            snapshot = byId.values.toList().takeLast(MAX_REGIONS)
        }
    }

    fun remove(id: Int) {
        synchronized(lock) {
            if (byId.remove(id) != null) snapshot = byId.values.toList().takeLast(MAX_REGIONS)
        }
    }

    const val MAX_REGIONS = 24
}
