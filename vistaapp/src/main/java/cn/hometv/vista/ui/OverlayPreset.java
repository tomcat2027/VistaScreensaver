package cn.hometv.vista.ui;

import cn.hometv.vista.data.VistaSettings;

/** Visual layout presets for the borderless Vista screensaver overlay. */
public enum OverlayPreset {
    PURE(VistaSettings.PRESET_PURE),
    CINEMA(VistaSettings.PRESET_CINEMA),
    AMBIENT(VistaSettings.PRESET_AMBIENT);

    private final String wireKey;

    OverlayPreset(String wireKey) {
        this.wireKey = wireKey;
    }

    public String wireKey() {
        return wireKey;
    }

    /** Maps a persisted or snapshot preset string to an {@link OverlayPreset}, defaulting to {@link #CINEMA}. */
    public static OverlayPreset fromWireKey(String raw) {
        OverlayPreset parsed = parseOptional(raw);
        return parsed != null ? parsed : CINEMA;
    }

    /**
     * Returns the matching preset for a known wire key (including legacy aliases),
     * or {@code null} if unknown or empty.
     */
    public static OverlayPreset parseOptional(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        for (OverlayPreset preset : values()) {
            if (preset.wireKey.equals(trimmed)) {
                return preset;
            }
        }
        if ("minimal".equals(trimmed) || "gallery".equals(trimmed)) {
            return CINEMA;
        }
        if ("living".equals(trimmed)) {
            return AMBIENT;
        }
        return null;
    }
}
