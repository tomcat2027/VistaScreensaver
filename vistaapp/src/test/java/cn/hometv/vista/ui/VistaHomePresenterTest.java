package cn.hometv.vista.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;
import cn.hometv.vista.ui.VistaHomePresenter.HomePresentationSnapshot;
import cn.hometv.vista.ui.VistaSettingsLogic.CategoryDownloadPlan;
import cn.hometv.vista.ui.VistaSettingsLogic.CategoryReconcileResult;
import cn.hometv.vista.ui.VistaSettingsLogic.DownloadItem;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

public class VistaHomePresenterTest {
    private static VistaClip clip(String id, VistaCategory cat, long estBytes) {
        return new VistaClip(
                id, "shot-" + id, cat, "t-" + id, "t-" + id,
                "https://sylvan.apple.com/Aerials/" + id + "-hdr.mov",
                "https://sylvan.apple.com/Aerials/" + id + "-sdr.mov",
                "https://sylvan.apple.com/Aerials/" + id + "-fhd.mov",
                "https://sylvan.apple.com/Aerials/" + id + "-avc.mov",
                120, estBytes);
    }

    @Test
    public void readyCountMatchesCapabilityAwarePlayabilityInOfflineMode() {
        VistaClip c1 = clip("c1", VistaCategory.EARTH, 100L);
        VistaClip c2 = clip("c2", VistaCategory.EARTH, 100L);
        Map<String, Set<QualityTier>> cached = new HashMap<>();
        cached.put("c1", EnumSet.of(QualityTier.UHD_HDR));
        cached.put("c2", EnumSet.of(QualityTier.FHD_AVC));

        // AVC-only TV in offline mode must count only c2 as ready (c1 has only HEVC HDR cached).
        HomePresentationSnapshot avcOnly = VistaHomePresenter.build(
                Arrays.asList(c1, c2), EnumSet.of(VistaCategory.EARTH), true,
                QualityMode.AUTO, false, false, false, cached);
        assertEquals(1, avcOnly.readyClips);
        assertEquals(2, avcOnly.statsFor(VistaCategory.EARTH).totalClips);
        assertEquals(1, avcOnly.statsFor(VistaCategory.EARTH).cachedClips);

        // HDR-capable TV sees both ready.
        HomePresentationSnapshot hdr = VistaHomePresenter.build(
                Arrays.asList(c1, c2), EnumSet.of(VistaCategory.EARTH), true,
                QualityMode.AUTO, true, false, true, cached);
        assertEquals(2, hdr.readyClips);
    }

    @Test
    public void categoryDownloadReconciliationDetectsEvictedEarlierClips() {
        VistaClip c1 = clip("c1", VistaCategory.OCEAN, 400L);
        VistaClip c2 = clip("c2", VistaCategory.OCEAN, 400L);
        VistaClip c3 = clip("c3", VistaCategory.OCEAN, 400L);
        List<DownloadItem> items = Arrays.asList(
                new DownloadItem(c1, QualityTier.UHD_HDR),
                new DownloadItem(c2, QualityTier.UHD_HDR),
                new DownloadItem(c3, QualityTier.UHD_HDR));
        CategoryDownloadPlan plan = VistaSettingsLogic.planCategoryDownload(items, 1000L);
        assertEquals(1200L, plan.totalEstimatedBytes);
        assertTrue(plan.exceedsCap);

        // Simulate LRU eviction: c1 was evicted when c3 finished.
        Map<String, Set<QualityTier>> post = new HashMap<>();
        post.put("c2", EnumSet.of(QualityTier.UHD_HDR));
        post.put("c3", EnumSet.of(QualityTier.UHD_HDR));
        CategoryReconcileResult rec = VistaSettingsLogic.reconcileCategoryDownload(
                items, Collections.emptySet(), false, post);
        assertEquals(3, rec.requestedCount);
        assertEquals(0, rec.failedCount);
        assertEquals(1, rec.evictedCount);
        assertEquals(2, rec.retainedCount);
        assertFalse(rec.capExceeded);
    }

    @Test
    public void reconcileDetectsPreExistingCachedClipEvictedByNewDownloads() {
        VistaClip c1 = clip("c1", VistaCategory.CITY, 500L);
        VistaClip c2 = clip("c2", VistaCategory.CITY, 500L);
        VistaClip c3 = clip("c3", VistaCategory.CITY, 500L);
        List<DownloadItem> fullCategory = Arrays.asList(
                new DownloadItem(c1, QualityTier.FHD_AVC),
                new DownloadItem(c2, QualityTier.FHD_AVC),
                new DownloadItem(c3, QualityTier.FHD_AVC));
        // c1 was cached before downloading c2+c3; LRU evicted c1 when c3 finished.
        Map<String, Set<QualityTier>> post = new HashMap<>();
        post.put("c2", EnumSet.of(QualityTier.FHD_AVC));
        post.put("c3", EnumSet.of(QualityTier.FHD_AVC));
        CategoryReconcileResult rec = VistaSettingsLogic.reconcileCategoryDownload(
                fullCategory, Collections.emptySet(), false, post);
        assertEquals(1, rec.evictedCount);
        assertEquals(2, rec.retainedCount);
        assertEquals(0, rec.failedCount);

        // Tier-aware planning scales FHD estimates by 0.35 so FHD downloads aren't over-estimated.
        CategoryDownloadPlan fhdPlan = VistaSettingsLogic.planCategoryDownload(fullCategory, 600L);
        assertEquals(525L, fhdPlan.totalEstimatedBytes);
        assertFalse(fhdPlan.exceedsCap);
    }

    @Test
    public void cacheQueriesBarrierDrainsWhenSupersededTaskFinishes() {
        VistaSettingsActions.CacheQueries barrier = new VistaSettingsActions.CacheQueries();
        int t1 = barrier.begin();
        int t2 = barrier.begin();
        int t3 = barrier.begin();
        boolean[] switched = {false};
        barrier.switchWhenIdle(() -> switched[0] = true);
        assertFalse(switched[0]);
        // Task 2 superseded, task 1 completes, task 3 completes -> barrier reaches 0 and switches.
        assertFalse(barrier.finish(t2));
        assertFalse(switched[0]);
        assertFalse(barrier.finish(t1));
        assertFalse(switched[0]);
        assertFalse(barrier.finish(t3));
        assertTrue(switched[0]);
    }
}
