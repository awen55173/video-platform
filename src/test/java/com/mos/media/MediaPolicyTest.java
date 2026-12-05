package com.mos.media;

import com.mos.testsupport.UnitTest;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@UnitTest
class MediaPolicyTest {

    @Test
    void validatesObjectNamesAndMediaTypes() {
        assertTrue(MediaPolicy.isValidObjectName("upload_550e8400-e29b-41d4-a716-446655440000_1.mp4"));
        assertTrue(MediaPolicy.isValidObjectName("cover_123456.png"));
        assertTrue(MediaPolicy.isVideo("demo-1.webm"));
        assertTrue(MediaPolicy.isVideo("demo_2.mov"));
        assertTrue(MediaPolicy.isImage("avatar_1.webp"));
        assertTrue(MediaPolicy.isImage("thumb.jpg"));

        assertEquals("video/mp4", MediaPolicy.contentTypeFor("a.mp4"));
        assertEquals("image/png", MediaPolicy.contentTypeFor("a.png"));

        assertFalse(MediaPolicy.isValidObjectName(null));
        assertFalse(MediaPolicy.isValidObjectName(""));
        assertFalse(MediaPolicy.isValidObjectName("../secret.mp4"));
        assertFalse(MediaPolicy.isValidObjectName("sub/file.mp4"));
        assertFalse(MediaPolicy.isValidObjectName("script.js"));
        assertFalse(MediaPolicy.isValidObjectName("movie.avi"));
        assertFalse(MediaPolicy.isImage("video.mp4"));
        assertFalse(MediaPolicy.isVideo("cover.png"));
    }

    @Test
    void parsesSingleByteRangesAndRejectsInvalidRanges() {
        long total = 1000L;

        Optional<MediaPolicy.ByteRange> closed = MediaPolicy.parseSingleRange("bytes=0-99", total);
        assertTrue(closed.isPresent());
        assertEquals(0L, closed.get().start());
        assertEquals(99L, closed.get().end());
        assertEquals(100L, closed.get().length());
        assertEquals("bytes 0-99/1000", closed.get().contentRangeHeader(total));

        Optional<MediaPolicy.ByteRange> clampedEnd = MediaPolicy.parseSingleRange("bytes=950-5000", total);
        assertTrue(clampedEnd.isPresent());
        assertEquals(950L, clampedEnd.get().start());
        assertEquals(999L, clampedEnd.get().end());
        assertEquals(50L, clampedEnd.get().length());

        Optional<MediaPolicy.ByteRange> openEnded = MediaPolicy.parseSingleRange("bytes=900-", total);
        assertTrue(openEnded.isPresent());
        assertEquals(900L, openEnded.get().start());
        assertEquals(999L, openEnded.get().end());
        assertEquals(100L, openEnded.get().length());

        Optional<MediaPolicy.ByteRange> suffix = MediaPolicy.parseSingleRange("bytes=-150", total);
        assertTrue(suffix.isPresent());
        assertEquals(850L, suffix.get().start());
        assertEquals(999L, suffix.get().end());

        Optional<MediaPolicy.ByteRange> largeSuffix = MediaPolicy.parseSingleRange("bytes=-5000", total);
        assertTrue(largeSuffix.isPresent());
        assertEquals(0L, largeSuffix.get().start());
        assertEquals(999L, largeSuffix.get().end());

        assertTrue(MediaPolicy.parseSingleRange("bytes=1000-1001", total).isEmpty());
        assertTrue(MediaPolicy.parseSingleRange("bytes=500-400", total).isEmpty());
        assertTrue(MediaPolicy.parseSingleRange("bytes=-0", total).isEmpty());
        assertTrue(MediaPolicy.parseSingleRange("bytes=0-10,20-30", total).isEmpty());
        assertTrue(MediaPolicy.parseSingleRange("items=0-10", total).isEmpty());
        assertTrue(MediaPolicy.parseSingleRange("bytes=abc-def", total).isEmpty());
        assertTrue(MediaPolicy.parseSingleRange("bytes=0-10", 0L).isEmpty());
    }
}
