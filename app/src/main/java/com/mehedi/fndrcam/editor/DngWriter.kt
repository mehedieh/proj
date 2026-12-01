package com.mehedi.fndrcam.editor

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.pow

/**
 * Writes a finished (developed) photo as a "linear DNG": 16-bit linear RGB, PhotometricInterpretation
 * LinearRaw, with sRGB primaries described by ColorMatrix1 (D65) so raw editors (Lightroom, Snapseed,
 * the phone gallery) show the same colours.
 *
 * Layout (what phone galleries expect):
 *   IFD0      small RGB thumbnail + camera / DNG tags, SubIFDs → [raw, preview]
 *   SubIFD A  the full image, 16-bit linear RGB, uncompressed strips (NewSubFileType 0)
 *   SubIFD B  a JPEG preview (NewSubFileType 1, Compression 7)
 *
 * Pure Kotlin (no Android) so it is unit-tested. The full image is streamed: no 16-bit copy in memory.
 */
object DngWriter {

    class Meta(val make: String = "CKMRA", val model: String = "CKMRA editor", val software: String = "CKMRA",
               val dateTime: String = "", val orientation: Int = 1)

    // TIFF field types
    private const val BYTE = 1; private const val ASCII = 2; private const val SHORT = 3; private const val LONG = 4
    private const val RATIONAL = 5; private const val SRATIONAL = 10

    private class Entry(val tag: Int, val type: Int, val count: Int, val data: ByteArray)

    private class Ifd(val entries: MutableList<Entry> = ArrayList()) {
        var offset = 0L
        var extraOffset = 0L
        fun size() = 2 + entries.size * 12 + 4
        fun extraSize() = entries.sumOf { if (it.data.size > 4) pad(it.data.size) else 0 }
    }

