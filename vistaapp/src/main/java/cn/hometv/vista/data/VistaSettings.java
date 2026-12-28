package cn.hometv.vista.data;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/** Persistent settings repository backed by a narrow key-value store interface. */
public final class VistaSettings {
    public static final String PREFS_NAME = "vista_prefs";

    public static final long DEFAULT_CACHE_CAP_BYTES = 2L * 1024L * 1024L * 1024L;
    public static final int DEFAULT_DURATION_MINUTES = 30;

    public static final String QUALITY_AUTO = "auto";
    public static final String QUALITY_UHD_HDR = "4k_hdr";
    public static final String QUALITY_UHD_SDR = "4k_sdr";
    public static final String QUALITY_FHD_SDR = "1080p_sdr";

    public static final String PRESET_PURE = "pure";
    public static final String PRESET_CINEMA = "cinema";
    public static final String PRESET_AMBIENT = "ambient";

    public static final String POI_LANG_ZH = "zh";
    public static final String POI_LANG_EN = "en";
    public static final String POI_LANG_OFF = "off";

    private static final String KEY_CATEGORIES = "enabled_categories";
    private static final String KEY_QUALITY_MODE = "quality_mode";
    private static final String KEY_SHUFFLE = "shuffle";
    private static final String KEY_CACHE_CAP_BYTES = "cache_cap_bytes";
    private static final String KEY_OFFLINE_ONLY = "offline_only";
    private static final String KEY_OVERLAY_PRESET = "overlay_preset";
    private static final String KEY_POI_LANG = "poi_language";
    private static final String KEY_BURN_IN_DRIFT = "burn_in_drift";
    private static final String KEY_AFR_ENABLED = "afr_enabled";
    private static final String KEY_DUAL_PREBUFFER = "dual_prebuffer_enabled";
    private static final String KEY_DURATION_MINUTES = "duration_minutes";
    private static final String KEY_DAY_NIGHT_MATCH = "day_night_match";
    private static final String KEY_AUTO_WARMUP = "auto_warmup";

    /** Minimal key-value storage abstraction so JVM unit tests run without Android mocks. */
    public interface KeyValueStore {
        String getString(String key, String defaultValue);
        void putString(String key, String value);
        boolean getBoolean(String key, boolean defaultValue);
        void putBoolean(String key, boolean value);
        int getInt(String key, int defaultValue);
        void putInt(String key, int value);
        long getLong(String key, long defaultValue);
        void putLong(String key, long value);
    }

    private final KeyValueStore store;

