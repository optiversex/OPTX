package com.optiversex.vantyr

/** What Vantyr decides per video (port of the web engine's rules). */
data class Source(val width: Int, val height: Int, val bitrate: Long, val mime: String, val hdr: Boolean)

sealed class Action {
    /** Video stream is copied byte for byte (fast, no quality loss). */
    object Copy : Action()
    /** HEVC GPU re-encode at this bitrate (bits per second). */
    class Encode(val bps: Long) : Action()
    /** HDR / Dolby Vision: the file is kept exactly as it is. */
    object Untouched : Action()
}

object Plan {
    const val AUTO = 0
    const val ORIGINAL = 1
    const val CUSTOM = 2

    /** Content-aware target between 15.5 and 20 Mbps (bigger frames / denser source get more bits). */
    fun autoMbps(bitrate: Long, w: Int, h: Int): Double {
        val q = (w.toDouble() * h).let { if (it <= 0) 2073600.0 else it }
        val rs = ((q - 921600.0) / (8294400.0 - 921600.0)).coerceIn(0.0, 1.0)
        val dn = ((bitrate / q - 4.0) / 20.0).coerceIn(0.0, 1.0)
        val v = (15.5 + 4.5 * (0.5 * rs + 0.5 * dn)).coerceIn(15.5, 20.0)
        return Math.round(v * 10.0) / 10.0
    }

    fun decide(s: Source, mode: Int, customMbps: Double): Action {
        if (s.hdr) return Action.Untouched
        if (mode == ORIGINAL) return Action.Copy
        // Like the web engine: H.264 is passed through, only HEVC can be re-encoded.
        if (s.mime != "video/hevc") return Action.Copy
        if (mode == CUSTOM) {
            val bps = customMbps * 1_000_000.0
            if (s.bitrate > 0 && bps > s.bitrate * 1.0005) {
                throw IllegalArgumentException(
                    "Custom bitrate can't be higher than the original (" + (s.bitrate / 1000) + " kb/s)."
                )
            }
            return if (s.bitrate <= 0 || bps < s.bitrate * 0.99) Action.Encode(bps.toLong()) else Action.Copy
        }
        if (s.bitrate <= 0) return Action.Copy
        val target = autoMbps(s.bitrate, s.width, s.height) * 1_000_000.0
        return if (target >= s.bitrate * 0.95) Action.Copy else Action.Encode(target.toLong())
    }
}
