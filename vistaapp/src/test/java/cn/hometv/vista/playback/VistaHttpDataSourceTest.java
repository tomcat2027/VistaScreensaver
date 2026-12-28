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
}
