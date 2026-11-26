package com.miismail.voicecompressor.core

object Naming {
    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
    private const val MAX_STEM = 120

    /** `voice note.m4a` -> `voice note.mp3`, with characters illegal in file names replaced. */
    fun outputFileName(displayName: String?): String {
        val name = displayName?.substringAfterLast('/')?.trim().orEmpty()
        val stem = if (name.lastIndexOf('.') > 0) name.substringBeforeLast('.') else name
        val clean = stem.replace(ILLEGAL, "_").trim().trim('.').take(MAX_STEM).trim()
        return (clean.ifEmpty { "recording" }) + VoiceSettings.OUTPUT_EXT
    }

    /**
     * Returns [fileName], or `stem (n).ext` for the first n that is free.
     * A name counts as taken if it, or its `.part` temp file, [exists].
     */
    fun uniqueName(fileName: String, exists: (String) -> Boolean): String {
        val dot = fileName.lastIndexOf('.')
        val stem = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var n = 0
        while (true) {
            val candidate = if (n == 0) fileName else "$stem ($n)$ext"
            if (!exists(candidate) && !exists("$candidate.part")) return candidate
            n++
        }
    }
}
