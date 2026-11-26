package com.miismail.voicecompressor.core

/**
 * Voice-tuned MP3 output, identical to the desktop app:
 * 32 kbps CBR, mono, 22.05 kHz. At 32 kbps LAME low-passes to ~7-8 kHz anyway,
 * which keeps speech intelligible; encoding at 44.1/48 kHz would just waste bits.
 */
object VoiceSettings {
    const val BITRATE_KBPS = 32
    const val SAMPLE_RATE = 22050
    /** LAME's default algorithm quality (same as the lame CLI and ffmpeg's default). */
    const val LAME_QUALITY = 3
    const val OUTPUT_EXT = ".mp3"
    const val OUTPUT_MIME = "audio/mpeg"
    /** Relative to the shared Music directory. */
    const val OUTPUT_FOLDER = "VoiceCompressor"
    const val SUMMARY = "MP3 · 32 kbps · mono · 22.05 kHz"
}
