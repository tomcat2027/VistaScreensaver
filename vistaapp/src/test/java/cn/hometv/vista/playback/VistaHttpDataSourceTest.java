package cn.hometv.vista.playback;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public final class VistaHttpDataSourceTest {
    private static final String BASE_URL = "https://sylvan.apple.com/Aerials/2x/videos/clip.mov";

    @Test
    public void resolvesAllowedAbsoluteAndRelativeHttpsRedirects() throws IOException {
        assertEquals(
                "https://sylvan.apple.com/Aerials/2x/videos/next.mov",
                VistaHttpDataSource.resolveAndValidateRedirect(BASE_URL, "next.mov", 0));
        assertEquals(
                "https://sylvan.apple.com/cdn/clip-hdr.mov",
                VistaHttpDataSource.resolveAndValidateRedirect(BASE_URL, "/cdn/clip-hdr.mov", 4));
        assertEquals(
                "https://sylvan.apple.com/Aerials/v2/clip.mov",
                VistaHttpDataSource.resolveAndValidateRedirect(
                        BASE_URL, "https://sylvan.apple.com/Aerials/v2/clip.mov", 1));
    }

    @Test
    public void rejectsDowngradeForeignHostUserinfoPortAndExcessiveHops() {
        assertRejected(BASE_URL, "http://sylvan.apple.com/videos/clip.mov", 0);
        assertRejected(BASE_URL, "https://evil.example/videos/clip.mov", 0);
        assertRejected(BASE_URL, "https://user:pass@sylvan.apple.com/videos/clip.mov", 0);
        assertRejected(BASE_URL, "https://sylvan.apple.com:8443/videos/clip.mov", 0);
        assertRejected(BASE_URL, "//evil.example/clip.mov", 0);
        assertRejected(BASE_URL, "", 0);
        assertRejected(BASE_URL, null, 0);
        assertRejected(
                BASE_URL,
                "https://sylvan.apple.com/Aerials/next.mov",
                VistaHttpDataSource.MAX_REDIRECTS);
    }

    private static void assertRejected(String baseUrl, String location, int redirectsSoFar) {
        try {
            VistaHttpDataSource.resolveAndValidateRedirect(baseUrl, location, redirectsSoFar);
            fail("Expected redirect rejection for location=" + location + " hops=" + redirectsSoFar);
        } catch (IOException expected) {
            // Expected security rejection.
        }
    }

    @Test public void boundedRequestsRespectBothRangeAndFullResponseEof() {
        assertEquals(3, VistaHttpDataSource.readLength(206, 97, 20, 3, null));
        assertEquals(3, VistaHttpDataSource.readLength(200, 97, 20, 100, null));
        assertEquals(2, VistaHttpDataSource.readLength(200, 97, 2, 100, null));
        assertEquals(0, VistaHttpDataSource.readLength(200, 100, 2, 100, null));
        assertEquals(20, VistaHttpDataSource.readLength(206, 97, 20, -1, null));
    }

    @Test public void gzipIgnoresCompressedLength() {
        assertEquals(-1, VistaHttpDataSource.readLength(200, 5, -1, 10, "GZip"));
        assertEquals(30, VistaHttpDataSource.readLength(206, 5, 30, 10, "gzip"));
    }

    @Test public void acceptsValidPartialContentRange() throws IOException {
        assertEquals(950L, VistaHttpDataSource.validatePartialContentRange("bytes 50-999/1000", 50L, -1L, 950L));
        assertEquals(100L, VistaHttpDataSource.validatePartialContentRange("bytes 50-149/1000", 50L, 100L, 100L));
        assertEquals(100L, VistaHttpDataSource.validatePartialContentRange("bytes 50-149/*", 50L, 100L, -1L));
        assertEquals(1L, VistaHttpDataSource.validatePartialContentRange("BYTES 0-0/1", 0L, -1L, 1L));
        assertEquals(50L, VistaHttpDataSource.validatePartialContentRange("bytes 50-99/100", 50L, 200L, 50L));
    }

    @Test public void rejectsShortWrongStartSignedOverflowAndMalformedRanges() {
        assertRangeRejected("bytes 50-149/1000", 50L, -1L, 100L);
        assertRangeRejected("bytes 50-149/*", 50L, -1L, 100L);
        assertRangeRejected("bytes 1-9223372036854775807/*", 1L, -1L, -1L);
        assertRangeRejected("bytes 0-99/1000", 50L, 100L, 100L);
        assertRangeRejected("bytes 50-149/1000", 50L, 100L, 99L);
        assertRangeRejected("bytes 50-149/1000", 50L, 120L, 100L);
        assertRangeRejected("bytes +50-149/1000", 50L, 100L, 100L);
        assertRangeRejected("bytes 0-9223372036854775807/*", 0L, -1L, -1L);
        assertRangeRejected("bytes 150-100/1000", 150L, -1L, -1L);
        assertRangeRejected("bytes 50-149/149", 50L, 100L, 100L);
        assertRangeRejected("items 50-149/1000", 50L, -1L, -1L);
        assertRangeRejected("bytes 50-/1000", 50L, -1L, -1L);
        assertRangeRejected("", 0L, -1L, -1L);
        assertRangeRejected(null, 0L, -1L, -1L);
    }

    private static void assertRangeRejected(
            String header, long expectedStart, long expectedLength, long contentLength) {
        try {
            VistaHttpDataSource.validatePartialContentRange(header, expectedStart, expectedLength, contentLength);
            fail("Expected IOException for Content-Range=" + header);
        } catch (IOException expected) {
            // Expected.
        }
    }
}
