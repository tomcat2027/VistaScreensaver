package cn.hometv.vista.playback;

import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.data.QualityTier;

import java.util.Objects;
import java.util.Set;

/**
 * Pure deterministic quality selection and bounded fallback state machine.
 *
 * <p>Guarantees that failures step strictly downward ({@code UHD_HDR -> UHD_SDR -> FHD_SDR ->
 * FHD_AVC -> SKIP_TO_NEXT_OR_CACHED}) with a hard per-clip attempt cap so broken streams never loop.
 */
public final class VistaQualityPolicy {
    /** Hard cap on failed attempts per clip before skipping to the next clip. */
    public static final int MAX_ATTEMPTS_PER_CLIP = 4;

    private static final QualityTier[] DESCENDING_TIERS = {
        QualityTier.UHD_HDR,
        QualityTier.UHD_SDR,
        QualityTier.FHD_SDR,
        QualityTier.FHD_AVC
    };

    /** User-selectable quality preference modes. */
    public enum QualityMode {
        AUTO,
        UHD_HDR,
        UHD_SDR,
        FHD_SDR;

        /** Maps persisted {@link VistaSettings} wire strings to a {@link QualityMode}. */
        public static QualityMode fromSetting(String raw) {
            if (VistaSettings.QUALITY_AUTO.equals(raw)) {
                return AUTO;
            }
            if (VistaSettings.QUALITY_UHD_HDR.equals(raw)) {
                return UHD_HDR;
            }
            if (VistaSettings.QUALITY_UHD_SDR.equals(raw)) {
                return UHD_SDR;
            }
            return FHD_SDR;
        }
    }

    /** Action emitted after a playback error or first-frame timeout. */
    public enum FallbackAction {
        SWITCH_TIER,
        SKIP_TO_NEXT_OR_CACHED
    }

    /** Immutable result of evaluating a playback failure. */
    public static final class FallbackDecision {
        public final FallbackAction action;
        public final QualityTier nextTier;
        public final boolean preferCached;

        private FallbackDecision(
                FallbackAction action, QualityTier nextTier, boolean preferCached) {
            this.action = Objects.requireNonNull(action, "action");
            this.nextTier = nextTier;
            this.preferCached = preferCached;
        }

        public static FallbackDecision switchTier(QualityTier nextTier, boolean preferCached) {
            return new FallbackDecision(
                    FallbackAction.SWITCH_TIER,
                    Objects.requireNonNull(nextTier, "nextTier"),
                    preferCached);
        }

