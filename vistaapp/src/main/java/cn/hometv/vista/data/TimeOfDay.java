package cn.hometv.vista.data;

import java.util.Locale;

/** Coarse lighting bucket used for optional day/night smart playlist ordering. */
public enum TimeOfDay {
    DAY("day"),
    NIGHT("night"),
    ANY("any");

    private final String wireKey;

    TimeOfDay(String wireKey) {
        this.wireKey = wireKey;
    }

    public String wireKey() {
        return wireKey;
    }

    /** Parses a catalog/wire value, defaulting null or unknown strings to {@link #ANY}. */
    public static TimeOfDay fromWireKey(String raw) {
        if (raw == null) {
            return ANY;
        }
        String normalized = raw.trim().toLowerCase(Locale.US);
        if ("day".equals(normalized)) {
            return DAY;
        }
        if ("night".equals(normalized)) {
            return NIGHT;
        }
        return ANY;
    }
}
