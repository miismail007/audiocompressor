package com.miismail.voicecompressor.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NamingTest {
    @Test fun replacesExtension() = assertEquals("voice note.mp3", Naming.outputFileName("voice note.m4a"))
    @Test fun mp3StaysMp3() = assertEquals("talk.mp3", Naming.outputFileName("talk.mp3"))
    @Test fun keepsInnerDots() = assertEquals("2024.05.01 call.mp3", Naming.outputFileName("2024.05.01 call.opus"))
    @Test fun noExtension() = assertEquals("memo.mp3", Naming.outputFileName("memo"))
    @Test fun dotFileIsAStem() = assertEquals("hidden.mp3", Naming.outputFileName(".hidden"))
    @Test fun pathPrefixIsDropped() = assertEquals("c.mp3", Naming.outputFileName("a/b/c.wav"))
    @Test fun sanitizesIllegalChars() = assertEquals("a_b_c_.mp3", Naming.outputFileName("a*b:c?.wav"))
    @Test fun blankFallsBack() {
        assertEquals("recording.mp3", Naming.outputFileName(null))
        assertEquals("recording.mp3", Naming.outputFileName("   "))
        assertEquals("___.mp3", Naming.outputFileName("???.wav"))
    }
    @Test fun longNamesAreCapped() = assertEquals(120 + 4, Naming.outputFileName("x".repeat(300) + ".wav").length)

    @Test fun uniqueNameFreeAsIs() = assertEquals("a.mp3", Naming.uniqueName("a.mp3") { false })
    @Test fun uniqueNameAppendsCounter() {
        val taken = setOf("a.mp3", "a (1).mp3")
        assertEquals("a (2).mp3", Naming.uniqueName("a.mp3") { it in taken })
    }
    @Test fun uniqueNameRespectsPartFiles() {
        val taken = setOf("a.mp3.part")
        assertEquals("a (1).mp3", Naming.uniqueName("a.mp3") { it in taken })
    }
}

class SizesTest {
    @Test fun human() {
        assertEquals("512 B", Sizes.human(512))
        assertEquals("1.5 KB", Sizes.human(1536))
        assertEquals("14.0 MB", Sizes.human(14L * 1024 * 1024))
        assertEquals("2.0 GB", Sizes.human(2L * 1024 * 1024 * 1024))
        assertEquals("?", Sizes.human(-1))
    }

    @Test fun percentSaved() {
        assertEquals(75, Sizes.percentSaved(1000, 250))
        assertEquals(0, Sizes.percentSaved(1000, 1000))
        assertNull(Sizes.percentSaved(-1, 250))
    }

    @Test fun skipRule() {
        assertTrue("same size skips", Sizes.shouldSkip(1000, 1000))
        assertTrue("bigger skips", Sizes.shouldSkip(1000, 1200))
        assertFalse("smaller saves", Sizes.shouldSkip(1000, 999))
        assertFalse("unknown source size never skips", Sizes.shouldSkip(-1, 5000))
    }

    @Test fun duration() {
        assertEquals("0:05", Sizes.duration(4_600))
        assertEquals("2:03", Sizes.duration(123_000))
        assertEquals("1:00:00", Sizes.duration(3_600_000))
    }
}

class Id3v2Test {
    @Test fun emptyTagsWriteNothing() = assertEquals(0, Id3v2.encode(Tags()).size)

    @Test fun latin1TitleFrame() {
        val tag = Id3v2.encode(Tags(title = "Hi"))
        val expected = byteArrayOf(
            'I'.b, 'D'.b, '3'.b, 3, 0, 0, 0, 0, 0, 13, // header, size 13
            'T'.b, 'I'.b, 'T'.b, '2'.b, 0, 0, 0, 3, 0, 0, // frame header, size 3
            0, 'H'.b, 'i'.b, // encoding 0 + text
        )
        assertArrayEquals(expected, tag)
        assertEquals(tag.size, Id3v2.tagLength(tag))
    }

    @Test fun nonLatinUsesUtf16WithBom() {
        val tag = Id3v2.encode(Tags(artist = "أحمد"))
        // 10 header + 10 frame header + 1 enc + 2 BOM + 4 chars * 2
        assertEquals(10 + 10 + 1 + 2 + 8, tag.size)
        assertEquals(1, tag[20].toInt())
        assertEquals(0xFF, tag[21].toInt() and 0xFF)
        assertEquals(0xFE, tag[22].toInt() and 0xFF)
    }

    @Test fun invalidYearDropped() = assertEquals(0, Id3v2.encode(Tags(year = "2024-05-01")).size)

    @Test fun syncSafeSizeAbove127() {
        val tag = Id3v2.encode(Tags(title = "x".repeat(200)))
        assertEquals(tag.size, Id3v2.tagLength(tag))
        tag.sliceArray(6..9).forEach { assertTrue((it.toInt() and 0x80) == 0) }
    }

    @Test fun tagLengthOfNonTag() = assertEquals(0, Id3v2.tagLength(byteArrayOf(-1, -5, 0, 0)))

    private val Char.b get() = code.toByte()
}

class Mp3FrameHeaderTest {
    @Test fun parsesVoiceSettingsHeader() {
        // FF F3: MPEG-2 layer III no CRC; 0x40: bitrate idx 4 (32k), 22050, no pad; 0xC4: mono.
        val h = Mp3FrameHeader.parse(byteArrayOf(0xFF.toByte(), 0xF3.toByte(), 0x40, 0xC4.toByte()), 0)!!
        assertEquals(2.0, h.mpegVersion, 0.0)
        assertEquals(3, h.layer)
        assertEquals(32, h.bitrateKbps)
        assertEquals(22050, h.sampleRate)
        assertTrue(h.mono)
    }

    @Test fun rejectsGarbage() = assertNull(Mp3FrameHeader.parse(byteArrayOf(0x49, 0x44, 0x33, 0x03), 0))
}
