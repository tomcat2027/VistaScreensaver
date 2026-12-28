package cn.hometv.vista.data;

import java.util.Objects;

/** Immutable metadata for a single Apple 4K Aerial video clip. */
public final class VistaClip {
    public final String id;
    public final String shotId;
    public final VistaCategory category;
    public final TimeOfDay timeOfDay;
    public final String titleZh;
    public final String titleEn;
    public final String url4kHdr;
    public final String url4kSdr;
    public final String url1080Sdr;
    public final String url1080Avc;
    public final int durationSec;
    public final long estimatedBytes;

    public VistaClip(
            String id,
            String shotId,
            VistaCategory category,
            String titleZh,
            String titleEn,
            String url4kHdr,
            String url4kSdr,
            String url1080Sdr,
            int durationSec,
            long estimatedBytes) {
        this(id, shotId, category, titleZh, titleEn,
                url4kHdr, url4kSdr, url1080Sdr, null, durationSec, estimatedBytes, TimeOfDay.ANY);
    }

    public VistaClip(
            String id,
            String shotId,
            VistaCategory category,
            String titleZh,
            String titleEn,
            String url4kHdr,
            String url4kSdr,
            String url1080Sdr,
            String url1080Avc,
            int durationSec,
            long estimatedBytes) {
        this(id, shotId, category, titleZh, titleEn,
                url4kHdr, url4kSdr, url1080Sdr, url1080Avc, durationSec, estimatedBytes,
                TimeOfDay.ANY);
    }

    public VistaClip(
            String id,
            String shotId,
            VistaCategory category,
            String titleZh,
            String titleEn,
            String url4kHdr,
            String url4kSdr,
            String url1080Sdr,
            String url1080Avc,
            int durationSec,
            long estimatedBytes,
            TimeOfDay timeOfDay) {
        this.id = Objects.requireNonNull(id, "id");
        this.shotId = shotId != null ? shotId : id;
        this.category = Objects.requireNonNull(category, "category");
        this.timeOfDay = timeOfDay != null ? timeOfDay : TimeOfDay.ANY;
        this.titleZh = titleZh != null ? titleZh : "";
        this.titleEn = titleEn != null ? titleEn : "";
        this.url4kHdr = url4kHdr;
        this.url4kSdr = url4kSdr;
        this.url1080Sdr = url1080Sdr;
        this.url1080Avc = url1080Avc;
        this.durationSec = Math.max(0, durationSec);
        this.estimatedBytes = Math.max(0L, estimatedBytes);
    }

    /** Returns the validated HTTPS URL for the requested quality tier, or null if absent. */
    public String urlForTier(QualityTier tier) {
        if (tier == null) {
            return null;
        }
        switch (tier) {
            case UHD_HDR:
                return url4kHdr;
            case UHD_SDR:
                return url4kSdr;
            case FHD_SDR:
                return url1080Sdr;
            case FHD_AVC:
                return url1080Avc;
            default:
                return null;
        }
    }

    /** Returns true if at least one tier URL is present. */
    public boolean hasAnyUrl() {
        return url4kHdr != null || url4kSdr != null || url1080Sdr != null || url1080Avc != null;
    }
}
