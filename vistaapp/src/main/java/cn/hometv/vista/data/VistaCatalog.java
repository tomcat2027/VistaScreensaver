package cn.hometv.vista.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Parses and filters the curated Apple 4K Vista catalog with strict HTTPS host enforcement. */
public final class VistaCatalog {
    public static final String BUNDLED_ASSET_PATH = "catalog/vista_catalog.json";
    public static final String ALLOWED_HOST = "sylvan.apple.com";

    private static final int MAX_JSON_CHARS = 2 * 1024 * 1024;
    private static final int MAX_CLIPS = 500;

    private final List<VistaClip> clips;

    public VistaCatalog(List<VistaClip> clips) {
        if (clips == null || clips.isEmpty()) {
            this.clips = Collections.emptyList();
        } else {
            this.clips = Collections.unmodifiableList(new ArrayList<>(clips));
        }
    }

    /** Returns an immutable view of all validated clips in the catalog. */
    public List<VistaClip> clips() {
        return clips;
    }

    /**
     * Returns clips matching {@code enabled}. Falls back to all catalog clips if {@code enabled}
     * is null, empty, or yields no matching clips.
     */
    public List<VistaClip> clipsFor(Set<VistaCategory> enabled) {
        if (enabled == null || enabled.isEmpty() || clips.isEmpty()) {
            return clips;
        }
        List<VistaClip> filtered = new ArrayList<>();
        for (VistaClip clip : clips) {
            if (enabled.contains(clip.category)) {
                filtered.add(clip);
            }
        }
        return filtered.isEmpty() ? clips : Collections.unmodifiableList(filtered);
    }

    /**
     * Parses a catalog JSON string safely. Malformed entries or untrusted URLs are dropped
     * individually without crashing the catalog; clips with no remaining valid URL are omitted.
     */
    public static VistaCatalog parseJson(String json) {
        if (json == null || json.isEmpty() || json.length() > MAX_JSON_CHARS) {
            return new VistaCatalog(Collections.emptyList());
        }
        String trimmed = json.trim();
        if (trimmed.isEmpty()) {
            return new VistaCatalog(Collections.emptyList());
        }
        JSONArray array = extractClipsArray(trimmed);
        if (array == null) {
            return new VistaCatalog(Collections.emptyList());
        }

        int count = Math.min(array.length(), MAX_CLIPS);
        List<VistaClip> parsed = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            JSONObject obj = array.optJSONObject(i);
            VistaClip clip = parseClip(obj);
            if (clip != null) {
                parsed.add(clip);
            }
        }
        return new VistaCatalog(parsed);
    }

    /**
     * Validates that {@code url} uses HTTPS, targets the exact {@code sylvan.apple.com} host
     * without userinfo or an explicit port override, and contains a non-empty path.
     */
    public static boolean isAllowedUrl(String url) {
        if (url == null) {
            return false;
        }
        String candidate = url.trim();
        if (candidate.isEmpty() || !candidate.equals(url)) {
            return false;
        }
        if (containsControlOrBackslash(candidate)) {
            return false;
        }
        URI uri;
        try {
            uri = new URI(candidate);
        } catch (URISyntaxException | IllegalArgumentException ex) {
            return false;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            return false;
        }
        if (uri.getRawUserInfo() != null || uri.getUserInfo() != null) {
            return false;
        }
        if (uri.getPort() != -1) {
            return false;
        }
        if (uri.getHost() == null || !ALLOWED_HOST.equalsIgnoreCase(uri.getHost())) {
            return false;
        }
        if (uri.getRawAuthority() == null || !ALLOWED_HOST.equalsIgnoreCase(uri.getRawAuthority())) {
            return false;
        }
        String rawPath = uri.getRawPath();
        return rawPath != null && rawPath.startsWith("/") && rawPath.length() > 1;
    }

    private static JSONArray extractClipsArray(String trimmed) {
        try {
            if (trimmed.startsWith("{")) {
                JSONObject root = new JSONObject(trimmed);
                return root.optJSONArray("clips");
            }
            if (trimmed.startsWith("[")) {
                return new JSONArray(trimmed);
            }
            return null;
        } catch (JSONException ex) {
            return null;
        }
    }

    private static VistaClip parseClip(JSONObject obj) {
        if (obj == null) {
            return null;
        }
        String id = nonEmptyString(obj.optString("id", ""));
        if (id == null) {
            return null;
        }
        VistaCategory category = VistaCategory.fromWireKey(obj.optString("category", ""));
        if (category == null) {
            return null;
        }

        String url4kHdr = validatedUrl(obj, "url4kHdr", "url-4K-HDR");
        String url4kSdr = validatedUrl(obj, "url4kSdr", "url-4K-SDR");
        String url1080Sdr = validatedUrl(obj, "url1080Sdr", "url-1080-SDR");
        String url1080Avc = validatedUrl(obj, "url1080Avc", "url-1080-H264");
        if (url4kHdr == null && url4kSdr == null && url1080Sdr == null && url1080Avc == null) {
            return null;
        }

        String shotId = nonEmptyString(obj.optString("shotId", ""));
        TimeOfDay timeOfDay = TimeOfDay.fromWireKey(obj.optString("timeOfDay", ""));
        String titleZh = obj.optString("titleZh", "").trim();
        String titleEn = obj.optString("titleEn", "").trim();
        int durationSec = Math.max(0, obj.optInt("durationSec", 0));
        long estimatedBytes = Math.max(0L, obj.optLong("estimatedBytes", 0L));

        return new VistaClip(
                id,
                shotId != null ? shotId : id,
                category,
                titleZh,
                titleEn,
                url4kHdr,
                url4kSdr,
                url1080Sdr,
                url1080Avc,
                durationSec,
                estimatedBytes,
                timeOfDay);
    }

    private static String validatedUrl(JSONObject obj, String primaryKey, String fallbackKey) {
        String raw = obj.optString(primaryKey, "");
        if (raw.isEmpty() && fallbackKey != null) {
            raw = obj.optString(fallbackKey, "");
        }
        return isAllowedUrl(raw) ? raw : null;
    }

    private static String nonEmptyString(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean containsControlOrBackslash(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch <= 0x20 || ch == '\\') {
                return true;
            }
        }
        return false;
    }
}
