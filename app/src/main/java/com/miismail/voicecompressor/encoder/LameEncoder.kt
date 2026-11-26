package com.miismail.voicecompressor.encoder

import com.miismail.voicecompressor.core.VoiceSettings
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Thin wrapper over the native LAME encoder. Not thread-safe; one instance per file.
 *
 * Input is interleaved PCM straight from MediaCodec (16-bit or float, any channel
 * count). It is downmixed to mono natively and resampled by LAME to [outRate].
 */
class LameEncoder(
    inRate: Int,
    outRate: Int = VoiceSettings.SAMPLE_RATE,
    kbps: Int = VoiceSettings.BITRATE_KBPS,
    quality: Int = VoiceSettings.LAME_QUALITY,
) : AutoCloseable {

    private var handle: Long = nativeInit(inRate, outRate, kbps, quality)
    private var scratch: ByteBuffer = ByteBuffer.allocateDirect(64 * 1024).order(ByteOrder.nativeOrder())
    private var out = ByteArray(64 * 1024)

    init {
        if (handle == 0L) throw IOException("LAME rejected settings (input rate $inRate Hz)")
    }

    /** Encodes all remaining bytes of [pcm] and writes the MP3 data to [sink]. */
    fun encode(pcm: ByteBuffer, channels: Int, isFloat: Boolean, sink: OutputStream) {
        check(handle != 0L) { "encoder closed" }
        val bytes = pcm.remaining()
        if (bytes == 0) return
        if (scratch.capacity() < bytes) {
            scratch = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        }
        scratch.clear()
        scratch.put(pcm)
        val frames = bytes / ((if (isFloat) 4 else 2) * channels)
        val need = frames + frames / 4 + 7200
        if (out.size < need) out = ByteArray(need)
        val n = nativeEncode(handle, scratch, bytes, channels, isFloat, out)
        if (n < 0) throw IOException("LAME encode failed ($n)")
        sink.write(out, 0, n)
    }

    /** Flushes buffered audio. Call once, after the last [encode]. */
    fun flush(sink: OutputStream) {
        check(handle != 0L) { "encoder closed" }
        if (out.size < 7200) out = ByteArray(7200)
        val n = nativeFlush(handle, out)
        if (n < 0) throw IOException("LAME flush failed ($n)")
        sink.write(out, 0, n)
    }

    override fun close() {
        if (handle != 0L) {
            nativeClose(handle)
            handle = 0L
        }
    }

    companion object {
        init {
            System.loadLibrary("voicecompressor")
        }

        fun version(): String = nativeVersion()

        @JvmStatic private external fun nativeInit(inRate: Int, outRate: Int, kbps: Int, quality: Int): Long
        @JvmStatic private external fun nativeEncode(
            handle: Long, pcm: ByteBuffer, bytes: Int, channels: Int, isFloat: Boolean, out: ByteArray,
        ): Int
        @JvmStatic private external fun nativeFlush(handle: Long, out: ByteArray): Int
        @JvmStatic private external fun nativeClose(handle: Long)
        @JvmStatic private external fun nativeVersion(): String
    }
}
