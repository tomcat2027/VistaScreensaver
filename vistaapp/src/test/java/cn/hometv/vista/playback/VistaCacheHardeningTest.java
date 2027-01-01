package cn.hometv.vista.playback;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.playback.VistaCacheCoalescer.LatestOnlyQuerySlot;
import cn.hometv.vista.playback.VistaCacheCoalescer.PendingOfflineSkip;
import cn.hometv.vista.playback.VistaCacheCoalescer.SnapshotCache;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

public class VistaCacheHardeningTest {
    @Test
    public void latestOnlyQuerySlotCoalescesSupersededRequests() {
        LatestOnlyQuerySlot slot = new LatestOnlyQuerySlot();
        List<String> executed = new ArrayList<>();
        Runnable first = slot.submit(() -> executed.add("1"));
        assertNotNull(first);
        assertNull(slot.submit(() -> executed.add("2")));
        assertNull(slot.submit(() -> executed.add("3")));
        assertNull(slot.submit(() -> executed.add("latest")));

        first.run();
        Runnable next = slot.finishAndTakePending();
        assertNotNull(next);
        next.run();
        assertNull(slot.finishAndTakePending());
        assertEquals(Arrays.asList("1", "latest"), executed);
        assertFalse(slot.isRunning());
    }

    @Test
    public void pendingOfflineSkipAccumulatesRapidAlternatingDeltas() {
        PendingOfflineSkip skip = new PendingOfflineSkip();
        assertFalse(skip.hasPending());
        skip.accumulate(1);
        skip.accumulate(1);
        skip.accumulate(-1);
        skip.accumulate(1);
        assertTrue(skip.hasPending());
        assertEquals(2, skip.consumeDelta());
        assertFalse(skip.hasPending());
        skip.accumulate(3);
        skip.reset();
        assertFalse(skip.hasPending());
    }

    @Test
    public void snapshotCacheInvalidatesOnRevisionAdvance() {
        SnapshotCache cache = new SnapshotCache();
        Map<String, Set<QualityTier>> data = new HashMap<>();
        data.put("c1", EnumSet.of(QualityTier.FHD_AVC));
        cache.put(1L, data);
        assertNotNull(cache.getIfCurrent(1L));
        assertNull(cache.getIfCurrent(2L));
        data.clear();
        assertEquals(Collections.singleton(QualityTier.FHD_AVC), cache.getIfCurrent(1L).get("c1"));
        cache.clear();
        assertNull(cache.getIfCurrent(1L));
    }

    @Test
    public void snapshotCacheRequiresMatchingSignatureAndRevision() {
        SnapshotCache cache = new SnapshotCache();
        Map<String, Set<QualityTier>> data = new HashMap<>();
        data.put("c1", EnumSet.of(QualityTier.FHD_AVC));
        cache.put(3L, Arrays.asList("c1", "c2"), data);
        assertNotNull(cache.getIfCurrent(3L, Arrays.asList("c1", "c2")));
        assertNull(cache.getIfCurrent(3L, Arrays.asList("c1", "c3")));
        assertNull(cache.getIfCurrent(4L, Arrays.asList("c1", "c2")));
        // Mutating caller's input set after put() must not alias the cached immutable snapshot.
        data.get("c1").add(QualityTier.UHD_HDR);
        assertEquals(Collections.singleton(QualityTier.FHD_AVC),
                cache.getIfCurrent(3L, Arrays.asList("c1", "c2")).get("c1"));
        // Deep-copying snapshot tiers into EnumSet keeps UI mutations safe.
        Set<QualityTier> uiCopy = EnumSet.copyOf(cache.getIfCurrent(3L, Arrays.asList("c1", "c2")).get("c1"));
        uiCopy.add(QualityTier.UHD_SDR);
        assertEquals(Collections.singleton(QualityTier.FHD_AVC),
                cache.getIfCurrent(3L, Arrays.asList("c1", "c2")).get("c1"));
    }

    @Test
    public void cacheSnapshotFreezesMapsAndTierSets() {
        Map<String, Set<QualityTier>> input = new HashMap<>();
        EnumSet<QualityTier> tiers = EnumSet.of(QualityTier.FHD_AVC);
        input.put("c1", tiers);
        VistaCacheManager.CacheSnapshot snap = new VistaCacheManager.CacheSnapshot(input, 42L);
        tiers.add(QualityTier.UHD_HDR);
        input.clear();
        assertEquals(Collections.singleton(QualityTier.FHD_AVC), snap.cachedByClipId.get("c1"));
        boolean mapImmutable = false;
        try { snap.cachedByClipId.put("c2", EnumSet.of(QualityTier.FHD_SDR)); }
        catch (UnsupportedOperationException expected) { mapImmutable = true; }
        assertTrue(mapImmutable);
        boolean setImmutable = false;
        try { snap.cachedByClipId.get("c1").add(QualityTier.UHD_SDR); }
        catch (UnsupportedOperationException expected) { setImmutable = true; }
        assertTrue(setImmutable);
    }

    @Test
    public void latestOnlyQuerySlotNotifiesOnSupersededForEvictedPendingTasks() {
        LatestOnlyQuerySlot slot = new LatestOnlyQuerySlot();
        List<String> events = new ArrayList<>();
        Runnable first = slot.submit(() -> events.add("run:1"), () -> events.add("superseded:1"));
        assertNotNull(first);
        assertNull(slot.submit(() -> events.add("run:2"), () -> events.add("superseded:2")));
        assertNull(slot.submit(() -> events.add("run:3"), () -> events.add("superseded:3")));
        assertEquals(Collections.singletonList("superseded:2"), events);

        first.run();
        Runnable third = slot.finishAndTakePending();
        assertNotNull(third);
        third.run();
        assertNull(slot.finishAndTakePending());
        assertEquals(Arrays.asList("superseded:2", "run:1", "run:3"), events);
    }

    @Test
    public void clearResultReportsFailuresAccurately() {
        VistaCacheManager.ClearResult ok = new VistaCacheManager.ClearResult(true, 4, 0, 0L, null);
        VistaCacheManager.ClearResult partial = new VistaCacheManager.ClearResult(
                false, 3, 1, 1024L, new RuntimeException("io"));
        assertTrue(ok.succeeded);
        assertFalse(partial.succeeded);
        assertEquals(1, partial.failedKeys);
        assertEquals(1024L, partial.remainingBytes);
    }
}