    private fun pad(n: Int) = (n + 1) and 1.inv()
    private fun le(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    private fun shorts(vararg v: Int) = le(v.size * 2).apply { v.forEach { putShort(it.toShort()) } }.array()
    private fun longs(vararg v: Long) = le(v.size * 4).apply { v.forEach { putInt(it.toInt()) } }.array()
    private fun ascii(s: String) = (s + "\u0000").toByteArray(Charsets.US_ASCII)
    private fun srational(vararg v: Double) = le(v.size * 8).apply { v.forEach { putInt((it * 10000).toInt()); putInt(10000) } }.array()
    private fun rational(vararg v: Double) = le(v.size * 8).apply { v.forEach { putInt((it * 10000).toInt()); putInt(10000) } }.array()

    private fun Ifd.short(tag: Int, vararg v: Int) = entries.add(Entry(tag, SHORT, v.size, shorts(*v)))
    private fun Ifd.long(tag: Int, vararg v: Long) = entries.add(Entry(tag, LONG, v.size, longs(*v)))
    private fun Ifd.ascii(tag: Int, s: String) { val b = ascii(s); entries.add(Entry(tag, ASCII, b.size, b)) }
    private fun Ifd.bytes(tag: Int, vararg v: Int) = entries.add(Entry(tag, BYTE, v.size, ByteArray(v.size) { v[it].toByte() }))

    /** sRGB 8-bit → linear 16-bit. */
    val LINEAR16 = IntArray(256) { i ->
        val c = i / 255.0
        val l = if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        (l * 65535.0 + 0.5).toInt().coerceIn(0, 65535)
    }

    /**
     * @param px      the developed photo, ARGB
     * @param thumb   small ARGB thumbnail (≤ 256 px) for IFD0
     * @param preview JPEG bytes of a larger preview (≈1024 px), or null
     */
    fun write(out: OutputStream, px: IntArray, w: Int, h: Int,
              thumb: IntArray, tw: Int, th: Int, preview: ByteArray?, pw: Int, ph: Int, meta: Meta = Meta()) {
        require(px.size == w * h && thumb.size == tw * th)
        val rowsPerStrip = 64
        val strips = (h + rowsPerStrip - 1) / rowsPerStrip
        val stripBytes = LongArray(strips) { s -> (minOf(rowsPerStrip, h - s * rowsPerStrip) * w * 6).toLong() }

        val ifd0 = Ifd(); val raw = Ifd(); val prev = Ifd()
        val subs = if (preview != null) 2 else 1

        // ---- IFD0: thumbnail + main tags (sorted by tag when written)
        ifd0.long(254, 1)                                   // NewSubFileType: reduced resolution
        ifd0.long(256, tw.toLong()); ifd0.long(257, th.toLong())
        ifd0.short(258, 8, 8, 8); ifd0.short(259, 1); ifd0.short(262, 2)
        ifd0.ascii(271, meta.make); ifd0.ascii(272, meta.model)
        ifd0.long(273, 0)                                   // StripOffsets (patched)
        ifd0.short(274, meta.orientation); ifd0.short(277, 3)
        ifd0.long(278, th.toLong()); ifd0.long(279, (tw * th * 3).toLong())
        ifd0.short(284, 1)
        ifd0.ascii(305, meta.software)
        if (meta.dateTime.isNotEmpty()) ifd0.ascii(306, meta.dateTime)
        ifd0.entries.add(Entry(330, LONG, subs, longs(*LongArray(subs))))       // SubIFDs (patched)
        ifd0.bytes(50706, 1, 4, 0, 0)                       // DNGVersion 1.4
        ifd0.bytes(50707, 1, 1, 0, 0)                       // DNGBackwardVersion 1.1
        ifd0.ascii(50708, "CKMRA Linear sRGB")              // UniqueCameraModel
        // ColorMatrix1: XYZ (D65) → linear sRGB, i.e. the "camera" is sRGB
        ifd0.entries.add(Entry(50721, SRATIONAL, 9, srational(
            3.2406, -1.5372, -0.4986, -0.9689, 1.8758, 0.0415, 0.0557, -0.2040, 1.0570)))
        ifd0.entries.add(Entry(50728, RATIONAL, 3, rational(1.0, 1.0, 1.0)))    // AsShotNeutral
        ifd0.short(50778, 21)                               // CalibrationIlluminant1 = D65

        // ---- raw: 16-bit linear RGB
        raw.long(254, 0)
        raw.long(256, w.toLong()); raw.long(257, h.toLong())
        raw.short(258, 16, 16, 16); raw.short(259, 1); raw.short(262, 34892)    // LinearRaw
        raw.entries.add(Entry(273, LONG, strips, longs(*LongArray(strips))))      // patched
        raw.short(277, 3); raw.long(278, rowsPerStrip.toLong())
        raw.entries.add(Entry(279, LONG, strips, longs(*stripBytes)))
        raw.short(284, 1)
        raw.entries.add(Entry(50717, LONG, 3, longs(65535, 65535, 65535)))       // WhiteLevel

        // ---- preview JPEG
        if (preview != null) {
            prev.long(254, 1)
            prev.long(256, pw.toLong()); prev.long(257, ph.toLong())
            prev.short(258, 8, 8, 8); prev.short(259, 7); prev.short(262, 6)     // JPEG, YCbCr
            prev.long(273, 0); prev.short(277, 3); prev.long(278, ph.toLong()); prev.long(279, preview.size.toLong())
            prev.short(284, 1)
        }

        val ifds = if (preview != null) listOf(ifd0, raw, prev) else listOf(ifd0, raw)
        for (i in ifds) i.entries.sortBy { it.tag }

        // ---- layout: header, IFDs (+ their out-of-line values), thumbnail, preview, raw strips
        var pos = 8L
        for (i in ifds) { i.offset = pos; pos += i.size(); i.extraOffset = pos; pos += i.extraSize() }
        val thumbOff = pos; pos += pad(tw * th * 3)
        val prevOff = pos; if (preview != null) pos += pad(preview.size)
        val rawOff = pos

        fun patch(ifd: Ifd, tag: Int, vals: LongArray) {
            val i = ifd.entries.indexOfFirst { it.tag == tag }
            ifd.entries[i] = Entry(tag, LONG, vals.size, longs(*vals))
        }
        patch(ifd0, 273, longArrayOf(thumbOff))
        patch(ifd0, 330, if (preview != null) longArrayOf(raw.offset, prev.offset) else longArrayOf(raw.offset))
        var so = rawOff
        patch(raw, 273, LongArray(strips) { s -> val o = so; so += stripBytes[s]; o })
        if (preview != null) patch(prev, 273, longArrayOf(prevOff))

        // ---- write
        val o = java.io.BufferedOutputStream(out, 1 shl 16)
        o.write(byteArrayOf(0x49, 0x49, 42, 0)); o.write(longs(ifd0.offset))
        for ((k, ifd) in ifds.withIndex()) {
            val head = le(ifd.size())
            head.putShort(ifd.entries.size.toShort())
            var extra = ifd.extraOffset
            val extras = java.io.ByteArrayOutputStream()
            for (e in ifd.entries) {
                head.putShort(e.tag.toShort()); head.putShort(e.type.toShort()); head.putInt(e.count)
                if (e.data.size <= 4) { head.put(e.data); repeat(4 - e.data.size) { head.put(0) } }
                else {
                    head.putInt(extra.toInt())
                    extras.write(e.data); if (e.data.size % 2 == 1) extras.write(0)
                    extra += pad(e.data.size)
                }
            }
            head.putInt(0)    // IFD0 chains nothing (sub-IFDs are referenced by tag 330)
            o.write(head.array()); o.write(extras.toByteArray())
            @Suppress("UNUSED_VARIABLE") val unused = k
        }
        // thumbnail (8-bit RGB)
        val tb = ByteArray(pad(tw * th * 3))
        for (i in thumb.indices) { val c = thumb[i]; tb[i * 3] = (c shr 16).toByte(); tb[i * 3 + 1] = (c shr 8).toByte(); tb[i * 3 + 2] = c.toByte() }
        o.write(tb)
        if (preview != null) { o.write(preview); if (preview.size % 2 == 1) o.write(0) }
        // raw strips, row by row: 16-bit little-endian linear RGB
        val row = le(w * 6)
        for (y in 0 until h) {
            row.clear()
            val base = y * w
            for (x in 0 until w) {
                val c = px[base + x]
                row.putShort(LINEAR16[(c shr 16) and 255].toShort())
                row.putShort(LINEAR16[(c shr 8) and 255].toShort())
                row.putShort(LINEAR16[c and 255].toShort())
            }
            o.write(row.array(), 0, w * 6)
        }
        o.flush()
    }
}
