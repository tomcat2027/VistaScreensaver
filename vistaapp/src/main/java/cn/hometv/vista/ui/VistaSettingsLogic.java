package cn.hometv.vista.ui;

import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.playback.VistaPlaybackProfile;
import cn.hometv.vista.playback.VistaQualityPolicy;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Pure Java settings policies, category counts, download queue builder, and byte formatting. */
final class VistaSettingsLogic {
    private static final long KB = 1024L;
    private static final long MB = 1024L * KB;
    private static final long GB = 1024L * MB;
    private static final int MIN_AFR_SDK = 30;

    enum Section {
        PLAYBACK,
        DISPLAY,
        CACHE_SYSTEM
    }

    static final long[] CACHE_CAP_OPTIONS = {
        512L * MB,
        1L * GB,
        2L * GB,
        4L * GB
    };

    static final int[] DURATION_OPTIONS = {15, 30, 60, -1};

    static final String[] QUALITY_OPTIONS = {
        VistaSettings.QUALITY_AUTO,
        VistaSettings.QUALITY_UHD_HDR,
        VistaSettings.QUALITY_UHD_SDR,
        VistaSettings.QUALITY_FHD_SDR
    };

    static final String[] PRESET_OPTIONS = {
        VistaSettings.PRESET_PURE,
        VistaSettings.PRESET_CINEMA,
        VistaSettings.PRESET_AMBIENT
    };

    static final String[] POI_LANG_OPTIONS = {
        VistaSettings.POI_LANG_ZH,
        VistaSettings.POI_LANG_EN,
        VistaSettings.POI_LANG_OFF
    };

    static final class CategoryStats {
        final int totalClips;
        final int cachedClips;

        CategoryStats(int totalClips, int cachedClips) {
            this.totalClips = totalClips;
            this.cachedClips = cachedClips;
        }
    }

    static final class DownloadItem {
        final VistaClip clip;
        final QualityTier tier;

        DownloadItem(VistaClip clip, QualityTier tier) {
            this.clip = Objects.requireNonNull(clip, "clip");
            this.tier = Objects.requireNonNull(tier, "tier");
        }
    }

    static final class CategoryDownloadPlan {
        final List<DownloadItem> items;
        final long totalEstimatedBytes;
        final boolean exceedsCap;

        CategoryDownloadPlan(List<DownloadItem> items, long totalEstimatedBytes, boolean exceedsCap) {
            this.items = items;
            this.totalEstimatedBytes = totalEstimatedBytes;
            this.exceedsCap = exceedsCap;
        }
    }

    static final class CategoryReconcileResult {
        final int requestedCount;
        final int failedCount;
        final int evictedCount;
        final int retainedCount;
        final boolean capExceeded;

        CategoryReconcileResult(
                int requestedCount, int failedCount, int evictedCount,
                int retainedCount, boolean capExceeded) {
            this.requestedCount = requestedCount;
            this.failedCount = failedCount;
            this.evictedCount = evictedCount;
            this.retainedCount = retainedCount;
            this.capExceeded = capExceeded;
        }
    }

    static CategoryDownloadPlan planCategoryDownload(List<DownloadItem> items, long capBytes) {
        List<DownloadItem> safe = items != null ? items : Collections.emptyList();
        long sum = 0L;
        for (DownloadItem item : safe) {
            if (item != null && item.clip != null && item.clip.estimatedBytes > 0L) {
                long est = (item.tier == QualityTier.FHD_SDR || item.tier == QualityTier.FHD_AVC)
                        ? Math.max(1L, (long) (item.clip.estimatedBytes * 0.35))
                        : item.clip.estimatedBytes;
                sum += est;
            }
        }
        boolean exceeds = capBytes > 0L && sum > capBytes;
        return new CategoryDownloadPlan(Collections.unmodifiableList(new ArrayList<>(safe)), sum, exceeds);
    }

    static CategoryReconcileResult reconcileCategoryDownload(
            List<DownloadItem> requested,
            Set<String> failedClipIds,
            boolean capExceeded,
            Map<String, Set<QualityTier>> postCachedMap) {
        List<DownloadItem> safe = requested != null ? requested : Collections.emptyList();
        int failed = 0;
        int evicted = 0;
        int retained = 0;
        for (DownloadItem item : safe) {
            if (item == null || item.clip == null) {
                continue;
            }
            if (failedClipIds != null && failedClipIds.contains(item.clip.id)) {
                failed++;
                continue;
            }
            if (hasTier(item.clip, item.tier, postCachedMap)) {
                retained++;
            } else {
                evicted++;
            }
        }
        return new CategoryReconcileResult(safe.size(), failed, evicted, retained, capExceeded);
    }

    private VistaSettingsLogic() {
    }

    /**
     * Toggles {@code target} in {@code current}. Returns {@code null} when attempting to disable
     * the last remaining enabled category so callers can surface a friendly guard notice.
     */
    static Set<VistaCategory> toggleCategory(
            Set<VistaCategory> current, VistaCategory target) {
        if (target == null) {
            return null;
        }
        EnumSet<VistaCategory> next = (current == null || current.isEmpty())
                ? EnumSet.allOf(VistaCategory.class)
                : EnumSet.copyOf(current);
        if (next.contains(target)) {
            if (next.size() <= 1) {
                return null;
            }
            next.remove(target);
        } else {
            next.add(target);
        }
        return next;
    }

