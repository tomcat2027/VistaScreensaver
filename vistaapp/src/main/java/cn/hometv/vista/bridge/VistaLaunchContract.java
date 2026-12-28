package cn.hometv.vista.bridge;

import android.content.Intent;
import android.os.Bundle;

import cn.hometv.vista.ui.VistaOverlaySnapshot;
import cn.hometv.vista.ui.OverlayPreset;

import java.util.function.Predicate;

/**
 * Shared Intent/Bundle contract and sanitizer between {@link VistaLaunchActivity} and
 * {@code VistaPlayerActivity}.
 *
 * <p>External extras are strictly allowlisted and stripped whenever the caller is untrusted.
 * Artwork payloads above {@link #MAX_ARTWORK_BYTES} are dropped. Pure payload sanitization runs
 * identically on JVM unit tests without Android mocks.
 */
public final class VistaLaunchContract {
    public static final String ACTION_START_SCREENSAVER =
            "cn.hometv.vista.action.START_SCREENSAVER";
    public static final String EXTRA_TRUSTED_INTERNAL =
            "cn.hometv.vista.extra.TRUSTED_INTERNAL";
    public static final String EXTRA_LAUNCH_TOKEN =
            "cn.hometv.vista.extra.LAUNCH_TOKEN";
    public static final String KEY_LAUNCH_TOKEN = "launch_token";
    public static final long TIMEOUT_UNLIMITED = -1L;

    public static final int MAX_ARTWORK_BYTES = 64 * 1024;
    public static final int MAX_TEXT_CHARS = 160;
    public static final long MAX_PROTECTION_TIMEOUT_MS = 24L * 60L * 60L * 1000L;
    private static final int MAX_GLASS_STYLE = 4;

    public static final String KEY_WEATHER_TEMP = "weather_temp";
    public static final String KEY_WEATHER_CITY = "weather_city";
    public static final String KEY_WEATHER_RANGE = "weather_range";
    public static final String KEY_MUSIC_TITLE = "music_title";
    public static final String KEY_MUSIC_ARTIST = "music_artist";
    public static final String KEY_MUSIC_APP_LABEL = "music_app_label";
    public static final String KEY_MUSIC_PLAYING = "music_playing";
    public static final String KEY_MUSIC_ARTWORK = "music_artwork";
    public static final String KEY_PRESET_OVERRIDE = "preset_override";
    public static final String KEY_PROTECTION_TIMEOUT_MS = "protection_timeout_ms";
    public static final String KEY_REDUCE_MOTION = "reduce_motion";
    public static final String KEY_GLASS_STYLE = "glass_style";
    public static final String KEY_GLASS_INK = "glass_ink";

    private VistaLaunchContract() {
    }

    /** Pure-Java representation of the allowlisted launch snapshot extras. */
    public static final class LaunchPayload {
        public String weatherTemp = "";
        public String weatherCity = "";
        public String weatherRange = "";
        public String musicTitle = "";
        public String musicArtist = "";
        public String musicAppLabel = "";
        public boolean musicPlaying;
        public byte[] musicArtwork;
        public String presetOverride;
        public long protectionTimeoutMs;
        public boolean reduceMotion;
        public int glassStyle;
        public int glassInk;

        public VistaOverlaySnapshot toSnapshot() {
            return new VistaOverlaySnapshot.Builder()
                    .weather(weatherTemp, weatherCity, weatherRange)
                    .music(musicTitle, musicArtist, musicAppLabel, musicPlaying)
                    .presetOverride(presetOverride)
                    .protectionTimeoutMs(protectionTimeoutMs)
                    .reduceMotion(reduceMotion)
                    .glassAppearance(glassStyle, glassInk)
                    .build();
        }
    }

