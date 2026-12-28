package cn.hometv.vista.playback;

import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure-Java eligibility and non-evicting cache-budget policy for silent background pre-warming
 * of upcoming Vista clips while an active clip is playing smoothly.
 */
final class VistaWarmupPolicy {
    static final long WARMUP_DELAY_MS = 6_000L;
    static final int MAX_WARMUP_CLIPS_PER_SESSION = 2;
    static final int MAX_LOOKAHEAD = 6;
    static final double MAX_SINGLE_CLIP_CAP_RATIO = 0.85;
    static final double FHD_ESTIMATE_RATIO = 0.35;

    static final class WarmupTarget {
        final VistaClip clip;
        final QualityTier tier;
        final long maxAllowedBytes;

        WarmupTarget(VistaClip clip, QualityTier tier, long maxAllowedBytes) {
            this.clip = Objects.requireNonNull(clip, "clip");
            this.tier = Objects.requireNonNull(tier, "tier");
            this.maxAllowedBytes = maxAllowedBytes;
        }
    }

    private VistaWarmupPolicy() {
    }

    static WarmupTarget selectNextTarget(
            boolean autoWarmupEnabled,
            boolean offlineOnly,
            int attemptsThisSession,
            long configuredCacheCapBytes,
            long usedCacheBytes,
            List<VistaClip> upcomingClips,
            QualityMode mode,
            boolean supportsHdr,
            boolean supportsDolbyVision,
            boolean supportsHevc10Bit,
            boolean codecFailureObserved,
            Map<String, Set<QualityTier>> cachedMap,
            Set<String> attemptedClipIds) {
        if (!autoWarmupEnabled
                || offlineOnly
                || attemptsThisSession >= MAX_WARMUP_CLIPS_PER_SESSION
                || configuredCacheCapBytes <= 0L
                || upcomingClips == null
                || upcomingClips.isEmpty()) {
            return null;
        }
        long safeUsed = Math.max(0L, usedCacheBytes);
        long maxSingleClipBytes = (long) (configuredCacheCapBytes * MAX_SINGLE_CLIP_CAP_RATIO);
        long availableBytes = configuredCacheCapBytes - safeUsed;
        long maxAllowedBytes = Math.min(maxSingleClipBytes, availableBytes);
        if (maxAllowedBytes <= 0L) {
            return null;
        }
        VistaQualityPolicy qualityPolicy = new VistaQualityPolicy();
        for (VistaClip clip : upcomingClips) {
            if (clip == null) {
                continue;
            }
            if (attemptedClipIds != null && attemptedClipIds.contains(clip.id)) {
                continue;
            }
            QualityTier tier = qualityPolicy.selectSessionTier(
                    clip, mode, supportsHdr, supportsDolbyVision, supportsHevc10Bit,
                    false, false, null, codecFailureObserved);
            if (tier == null) {
                continue;
            }
            Set<QualityTier> cachedTiers = cachedMap != null ? cachedMap.get(clip.id) : null;
            if (cachedTiers != null && cachedTiers.contains(tier)) {
                continue;
            }
            long estimatedForTier = estimateBytesForTier(clip.estimatedBytes, tier);
            if (estimatedForTier > 0L && estimatedForTier > maxAllowedBytes) {
                continue;
            }
            return new WarmupTarget(clip, tier, maxAllowedBytes);
        }
        return null;
    }

    static long estimateBytesForTier(long hdrEstimatedBytes, QualityTier tier) {
        if (hdrEstimatedBytes <= 0L || tier == null) {
            return 0L;
        }
        if (tier == QualityTier.FHD_SDR || tier == QualityTier.FHD_AVC) {
            return Math.max(1L, (long) (hdrEstimatedBytes * FHD_ESTIMATE_RATIO));
        }
        return hdrEstimatedBytes;
    }
}
