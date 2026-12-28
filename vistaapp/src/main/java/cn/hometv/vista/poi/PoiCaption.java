package cn.hometv.vista.poi;

import java.util.Objects;

/** Resolved point-of-interest caption for display in the Vista overlay. */
public final class PoiCaption {
    public static final PoiCaption EMPTY = new PoiCaption("", "");

    public final String title;
    public final String subtitle;

    public PoiCaption(String title, String subtitle) {
        this.title = title != null ? title : "";
        this.subtitle = subtitle != null ? subtitle : "";
    }

    public boolean isEmpty() {
        return title.isEmpty() && subtitle.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof PoiCaption)) {
            return false;
        }
        PoiCaption other = (PoiCaption) o;
        return title.equals(other.title) && subtitle.equals(other.subtitle);
    }

    @Override
    public int hashCode() {
        return Objects.hash(title, subtitle);
    }
}
