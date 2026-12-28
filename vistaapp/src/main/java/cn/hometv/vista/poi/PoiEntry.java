package cn.hometv.vista.poi;

import java.util.Objects;

/** Immutable timeline milestone caption for a single Vista clip. */
public final class PoiEntry {
    public final int timeSec;
    public final String title;
    public final String subtitle;

    public PoiEntry(int timeSec, String title, String subtitle) {
        this.timeSec = Math.max(0, timeSec);
        this.title = title != null ? title : "";
        this.subtitle = subtitle != null ? subtitle : "";
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PoiEntry)) {
            return false;
        }
        PoiEntry other = (PoiEntry) o;
        return timeSec == other.timeSec
                && title.equals(other.title)
                && subtitle.equals(other.subtitle);
    }

    @Override
    public int hashCode() {
        return Objects.hash(timeSec, title, subtitle);
    }
}
