package com.optiversex.vantyr

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Writes Title / Description / Copyright / Artist into moov > udta as
 * iTunes (meta/ilst) items + QuickTime atoms + 3GPP boxes, so most phones and players can read them.
 * Port of the web engine's tag writer.
 */
object Mp4Tagger {
    const val TITLE = "Vantyr Optimized \u00B7 Optiverse X Method"
    const val DESC = "Patched by Optiverse X Method"
    const val COPYRIGHT = "\u00A9 Optiverse X \u00B7 optiversex.store"
    const val ARTIST = "Optiverse X Method"

    private val L1 = Charsets.ISO_8859_1
    private fun int4(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun short2(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte())

    private fun box(type: String, vararg parts: ByteArray): ByteArray {
        val body = ByteArrayOutputStream()
        parts.forEach { body.write(it) }
        val b = body.toByteArray()
        return int4(b.size + 8) + type.toByteArray(L1) + b
    }

    private fun item(t: String, v: String) = box(t, box("data", int4(1), int4(0), v.toByteArray(Charsets.UTF_8)))
    private fun qt(t: String, v: String): ByteArray {
        val b = v.toByteArray(Charsets.UTF_8)
        return box(t, short2(b.size), short2(0x55C4), b)
    }
    private fun gp(t: String, v: String) =
        box(t, int4(0), short2(0x55C4), v.toByteArray(Charsets.UTF_8), ByteArray(1))

    fun udta(): ByteArray = box(
        "udta",
        box(
            "meta", ByteArray(4),
            box("hdlr", int4(0), int4(0), "mdirappl".toByteArray(L1), ByteArray(9)),
            box(
                "ilst",
                item("\u00A9nam", TITLE), item("\u00A9ART", ARTIST), item("desc", DESC),
                item("\u00A9cmt", DESC), item("cprt", COPYRIGHT)
            )
        ),
        qt("\u00A9nam", TITLE), qt("\u00A9ART", ARTIST), qt("\u00A9cmt", DESC), qt("\u00A9cpy", COPYRIGHT),
        gp("titl", TITLE), gp("dscp", DESC), gp("perf", ARTIST)
    )

    private fun rd4(b: ByteArray, p: Int) =
        ((b[p].toInt() and 255) shl 24) or ((b[p + 1].toInt() and 255) shl 16) or
            ((b[p + 2].toInt() and 255) shl 8) or (b[p + 3].toInt() and 255)

    private fun wr4(b: ByteArray, p: Int, v: Int) {
        b[p] = (v ushr 24).toByte(); b[p + 1] = (v ushr 16).toByte(); b[p + 2] = (v ushr 8).toByte(); b[p + 3] = v.toByte()
    }

    /** Add [delta] to every stco / co64 chunk offset (needed only when moov sits before mdat). */
    private fun patchOffsets(buf: ByteArray, start: Int, end: Int, delta: Long) {
        var p = start
        while (p + 8 <= end) {
            val sz = rd4(buf, p)
            if (sz < 8 || p + sz > end) return
            when (String(buf, p + 4, 4, L1)) {
                "trak", "mdia", "minf", "stbl" -> patchOffsets(buf, p + 8, p + sz, delta)
                "stco" -> {
                    val n = rd4(buf, p + 12)
                    for (i in 0 until n) {
                        val o = p + 16 + 4 * i
                        val nv = (rd4(buf, o).toLong() and 0xFFFFFFFFL) + delta
                        require(nv in 0..0xFFFFFFFFL) { "Output too large for this file layout." }
                        wr4(buf, o, nv.toInt())
                    }
                }
                "co64" -> {
                    val n = rd4(buf, p + 12)
                    for (i in 0 until n) {
                        val o = p + 16 + 8 * i
                        val hi = rd4(buf, o).toLong() and 0xFFFFFFFFL
                        val lo = rd4(buf, o + 4).toLong() and 0xFFFFFFFFL
                        val nv = ((hi shl 32) or lo) + delta
                        wr4(buf, o, (nv ushr 32).toInt()); wr4(buf, o + 4, nv.toInt())
                    }
                }
            }
            p += sz
        }
    }

    fun inject(src: File, dst: File) {
        RandomAccessFile(src, "r").use { raf ->
            val len = raf.length()
            var pos = 0L
            var moovOff = -1L
            var moovSize = 0L
            var firstMdat = -1L
            while (pos + 8 <= len) {
                raf.seek(pos)
                val s32 = raf.readInt().toLong() and 0xFFFFFFFFL
                val tb = ByteArray(4); raf.readFully(tb)
                val t = String(tb, L1)
                var size = s32
                var hdr = 8
                if (s32 == 1L) { size = raf.readLong(); hdr = 16 } else if (s32 == 0L) size = len - pos
                if (size < hdr) break
                if (t == "moov") { moovOff = pos; moovSize = size; require(hdr == 8) { "Unsupported moov header." } }
                if (t == "mdat" && firstMdat < 0) firstMdat = pos
                pos += size
            }
            require(moovOff >= 0) { "moov atom not found." }

            val moov = ByteArray(moovSize.toInt())
            raf.seek(moovOff); raf.readFully(moov)

            // keep every child of moov except an old udta, then append ours
            val kept = ByteArrayOutputStream()
            var p = 8
            while (p + 8 <= moov.size) {
                val sz = rd4(moov, p)
                if (sz < 8 || p + sz > moov.size) break
                if (String(moov, p + 4, 4, L1) != "udta") kept.write(moov, p, sz)
                p += sz
            }
            kept.write(udta())
            val body = kept.toByteArray()
            val newSize = 8 + body.size
            val delta = newSize.toLong() - moovSize
            if (firstMdat > moovOff && delta != 0L) patchOffsets(body, 0, body.size, delta)
            val newMoov = int4(newSize) + "moov".toByteArray(L1) + body

            FileOutputStream(dst).use { out ->
                val ch = out.channel
                val inCh = raf.channel
                fun copy(from: Long, count: Long) {
                    var done = 0L
                    while (done < count) {
                        val n = inCh.transferTo(from + done, count - done, ch)
                        if (n <= 0) break
                        done += n
                    }
                }
                copy(0, moovOff)
                out.write(newMoov)
                copy(moovOff + moovSize, len - (moovOff + moovSize))
            }
        }
    }
}
