package com.miismail.voicecompressor

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.miismail.voicecompressor.core.Id3v2
import com.miismail.voicecompressor.core.Mp3FrameHeader
import com.miismail.voicecompressor.core.Tags
import com.miismail.voicecompressor.encoder.Compressor
import com.miismail.voicecompressor.encoder.SourceFile
import com.miismail.voicecompressor.encoder.UnsupportedSourceException
import com.miismail.voicecompressor.storage.OutputStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Runs the real MediaCodec -> LAME pipeline on a device/emulator. */
@RunWith(AndroidJUnit4::class)
class PipelineTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "pipeline-test").apply { deleteRecursively(); mkdirs() }

    @Test
    fun stereoWav44kBecomesVoiceMp3WithTags() = runBlocking {
        val wav = writeToneWav(File(dir, "tone.wav"), seconds = 3, rate = 44100, channels = 2)
        val out = File(dir, "out.mp3")
        val progress = mutableListOf<Float?>()
        Compressor.compress(context, Uri.fromFile(wav), Tags(title = "Test tone", artist = "Ünïcode ✓"), out) {
            progress += it
        }

        assertVoiceMp3(out, expectedSeconds = 3.0)
        assertEquals(1f, progress.last())

        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(out.path)
            assertEquals("Test tone", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
            assertEquals("Ünïcode ✓", r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
        } finally {
            r.release()
        }
    }

    @Test
    fun aacM4aInputIsDecoded() = runBlocking {
        val m4a = writeToneM4a(File(dir, "tone.m4a"), seconds = 4)
        val source = SourceFile.inspect(context, Uri.fromFile(m4a))
        assertTrue("duration ${source.durationMs}", abs((source.durationMs ?: 0) - 4000) < 300)
        val out = File(dir, "from-aac.mp3")
        Compressor.compress(context, source.uri, source.tags, out) {}
        assertVoiceMp3(out, expectedSeconds = 4.0)
    }

    @Test
    fun monoLowRateInputIsUpsampled() = runBlocking {
        val wav = writeToneWav(File(dir, "phone.wav"), seconds = 2, rate = 8000, channels = 1)
        val out = File(dir, "phone.mp3")
        Compressor.compress(context, Uri.fromFile(wav), Tags(), out) {}
        assertVoiceMp3(out, expectedSeconds = 2.0)
    }

    @Test
    fun cancellationStopsEncoding() = runBlocking {
        val wav = writeToneWav(File(dir, "long.wav"), seconds = 120, rate = 48000, channels = 2)
        val out = File(dir, "long.mp3")
        val started = CompletableDeferred<Unit>()
        var completed = false
        val job = launch(Dispatchers.Default) {
            Compressor.compress(context, Uri.fromFile(wav), Tags(), out) { p ->
                if (p != null && p > 0.05f) started.complete(Unit)
            }
            completed = true
        }
        started.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertFalse("compress ran to completion despite cancel", completed)
    }

    @Test
    fun nonAudioFileIsRejected() = runBlocking {
        val junk = File(dir, "junk.mp3").apply { writeText("not audio at all") }
        try {
            Compressor.compress(context, Uri.fromFile(junk), Tags(), File(dir, "junk-out.mp3")) {}
            fail("expected UnsupportedSourceException")
        } catch (_: UnsupportedSourceException) {
        }
    }

    @Test
    fun publishNeverOverwrites() = runBlocking {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) // legacy path needs a runtime grant
        val mp3 = File(dir, "pub.mp3")
        Compressor.compress(context, Uri.fromFile(writeToneWav(File(dir, "p.wav"), 1, 22050, 1)), Tags(), mp3) {}
        val name = "vc-test-${System.nanoTime()}.mp3"
        val a = OutputStore.publish(context, mp3, name)
        val b = OutputStore.publish(context, mp3, name)
        try {
            assertEquals(name, a.displayName)
            assertEquals(name.removeSuffix(".mp3") + " (1).mp3", b.displayName)
            assertTrue(a.location.startsWith("Music/VoiceCompressor/"))
            assertNotNull(a.uri)
            context.contentResolver.openInputStream(b.uri!!)!!.use { assertEquals(mp3.length(), it.readBytes().size.toLong()) }
        } finally {
            listOfNotNull(a.uri, b.uri).forEach { context.contentResolver.delete(it, null, null) }
        }
    }

    // ---- helpers ----

    private fun assertVoiceMp3(file: File, expectedSeconds: Double) {
        val data = file.readBytes()
        val offset = Id3v2.tagLength(data)
        val header = Mp3FrameHeader.parse(data, offset)
        assertNotNull("no MP3 frame at offset $offset", header)
        header!!
        assertEquals(2.0, header.mpegVersion, 0.0)
        assertEquals(3, header.layer)
        assertEquals(32, header.bitrateKbps)
        assertEquals(22050, header.sampleRate)
        assertTrue("expected mono", header.mono)

        // 32 kbps CBR = 4000 bytes/s of audio, plus encoder delay/padding frames.
        val audioBytes = data.size - offset
        val expected = expectedSeconds * 4000
        assertTrue("audio bytes $audioBytes, expected ~$expected", audioBytes > expected * 0.9 && audioBytes < expected * 1.15 + 1000)
    }

    private fun tone(i: Int, rate: Int) = sin(2 * PI * 440 * i / rate) * 0.5

    private fun writeToneWav(file: File, seconds: Int, rate: Int, channels: Int): File {
        val frames = seconds * rate
        val dataLen = frames * channels * 2
        DataOutputStream(file.outputStream().buffered()).use { out ->
            fun le32(v: Int) = out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
            fun le16(v: Int) = out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array())
            out.writeBytes("RIFF"); le32(36 + dataLen); out.writeBytes("WAVE")
            out.writeBytes("fmt "); le32(16); le16(1); le16(channels); le32(rate)
            le32(rate * channels * 2); le16(channels * 2); le16(16)
            out.writeBytes("data"); le32(dataLen)
            for (i in 0 until frames) {
                val s = (tone(i, rate) * Short.MAX_VALUE).toInt()
                repeat(channels) { le16(s) }
            }
        }
        return file
    }

    /** Encodes a mono 44.1 kHz tone to AAC in an MP4 container using the platform encoder. */
    private fun writeToneM4a(file: File, seconds: Int): File {
        val rate = 44100
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        val total = seconds * rate
        var fed = 0
        var inputDone = false
        val info = MediaCodec.BufferInfo()
        try {
            while (true) {
                if (!inputDone) {
                    val idx = codec.dequeueInputBuffer(10_000)
                    if (idx >= 0) {
                        val buf = codec.getInputBuffer(idx)!!.order(ByteOrder.nativeOrder())
                        val n = minOf(buf.remaining() / 2, total - fed)
                        for (k in 0 until n) buf.putShort((tone(fed + k, rate) * Short.MAX_VALUE).toInt().toShort())
                        val pts = fed * 1_000_000L / rate
                        fed += n
                        if (fed >= total) {
                            codec.queueInputBuffer(idx, 0, n * 2, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(idx, 0, n * 2, pts, 0)
                        }
                    }
                }
                val out = codec.dequeueOutputBuffer(info, 10_000)
                if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (out >= 0) {
                    val buf = codec.getOutputBuffer(out)!!
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        muxer.writeSampleData(track, buf, info)
                    }
                    codec.releaseOutputBuffer(out, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        } finally {
            codec.stop(); codec.release()
            muxer.stop(); muxer.release()
        }
        return file
    }
}