    /**
     * Sanitizes a pure {@link LaunchPayload}. Returns an empty payload whenever
     * {@code trustedCaller} is {@code false} or {@code raw} is {@code null}.
     */
    public static LaunchPayload sanitizePayload(LaunchPayload raw, boolean trustedCaller) {
        LaunchPayload clean = new LaunchPayload();
        if (!trustedCaller || raw == null) {
            return clean;
        }
        clean.weatherTemp = sanitizeText(raw.weatherTemp, MAX_TEXT_CHARS);
        clean.weatherCity = sanitizeText(raw.weatherCity, MAX_TEXT_CHARS);
        clean.weatherRange = sanitizeText(raw.weatherRange, MAX_TEXT_CHARS);
        clean.musicTitle = sanitizeText(raw.musicTitle, MAX_TEXT_CHARS);
        clean.musicArtist = sanitizeText(raw.musicArtist, MAX_TEXT_CHARS);
        clean.musicAppLabel = sanitizeText(raw.musicAppLabel, MAX_TEXT_CHARS);
        clean.musicPlaying = raw.musicPlaying;
        if (raw.musicArtwork != null
                && raw.musicArtwork.length > 0
                && raw.musicArtwork.length <= MAX_ARTWORK_BYTES) {
            clean.musicArtwork = raw.musicArtwork.clone();
        }
        OverlayPreset preset = OverlayPreset.parseOptional(sanitizeText(raw.presetOverride, 32));
        clean.presetOverride = preset != null ? preset.wireKey() : null;
        clean.protectionTimeoutMs = raw.protectionTimeoutMs == TIMEOUT_UNLIMITED
                ? TIMEOUT_UNLIMITED
                : Math.min(Math.max(0L, raw.protectionTimeoutMs), MAX_PROTECTION_TIMEOUT_MS);
        clean.reduceMotion = raw.reduceMotion;
        clean.glassStyle = (raw.glassStyle >= 0 && raw.glassStyle <= MAX_GLASS_STYLE)
                ? raw.glassStyle : 0;
        clean.glassInk = raw.glassInk;
        return clean;
    }

    /**
     * Sanitizes an incoming Android {@link Bundle} into a brand-new allowlisted {@link Bundle}.
     * Never propagates {@link #EXTRA_TRUSTED_INTERNAL} or unknown/untrusted Parcelables.
     */
    public static Bundle sanitizeIncoming(Bundle extras, boolean trustedCaller) {
        Bundle out = new Bundle();
        if (!trustedCaller || extras == null) {
            return out;
        }
        LaunchPayload raw;
        try {
            raw = fromBundle(extras);
        } catch (RuntimeException malformed) {
            return out;
        }
        writePayload(sanitizePayload(raw, true), out);
        return out;
    }

    /**
     * Authorizes a launch trampoline request. When {@code callingPackage} is present it must pass
     * {@code callingPackageAllowed} (any unused token is still consumed to prevent lingering).
     * When {@code callingPackage} is {@code null} (standard {@code NEW_TASK} launch), a valid
     * single-use token issued by {@link VistaBridgeProvider} is strictly required.
     */
    public static boolean authorizeLaunch(
            String callingPackage,
            Predicate<String> callingPackageAllowed,
            String launchToken,
            Predicate<String> tokenConsumer) {
        if (callingPackage != null) {
            boolean allowed = callingPackageAllowed != null
                    && callingPackageAllowed.test(callingPackage);
            if (allowed && tokenConsumer != null && launchToken != null) {
                tokenConsumer.test(launchToken);
            }
            return allowed;
        }
        return tokenConsumer != null && tokenConsumer.test(launchToken);
    }

    /**
     * Builds an {@link VistaOverlaySnapshot} only when {@code intent} carries the package-internal
     * {@link #EXTRA_TRUSTED_INTERNAL} flag set by {@link VistaLaunchActivity}.
     */
    public static VistaOverlaySnapshot snapshotFromIntent(Intent intent) {
        if (intent == null) {
            return VistaOverlaySnapshot.empty();
        }
        try {
            if (!intent.getBooleanExtra(EXTRA_TRUSTED_INTERNAL, false)) {
                return VistaOverlaySnapshot.empty();
            }
            Bundle extras = intent.getExtras();
            if (extras == null) {
                return VistaOverlaySnapshot.empty();
            }
            return sanitizePayload(fromBundle(extras), true).toSnapshot();
        } catch (RuntimeException malformed) {
            return VistaOverlaySnapshot.empty();
        }
    }

