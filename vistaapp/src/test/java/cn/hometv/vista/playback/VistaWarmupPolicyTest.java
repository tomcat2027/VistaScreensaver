package cn.hometv.vista.playback;

import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.TimeOfDay;
import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;
import cn.hometv.vista.playback.VistaWarmupPolicy.WarmupTarget;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class VistaWarmupPolicyTest {
    private static final long GB = 1024L * 1024L * 1024L;

    @Test
    public void respectsDisabledOfflineAndSessionCapGuards() {
        VistaClip next = clip("c1", 300_000_000L);
        assertNull(VistaWarmupPolicy.selectNextTarget(
                false, false, 0, 2 * GB, 0L, Collections.singletonList(next),
                QualityMode.AUTO, true, false, true, false,
                Collections.emptyMap(), Collections.emptySet()));
        assertNull(VistaWarmupPolicy.selectNextTarget(
                true, true, 0, 2 * GB, 0L, Collections.singletonList(next),
                QualityMode.AUTO, true, false, true, false,
                Collections.emptyMap(), Collections.emptySet()));
        assertNull(VistaWarmupPolicy.selectNextTarget(
                true, false, VistaWarmupPolicy.MAX_WARMUP_CLIPS_PER_SESSION, 2 * GB, 0L,
                Collections.singletonList(next), QualityMode.AUTO, true, false, true, false,
                Collections.emptyMap(), Collections.emptySet()));
        assertNull(VistaWarmupPolicy.selectNextTarget(
                true, false, 0, 0L, 0L, Collections.singletonList(next),
                QualityMode.AUTO, true, false, true, false,
                Collections.emptyMap(), Collections.emptySet()));
    }

    @Test
    public void skipsAttemptedCachedOversizedAndRespectsRemainingFreeSpace() {
        VistaClip attempted = clip("c1", 200_000_000L);
        VistaClip cached = clip("c2", 200_000_000L);
        VistaClip oversizedHdr = clip("c3", 950_000_000L);
        VistaClip good = clip("c4", 300_000_000L);

        Set<String> attemptedIds = new HashSet<>(Collections.singletonList("c1"));
        Map<String, Set<QualityTier>> cachedMap = new HashMap<>();
        cachedMap.put("c2", EnumSet.of(QualityTier.UHD_HDR));

        WarmupTarget target = VistaWarmupPolicy.selectNextTarget(
                true, false, 0, 1L * GB, 100_000_000L,
                Arrays.asList(attempted, cached, oversizedHdr, good),
                QualityMode.AUTO, true, false, true, false, cachedMap, attemptedIds);

        assertNotNull(target);
        assertEquals("c4", target.clip.id);
        assertEquals(QualityTier.UHD_HDR, target.tier);
        assertTrue(target.maxAllowedBytes <= (long) (GB * VistaWarmupPolicy.MAX_SINGLE_CLIP_CAP_RATIO));

        // When used cache leaves only 250 MB free, 300 MB clip is skipped to avoid LRU eviction.
        assertNull(VistaWarmupPolicy.selectNextTarget(
                true, false, 0, 1L * GB, 1L * GB - 250_000_000L,
                Collections.singletonList(good),
                QualityMode.AUTO, true, false, true, false,
                Collections.emptyMap(), Collections.emptySet()));
    }

    @Test
    public void selectsAvcForNonMain10AndAfterDecoderFailureLatch() {
        VistaClip largeHdrClip = clip("c1", 900_000_000L);
        // Non-Main10 AUTO -> FHD_AVC (35% = ~315 MB fits under 85% of 1 GB).
        WarmupTarget nonMain10 = VistaWarmupPolicy.selectNextTarget(
                true, false, 0, 1L * GB, 0L,
                Collections.singletonList(largeHdrClip),
                QualityMode.AUTO, false, false, false, false,
                Collections.emptyMap(), Collections.emptySet());
        assertNotNull(nonMain10);
        assertEquals(QualityTier.FHD_AVC, nonMain10.tier);

        // Explicit UHD_HDR on Main10 hardware, AFTER a runtime decoder failure -> must force FHD_AVC.
        WarmupTarget afterDecoderFail = VistaWarmupPolicy.selectNextTarget(
                true, false, 0, 1L * GB, 0L,
                Collections.singletonList(largeHdrClip),
                QualityMode.UHD_HDR, true, true, true, true,
                Collections.emptyMap(), Collections.emptySet());
        assertNotNull(afterDecoderFail);
        assertEquals(QualityTier.FHD_AVC, afterDecoderFail.tier);
    }

    private static VistaClip clip(String id, long hdrBytes) {
        return new VistaClip(
                id, id, VistaCategory.CITY, id, id,
                "https://sylvan.apple.com/Aerials/2x/Videos/" + id + "_hdr.mov",
                "https://sylvan.apple.com/Aerials/2x/Videos/" + id + "_sdr.mov",
                "https://sylvan.apple.com/Aerials/2x/Videos/" + id + "_2k.mov",
                "https://sylvan.apple.com/Videos/" + id + "_avc.mov",
                240, hdrBytes, TimeOfDay.DAY);
    }
}
