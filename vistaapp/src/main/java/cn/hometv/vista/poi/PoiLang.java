package cn.hometv.vista.poi;

import java.util.Locale;

/** Display language mode for Vista point-of-interest captions. */
public enum PoiLang {
    ZH("zh"),
    EN("en"),
    OFF("off");

    private final String code;

    PoiLang(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** Maps settings code ("zh", "en", "off") to {@link PoiLang}, defaulting to {@link #ZH}. */
    public static PoiLang fromCode(String code) {
        if (code == null) {
            return ZH;
        }
        String normalized = code.trim().toLowerCase(Locale.US);
        if (EN.code.equals(normalized)) {
            return EN;
        }
        if (OFF.code.equals(normalized)) {
            return OFF;
        }
        return ZH;
    }
}
