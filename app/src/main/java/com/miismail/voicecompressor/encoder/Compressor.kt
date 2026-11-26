package com.miismail.voicecompressor.encoder

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.miismail.voicecompressor.core.Id3v2
import com.miismail.voicecompressor.core.Tags
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class UnsupportedSourceException(message: String) : IOException(message)

/**
 * Decodes the first audio track of any file Android can read (MediaExtractor +
 * MediaCodec) and re-encodes it with LAME to a voice-tuned MP3.
 */
object Compressor {
    private const val TIMEOUT_US = 10_000L

    /**
     * Writes the MP3 to [dest]. Cancellable: checks the coroutine between buffers and
     * throws CancellationException. On any failure [dest] may be partially written;
     * the caller owns cleanup.
     *
     * @param onProgress fraction 0..1, or null when the duration is unknown.
     */
    suspend fun compress(
        context: Context,
        source: Uri,
        tags: Tags,
        dest: File,
        onProgress: (Float?) -> Unit,
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var encoder: LameEncoder? = null
        try {
            try {
                extractor.setDataSource(context, source, null)
            } catch (e: IOException) {
                throw UnsupportedSourceException("Can't open this file (${e.message ?: "unknown format"}).")
            }

            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw UnsupportedSourceException("This file has no audio track Android can read.")
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            val mime = inFormat.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (inFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inFormat.getLong(MediaFormat.KEY_DURATION).takeIf { it > 0 }
            } else null

            codec = try {
                MediaCodec.createDecoderByType(mime).also { it.configure(inFormat, null, null, 0) }
            } catch (e: Exception) {
                throw UnsupportedSourceException("This phone has no decoder for $mime.")
            }
            codec.start()

            BufferedOutputStream(FileOutputStream(dest), 64 * 1024).use { sink ->
                sink.write(Id3v2.encode(tags))

                var outFormat = codec.outputFormat
                var encoderRate = 0
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var lastProgress = -1f

                while (true) {
                    currentCoroutineContext().ensureActive()

                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val n = extractor.readSampleData(buf, 0)
                            if (n < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, n, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> outFormat = codec.outputFormat
                        outIdx >= 0 -> {
                            if (info.size > 0) {
                                val rate = outFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                val channels = outFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                val isFloat = pcmIsFloat(outFormat)
                                if (encoder == null) {
                                    encoder = LameEncoder(inRate = rate)
                                    encoderRate = rate
                                } else if (rate != encoderRate) {
                                    throw UnsupportedSourceException("Sample rate changes mid-file ($encoderRate → $rate Hz).")
                                }
                                val buf = codec.getOutputBuffer(outIdx)!!
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                encoder.encode(buf, channels, isFloat, sink)

                                if (durationUs != null) {
                                    val p = (info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f)
                                    if (p - lastProgress >= 0.005f) {
                                        lastProgress = p
                                        onProgress(p)
                                    }
                                } else if (lastProgress < 0) {
                                    lastProgress = 0f
                                    onProgress(null)
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                        }
                    }
                }

                val enc = encoder ?: throw UnsupportedSourceException("No audio could be decoded from this file.")
                enc.flush(sink)
                onProgress(1f)
            }
        } finally {
            encoder?.close()
            codec?.let { c ->
                runCatching { c.stop() }
                c.release()
            }
            extractor.release()
        }
    }

    private fun pcmIsFloat(format: MediaFormat): Boolean {
        if (!format.containsKey(MediaFormat.KEY_PCM_ENCODING)) return false
        return when (val enc = format.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
            AudioFormat.ENCODING_PCM_16BIT -> false
            AudioFormat.ENCODING_PCM_FLOAT -> true
            else -> throw UnsupportedSourceException("Unsupported decoder output (PCM encoding $enc).")
        }
    }
}
