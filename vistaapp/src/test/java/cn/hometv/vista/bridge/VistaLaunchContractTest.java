package cn.hometv.vista.bridge;

import cn.hometv.vista.ui.VistaOverlaySnapshot;

import org.junit.Test;

import java.security.SecureRandom;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class VistaLaunchContractTest {
    @Test
    public void ignoresUntrustedCallerExtras() {
        VistaLaunchContract.LaunchPayload raw = new VistaLaunchContract.LaunchPayload();
        raw.weatherTemp = "24°";
        raw.weatherCity = "上海";
        raw.weatherRange = "18° / 26°";
        raw.musicTitle = "Night Drive";
        raw.musicArtist = "Artist";
        raw.musicAppLabel = "Music";
        raw.musicPlaying = true;
        raw.musicArtwork = new byte[]{1, 2, 3, 4};
        raw.presetOverride = "living";
        raw.protectionTimeoutMs = 1_800_000L;
        raw.reduceMotion = true;
        raw.glassStyle = 2;
        raw.glassInk = 0xFF112233;

        VistaLaunchContract.LaunchPayload sanitized =
                VistaLaunchContract.sanitizePayload(raw, false);

        assertEquals("", sanitized.weatherTemp);
        assertEquals("", sanitized.weatherCity);
        assertEquals("", sanitized.weatherRange);
        assertEquals("", sanitized.musicTitle);
        assertEquals("", sanitized.musicArtist);
        assertEquals("", sanitized.musicAppLabel);
        assertFalse(sanitized.musicPlaying);
        assertNull(sanitized.musicArtwork);
        assertNull(sanitized.presetOverride);
        assertEquals(0L, sanitized.protectionTimeoutMs);
        assertFalse(sanitized.reduceMotion);
        assertEquals(0, sanitized.glassStyle);
        assertEquals(0, sanitized.glassInk);

        VistaOverlaySnapshot snapshot = sanitized.toSnapshot();
        assertFalse(snapshot.hasWeather());
        assertFalse(snapshot.hasMusic());
        assertEquals(0L, snapshot.protectionTimeoutMs);
    }

    @Test
    public void dropsOversizedArtworkOver64Kb() {
        assertEquals(64 * 1024, VistaLaunchContract.MAX_ARTWORK_BYTES);

        byte[] exactLimit = new byte[VistaLaunchContract.MAX_ARTWORK_BYTES];
        Arrays.fill(exactLimit, (byte) 7);
        VistaLaunchContract.LaunchPayload okRaw = new VistaLaunchContract.LaunchPayload();
        okRaw.musicTitle = "Track";
        okRaw.musicArtwork = exactLimit;
        VistaLaunchContract.LaunchPayload okSanitized =
                VistaLaunchContract.sanitizePayload(okRaw, true);
        assertArrayEquals(exactLimit, okSanitized.musicArtwork);

        byte[] oversized = new byte[VistaLaunchContract.MAX_ARTWORK_BYTES + 1];
        VistaLaunchContract.LaunchPayload overRaw = new VistaLaunchContract.LaunchPayload();
        overRaw.musicTitle = "Track";
        overRaw.musicArtwork = oversized;
        VistaLaunchContract.LaunchPayload overSanitized =
                VistaLaunchContract.sanitizePayload(overRaw, true);
        assertEquals("Track", overSanitized.musicTitle);
        assertNull(overSanitized.musicArtwork);
    }

    @Test
    public void sanitizesControlCharsUnknownPresetAndOutOfRangeValues() {
        VistaLaunchContract.LaunchPayload raw = new VistaLaunchContract.LaunchPayload();
        raw.weatherTemp = " 22°\n\r\t ";
        raw.weatherCity = buildLongString(300);
        raw.presetOverride = "bogus_preset";
        raw.protectionTimeoutMs = -500L;
        raw.glassStyle = 99;
        raw.musicArtwork = new byte[0];

        VistaLaunchContract.LaunchPayload sanitized =
                VistaLaunchContract.sanitizePayload(raw, true);

        assertEquals("22°", sanitized.weatherTemp);
        assertEquals(VistaLaunchContract.MAX_TEXT_CHARS, sanitized.weatherCity.length());
        assertNull(sanitized.presetOverride);
        assertEquals(0L, sanitized.protectionTimeoutMs);
        assertEquals(0, sanitized.glassStyle);
        assertNull(sanitized.musicArtwork);
    }

    @Test
    public void trustedValidPayloadConvertsToSnapshot() {
        VistaLaunchContract.LaunchPayload raw = new VistaLaunchContract.LaunchPayload();
        raw.weatherTemp = "19°";
        raw.weatherCity = "杭州";
        raw.weatherRange = "15° / 23°";
        raw.musicTitle = "Blue Sky";
        raw.musicArtist = "Composer";
        raw.musicAppLabel = "LunaGlass";
        raw.musicPlaying = true;
        raw.presetOverride = "cinema";
        raw.protectionTimeoutMs = 3_600_000L;
        raw.reduceMotion = true;
        raw.glassStyle = 1;
        raw.glassInk = 0xFFFFFFFF;

        VistaOverlaySnapshot snapshot =
                VistaLaunchContract.sanitizePayload(raw, true).toSnapshot();

        assertTrue(snapshot.hasWeather());
        assertEquals("19°", snapshot.weatherTemp);
        assertEquals("杭州", snapshot.weatherCity);
        assertEquals("15° / 23°", snapshot.weatherRange);
        assertTrue(snapshot.hasMusic());
        assertEquals("Blue Sky", snapshot.musicTitle);
        assertEquals("Composer", snapshot.musicArtist);
        assertEquals("LunaGlass", snapshot.musicAppLabel);
        assertTrue(snapshot.musicPlaying);
        assertEquals("cinema", snapshot.presetOverride);
        assertEquals(3_600_000L, snapshot.protectionTimeoutMs);
        assertTrue(snapshot.reduceMotion);
        assertEquals(1, snapshot.glassStyle);
        assertEquals(0xFFFFFFFF, snapshot.glassInk);
    }

    @Test
    public void unlimitedTimeoutSentinelOverridesPluginSettings() {
        VistaLaunchContract.LaunchPayload raw = new VistaLaunchContract.LaunchPayload();
        raw.protectionTimeoutMs = VistaLaunchContract.TIMEOUT_UNLIMITED;

        VistaLaunchContract.LaunchPayload clean =
                VistaLaunchContract.sanitizePayload(raw, true);
        assertEquals(VistaLaunchContract.TIMEOUT_UNLIMITED, clean.protectionTimeoutMs);

        VistaOverlaySnapshot snapshot = clean.toSnapshot();
        assertEquals(VistaLaunchContract.TIMEOUT_UNLIMITED, snapshot.protectionTimeoutMs);
        assertEquals(0L, snapshot.resolveTimeoutMs(30));
    }

    @Test
    public void launchTokenIsSingleUseShortLivedAndRequiredWhenCallingPackageIsNull() {
        long[] now = {1_000L};
        VistaLaunchTokens tokens = new VistaLaunchTokens(() -> now[0], new SecureRandom(), 15_000L);

        // Missing token + null callingPackage must be rejected.
        assertFalse(VistaLaunchContract.authorizeLaunch(
                null, pkg -> true, null, tokens::consume));
        assertFalse(VistaLaunchContract.authorizeLaunch(
                null, pkg -> true, "deadbeef", tokens::consume));

        // Valid token works once when callingPackage is null.
        String valid = tokens.issue();
        assertTrue(VistaLaunchContract.authorizeLaunch(
                null, pkg -> false, valid, tokens::consume));
        // Replay is rejected.
        assertFalse(VistaLaunchContract.authorizeLaunch(
                null, pkg -> false, valid, tokens::consume));

        // Expired token is rejected.
        String expiring = tokens.issue();
        now[0] += 15_001L;
        assertFalse(VistaLaunchContract.authorizeLaunch(
                null, pkg -> false, expiring, tokens::consume));

        // Foreign callingPackage is rejected even with a valid token.
        String foreignToken = tokens.issue();
        assertFalse(VistaLaunchContract.authorizeLaunch(
                "com.evil.app", "cn.hometv.launcher"::equals, foreignToken, tokens::consume));

        // Allowed callingPackage passes and consumes the attached token.
        assertTrue(VistaLaunchContract.authorizeLaunch(
                "cn.hometv.launcher", "cn.hometv.launcher"::equals, foreignToken, tokens::consume));
        assertFalse(tokens.consume(foreignToken));
    }

    private static String buildLongString(int length) {
        char[] chars = new char[length];
        Arrays.fill(chars, 'a');
        return new String(chars);
    }
}
