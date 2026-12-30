package cn.hometv.vista.ui;

import android.view.KeyEvent;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Pure deterministic policies for overlay preset cycling, OLED burn-in drift, and D-pad mapping.
 */
public final class VistaOverlayPolicy {
    /** Hard maximum radial and axial displacement bound for OLED burn-in drift. */
    public static final float MAX_BURN_IN_OFFSET_DP = 12f;

    // Orthogonal amplitudes yield max hypot(8, 5) = 9.43dp < 12dp while wandering organically.
    private static final float DRIFT_AMPLITUDE_X_DP = 8f;
    private static final float DRIFT_AMPLITUDE_Y_DP = 5f;
    private static final long DRIFT_PERIOD_X_MS = 233_000L;
    private static final long DRIFT_PERIOD_Y_MS = 173_000L;
    private static final double TWO_PI = Math.PI * 2.0;

    private static final OverlayPreset[] PRESETS = OverlayPreset.values();
    private static final DateTimeFormatter CLOCK_24H = DateTimeFormatter.ofPattern("HH:mm", Locale.US);

    /** Deterministic remote-control action produced by {@link #decideKey(int)}. */
    public enum KeyAction {
        SKIP_NEXT,
        SKIP_PREV,
        PRESET_NEXT,
        PRESET_PREV,
        EXIT,
        NONE
    }

    private VistaOverlayPolicy() {
    }

    /** Cycles through the three {@link OverlayPreset} values in either direction with wrap-around. */
    public static OverlayPreset nextPreset(OverlayPreset preset, int delta) {
        OverlayPreset current = preset != null ? preset : OverlayPreset.CINEMA;
        int count = PRESETS.length;
        int index = current.ordinal();
        int step = delta % count;
        int nextIndex = floorMod(index + step, count);
        return PRESETS[nextIndex];
    }

    /**
     * Computes the slow Lissajous OLED burn-in drift offset {@code [dxPx, dyPx]} for
     * {@code elapsedMs}, strictly bounded within {@link #MAX_BURN_IN_OFFSET_DP}.
     */
    public static float[] burnInOffsetPx(long elapsedMs, float density) {
        if (elapsedMs <= 0L || density <= 0f || Float.isNaN(density) || Float.isInfinite(density)) {
            return new float[]{0f, 0f};
        }
        double phaseX = TWO_PI * (elapsedMs % DRIFT_PERIOD_X_MS) / DRIFT_PERIOD_X_MS;
        double phaseY = TWO_PI * (elapsedMs % DRIFT_PERIOD_Y_MS) / DRIFT_PERIOD_Y_MS;
        float dx = (float) (Math.sin(phaseX) * DRIFT_AMPLITUDE_X_DP * density);
        float dy = (float) (Math.sin(phaseY) * DRIFT_AMPLITUDE_Y_DP * density);
        float maxPx = MAX_BURN_IN_OFFSET_DP * density;
        double radial = Math.hypot(dx, dy);
        if (radial > maxPx && radial > 0.0) {
            float scale = (float) (maxPx / radial);
            dx *= scale;
            dy *= scale;
        }
        return new float[]{dx, dy};
    }

    /** Shifts opposite edges equally so drift never changes the available content size. */
    public static int[] burnInPaddingPx(int baseX, int baseY, float dxPx, float dyPx) {
        int safeBaseX = Math.max(0, baseX);
        int safeBaseY = Math.max(0, baseY);
        int rx = (Float.isNaN(dxPx) || Float.isInfinite(dxPx)) ? 0 : Math.round(dxPx);
        int ry = (Float.isNaN(dyPx) || Float.isInfinite(dyPx)) ? 0 : Math.round(dyPx);
        // Bound both edges even when the base is near Integer.MAX_VALUE.
        int limitX = Math.min(safeBaseX, Integer.MAX_VALUE - safeBaseX);
        int limitY = Math.min(safeBaseY, Integer.MAX_VALUE - safeBaseY);
        rx = Math.max(-limitX, Math.min(limitX, rx));
        ry = Math.max(-limitY, Math.min(limitY, ry));
        return new int[]{safeBaseX + rx, safeBaseY + ry, safeBaseX - rx, safeBaseY - ry};
    }

    /** Maps TV D-pad and confirmation/back key codes to deterministic screensaver actions. */
    public static KeyAction decideKey(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return KeyAction.SKIP_NEXT;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                return KeyAction.SKIP_PREV;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return KeyAction.PRESET_NEXT;
            case KeyEvent.KEYCODE_DPAD_UP:
                return KeyAction.PRESET_PREV;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BACK:
                return KeyAction.EXIT;
            default:
                return KeyAction.NONE;
        }
    }

    /**
     * Resolves a monotonic elapsed-realtime deadline ({@code 0L} for unlimited).
     * When {@code hasSavedDeadline} is true, preserves the original deadline verbatim so
     * configuration changes never extend playback past the initial protection timeout.
     */
    public static long resolveTimeoutDeadline(
            boolean hasSavedDeadline,
            long savedDeadlineElapsedMs,
            long nowElapsedMs,
            long timeoutMs) {
        if (hasSavedDeadline) {
            return Math.max(0L, savedDeadlineElapsedMs);
        }
        if (timeoutMs <= 0L) {
            return 0L;
        }
        long safeNow = Math.max(0L, nowElapsedMs);
        return safeNow >= Long.MAX_VALUE - timeoutMs ? Long.MAX_VALUE : safeNow + timeoutMs;
    }

    /** Formats {@code epochMs} in strict zero-padded 24-hour {@code HH:mm} form. */
    public static String formatClock24h(long epochMs, ZoneId zone) {
        ZoneId safeZone = zone != null ? zone : ZoneId.systemDefault();
        return Instant.ofEpochMilli(epochMs).atZone(safeZone).format(CLOCK_24H);
    }

    private static int floorMod(int value, int mod) {
        int r = value % mod;
        return r < 0 ? r + mod : r;
    }
}
