package cn.hometv.vista.poi;

import java.util.List;

import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;

/** Resolves the active POI caption for a clip, playback position, and language mode. */
public final class PoiTimelineResolver {
    private final PoiDictionary dictionary;

    public PoiTimelineResolver(PoiDictionary dictionary) {
        this.dictionary = dictionary != null ? dictionary : PoiDictionary.EMPTY;
    }

    /**
     * Resolves the caption for {@code clip} at {@code positionMs} using {@code lang}.
     * Returns {@link PoiCaption#EMPTY} when {@code clip == null} or {@code lang == PoiLang.OFF},
     * and falls back cleanly to clip titles or category labels when no milestone matches.
     */
    public PoiCaption resolve(VistaClip clip, long positionMs, PoiLang lang) {
        if (clip == null || lang == PoiLang.OFF) {
            return PoiCaption.EMPTY;
        }
        PoiLang effectiveLang = lang != null ? lang : PoiLang.ZH;
        if (effectiveLang == PoiLang.EN) {
            return resolveEnglishFallback(clip);
        }

        long clampedMs = Math.max(0L, positionMs);
        long secondsLong = clampedMs / 1000L;
        int positionSec = secondsLong >= Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) secondsLong;

        PoiEntry matched = findActiveEntry(clip, positionSec);
        if (matched != null) {
            return new PoiCaption(matched.title, matched.subtitle);
        }
        return resolveChineseFallback(clip);
    }

    private PoiEntry findActiveEntry(VistaClip clip, int positionSec) {
        List<PoiEntry> entries = dictionary.entriesFor(clip.id);
        if (entries.isEmpty() && !clip.shotId.isEmpty() && !clip.shotId.equals(clip.id)) {
            entries = dictionary.entriesFor(clip.shotId);
        }
        PoiEntry active = null;
        for (int i = 0; i < entries.size(); i++) {
            PoiEntry candidate = entries.get(i);
            if (candidate.timeSec <= positionSec) {
                active = candidate;
            } else {
                break;
            }
        }
        return active;
    }

    private static PoiCaption resolveChineseFallback(VistaClip clip) {
        String categoryLabel = categoryLabelZh(clip.category);
        if (!clip.titleZh.isEmpty()) {
            return new PoiCaption(clip.titleZh, categoryLabel);
        }
        if (!clip.titleEn.isEmpty()) {
            return new PoiCaption(clip.titleEn, categoryLabel);
        }
        return new PoiCaption(categoryLabel, "");
    }

    private static PoiCaption resolveEnglishFallback(VistaClip clip) {
        String categoryLabel = categoryLabelEn(clip.category);
        if (!clip.titleEn.isEmpty()) {
            return new PoiCaption(clip.titleEn, categoryLabel);
        }
        if (!clip.titleZh.isEmpty()) {
            return new PoiCaption(clip.titleZh, categoryLabel);
        }
        return new PoiCaption(categoryLabel, "");
    }

    private static String categoryLabelZh(VistaCategory category) {
        if (category == null) {
            return "";
        }
        switch (category) {
            case CITY:
                return "城市风貌";
            case EARTH:
                return "地球轨道";
            case OCEAN:
                return "蔚蓝海洋";
            case LANDSCAPE:
                return "自然风光";
            case UNDERWATER:
                return "水下世界";
            default:
                return "";
        }
    }

    private static String categoryLabelEn(VistaCategory category) {
        if (category == null) {
            return "";
        }
        switch (category) {
            case CITY:
                return "Cityscape";
            case EARTH:
                return "Earth";
            case OCEAN:
                return "Ocean";
            case LANDSCAPE:
                return "Landscape";
            case UNDERWATER:
                return "Underwater";
            default:
                return "";
        }
    }
}
