package cn.hometv.vista.data;

import java.util.Locale;

/** Curated Vista screensaver clip categories. */
public enum VistaCategory {
    CITY("city"),
    EARTH("earth"),
    OCEAN("ocean"),
    LANDSCAPE("landscape"),
    UNDERWATER("underwater");

    private final String wireKey;

    VistaCategory(String wireKey) {
        this.wireKey = wireKey;
    }

    public String wireKey() {
        return wireKey;
    }

    /** Parses a wire key case-insensitively, returning null when unknown. */
    public static VistaCategory fromWireKey(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.US);
        for (VistaCategory category : values()) {
            if (category.wireKey.equals(normalized)) {
                return category;
            }
        }
        return null;
    }
}
