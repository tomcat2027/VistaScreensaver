package cn.hometv.vista.playback;

import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.playback.VistaQualityPolicy.FallbackAction;
import cn.hometv.vista.playback.VistaQualityPolicy.FallbackDecision;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;
import org.junit.Test;

import java.util.Collections;
import java.util.EnumSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class VistaQualityPolicyTest {
    private static final String URL_HDR = "https://sylvan.apple.com/Aerials/hdr.mov";
    private static final String URL_SDR = "https://sylvan.apple.com/Aerials/sdr.mov";
    private static final String URL_FHD = "https://sylvan.apple.com/Aerials/fhd.mov";
    private static final String URL_AVC = "https://sylvan.apple.com/Aerials/avc.mov";

    private final VistaQualityPolicy policy = new VistaQualityPolicy();

    @Test
    public void fallsBackAcrossTiersAndCapsRetries() {
        FallbackDecision fromHdr = policy.onFailure(QualityTier.UHD_HDR, 1, false);
        assertEquals(FallbackAction.SWITCH_TIER, fromHdr.action);
        assertEquals(QualityTier.UHD_SDR, fromHdr.nextTier);
        assertFalse(fromHdr.preferCached);

        FallbackDecision fromSdr = policy.onFailure(QualityTier.UHD_SDR, 2, false);
        assertEquals(FallbackAction.SWITCH_TIER, fromSdr.action);
        assertEquals(QualityTier.FHD_SDR, fromSdr.nextTier);
        assertFalse(fromSdr.preferCached);

        FallbackDecision fromFhd = policy.onFailure(QualityTier.FHD_SDR, 3, true);
        assertEquals(FallbackAction.SWITCH_TIER, fromFhd.action);
        assertEquals(QualityTier.FHD_AVC, fromFhd.nextTier);
        assertTrue(fromFhd.preferCached);

        FallbackDecision fromAvc = policy.onFailure(QualityTier.FHD_AVC, 4, true);
        assertEquals(FallbackAction.SKIP_TO_NEXT_OR_CACHED, fromAvc.action);
        assertNull(fromAvc.nextTier);
        assertTrue(fromAvc.preferCached);

        // Even if caller never stepped down the tier, attempt cap terminates retries.
        FallbackDecision capped = policy.onFailure(
                QualityTier.UHD_HDR, VistaQualityPolicy.MAX_ATTEMPTS_PER_CLIP, true);
        assertEquals(FallbackAction.SKIP_TO_NEXT_OR_CACHED, capped.action);
        assertNull(capped.nextTier);
        assertTrue(capped.preferCached);

        FallbackDecision excessive = policy.onFailure(QualityTier.UHD_HDR, 99, false);
        assertEquals(FallbackAction.SKIP_TO_NEXT_OR_CACHED, excessive.action);
        assertNull(excessive.nextTier);

        FallbackDecision nullTier = policy.onFailure(null, 0, true);
        assertEquals(FallbackAction.SKIP_TO_NEXT_OR_CACHED, nullTier.action);
        assertNull(nullTier.nextTier);
        assertTrue(nullTier.preferCached);
    }

    @Test
    public void prefersCachedWhenOfflineModeEnabled() {
        VistaClip clip = sampleClip(URL_HDR, URL_SDR, URL_FHD);

        QualityTier offlineFhd = policy.selectTier(
                clip,
                QualityMode.AUTO,
                true,
                true,
                true,
                EnumSet.of(QualityTier.FHD_SDR));
        assertEquals(QualityTier.FHD_SDR, offlineFhd);

        // Prefers highest cached tier matching requested range when offline.
        QualityTier offlineSdr = policy.selectTier(
                clip,
                QualityMode.UHD_HDR,
                true,
                false,
                true,
                EnumSet.of(QualityTier.UHD_SDR, QualityTier.FHD_SDR));
        assertEquals(QualityTier.UHD_SDR, offlineSdr);

        // Returns a higher cached tier if that is the only locally cached copy in offline mode.
        QualityTier offlineFallbackHigher = policy.selectTier(
                clip,
                QualityMode.FHD_SDR,
                false,
                false,
                true,
                EnumSet.of(QualityTier.UHD_HDR));
        assertEquals(QualityTier.UHD_HDR, offlineFallbackHigher);

        // Never returns a network-only tier when offline mode is enabled and cache is empty.
        QualityTier offlineEmpty = policy.selectTier(
                clip,
                QualityMode.AUTO,
                true,
                true,
                true,
                Collections.emptySet());
        assertNull(offlineEmpty);

        // Next fallback tier in offline mode jumps straight to cached FHD_SDR.
        QualityTier nextOffline = policy.nextFallbackTier(
                clip,
                QualityTier.UHD_HDR,
                true,
                EnumSet.of(QualityTier.FHD_SDR));
        assertEquals(QualityTier.FHD_SDR, nextOffline);

        // Online mode still picks preferred quality tier when not preferring cache.
        QualityTier onlineHdr = policy.selectTier(
                clip,
                QualityMode.AUTO,
                true,
                false,
                false,
                EnumSet.of(QualityTier.FHD_SDR));
        assertEquals(QualityTier.UHD_HDR, onlineHdr);

        // Fallback recovery with preferCached=true picks cached tier immediately even online.
        QualityTier onlinePreferCached = policy.selectTier(
                clip,
                QualityMode.AUTO,
                true,
                false,
                false,
                true,
                EnumSet.of(QualityTier.FHD_SDR));
        assertEquals(QualityTier.FHD_SDR, onlinePreferCached);

        // With preferCached=true and no cached tier on clip, falls back to normal online tier.
        QualityTier onlinePreferCachedEmpty = policy.selectTier(
                clip,
                QualityMode.AUTO,
                true,
                false,
                false,
                true,
                Collections.emptySet());
        assertEquals(QualityTier.UHD_HDR, onlinePreferCachedEmpty);

        // Online FHD_SDR with preferCached=true must NOT jump up to cached UHD_HDR over online FHD_SDR.
        QualityTier onlineFhdIgnoresHigherCache = policy.selectTier(
                clip,
                QualityMode.FHD_SDR,
                true,
                false,
                true,
                false,
                true,
                EnumSet.of(QualityTier.UHD_HDR));
        assertEquals(QualityTier.FHD_SDR, onlineFhdIgnoresHigherCache);
    }

    @Test
    public void selectsInitialTierFromCapabilitiesAndMode() {
        assertEquals(QualityTier.UHD_HDR, policy.initialTier(QualityMode.AUTO, true, false));
        assertEquals(QualityTier.UHD_HDR, policy.initialTier(QualityMode.AUTO, false, true));
        assertEquals(QualityTier.UHD_SDR, policy.initialTier(QualityMode.AUTO, false, false));
        assertEquals(QualityTier.UHD_SDR, policy.initialTier(null, false, false));
        assertEquals(QualityTier.FHD_AVC, policy.initialTier(QualityMode.AUTO, false, false, false));
        assertEquals(QualityTier.FHD_AVC, policy.initialTier(QualityMode.AUTO, true, true, false));

        assertEquals(QualityTier.UHD_HDR, policy.initialTier(QualityMode.UHD_HDR, false, false));
        assertEquals(QualityTier.UHD_SDR, policy.initialTier(QualityMode.UHD_SDR, true, true));
        assertEquals(QualityTier.FHD_SDR, policy.initialTier(QualityMode.FHD_SDR, true, true));

        assertEquals(QualityMode.AUTO, QualityMode.fromSetting(VistaSettings.QUALITY_AUTO));
        assertEquals(QualityMode.UHD_HDR, QualityMode.fromSetting(VistaSettings.QUALITY_UHD_HDR));
        assertEquals(QualityMode.UHD_SDR, QualityMode.fromSetting(VistaSettings.QUALITY_UHD_SDR));
        assertEquals(QualityMode.FHD_SDR, QualityMode.fromSetting(VistaSettings.QUALITY_FHD_SDR));
        assertEquals(QualityMode.FHD_SDR, QualityMode.fromSetting("unknown"));
        assertEquals(QualityMode.FHD_SDR, QualityMode.fromSetting(null));

        // FHD_SDR honors HEVC 10-bit capability and starts directly on 8-bit AVC when missing.
        assertEquals(QualityTier.FHD_SDR, policy.initialTier(QualityMode.FHD_SDR, false, false, true));
        assertEquals(QualityTier.FHD_AVC, policy.initialTier(QualityMode.FHD_SDR, true, true, false));
    }

    @Test
    public void defaultFhdSdrRestrictsToAvcWhenHevc10BitUnsupported() {
        VistaClip withAvc = sampleClip(URL_HDR, URL_SDR, URL_FHD, URL_AVC);
        VistaClip withoutAvc = sampleClip(URL_HDR, URL_SDR, URL_FHD, null);
        EnumSet<QualityTier> hevcOnlyCached = EnumSet.of(
                QualityTier.UHD_HDR, QualityTier.UHD_SDR, QualityTier.FHD_SDR);

        // HEVC 10-bit capable: online FHD_SDR picks FHD_SDR.
        assertEquals(QualityTier.FHD_SDR, policy.selectTier(
                withAvc, QualityMode.FHD_SDR, true, true, true, false, false, Collections.emptySet()));
        // 8-bit only: online picks FHD_AVC directly.
        assertEquals(QualityTier.FHD_AVC, policy.selectTier(
                withAvc, QualityMode.FHD_SDR, true, true, false, false, false, Collections.emptySet()));
        // 8-bit only + preferCached with HEVC-only cache ignores HEVC cache and streams AVC.
        assertEquals(QualityTier.FHD_AVC, policy.selectTier(
                withAvc, QualityMode.FHD_SDR, true, true, false, false, true, hevcOnlyCached));
        // 8-bit only + offline with only HEVC cached returns null (never undecodable HEVC).
        assertNull(policy.selectTier(
                withAvc, QualityMode.FHD_SDR, true, true, false, true, true, hevcOnlyCached));
        // 8-bit only + offline with cached AVC selects AVC.
        assertEquals(QualityTier.FHD_AVC, policy.selectTier(
                withAvc, QualityMode.FHD_SDR, true, true, false, true, true,
                EnumSet.of(QualityTier.FHD_SDR, QualityTier.FHD_AVC)));
        // 8-bit only + clip without AVC URL returns null.
        assertNull(policy.selectTier(
                withoutAvc, QualityMode.FHD_SDR, true, true, false, false, false, Collections.emptySet()));
    }

    @Test
    public void skipsMissingAndUntrustedUrlsDuringSelectionAndFallback() {
        VistaClip partial = sampleClip(
                "http://sylvan.apple.com/videos/insecure.mov",
                "https://evil.example/sdr.mov",
                URL_FHD);

        assertEquals(
                QualityTier.FHD_SDR,
                policy.selectTier(partial, QualityMode.AUTO, true, true, false, Collections.emptySet()));
        assertNull(
                policy.nextFallbackTier(partial, QualityTier.FHD_SDR, false, Collections.emptySet()));
        assertEquals(
                QualityTier.FHD_SDR,
                policy.nextFallbackTier(partial, QualityTier.UHD_HDR, false, Collections.emptySet()));
    }

    @Test
    public void restrictsAutoModeStrictlyToAvcWhenHevc10BitUnsupported() {
        VistaClip withAvc = sampleClip(URL_HDR, URL_SDR, URL_FHD, URL_AVC);
        VistaClip withoutAvc = sampleClip(URL_HDR, URL_SDR, URL_FHD, null);
        EnumSet<QualityTier> hevcOnlyCached = EnumSet.of(
                QualityTier.UHD_HDR, QualityTier.UHD_SDR, QualityTier.FHD_SDR);

        // Offline without cached FHD_AVC returns null even when HEVC tiers are cached.
        assertNull(policy.selectTier(
                withAvc, QualityMode.AUTO, true, true, false, true, true, hevcOnlyCached));
        assertNull(policy.selectTier(
                withAvc, QualityMode.AUTO, false, false, false, true, true, Collections.emptySet()));

        // Offline with cached FHD_AVC selects FHD_AVC over cached HEVC tiers.
        assertEquals(
                QualityTier.FHD_AVC,
                policy.selectTier(
                        withAvc, QualityMode.AUTO, true, true, false, true, true,
                        EnumSet.of(QualityTier.UHD_HDR, QualityTier.FHD_AVC)));

        // Online with preferCached ignores cached HEVC and selects FHD_AVC when available.
        assertEquals(
                QualityTier.FHD_AVC,
                policy.selectTier(
                        withAvc, QualityMode.AUTO, true, true, false, false, true, hevcOnlyCached));

        // Online without an AVC URL returns null rather than falling back to undecodable HEVC.
        assertNull(policy.selectTier(
                withoutAvc, QualityMode.AUTO, true, true, false, false, false, Collections.emptySet()));
        assertNull(policy.selectTier(
                withoutAvc, QualityMode.AUTO, true, true, false, false, true, hevcOnlyCached));
        assertNull(policy.selectTier(
                withoutAvc, QualityMode.AUTO, true, true, false, true, true, hevcOnlyCached));
    }

    private static VistaClip sampleClip(String hdr, String sdr, String fhd) {
        return sampleClip(hdr, sdr, fhd, null);
    }

    private static VistaClip sampleClip(String hdr, String sdr, String fhd, String avc) {
        return new VistaClip(
                "clip-1",
                "shot-1",
                VistaCategory.CITY,
                "城市夜景",
                "City Night",
                hdr,
                sdr,
                fhd,
                avc,
                120,
                100_000_000L);
    }

    @Test public void decoderFailureOverridesEvenForcedHevcForFollowingClips() {
        VistaClip clip = sampleClip(URL_HDR, URL_SDR, URL_FHD, URL_AVC);
        assertEquals(QualityTier.UHD_HDR, policy.selectSessionTier(clip, QualityMode.UHD_HDR,
                true, true, true, false, false, null, false));
        assertEquals(QualityTier.FHD_AVC, policy.selectSessionTier(clip, QualityMode.UHD_HDR,
                true, true, true, false, false, null, true));
        assertNull(policy.selectSessionTier(clip, QualityMode.AUTO,
                true, true, true, true, true, EnumSet.of(QualityTier.UHD_HDR), true));
    }

    @Test public void capabilityAwareFallbackJumpsStraightToAvcOnCodecFailure() {
        VistaClip clip = sampleClip(URL_HDR, URL_SDR, URL_FHD, URL_AVC);
        // Network/non-codec failure still steps downward normally.
        assertEquals(QualityTier.UHD_SDR, policy.nextFallbackTier(clip, QualityTier.UHD_HDR, true, false, false, null));
        // Codec failure jumps straight from UHD_HDR -> FHD_AVC skipping HEVC intermediate tiers.
        assertEquals(QualityTier.FHD_AVC, policy.nextFallbackTier(clip, QualityTier.UHD_HDR, true, true, false, null));
        assertNull(policy.nextFallbackTier(clip, QualityTier.FHD_AVC, true, true, false, null));
        // Offline-only without cached AVC returns null on codec failure.
        assertNull(policy.nextFallbackTier(clip, QualityTier.UHD_HDR, true, true, true, EnumSet.of(QualityTier.UHD_SDR)));
        assertEquals(QualityTier.FHD_AVC, policy.nextFallbackTier(
                clip, QualityTier.UHD_HDR, false, false, true, EnumSet.of(QualityTier.FHD_AVC)));
    }

    @Test public void offlineFallbackPreservesLowerCachedAvcWhenBothHdrAndAvcCached() {
        VistaClip clip = sampleClip(URL_HDR, URL_SDR, URL_FHD, URL_AVC);
        EnumSet<QualityTier> cached = EnumSet.of(QualityTier.UHD_HDR, QualityTier.FHD_AVC);
        assertEquals(QualityTier.FHD_AVC, policy.nextFallbackTier(
                clip, QualityTier.UHD_HDR, true, false, true, cached));
    }
}
