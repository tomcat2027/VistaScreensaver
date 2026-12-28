package cn.hometv.vista.ui;

/**
 * Immutable overlay configuration snapshot supplied optionally by a trusted host launcher.
 *
 * <p>Standalone launches pass {@link #empty()}, cleanly hiding weather and music cards while
 * displaying clock, date, Chinese POI captions, and Suishi almanac according to the preset.
 */
public final class VistaOverlaySnapshot {
    private static final VistaOverlaySnapshot EMPTY = new Builder().build();

    public final String weatherTemp;
    public final String weatherCity;
    public final String weatherRange;
    public final String musicTitle;
    public final String musicArtist;
    public final String musicAppLabel;
    public final boolean musicPlaying;
    public final String presetOverride;
    public final long protectionTimeoutMs;
    public final boolean reduceMotion;
    public final int glassStyle;
    public final int glassInk;

    private VistaOverlaySnapshot(Builder builder) {
        this.weatherTemp = clean(builder.weatherTemp);
        this.weatherCity = clean(builder.weatherCity);
        this.weatherRange = clean(builder.weatherRange);
        this.musicTitle = clean(builder.musicTitle);
        this.musicArtist = clean(builder.musicArtist);
        this.musicAppLabel = clean(builder.musicAppLabel);
        this.musicPlaying = builder.musicPlaying;
        this.presetOverride = cleanOrNull(builder.presetOverride);
        this.protectionTimeoutMs = builder.protectionTimeoutMs == -1L
                ? -1L : Math.max(0L, builder.protectionTimeoutMs);
        this.reduceMotion = builder.reduceMotion;
        this.glassStyle = builder.glassStyle;
        this.glassInk = builder.glassInk;
    }

    public static VistaOverlaySnapshot empty() {
        return EMPTY;
    }

    public boolean hasWeather() {
        return !weatherTemp.isEmpty() || !weatherCity.isEmpty() || !weatherRange.isEmpty();
    }

    public boolean hasMusic() {
        return !musicTitle.isEmpty();
    }

    /** Resolves the effective preset, ignoring unknown or blank override values. */
    public OverlayPreset resolvePreset(String fallbackWireKey) {
        OverlayPreset override = OverlayPreset.parseOptional(presetOverride);
        return override != null ? override : OverlayPreset.fromWireKey(fallbackWireKey);
    }

    /**
     * Resolves the effective screen-protection timeout in milliseconds.
     * Returns {@code 0L} when unlimited (follow system sleep / DreamService policy).
     * A host override of {@code -1L} explicitly selects unlimited over plugin settings.
     */
    public long resolveTimeoutMs(int settingsDurationMinutes) {
        if (protectionTimeoutMs < 0L) {
            return 0L;
        }
        if (protectionTimeoutMs > 0L) {
            return protectionTimeoutMs;
        }
        if (settingsDurationMinutes > 0) {
            return settingsDurationMinutes * 60_000L;
        }
        return 0L;
    }

    private static String clean(String value) {
        return value != null ? value.trim() : "";
    }

    private static String cleanOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static final class Builder {
        private String weatherTemp;
        private String weatherCity;
        private String weatherRange;
        private String musicTitle;
        private String musicArtist;
        private String musicAppLabel;
        private boolean musicPlaying;
        private String presetOverride;
        private long protectionTimeoutMs;
        private boolean reduceMotion;
        private int glassStyle;
        private int glassInk;

        public Builder weather(String temp, String city, String range) {
            this.weatherTemp = temp;
            this.weatherCity = city;
            this.weatherRange = range;
            return this;
        }

        public Builder music(String title, String artist, String appLabel, boolean playing) {
            this.musicTitle = title;
            this.musicArtist = artist;
            this.musicAppLabel = appLabel;
            this.musicPlaying = playing;
            return this;
        }

        public Builder presetOverride(String presetOverride) {
            this.presetOverride = presetOverride;
            return this;
        }

        public Builder protectionTimeoutMs(long protectionTimeoutMs) {
            this.protectionTimeoutMs = protectionTimeoutMs;
            return this;
        }

        public Builder reduceMotion(boolean reduceMotion) {
            this.reduceMotion = reduceMotion;
            return this;
        }

        public Builder glassAppearance(int glassStyle, int glassInk) {
            this.glassStyle = glassStyle;
            this.glassInk = glassInk;
            return this;
        }

        public VistaOverlaySnapshot build() {
            return new VistaOverlaySnapshot(this);
        }
    }
}
