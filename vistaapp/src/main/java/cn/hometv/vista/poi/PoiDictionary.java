package cn.hometv.vista.poi;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Parses and indexes localized timeline POI captions keyed by clip ID. */
public final class PoiDictionary {
    public static final String BUNDLED_ZH_CN_ASSET_PATH = "poi/zh_cn.json";
    public static final PoiDictionary EMPTY = new PoiDictionary(Collections.emptyMap());

    private static final int MAX_JSON_CHARS = 1024 * 1024;
    private static final int MAX_CLIPS = 500;
    private static final int MAX_ENTRIES_PER_CLIP = 64;

    private final Map<String, List<PoiEntry>> entriesByClip;

    private PoiDictionary(Map<String, List<PoiEntry>> entriesByClip) {
        this.entriesByClip = entriesByClip.isEmpty()
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(entriesByClip);
    }

    /** Returns an immutable, ascending time-ordered list of POI entries for {@code clipId}. */
    public List<PoiEntry> entriesFor(String clipId) {
        if (clipId == null) {
            return Collections.emptyList();
        }
        List<PoiEntry> entries = entriesByClip.get(clipId.trim());
        return entries != null ? entries : Collections.emptyList();
    }

    public Set<String> clipIds() {
        return entriesByClip.keySet();
    }

    /**
     * Parses a POI JSON dictionary safely. Malformed entries or oversized payloads are
     * ignored without throwing so playback never fails on missing caption metadata.
     */
    public static PoiDictionary parseJson(String json) {
        if (json == null || json.isEmpty() || json.length() > MAX_JSON_CHARS) {
            return EMPTY;
        }
        String trimmed = json.trim();
        if (!trimmed.startsWith("{")) {
            return EMPTY;
        }
        JSONObject clipsObj = extractClipsObject(trimmed);
        if (clipsObj == null) {
            return EMPTY;
        }

        Map<String, List<PoiEntry>> parsed = new LinkedHashMap<>();
        Iterator<String> keys = clipsObj.keys();
        while (keys.hasNext() && parsed.size() < MAX_CLIPS) {
            String rawKey = keys.next();
            if (rawKey == null) {
                continue;
            }
            String clipId = rawKey.trim();
            if (clipId.isEmpty()) {
                continue;
            }
            JSONArray array = clipsObj.optJSONArray(rawKey);
            List<PoiEntry> entries = parseEntries(array);
            if (!entries.isEmpty()) {
                parsed.put(clipId, Collections.unmodifiableList(entries));
            }
        }
        return parsed.isEmpty() ? EMPTY : new PoiDictionary(parsed);
    }

    private static JSONObject extractClipsObject(String trimmed) {
        try {
            JSONObject root = new JSONObject(trimmed);
            JSONObject clips = root.optJSONObject("clips");
            return clips != null ? clips : root;
        } catch (JSONException ex) {
            return null;
        }
    }

    private static List<PoiEntry> parseEntries(JSONArray array) {
        if (array == null || array.length() == 0) {
            return Collections.emptyList();
        }
        int count = Math.min(array.length(), MAX_ENTRIES_PER_CLIP);
        List<PoiEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            JSONObject obj = array.optJSONObject(i);
            if (obj == null || !obj.has("timeSec") || obj.isNull("timeSec")) {
                continue;
            }
            int timeSec = obj.optInt("timeSec", -1);
            if (timeSec < 0) {
                continue;
            }
            String title = optCleanString(obj, "title");
            if (title.isEmpty()) {
                continue;
            }
            String subtitle = optCleanString(obj, "subtitle");
            entries.add(new PoiEntry(timeSec, title, subtitle));
        }
        if (entries.size() > 1) {
            entries.sort(Comparator.comparingInt(entry -> entry.timeSec));
        }
        return entries;
    }

    private static String optCleanString(JSONObject obj, String key) {
        if (obj.isNull(key)) {
            return "";
        }
        return obj.optString(key, "").trim();
    }
}
