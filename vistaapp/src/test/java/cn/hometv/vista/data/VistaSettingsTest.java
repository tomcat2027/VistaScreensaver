package cn.hometv.vista.data;

import org.junit.Test;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class VistaSettingsTest {

    @Test
    public void settingsDefaultsMatchSpec() {
        VistaSettings settings = new VistaSettings(new MapStore());

        assertEquals(2L * 1024L * 1024L * 1024L, settings.cacheCapBytes());
        assertFalse(settings.afrEnabled());
        assertFalse(settings.dualPrebufferEnabled());
        assertEquals(30, settings.durationMinutes());
        assertEquals("zh", settings.poiLanguage());
        assertEquals(EnumSet.allOf(VistaCategory.class), settings.enabledCategories());
        assertTrue(settings.shuffle());
        assertFalse(settings.offlineOnly());
        assertEquals(VistaSettings.QUALITY_FHD_SDR, settings.qualityMode());
        assertEquals(VistaSettings.PRESET_CINEMA, settings.overlayPreset());
        assertTrue(settings.burnInDrift());
        assertTrue(settings.dayNightMatch());
        assertTrue(settings.autoWarmup());
    }

    @Test
    public void persistsAndValidatesUpdatedSettings() {
        MapStore store = new MapStore();
        VistaSettings writer = new VistaSettings(store);

        writer.setEnabledCategories(EnumSet.of(VistaCategory.CITY, VistaCategory.UNDERWATER));
        writer.setQualityMode(VistaSettings.QUALITY_UHD_SDR);
        writer.setShuffle(false);
        writer.setCacheCapBytes(1024L * 1024L * 1024L);
        writer.setOfflineOnly(true);
        writer.setOverlayPreset(VistaSettings.PRESET_PURE);
        writer.setPoiLanguage("en");
        writer.setBurnInDrift(false);
        writer.setAfrEnabled(true);
        writer.setDualPrebufferEnabled(true);
        writer.setDurationMinutes(60);
        writer.setDayNightMatch(false);
        writer.setAutoWarmup(false);

        VistaSettings reader = new VistaSettings(store);
        assertEquals(EnumSet.of(VistaCategory.CITY, VistaCategory.UNDERWATER), reader.enabledCategories());
        assertEquals(VistaSettings.QUALITY_UHD_SDR, reader.qualityMode());
        assertFalse(reader.shuffle());
        assertEquals(1024L * 1024L * 1024L, reader.cacheCapBytes());
        assertTrue(reader.offlineOnly());
        assertEquals(VistaSettings.PRESET_PURE, reader.overlayPreset());
        assertEquals("en", reader.poiLanguage());
        assertFalse(reader.burnInDrift());
        assertTrue(reader.afrEnabled());
        assertTrue(reader.dualPrebufferEnabled());
        assertEquals(60, reader.durationMinutes());
        assertFalse(reader.dayNightMatch());
        assertFalse(reader.autoWarmup());

        writer.setOverlayPreset(VistaSettings.PRESET_AMBIENT);
        assertEquals(VistaSettings.PRESET_AMBIENT, reader.overlayPreset());

        // Legacy wire keys normalize cleanly into the 3 borderless presets.
        writer.setOverlayPreset("gallery");
        assertEquals(VistaSettings.PRESET_CINEMA, reader.overlayPreset());
        writer.setOverlayPreset("minimal");
        assertEquals(VistaSettings.PRESET_CINEMA, reader.overlayPreset());
        writer.setOverlayPreset("living");
        assertEquals(VistaSettings.PRESET_AMBIENT, reader.overlayPreset());

        // Explicit user choices (including Auto) survive the new 1080p SDR default.
        writer.setQualityMode(VistaSettings.QUALITY_AUTO);
        assertEquals(VistaSettings.QUALITY_AUTO, reader.qualityMode());
        writer.setQualityMode(VistaSettings.QUALITY_UHD_HDR);
        assertEquals(VistaSettings.QUALITY_UHD_HDR, reader.qualityMode());
        writer.setQualityMode("bogus");
        assertEquals(VistaSettings.QUALITY_FHD_SDR, reader.qualityMode());

        writer.setPoiLanguage("invalid");
        assertEquals("zh", reader.poiLanguage());

        writer.setCacheCapBytes(-100L);
        assertEquals(VistaSettings.DEFAULT_CACHE_CAP_BYTES, reader.cacheCapBytes());
    }

    private static final class MapStore implements VistaSettings.KeyValueStore {
        private final Map<String, Object> map = new HashMap<>();

        @Override
        public String getString(String key, String defaultValue) {
            Object val = map.get(key);
            return val instanceof String ? (String) val : defaultValue;
        }

        @Override
        public void putString(String key, String value) {
            map.put(key, value);
        }

        @Override
        public boolean getBoolean(String key, boolean defaultValue) {
            Object val = map.get(key);
            return val instanceof Boolean ? (Boolean) val : defaultValue;
        }

        @Override
        public void putBoolean(String key, boolean value) {
            map.put(key, value);
        }

        @Override
        public int getInt(String key, int defaultValue) {
            Object val = map.get(key);
            return val instanceof Integer ? (Integer) val : defaultValue;
        }

        @Override
        public void putInt(String key, int value) {
            map.put(key, value);
        }

        @Override
        public long getLong(String key, long defaultValue) {
            Object val = map.get(key);
            return val instanceof Long ? (Long) val : defaultValue;
        }

        @Override
        public void putLong(String key, long value) {
            map.put(key, value);
        }
    }
}
