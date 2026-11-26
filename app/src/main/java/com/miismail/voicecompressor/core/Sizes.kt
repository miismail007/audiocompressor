package com.miismail.voicecompressor.core

import java.util.Locale
import kotlin.math.roundToInt

object Sizes {
    fun human(bytes: Long): String {
        if (bytes < 0) return "?"
        var size = bytes.toDouble()
        for (unit in listOf("B", "KB", "MB")) {
            if (size < 1024) {
                return if (unit == "B") "${bytes} B" else String.format(Locale.US, "%.1f %s", size, unit)
            }
            size /= 1024
        }
        return String.format(Locale.US, "%.1f GB", size)
    }

    /** Percentage saved, e.g. 10 MB -> 2.5 MB is 75. Null if the original size is unknown. */
    fun percentSaved(originalBytes: Long, outputBytes: Long): Int? {
        if (originalBytes <= 0) return null
        return ((1.0 - outputBytes.toDouble() / originalBytes) * 100).roundToInt()
    }

    /**
     * Skip rule carried over from the desktop app: if the source is already at or below
     * 32 kbps (typical for phone AMR/Opus voice notes), re-encoding makes it bigger and
     * worse, so the result is discarded. Unknown source size never skips.
     */
    fun shouldSkip(originalBytes: Long, outputBytes: Long): Boolean =
        originalBytes > 0 && outputBytes >= originalBytes

    fun duration(ms: Long): String {
        val totalSec = (ms + 500) / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }
}
