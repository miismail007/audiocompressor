package com.miismail.voicecompressor.core

/** Decodes the 4-byte header of an MPEG audio frame. Used to verify encoder output. */
data class Mp3FrameHeader(
    /** 1.0, 2.0 or 2.5 */
    val mpegVersion: Double,
    val layer: Int,
    val bitrateKbps: Int,
    val sampleRate: Int,
    val mono: Boolean,
) {
    companion object {
        private val BITRATE_V1_L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
        private val BITRATE_V2_L3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
        private val RATES_V1 = intArrayOf(44100, 48000, 32000)

        fun parse(data: ByteArray, offset: Int): Mp3FrameHeader? {
            if (offset + 4 > data.size) return null
            val b1 = data[offset].toInt() and 0xFF
            val b2 = data[offset + 1].toInt() and 0xFF
            val b3 = data[offset + 2].toInt() and 0xFF
            val b4 = data[offset + 3].toInt() and 0xFF
            if (b1 != 0xFF || (b2 and 0xE0) != 0xE0) return null
            val version = when ((b2 shr 3) and 3) {
                0 -> 2.5; 2 -> 2.0; 3 -> 1.0; else -> return null
            }
            val layer = when ((b2 shr 1) and 3) {
                1 -> 3; 2 -> 2; 3 -> 1; else -> return null
            }
            if (layer != 3) return null
            val bitrateIndex = (b3 shr 4) and 0xF
            val rateIndex = (b3 shr 2) and 3
            if (rateIndex == 3) return null
            val bitrate = if (version == 1.0) BITRATE_V1_L3[bitrateIndex] else BITRATE_V2_L3[bitrateIndex]
            val rate = when (version) {
                1.0 -> RATES_V1[rateIndex]
                2.0 -> RATES_V1[rateIndex] / 2
                else -> RATES_V1[rateIndex] / 4
            }
            val mono = ((b4 shr 6) and 3) == 3
            return Mp3FrameHeader(version, layer, bitrate, rate, mono)
        }
    }
}
