package com.miismail.voicecompressor.core

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

data class Tags(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val year: String? = null,
    val genre: String? = null,
    val track: String? = null,
) {
    val isEmpty: Boolean
        get() = listOf(title, artist, album, albumArtist, year, genre, track).all { it.isNullOrBlank() }
}

/**
 * Minimal ID3v2.3 writer (text frames only). v2.3 rather than v2.4 because it is
 * what Windows Explorer and most car/phone players read reliably — same choice as
 * the desktop app's `-id3v2_version 3`.
 */
object Id3v2 {
    private val LATIN1: Charset = Charsets.ISO_8859_1

    /** Returns the complete tag, or an empty array if there is nothing to write. */
    fun encode(tags: Tags): ByteArray {
        val frames = ByteArrayOutputStream()
        fun text(id: String, value: String?) {
            val v = value?.trim()
            if (!v.isNullOrEmpty()) frames.write(textFrame(id, v))
        }
        text("TIT2", tags.title)
        text("TPE1", tags.artist)
        text("TALB", tags.album)
        text("TPE2", tags.albumArtist)
        text("TYER", tags.year?.takeIf { it.length == 4 && it.all(Char::isDigit) })
        text("TCON", tags.genre)
        text("TRCK", tags.track)
        val body = frames.toByteArray()
        if (body.isEmpty()) return ByteArray(0)

        val out = ByteArrayOutputStream(10 + body.size)
        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0))
        out.write(syncSafe(body.size))
        out.write(body)
        return out.toByteArray()
    }

    private fun textFrame(id: String, value: String): ByteArray {
        val payload = if (LATIN1.newEncoder().canEncode(value)) {
            byteArrayOf(0) + value.toByteArray(LATIN1)
        } else {
            // Encoding 1: UTF-16 with BOM.
            byteArrayOf(1, 0xFF.toByte(), 0xFE.toByte()) + value.toByteArray(Charsets.UTF_16LE)
        }
        val out = ByteArrayOutputStream(10 + payload.size)
        out.write(id.toByteArray(LATIN1))
        out.write(bigEndian(payload.size))
        out.write(byteArrayOf(0, 0)) // flags
        out.write(payload)
        return out.toByteArray()
    }

    private fun bigEndian(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())

    private fun syncSafe(v: Int): ByteArray {
        require(v in 0..0x0FFFFFFF) { "tag too large" }
        return byteArrayOf(
            ((v ushr 21) and 0x7F).toByte(), ((v ushr 14) and 0x7F).toByte(),
            ((v ushr 7) and 0x7F).toByte(), (v and 0x7F).toByte(),
        )
    }

    /** Size of a leading ID3v2 tag (header included), or 0 if [data] doesn't start with one. */
    fun tagLength(data: ByteArray): Int {
        if (data.size < 10 || data[0] != 'I'.code.toByte() || data[1] != 'D'.code.toByte() || data[2] != '3'.code.toByte()) return 0
        var size = 0
        for (i in 6..9) size = (size shl 7) or (data[i].toInt() and 0x7F)
        return 10 + size
    }
}