        public static FallbackDecision skipToNextOrCached(boolean preferCached) {
            return new FallbackDecision(
                    FallbackAction.SKIP_TO_NEXT_OR_CACHED, null, preferCached);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof FallbackDecision)) {
                return false;
            }
            FallbackDecision that = (FallbackDecision) o;
            return preferCached == that.preferCached
                    && action == that.action
                    && nextTier == that.nextTier;
        }

        @Override
        public int hashCode() {
            return Objects.hash(action, nextTier, preferCached);
        }

        @Override
        public String toString() {
            return "FallbackDecision{action=" + action
                    + ", nextTier=" + nextTier
                    + ", preferCached=" + preferCached + '}';
        }
    }

    /**
     * Picks the starting quality tier from the user's mode and hardware HDR/DV capabilities.
     * Explicit modes honor user choice and rely on {@link #onFailure} to step down if decoding fails.
     */
    public QualityTier initialTier(QualityMode mode, boolean supportsHdr, boolean supportsDv) {
        return initialTier(mode, supportsHdr, supportsDv, true);
    }

    /**
     * Picks the starting quality tier from mode, HDR/DV display support, and HEVC 10-bit decode
     * capability. When {@code supportsHevc10Bit} is false in {@link QualityMode#AUTO} or
     * {@link QualityMode#FHD_SDR}, starts at {@link QualityTier#FHD_AVC} (8-bit H.264) so 8-bit-only
     * TVs never waste a first-frame timeout on an undecodable HEVC 10-bit probe.
     */
    public QualityTier initialTier(
            QualityMode mode, boolean supportsHdr, boolean supportsDv, boolean supportsHevc10Bit) {
        QualityMode effective = mode != null ? mode : QualityMode.AUTO;
        switch (effective) {
            case UHD_HDR:
                return QualityTier.UHD_HDR;
            case UHD_SDR:
                return QualityTier.UHD_SDR;
            case FHD_SDR:
                return supportsHevc10Bit ? QualityTier.FHD_SDR : QualityTier.FHD_AVC;
            case AUTO:
            default:
                if (!supportsHevc10Bit) {
                    return QualityTier.FHD_AVC;
                }
                return (supportsHdr || supportsDv) ? QualityTier.UHD_HDR : QualityTier.UHD_SDR;
        }
    }

    /**
     * Decides the next recovery step after a failure or first-frame timeout on {@code current}.
     *
     * @param current tier that failed (may be null)
     * @param attempts cumulative failed attempts on the current clip
     * @param hasCachedAlternative whether a locally cached tier or clip exists
     */
    public FallbackDecision onFailure(
            QualityTier current, int attempts, boolean hasCachedAlternative) {
        if (current == null || attempts >= MAX_ATTEMPTS_PER_CLIP) {
            return FallbackDecision.skipToNextOrCached(hasCachedAlternative);
        }
        QualityTier lower = lowerTier(current);
        if (lower == null) {
            return FallbackDecision.skipToNextOrCached(hasCachedAlternative);
        }
        return FallbackDecision.switchTier(lower, hasCachedAlternative);
    }

    /**
     * Selects the best usable tier for {@code clip}. When {@code offlineOnly} is true, only tiers
     * present in {@code cachedTiers} with a valid HTTPS URL are eligible.
     */
    public QualityTier selectTier(
            VistaClip clip,
            QualityMode mode,
            boolean supportsHdr,
            boolean supportsDv,
            boolean offlineOnly,
            Set<QualityTier> cachedTiers) {
        return selectTier(clip, mode, supportsHdr, supportsDv, offlineOnly, offlineOnly, cachedTiers);
    }

    /**
     * Selects the best usable tier for {@code clip}. When {@code preferCached} is true and
     * {@code offlineOnly} is false, cached tiers are tried immediately before falling back to
     * uncached online tiers.
     */
    public QualityTier selectTier(
            VistaClip clip,
            QualityMode mode,
            boolean supportsHdr,
            boolean supportsDv,
            boolean offlineOnly,
            boolean preferCached,
            Set<QualityTier> cachedTiers) {
        return selectTier(clip, mode, supportsHdr, supportsDv, true, offlineOnly, preferCached, cachedTiers);
    }

    /**
     * Selects the best usable tier for {@code clip}, honoring {@code supportsHevc10Bit} in
     * {@link QualityMode#AUTO} and {@link QualityMode#FHD_SDR} modes and preferring cached tiers
     * when requested.
     */
    public QualityTier selectTier(
            VistaClip clip,
            QualityMode mode,
            boolean supportsHdr,
            boolean supportsDv,
            boolean supportsHevc10Bit,
            boolean offlineOnly,
            boolean preferCached,
            Set<QualityTier> cachedTiers) {
        if (clip == null) {
            return null;
        }
        QualityMode effective = mode != null ? mode : QualityMode.AUTO;
        boolean avcOnly = (effective == QualityMode.AUTO || effective == QualityMode.FHD_SDR)
                && !supportsHevc10Bit;
        QualityTier preferred = initialTier(effective, supportsHdr, supportsDv, supportsHevc10Bit);
        if (offlineOnly || preferCached) {
            QualityTier cached = avcOnly
                    ? (isUsable(clip, QualityTier.FHD_AVC, true, cachedTiers)
                            ? QualityTier.FHD_AVC : null)
                    : (offlineOnly
                            ? findAtOrBelowOrAny(clip, preferred, true, cachedTiers)
                            : findFrom(clip, preferred, true, cachedTiers));
            if (cached != null || offlineOnly) {
                return cached;
            }
        }
        if (avcOnly) {
            return isUsable(clip, QualityTier.FHD_AVC, false, cachedTiers)
                    ? QualityTier.FHD_AVC : null;
        }
        return findAtOrBelowOrAny(clip, preferred, false, cachedTiers);
    }

    QualityTier selectSessionTier(
            VistaClip clip, QualityMode mode, boolean hdr, boolean dv, boolean hevc10Bit,
            boolean offlineOnly, boolean preferCached, Set<QualityTier> cached, boolean codecFailed) {
        // A runtime decoder failure overrides even an explicitly requested Main10 tier.
        return selectTier(clip, codecFailed ? QualityMode.AUTO : mode, hdr, dv,
                hevc10Bit && !codecFailed, offlineOnly, preferCached, cached);
    }

    private static QualityTier findAtOrBelowOrAny(
            VistaClip clip, QualityTier preferred, boolean offlineOnly, Set<QualityTier> cachedTiers) {
        QualityTier atOrBelow = findFrom(clip, preferred, offlineOnly, cachedTiers);
        if (atOrBelow != null) {
            return atOrBelow;
        }
        return findFrom(clip, QualityTier.UHD_HDR, offlineOnly, cachedTiers);
    }

    /**
     * Returns the next lower usable tier below {@code current}, skipping missing/disallowed URLs
     * (and uncached tiers when {@code offlineOnly} is true).
     */
    public QualityTier nextFallbackTier(
            VistaClip clip,
            QualityTier current,
            boolean offlineOnly,
            Set<QualityTier> cachedTiers) {
        return nextFallbackTier(clip, current, true, false, offlineOnly, cachedTiers);
    }

    /**
     * Capability-aware fallback selector shared by initial selection, runtime error recovery, and
     * offline checks. When {@code codecFailed || !supportsHevc10Bit}, jumps directly to
     * {@link QualityTier#FHD_AVC} instead of retrying intermediate HEVC tiers.
     */
    public QualityTier nextFallbackTier(
            VistaClip clip,
            QualityTier current,
            boolean supportsHevc10Bit,
            boolean codecFailed,
            boolean offlineOnly,
            Set<QualityTier> cachedTiers) {
        if (clip == null || current == null) {
            return null;
        }
        if (codecFailed || !supportsHevc10Bit) {
            if (current == QualityTier.FHD_AVC) {
                return null;
            }
            return isUsable(clip, QualityTier.FHD_AVC, offlineOnly, cachedTiers)
                    ? QualityTier.FHD_AVC : null;
        }
        QualityTier lower = lowerTier(current);
        if (lower == null) {
            return null;
        }
        return findFrom(clip, lower, offlineOnly, cachedTiers);
    }

    /** Returns the next lower tier in descending fidelity order, or null at {@link QualityTier#FHD_AVC}. */
    public static QualityTier lowerTier(QualityTier current) {
        if (current == null) {
            return null;
        }
        switch (current) {
            case UHD_HDR:
                return QualityTier.UHD_SDR;
            case UHD_SDR:
                return QualityTier.FHD_SDR;
            case FHD_SDR:
                return QualityTier.FHD_AVC;
            case FHD_AVC:
            default:
                return null;
        }
    }

    private static QualityTier findFrom(
            VistaClip clip,
            QualityTier start,
            boolean offlineOnly,
            Set<QualityTier> cachedTiers) {
        boolean started = false;
        for (QualityTier tier : DESCENDING_TIERS) {
            if (!started) {
                if (tier != start) {
                    continue;
                }
                started = true;
            }
            if (isUsable(clip, tier, offlineOnly, cachedTiers)) {
                return tier;
            }
        }
        return null;
    }

    private static boolean isUsable(
            VistaClip clip,
            QualityTier tier,
            boolean offlineOnly,
            Set<QualityTier> cachedTiers) {
        String url = clip.urlForTier(tier);
        if (!VistaCatalog.isAllowedUrl(url)) {
            return false;
        }
        if (offlineOnly) {
            return cachedTiers != null && cachedTiers.contains(tier);
        }
        return true;
    }
}