    public VistaSettings(KeyValueStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    public static VistaSettings from(Context context) {
        SharedPreferences prefs = context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return from(prefs);
    }

    public static VistaSettings from(SharedPreferences prefs) {
        return new VistaSettings(new SharedPrefsStore(prefs));
    }

    public Set<VistaCategory> enabledCategories() {
        String raw = store.getString(KEY_CATEGORIES, "");
        if (raw == null || raw.trim().isEmpty()) {
            return EnumSet.allOf(VistaCategory.class);
        }
        EnumSet<VistaCategory> result = EnumSet.noneOf(VistaCategory.class);
        String[] parts = raw.split(",");
        for (String part : parts) {
            VistaCategory category = VistaCategory.fromWireKey(part);
            if (category != null) {
                result.add(category);
            }
        }
        return result.isEmpty() ? EnumSet.allOf(VistaCategory.class) : result;
    }

    public void setEnabledCategories(Set<VistaCategory> categories) {
        if (categories == null || categories.isEmpty()) {
            store.putString(KEY_CATEGORIES, "");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (VistaCategory category : VistaCategory.values()) {
            if (categories.contains(category)) {
                if (sb.length() > 0) {
                    sb.append(',');
                }
                sb.append(category.wireKey());
            }
        }
        store.putString(KEY_CATEGORIES, sb.toString());
    }

    public String qualityMode() {
        return normalizeQualityMode(store.getString(KEY_QUALITY_MODE, QUALITY_FHD_SDR));
    }

    public void setQualityMode(String qualityMode) {
        store.putString(KEY_QUALITY_MODE, normalizeQualityMode(qualityMode));
    }

    public boolean shuffle() {
        return store.getBoolean(KEY_SHUFFLE, true);
    }

    public void setShuffle(boolean shuffle) {
        store.putBoolean(KEY_SHUFFLE, shuffle);
    }

    public long cacheCapBytes() {
        long val = store.getLong(KEY_CACHE_CAP_BYTES, DEFAULT_CACHE_CAP_BYTES);
        return val > 0L ? val : DEFAULT_CACHE_CAP_BYTES;
    }

    public void setCacheCapBytes(long bytes) {
        store.putLong(KEY_CACHE_CAP_BYTES, bytes > 0L ? bytes : DEFAULT_CACHE_CAP_BYTES);
    }

    public boolean offlineOnly() {
        return store.getBoolean(KEY_OFFLINE_ONLY, false);
    }

    public void setOfflineOnly(boolean offlineOnly) {
        store.putBoolean(KEY_OFFLINE_ONLY, offlineOnly);
    }

    public String overlayPreset() {
        return normalizeOverlayPreset(store.getString(KEY_OVERLAY_PRESET, PRESET_CINEMA));
    }

    public void setOverlayPreset(String preset) {
        store.putString(KEY_OVERLAY_PRESET, normalizeOverlayPreset(preset));
    }

    public String poiLanguage() {
        return normalizePoiLanguage(store.getString(KEY_POI_LANG, POI_LANG_ZH));
    }

    public void setPoiLanguage(String language) {
        store.putString(KEY_POI_LANG, normalizePoiLanguage(language));
    }

    public boolean burnInDrift() {
        return store.getBoolean(KEY_BURN_IN_DRIFT, true);
    }

    public void setBurnInDrift(boolean enabled) {
        store.putBoolean(KEY_BURN_IN_DRIFT, enabled);
    }

    public boolean afrEnabled() {
        return store.getBoolean(KEY_AFR_ENABLED, false);
    }

    public void setAfrEnabled(boolean enabled) {
        store.putBoolean(KEY_AFR_ENABLED, enabled);
    }

    public boolean dualPrebufferEnabled() {
        return store.getBoolean(KEY_DUAL_PREBUFFER, false);
    }

    public void setDualPrebufferEnabled(boolean enabled) {
        store.putBoolean(KEY_DUAL_PREBUFFER, enabled);
    }

    public int durationMinutes() {
        int val = store.getInt(KEY_DURATION_MINUTES, DEFAULT_DURATION_MINUTES);
        return (val == -1 || val > 0) ? val : DEFAULT_DURATION_MINUTES;
    }

    public void setDurationMinutes(int minutes) {
        int valid = (minutes == -1 || minutes > 0) ? minutes : DEFAULT_DURATION_MINUTES;
        store.putInt(KEY_DURATION_MINUTES, valid);
    }

    public boolean dayNightMatch() {
        return store.getBoolean(KEY_DAY_NIGHT_MATCH, true);
    }

    public void setDayNightMatch(boolean enabled) {
        store.putBoolean(KEY_DAY_NIGHT_MATCH, enabled);
    }

    public boolean autoWarmup() {
        return store.getBoolean(KEY_AUTO_WARMUP, true);
    }

    public void setAutoWarmup(boolean enabled) {
        store.putBoolean(KEY_AUTO_WARMUP, enabled);
    }

    private static String normalizeQualityMode(String raw) {
        if (QUALITY_AUTO.equals(raw)
                || QUALITY_UHD_HDR.equals(raw)
                || QUALITY_UHD_SDR.equals(raw)
                || QUALITY_FHD_SDR.equals(raw)) {
            return raw;
        }
        // Compatibility-first default: 1080p SDR starts fast and avoids fake-HDR tone mapping.
        return QUALITY_FHD_SDR;
    }

    private static String normalizeOverlayPreset(String raw) {
        if (PRESET_PURE.equals(raw)) {
            return PRESET_PURE;
        }
        if (PRESET_AMBIENT.equals(raw) || "living".equals(raw)) {
            return PRESET_AMBIENT;
        }
        return PRESET_CINEMA;
    }

    private static String normalizePoiLanguage(String raw) {
        if (POI_LANG_EN.equals(raw) || POI_LANG_OFF.equals(raw)) {
            return raw;
        }
        return POI_LANG_ZH;
    }

    private static final class SharedPrefsStore implements KeyValueStore {
        private final SharedPreferences prefs;

        SharedPrefsStore(SharedPreferences prefs) {
            this.prefs = Objects.requireNonNull(prefs, "prefs");
        }

        @Override
        public String getString(String key, String defaultValue) {
            try {
                String value = prefs.getString(key, defaultValue);
                return value != null ? value : defaultValue;
            } catch (ClassCastException ignored) {
                return defaultValue;
            }
        }

        @Override
        public void putString(String key, String value) {
            prefs.edit().putString(key, value).apply();
        }

        @Override
        public boolean getBoolean(String key, boolean defaultValue) {
            try {
                return prefs.getBoolean(key, defaultValue);
            } catch (ClassCastException ignored) {
                return defaultValue;
            }
        }

        @Override
        public void putBoolean(String key, boolean value) {
            prefs.edit().putBoolean(key, value).apply();
        }

        @Override
        public int getInt(String key, int defaultValue) {
            try {
                return prefs.getInt(key, defaultValue);
            } catch (ClassCastException ignored) {
                return defaultValue;
            }
        }

        @Override
        public void putInt(String key, int value) {
            prefs.edit().putInt(key, value).apply();
        }

        @Override
        public long getLong(String key, long defaultValue) {
            try {
                return prefs.getLong(key, defaultValue);
            } catch (ClassCastException ignored) {
                return defaultValue;
            }
        }

        @Override
        public void putLong(String key, long value) {
            prefs.edit().putLong(key, value).apply();
        }
    }
}
