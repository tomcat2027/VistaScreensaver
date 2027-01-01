package cn.hometv.vista.ui;

import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.playback.VistaQualityPolicy;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;
import cn.hometv.vista.ui.VistaSettingsLogic.CategoryStats;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java presentation snapshot builder ensuring Home ready counts and category cards share one
 * single capability-aware pass matching {@code VistaPlayerEngine}'s playability rules.
 */
final class VistaHomePresenter {
    static final class HomePresentationSnapshot {
        final int readyClips;
        final Map<VistaCategory, CategoryStats> categoryStats;

        HomePresentationSnapshot(int readyClips, Map<VistaCategory, CategoryStats> categoryStats) {
            this.readyClips = readyClips;
            this.categoryStats = categoryStats;
        }

        CategoryStats statsFor(VistaCategory category) {
            CategoryStats stats = category != null ? categoryStats.get(category) : null;
            return stats != null ? stats : new CategoryStats(0, 0);
        }
    }

    private VistaHomePresenter() {
    }

    static HomePresentationSnapshot build(
            List<VistaClip> allClips,
            Set<VistaCategory> enabledCategories,
            boolean offlineOnly,
            QualityMode mode,
            boolean supportsHdr,
            boolean supportsDv,
            boolean supportsHevc10Bit,
            Map<String, Set<QualityTier>> cachedByClipId) {
        VistaQualityPolicy policy = new VistaQualityPolicy();
        Map<VistaCategory, Integer> totals = new EnumMap<>(VistaCategory.class);
        Map<VistaCategory, Integer> cached = new EnumMap<>(VistaCategory.class);
        for (VistaCategory cat : VistaCategory.values()) {
            totals.put(cat, 0);
            cached.put(cat, 0);
        }
        boolean useAll = enabledCategories == null || enabledCategories.isEmpty();
        int ready = 0;
        if (allClips != null) {
            for (VistaClip clip : allClips) {
                if (clip == null || clip.category == null) {
                    continue;
                }
                totals.put(clip.category, totals.get(clip.category) + 1);
                Set<QualityTier> cachedForClip = cachedByClipId != null ? cachedByClipId.get(clip.id) : null;
                QualityTier target = policy.selectTier(
                        clip, mode, supportsHdr, supportsDv, supportsHevc10Bit, false, false, null);
                if (target != null && cachedForClip != null && cachedForClip.contains(target)) {
                    cached.put(clip.category, cached.get(clip.category) + 1);
                }
                if (useAll || enabledCategories.contains(clip.category)) {
                    if (!offlineOnly) {
                        ready++;
                    } else if (cachedForClip != null && !cachedForClip.isEmpty()) {
                        QualityTier playable = policy.selectTier(
                                clip, mode, supportsHdr, supportsDv, supportsHevc10Bit,
                                true, true, cachedForClip);
                        if (playable != null) {
                            ready++;
                        }
                    }
                }
            }
        }
        Map<VistaCategory, CategoryStats> result = new EnumMap<>(VistaCategory.class);
        for (VistaCategory cat : VistaCategory.values()) {
            result.put(cat, new CategoryStats(totals.get(cat), cached.get(cat)));
        }
        return new HomePresentationSnapshot(ready, Collections.unmodifiableMap(result));
    }
}