    private static LaunchPayload fromBundle(Bundle extras) {
        LaunchPayload raw = new LaunchPayload();
        raw.weatherTemp = extras.getString(KEY_WEATHER_TEMP, "");
        raw.weatherCity = extras.getString(KEY_WEATHER_CITY, "");
        raw.weatherRange = extras.getString(KEY_WEATHER_RANGE, "");
        raw.musicTitle = extras.getString(KEY_MUSIC_TITLE, "");
        raw.musicArtist = extras.getString(KEY_MUSIC_ARTIST, "");
        raw.musicAppLabel = extras.getString(KEY_MUSIC_APP_LABEL, "");
        raw.musicPlaying = extras.getBoolean(KEY_MUSIC_PLAYING, false);
        raw.musicArtwork = extras.getByteArray(KEY_MUSIC_ARTWORK);
        raw.presetOverride = extras.getString(KEY_PRESET_OVERRIDE, null);
        raw.protectionTimeoutMs = extras.getLong(KEY_PROTECTION_TIMEOUT_MS, 0L);
        raw.reduceMotion = extras.getBoolean(KEY_REDUCE_MOTION, false);
        raw.glassStyle = extras.getInt(KEY_GLASS_STYLE, 0);
        raw.glassInk = extras.getInt(KEY_GLASS_INK, 0);
        return raw;
    }

    private static void writePayload(LaunchPayload clean, Bundle out) {
        if (!clean.weatherTemp.isEmpty()) out.putString(KEY_WEATHER_TEMP, clean.weatherTemp);
        if (!clean.weatherCity.isEmpty()) out.putString(KEY_WEATHER_CITY, clean.weatherCity);
        if (!clean.weatherRange.isEmpty()) out.putString(KEY_WEATHER_RANGE, clean.weatherRange);
        if (!clean.musicTitle.isEmpty()) out.putString(KEY_MUSIC_TITLE, clean.musicTitle);
        if (!clean.musicArtist.isEmpty()) out.putString(KEY_MUSIC_ARTIST, clean.musicArtist);
        if (!clean.musicAppLabel.isEmpty()) out.putString(KEY_MUSIC_APP_LABEL, clean.musicAppLabel);
        if (clean.musicPlaying) out.putBoolean(KEY_MUSIC_PLAYING, true);
        if (clean.musicArtwork != null) out.putByteArray(KEY_MUSIC_ARTWORK, clean.musicArtwork);
        if (clean.presetOverride != null) out.putString(KEY_PRESET_OVERRIDE, clean.presetOverride);
        if (clean.protectionTimeoutMs > 0L || clean.protectionTimeoutMs == TIMEOUT_UNLIMITED) {
            out.putLong(KEY_PROTECTION_TIMEOUT_MS, clean.protectionTimeoutMs);
        }
        if (clean.reduceMotion) out.putBoolean(KEY_REDUCE_MOTION, true);
        if (clean.glassStyle != 0) out.putInt(KEY_GLASS_STYLE, clean.glassStyle);
        if (clean.glassInk != 0) out.putInt(KEY_GLASS_INK, clean.glassInk);
    }

    private static String sanitizeText(String value, int maxLen) {
        if (value == null || value.isEmpty() || maxLen <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(Math.min(value.length(), maxLen));
        for (int i = 0; i < value.length() && sb.length() < maxLen; i++) {
            char ch = value.charAt(i);
            if (!Character.isISOControl(ch)) {
                sb.append(ch);
            }
        }
        return sb.toString().trim();
    }
}
