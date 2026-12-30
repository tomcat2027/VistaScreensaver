package cn.hometv.vista.ui;

import android.view.KeyEvent;

import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.ui.VistaOverlayPolicy.KeyAction;
import org.junit.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Locale;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class VistaOverlayPolicyTest {
    private static final float EPSILON = 1e-4f;

    @Test
    public void cyclesThreePresetsBothDirections() {
        assertEquals(3, OverlayPreset.values().length);

        assertEquals(OverlayPreset.CINEMA, VistaOverlayPolicy.nextPreset(OverlayPreset.PURE, 1));
        assertEquals(OverlayPreset.AMBIENT, VistaOverlayPolicy.nextPreset(OverlayPreset.CINEMA, 1));
        assertEquals(OverlayPreset.PURE, VistaOverlayPolicy.nextPreset(OverlayPreset.AMBIENT, 1));

        assertEquals(OverlayPreset.AMBIENT, VistaOverlayPolicy.nextPreset(OverlayPreset.PURE, -1));
        assertEquals(OverlayPreset.CINEMA, VistaOverlayPolicy.nextPreset(OverlayPreset.AMBIENT, -1));
        assertEquals(OverlayPreset.PURE, VistaOverlayPolicy.nextPreset(OverlayPreset.CINEMA, -1));

        assertEquals(OverlayPreset.PURE, VistaOverlayPolicy.nextPreset(OverlayPreset.PURE, 0));
        assertEquals(OverlayPreset.PURE, VistaOverlayPolicy.nextPreset(OverlayPreset.PURE, 3));
        assertEquals(OverlayPreset.PURE, VistaOverlayPolicy.nextPreset(OverlayPreset.PURE, -6));
        assertEquals(OverlayPreset.AMBIENT, VistaOverlayPolicy.nextPreset(null, 1));
        assertEquals(OverlayPreset.CINEMA, VistaOverlayPolicy.nextPreset(null, 0));
        // Integer.MIN_VALUE + 1 == -2147483647 === -1 (mod 3); CINEMA(1) - 1 = PURE(0).
        assertEquals(OverlayPreset.PURE, VistaOverlayPolicy.nextPreset(null, Integer.MIN_VALUE + 1));

        assertEquals(OverlayPreset.PURE, OverlayPreset.fromWireKey(VistaSettings.PRESET_PURE));
        assertEquals(OverlayPreset.CINEMA, OverlayPreset.fromWireKey(VistaSettings.PRESET_CINEMA));
        assertEquals(OverlayPreset.AMBIENT, OverlayPreset.fromWireKey(VistaSettings.PRESET_AMBIENT));
        assertEquals(OverlayPreset.CINEMA, OverlayPreset.fromWireKey("minimal"));
        assertEquals(OverlayPreset.CINEMA, OverlayPreset.fromWireKey("gallery"));
        assertEquals(OverlayPreset.AMBIENT, OverlayPreset.fromWireKey("living"));
        assertEquals(OverlayPreset.CINEMA, OverlayPreset.fromWireKey("unknown"));
        assertNull(OverlayPreset.parseOptional("unknown"));
        assertNull(OverlayPreset.parseOptional(""));
        assertNull(OverlayPreset.parseOptional(null));
    }

    @Test
    public void burnInPaddingCentersAndRoundsOffsets() {
        assertArrayEquals(new int[]{56, 46, 56, 46},
                VistaOverlayPolicy.burnInPaddingPx(56, 46, 0f, 0f));
        assertArrayEquals(new int[]{58, 44, 54, 48},
                VistaOverlayPolicy.burnInPaddingPx(56, 46, 1.6f, -1.6f));
    }

    @Test
    public void burnInPaddingPreservesContentSizeThroughoutDrift() {
        for (float density : new float[]{0.75f, 1f, 1.5f, 2f, 3f, 4f}) {
            int x = Math.round(56 * density);
            int y = Math.round(46 * density);
            // Sample both axes over their joint 233 s × 173 s cycle.
            for (long ms = 0; ms < 233L * 173 * 1000; ms += 1000) {
                float[] offset = VistaOverlayPolicy.burnInOffsetPx(ms, density);
                int[] pad = VistaOverlayPolicy.burnInPaddingPx(x, y, offset[0], offset[1]);
                assertEquals(Math.round(offset[0]), pad[0] - x);
                assertEquals(Math.round(offset[1]), pad[1] - y);
                assertEquals(2 * x, pad[0] + pad[2]);
                assertEquals(2 * y, pad[1] + pad[3]);
            }
        }
    }

    @Test
    public void burnInPaddingClampsExtremeOffsets() {
        assertArrayEquals(new int[]{112, 0, 0, 92},
                VistaOverlayPolicy.burnInPaddingPx(56, 46, Float.MAX_VALUE, -Float.MAX_VALUE));
        assertArrayEquals(new int[]{0, 92, 112, 0},
                VistaOverlayPolicy.burnInPaddingPx(56, 46, -Float.MAX_VALUE, Float.MAX_VALUE));
    }

    @Test
    public void burnInPaddingSanitizesEachAxisIndependently() {
        for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            assertArrayEquals(new int[]{56, 47, 56, 45},
                    VistaOverlayPolicy.burnInPaddingPx(56, 46, invalid, 1f));
            assertArrayEquals(new int[]{55, 46, 57, 46},
                    VistaOverlayPolicy.burnInPaddingPx(56, 46, -1f, invalid));
        }
        assertArrayEquals(new int[]{0, 0, 0, 0},
                VistaOverlayPolicy.burnInPaddingPx(-56, -46, 3f, -2f));
    }

    @Test
    public void burnInOffsetStaysBoundedWithinTwelveDp() {
        float[] densities = {1.0f, 1.5f, 2.0f, 3.0f};
        for (float density : densities) {
            float limitPx = 12f * density + EPSILON;
            boolean sawNonZero = false;
            for (long elapsedMs = 0L; elapsedMs <= 2L * 3600_000L; elapsedMs += 7_333L) {
                float[] offset = VistaOverlayPolicy.burnInOffsetPx(elapsedMs, density);
                assertEquals(2, offset.length);
                float dx = offset[0];
                float dy = offset[1];
                assertTrue("dx out of bounds: " + dx, Math.abs(dx) <= limitPx);
                assertTrue("dy out of bounds: " + dy, Math.abs(dy) <= limitPx);
                double radial = Math.hypot(dx, dy);
                assertTrue("radial offset out of bounds: " + radial, radial <= limitPx);
                if (Math.abs(dx) > 0.5f || Math.abs(dy) > 0.5f) {
                    sawNonZero = true;
                }
            }
            assertTrue("Expected drift to move over time", sawNonZero);
        }

        float[] origin = VistaOverlayPolicy.burnInOffsetPx(0L, 2.0f);
        assertEquals(0f, origin[0], EPSILON);
        assertEquals(0f, origin[1], EPSILON);

        float[] negativeTime = VistaOverlayPolicy.burnInOffsetPx(-5_000L, 2.0f);
        assertEquals(0f, negativeTime[0], EPSILON);
        assertEquals(0f, negativeTime[1], EPSILON);

        float[] invalidDensity = VistaOverlayPolicy.burnInOffsetPx(60_000L, Float.NaN);
        assertEquals(0f, invalidDensity[0], EPSILON);
        assertEquals(0f, invalidDensity[1], EPSILON);

        float[] zeroDensity = VistaOverlayPolicy.burnInOffsetPx(60_000L, 0f);
        assertEquals(0f, zeroDensity[0], EPSILON);
        assertEquals(0f, zeroDensity[1], EPSILON);
    }

    @Test
    public void mapsDpadKeysDeterministically() {
        assertEquals(KeyAction.SKIP_NEXT, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_DPAD_RIGHT));
        assertEquals(KeyAction.SKIP_PREV, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_DPAD_LEFT));
        assertEquals(KeyAction.PRESET_NEXT, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_DPAD_DOWN));
        assertEquals(KeyAction.PRESET_PREV, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_DPAD_UP));
        assertEquals(KeyAction.EXIT, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_DPAD_CENTER));
        assertEquals(KeyAction.EXIT, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_ENTER));
        assertEquals(KeyAction.EXIT, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_NUMPAD_ENTER));
        assertEquals(KeyAction.EXIT, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_BACK));
        assertEquals(KeyAction.NONE, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_VOLUME_UP));
        assertEquals(KeyAction.NONE, VistaOverlayPolicy.decideKey(KeyEvent.KEYCODE_MENU));
    }

    @Test
    public void snapshotEmptyHidesExternalCardsAndResolvesDefaults() {
        VistaOverlaySnapshot empty = VistaOverlaySnapshot.empty();
        assertFalse(empty.hasWeather());
        assertFalse(empty.hasMusic());
        assertEquals(OverlayPreset.CINEMA, empty.resolvePreset(VistaSettings.PRESET_CINEMA));
        assertEquals(30L * 60_000L, empty.resolveTimeoutMs(30));
        assertEquals(0L, empty.resolveTimeoutMs(-1));

        VistaOverlaySnapshot rich = new VistaOverlaySnapshot.Builder()
                .weather("22°", "上海", "18° / 25°")
                .music("夜曲", "周杰伦", "QQ音乐", true)
                .presetOverride(VistaSettings.PRESET_AMBIENT)
                .protectionTimeoutMs(45_000L)
                .reduceMotion(true)
                .glassAppearance(1, 0xFFFFFFFF)
                .build();
        assertTrue(rich.hasWeather());
        assertTrue(rich.hasMusic());
        assertEquals(OverlayPreset.AMBIENT, rich.resolvePreset(VistaSettings.PRESET_PURE));
        assertEquals(45_000L, rich.resolveTimeoutMs(30));
        assertTrue(rich.reduceMotion);

        VistaOverlaySnapshot invalidPreset = new VistaOverlaySnapshot.Builder()
                .presetOverride("bogus_preset")
                .build();
        assertEquals(OverlayPreset.CINEMA, invalidPreset.resolvePreset(VistaSettings.PRESET_CINEMA));
    }

    @Test
    public void preservesOriginalProtectionDeadlineAcrossRecreation() {
        assertEquals(15_000L, VistaOverlayPolicy.resolveTimeoutDeadline(false, 0L, 5_000L, 10_000L));
        assertEquals(0L, VistaOverlayPolicy.resolveTimeoutDeadline(false, 0L, 5_000L, 0L));
        assertEquals(0L, VistaOverlayPolicy.resolveTimeoutDeadline(false, 0L, 5_000L, -1_000L));

        // Recreation with saved positive deadline preserves original cutoff even if clock advances.
        assertEquals(15_000L, VistaOverlayPolicy.resolveTimeoutDeadline(true, 15_000L, 18_000L, 10_000L));
        // Recreation with saved unlimited deadline stays unlimited (0L).
        assertEquals(0L, VistaOverlayPolicy.resolveTimeoutDeadline(true, 0L, 18_000L, 10_000L));
        // Guard negative corrupt saved value and overflow on extreme timeout.
        assertEquals(0L, VistaOverlayPolicy.resolveTimeoutDeadline(true, -42L, 1_000L, 10_000L));
        assertEquals(Long.MAX_VALUE, VistaOverlayPolicy.resolveTimeoutDeadline(false, 0L, Long.MAX_VALUE - 5L, 100L));
    }

    @Test
    public void formatsClockIn24HourRegardlessOfLocale() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        Locale previous = Locale.getDefault();
        try {
            for (Locale locale : new Locale[]{Locale.SIMPLIFIED_CHINESE, Locale.US}) {
                Locale.setDefault(locale);
                assertEquals("00:05", VistaOverlayPolicy.formatClock24h(
                        LocalDateTime.of(2026, 12, 30, 0, 5).atZone(zone).toInstant().toEpochMilli(), zone));
                assertEquals("09:30", VistaOverlayPolicy.formatClock24h(
                        LocalDateTime.of(2026, 12, 30, 9, 30).atZone(zone).toInstant().toEpochMilli(), zone));
                assertEquals("15:39", VistaOverlayPolicy.formatClock24h(
                        LocalDateTime.of(2026, 12, 30, 15, 39).atZone(zone).toInstant().toEpochMilli(), zone));
                assertEquals("23:59", VistaOverlayPolicy.formatClock24h(
                        LocalDateTime.of(2026, 12, 30, 23, 59).atZone(zone).toInstant().toEpochMilli(), zone));
            }
        } finally {
            Locale.setDefault(previous);
        }
    }
}