    static Map<VistaCategory, CategoryStats> computeCategoryStats(
            List<VistaClip> allClips, Map<String, Set<QualityTier>> cachedByClipId,
            QualityMode mode, boolean supportsHdr, boolean supportsDv, boolean supportsHevc10Bit) {
        VistaQualityPolicy policy = new VistaQualityPolicy();
        Map<VistaCategory, Integer> totals = new EnumMap<>(VistaCategory.class);
        Map<VistaCategory, Integer> cached = new EnumMap<>(VistaCategory.class);
        for (VistaCategory cat : VistaCategory.values()) {
            totals.put(cat, 0);
            cached.put(cat, 0);
        }
        if (allClips != null) {
            for (VistaClip clip : allClips) {
                if (clip == null || clip.category == null) {
                    continue;
                }
                totals.put(clip.category, totals.get(clip.category) + 1);
                QualityTier target = policy.selectTier(
                        clip, mode, supportsHdr, supportsDv, supportsHevc10Bit, false, false, null);
                if (hasTier(clip, target, cachedByClipId)) {
                    cached.put(clip.category, cached.get(clip.category) + 1);
                }
            }
        }
        Map<VistaCategory, CategoryStats> result = new EnumMap<>(VistaCategory.class);
        for (VistaCategory cat : VistaCategory.values()) {
            result.put(cat, new CategoryStats(totals.get(cat), cached.get(cat)));
        }
        return Collections.unmodifiableMap(result);
    }

    static int countReadyClips(
            List<VistaClip> allClips,
            Set<VistaCategory> enabled,
            boolean offlineOnly,
            Map<String, Set<QualityTier>> cachedByClipId) {
        if (allClips == null || allClips.isEmpty()) {
            return 0;
        }
        boolean useAll = enabled == null || enabled.isEmpty();
        int count = 0;
        for (VistaClip clip : allClips) {
            if (clip == null) {
                continue;
            }
            if (!useAll && !enabled.contains(clip.category)) {
                continue;
            }
            if (offlineOnly && !isClipCached(clip, cachedByClipId)) {
                continue;
            }
            count++;
        }
        return count;
    }

    static boolean isAfrSupported(int sdkInt) {
        return sdkInt >= MIN_AFR_SDK;
    }

    static boolean isDualPrebufferSupported(long totalRamBytes) {
        return totalRamBytes >= VistaPlaybackProfile.MIN_DUAL_PREBUFFER_RAM_BYTES;
    }

    static List<DownloadItem> buildCategoryDownloadQueue(
            List<VistaClip> allClips,
            VistaCategory category,
            QualityMode mode,
            boolean supportsHdr,
            boolean supportsDv,
            Map<String, Set<QualityTier>> cachedByClipId) {
        return buildCategoryDownloadQueue(
                allClips, category, mode, supportsHdr, supportsDv, true, cachedByClipId);
    }

    static List<DownloadItem> buildCategoryDownloadQueue(
            List<VistaClip> allClips,
            VistaCategory category,
            QualityMode mode,
            boolean supportsHdr,
            boolean supportsDv,
            boolean supportsHevc10Bit,
            Map<String, Set<QualityTier>> cachedByClipId) {
        if (allClips == null || allClips.isEmpty() || category == null) {
            return Collections.emptyList();
        }
        VistaQualityPolicy policy = new VistaQualityPolicy();
        List<DownloadItem> queue = new ArrayList<>();
        for (VistaClip clip : allClips) {
            if (clip == null || clip.category != category) {
                continue;
            }
            QualityTier target = policy.selectTier(
                    clip, mode, supportsHdr, supportsDv, supportsHevc10Bit, false, false, null);
            if (target == null) {
                continue;
            }
            if (hasTier(clip, target, cachedByClipId)) {
                continue;
            }
            queue.add(new DownloadItem(clip, target));
        }
        return Collections.unmodifiableList(queue);
    }

    private static boolean hasTier(VistaClip clip, QualityTier target,
            Map<String, Set<QualityTier>> cachedByClipId) {
        Set<QualityTier> tiers = cachedByClipId != null ? cachedByClipId.get(clip.id) : null;
        return target != null && tiers != null && tiers.contains(target);
    }

    static String formatBytes(long bytes) {
        if (bytes <= 0L) {
            return "0 B";
        }
        if (bytes < KB) {
            return bytes + " B";
        }
        if (bytes < MB) {
            return String.format(Locale.US, "%.0f KB", bytes / (double) KB);
        }
        if (bytes < GB) {
            double mb = bytes / (double) MB;
            if (mb >= 10.0 || (bytes % MB) == 0L) {
                return String.format(Locale.US, "%.0f MB", mb);
            }
            return String.format(Locale.US, "%.1f MB", mb);
        }
        if (bytes % GB == 0L) {
            return (bytes / GB) + " GB";
        }
        double gb = bytes / (double) GB;
        double tenths = Math.round(gb * 10.0) / 10.0;
        if (Math.abs(gb - tenths) < 0.05) {
            return String.format(Locale.US, "%.1f GB", tenths);
        }
        return String.format(Locale.US, "%.2f GB", gb);
    }

    static boolean isClipCached(
            VistaClip clip, Map<String, Set<QualityTier>> cachedByClipId) {
        if (clip == null || cachedByClipId == null) {
            return false;
        }
        Set<QualityTier> tiers = cachedByClipId.get(clip.id);
        return tiers != null && !tiers.isEmpty();
    }

    static int indexOf(String[] array, String target) {
        if (array != null && target != null) {
            for (int i = 0; i < array.length; i++) {
                if (target.equals(array[i])) {
                    return i;
                }
            }
        }
        return 0;
    }

    static int indexOfInt(int[] array, int target) {
        if (array != null) {
            for (int i = 0; i < array.length; i++) {
                if (array[i] == target) {
                    return i;
                }
            }
        }
        return 0;
    }

    static int indexOfLong(long[] array, long target) {
        if (array != null) {
            for (int i = 0; i < array.length; i++) {
                if (array[i] == target) {
                    return i;
                }
            }
        }
        return 0;
    }
}
