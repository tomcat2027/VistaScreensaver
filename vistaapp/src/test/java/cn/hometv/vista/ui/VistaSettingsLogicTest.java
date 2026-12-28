package cn.hometv.vista.ui;

import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.playback.VistaPlaybackProfile;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;
import cn.hometv.vista.ui.VistaSettingsLogic.CategoryStats;
import cn.hometv.vista.ui.VistaSettingsLogic.DownloadItem;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class VistaSettingsLogicTest {

    private static VistaClip clip(String id, VistaCategory category, boolean hdr, boolean sdr4k, boolean fhd) {
        return clip(id, category, hdr, sdr4k, fhd, false);
    }

    private static VistaClip clip(
            String id, VistaCategory category, boolean hdr, boolean sdr4k, boolean fhd, boolean avc) {
        String base = "https://sylvan.apple.com/Aerials/2x/Videos/" + id;
        return new VistaClip(
                id,
                id,
                category,
                id,
                id,
                hdr ? base + "_hdr.mov" : null,
                sdr4k ? base + "_4k.mov" : null,
                fhd ? base + "_1080.mov" : null,
                avc ? base + "_1080_avc.mov" : null,
                60,
                100_000_000L);
    }

    @Test
    public void toggleCategoryPreventsDisablingLastRemainingCategory() {
        Set<VistaCategory> onlyCity = EnumSet.of(VistaCategory.CITY);
        assertNull(VistaSettingsLogic.toggleCategory(onlyCity, VistaCategory.CITY));

        Set<VistaCategory> added = VistaSettingsLogic.toggleCategory(onlyCity, VistaCategory.OCEAN);
        assertNotNull(added);
        assertEquals(EnumSet.of(VistaCategory.CITY, VistaCategory.OCEAN), added);

        Set<VistaCategory> removed = VistaSettingsLogic.toggleCategory(added, VistaCategory.CITY);
        assertNotNull(removed);
        assertEquals(EnumSet.of(VistaCategory.OCEAN), removed);

        // Null/empty treats all as enabled, so toggling one off leaves the remaining four.
        Set<VistaCategory> fromEmpty = VistaSettingsLogic.toggleCategory(
                EnumSet.noneOf(VistaCategory.class), VistaCategory.EARTH);
        assertNotNull(fromEmpty);
        assertEquals(4, fromEmpty.size());
        assertFalse(fromEmpty.contains(VistaCategory.EARTH));
    }

    @Test
    public void computesCategoryStatsAndReadyCounts() {
        List<VistaClip> clips = Arrays.asList(
                clip("c1", VistaCategory.CITY, true, true, true),
                clip("c2", VistaCategory.CITY, false, true, true),
                clip("e1", VistaCategory.EARTH, true, true, false),
                clip("o1", VistaCategory.OCEAN, true, true, true)
        );
        Map<String, Set<QualityTier>> cached = new HashMap<>();
        cached.put("c1", EnumSet.of(QualityTier.UHD_SDR));
        cached.put("o1", EnumSet.of(QualityTier.UHD_HDR));

        Map<VistaCategory, CategoryStats> stats = VistaSettingsLogic.computeCategoryStats(
                clips, cached, QualityMode.AUTO, false, false, true);
        assertEquals(2, stats.get(VistaCategory.CITY).totalClips);
        assertEquals(1, stats.get(VistaCategory.CITY).cachedClips);
        assertEquals(1, stats.get(VistaCategory.EARTH).totalClips);
        assertEquals(0, stats.get(VistaCategory.EARTH).cachedClips);
        assertEquals(1, stats.get(VistaCategory.OCEAN).totalClips);
        assertEquals(0, stats.get(VistaCategory.OCEAN).cachedClips);
        assertEquals(1, VistaSettingsLogic.buildCategoryDownloadQueue(clips, VistaCategory.OCEAN,
                QualityMode.AUTO, false, false, true, cached).size());
        assertEquals(1, VistaSettingsLogic.computeCategoryStats(clips, cached,
                QualityMode.AUTO, true, false, true).get(VistaCategory.OCEAN).cachedClips);
        assertEquals(0, stats.get(VistaCategory.LANDSCAPE).totalClips);
        assertEquals(0, stats.get(VistaCategory.UNDERWATER).totalClips);

        Set<VistaCategory> enabled = EnumSet.of(VistaCategory.CITY, VistaCategory.EARTH);
        assertEquals(3, VistaSettingsLogic.countReadyClips(clips, enabled, false, cached));
        assertEquals(1, VistaSettingsLogic.countReadyClips(clips, enabled, true, cached));
    }

    @Test
    public void checksHardwareEligibilityBounds() {
        assertFalse(VistaSettingsLogic.isAfrSupported(29));
        assertTrue(VistaSettingsLogic.isAfrSupported(30));
        assertTrue(VistaSettingsLogic.isAfrSupported(34));

        long threshold = VistaPlaybackProfile.MIN_DUAL_PREBUFFER_RAM_BYTES;
        assertFalse(VistaSettingsLogic.isDualPrebufferSupported(threshold - 1L));
        assertTrue(VistaSettingsLogic.isDualPrebufferSupported(threshold));
        assertTrue(VistaSettingsLogic.isDualPrebufferSupported(4L * 1024L * 1024L * 1024L));
    }

    @Test
    public void buildsCategoryDownloadQueueSkippingAlreadyCachedTiers() {
        List<VistaClip> clips = Arrays.asList(
                clip("c1", VistaCategory.CITY, true, true, true),
                clip("c2", VistaCategory.CITY, true, true, true),
                clip("o1", VistaCategory.OCEAN, true, true, true)
        );
        Map<String, Set<QualityTier>> cached = new HashMap<>();
        cached.put("c1", EnumSet.of(QualityTier.UHD_SDR));
        cached.put("c2", EnumSet.of(QualityTier.FHD_SDR));

        List<DownloadItem> sdrQueue = VistaSettingsLogic.buildCategoryDownloadQueue(
                clips, VistaCategory.CITY, QualityMode.UHD_SDR, false, false, cached);
        assertEquals(1, sdrQueue.size());
        assertEquals("c2", sdrQueue.get(0).clip.id);
        assertEquals(QualityTier.UHD_SDR, sdrQueue.get(0).tier);

        List<DownloadItem> fhdQueue = VistaSettingsLogic.buildCategoryDownloadQueue(
                clips, VistaCategory.CITY, QualityMode.FHD_SDR, false, false, cached);
        assertEquals(1, fhdQueue.size());
        assertEquals("c1", fhdQueue.get(0).clip.id);
        assertEquals(QualityTier.FHD_SDR, fhdQueue.get(0).tier);

        assertTrue(VistaSettingsLogic.buildCategoryDownloadQueue(
                Collections.emptyList(), VistaCategory.CITY, QualityMode.AUTO, true, true, cached).isEmpty());
    }

    @Test
    public void buildsCategoryDownloadQueueRespectingHevc10BitCapability() {
        List<VistaClip> clips = Arrays.asList(
                clip("c1", VistaCategory.CITY, true, true, true, true),
                clip("c2", VistaCategory.CITY, true, true, true, true),
                clip("c3", VistaCategory.CITY, true, true, true, false)
        );
        Map<String, Set<QualityTier>> cached = new HashMap<>();
        cached.put("c1", EnumSet.of(QualityTier.FHD_AVC));
        cached.put("c2", EnumSet.of(QualityTier.UHD_HDR));

        List<DownloadItem> avcQueue = VistaSettingsLogic.buildCategoryDownloadQueue(
                clips, VistaCategory.CITY, QualityMode.AUTO, true, true, false, cached);
        assertEquals(1, avcQueue.size());
        assertEquals("c2", avcQueue.get(0).clip.id);
        assertEquals(QualityTier.FHD_AVC, avcQueue.get(0).tier);
    }

    @Test
    public void capSwitchWaitsForEveryReleasedQueryAndDiscardsStaleSnapshots() {
        VistaSettingsActions.CacheQueries queries = new VistaSettingsActions.CacheQueries();
        int first = queries.begin();
        int second = queries.begin();
        long[] activeCap = {100};
        queries.switchWhenIdle(() -> activeCap[0] = 200);
        queries.switchWhenIdle(() -> activeCap[0] = 300);
        assertFalse(queries.finish(second));
        assertEquals(100, activeCap[0]);
        assertFalse(queries.finish(first));
        assertEquals(300, activeCap[0]);
        assertTrue(queries.finish(queries.begin()));
        queries.switchWhenIdle(() -> activeCap[0] = 400);
        assertEquals(400, activeCap[0]);
    }

    @Test
    public void formatsBytesCleanly() {
        assertEquals("0 B", VistaSettingsLogic.formatBytes(0L));
        assertEquals("512 B", VistaSettingsLogic.formatBytes(512L));
        assertEquals("512 MB", VistaSettingsLogic.formatBytes(512L * 1024L * 1024L));
        assertEquals("1 GB", VistaSettingsLogic.formatBytes(1024L * 1024L * 1024L));
        assertEquals("2 GB", VistaSettingsLogic.formatBytes(2L * 1024L * 1024L * 1024L));
        assertEquals("1.5 GB", VistaSettingsLogic.formatBytes(1536L * 1024L * 1024L));
    }

    @Test
    public void exposesExpectedOptionArraysAndSections() {
        assertEquals(3, VistaSettingsLogic.Section.values().length);
        assertEquals(4, VistaSettingsLogic.CACHE_CAP_OPTIONS.length);
        assertEquals(4, VistaSettingsLogic.DURATION_OPTIONS.length);
        assertEquals(4, VistaSettingsLogic.QUALITY_OPTIONS.length);
        assertEquals(3, VistaSettingsLogic.PRESET_OPTIONS.length);
        assertEquals(3, VistaSettingsLogic.POI_LANG_OPTIONS.length);
        assertEquals(VistaSettings.DEFAULT_CACHE_CAP_BYTES, VistaSettingsLogic.CACHE_CAP_OPTIONS[2]);

        assertEquals(1, VistaSettingsLogic.indexOf(
                VistaSettingsLogic.PRESET_OPTIONS, VistaSettings.PRESET_CINEMA));
        assertEquals(2, VistaSettingsLogic.indexOf(
                VistaSettingsLogic.PRESET_OPTIONS, VistaSettings.PRESET_AMBIENT));
        assertEquals(0, VistaSettingsLogic.indexOf(
                VistaSettingsLogic.PRESET_OPTIONS, "unknown"));
        assertEquals(3, VistaSettingsLogic.indexOfInt(VistaSettingsLogic.DURATION_OPTIONS, -1));
        assertEquals(1, VistaSettingsLogic.indexOfLong(
                VistaSettingsLogic.CACHE_CAP_OPTIONS, 1024L * 1024L * 1024L));
    }
}
