package cn.hometv.vista.playback;

import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.TimeOfDay;
import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public final class VistaPlaylistQueueTest {
    @Test
    public void wrapsForwardAndBackwardAndTerminatesWhenAllFail() {
        VistaClip a = clip("a");
        VistaClip b = clip("b");
        VistaClip c = clip("c");
        VistaPlaylistQueue queue = new VistaPlaylistQueue();
        queue.setClips(Arrays.asList(a, b, c), false);

        VistaPlaylistQueue.CacheLookup none = clip -> Collections.emptySet();
        assertEquals("a", queue.selectInitial(false, none).id);
        assertEquals("c", queue.skip(-1, false, none).id);
        assertEquals("a", queue.skip(1, false, none).id);

        queue.markFailed("a");
        queue.markFailed("b");
        queue.markFailed("c");
        assertNull(queue.selectNext(false, false, none));
    }

    @Test
    public void externalClipFailureDoesNotExhaustPlaylistAndPrefersCachedAlternative() {
        VistaClip a = clip("a");
        VistaClip b = clip("b");
        VistaClip external = clip("ext");
        VistaPlaylistQueue queue = new VistaPlaylistQueue();
        queue.setClips(Arrays.asList(a, b), false);

        Map<String, Set<QualityTier>> cache = new HashMap<>();
        cache.put("b", EnumSet.of(QualityTier.FHD_SDR));
        VistaPlaylistQueue.CacheLookup lookup =
                item -> cache.getOrDefault(item.id, Collections.emptySet());

        assertTrue(queue.hasCachedAlternative(a, QualityTier.UHD_HDR, lookup));
        assertFalse(queue.hasCachedAlternative(b, QualityTier.FHD_SDR, lookup));

        queue.markFailed(external.id);
        assertEquals("b", queue.selectNext(true, false, lookup).id);
        assertEquals("b", queue.selectInitial(true, lookup).id);
        assertNull(queue.selectNext(true, true, item -> Collections.emptySet()));
    }

    @Test
    public void doesNotLoopWhenClipsFailAfterFirstFrame() {
        VistaClip a = clip("a");
        VistaClip b = clip("b");
        VistaPlaylistQueue queue = new VistaPlaylistQueue();
        queue.setClips(Arrays.asList(a, b), false);
        VistaPlaylistQueue.CacheLookup none = item -> Collections.emptySet();

        assertEquals("a", queue.selectInitial(false, none).id);
        queue.markFailed("a");
        assertEquals("b", queue.selectNext(false, false, none).id);
        queue.markFailed("b");
        assertNull(queue.selectNext(false, false, none));

        queue.resetFailures();
        assertEquals("a", queue.selectNext(false, false, none).id);
    }

    @Test
    public void ordersDayNeutralNightAndNightNeutralDayBuckets() {
        VistaClip n1 = clip("n1", TimeOfDay.NIGHT);
        VistaClip d1 = clip("d1", TimeOfDay.DAY);
        VistaClip a1 = clip("a1", TimeOfDay.ANY);
        VistaClip n2 = clip("n2", TimeOfDay.NIGHT);
        VistaClip d2 = clip("d2", TimeOfDay.DAY);
        List<VistaClip> source = Arrays.asList(n1, d1, a1, n2, d2);

        VistaPlaylistQueue dayQueue = new VistaPlaylistQueue();
        dayQueue.setClips(source, false, TimeOfDay.DAY, new Random(7));
        assertEquals(Arrays.asList(d1, d2, a1, n1, n2), dayQueue.snapshot());

        VistaPlaylistQueue nightQueue = new VistaPlaylistQueue();
        nightQueue.setClips(source, false, TimeOfDay.NIGHT, new Random(7));
        assertEquals(Arrays.asList(n1, n2, a1, d1, d2), nightQueue.snapshot());

        VistaPlaylistQueue rawQueue = new VistaPlaylistQueue();
        rawQueue.setClips(source, false, null, new Random(7));
        assertEquals(source, rawQueue.snapshot());
    }

    @Test
    public void selectInitialPreferCachedAndPeekUpcomingWrapCorrectly() {
        VistaClip d1 = clip("d1", TimeOfDay.DAY);
        VistaClip d2 = clip("d2", TimeOfDay.DAY);
        VistaClip n1 = clip("n1", TimeOfDay.NIGHT);
        VistaPlaylistQueue queue = new VistaPlaylistQueue();
        queue.setClips(Arrays.asList(n1, d1, d2), false, TimeOfDay.DAY);

        VistaPlaylistQueue.CacheLookup none = item -> Collections.emptySet();
        // Online with empty cache -> starts at first clip in day order (d1).
        assertEquals("d1", queue.selectInitialPreferCached(false, none).id);
        // Offline with empty cache -> null.
        assertNull(queue.selectInitialPreferCached(true, none));

        Map<String, Set<QualityTier>> cache = new HashMap<>();
        cache.put("d2", EnumSet.of(QualityTier.FHD_AVC));
        cache.put("n1", EnumSet.of(QualityTier.FHD_AVC));
        VistaPlaylistQueue.CacheLookup lookup =
                item -> cache.getOrDefault(item.id, Collections.emptySet());
        // Online with cache -> picks earliest cached clip in day order (d2, not n1).
        assertEquals("d2", queue.selectInitialPreferCached(false, lookup).id);
        // Peek wraps past n1 to d1, excluding current d2.
        List<VistaClip> upcoming = queue.peekUpcoming("d2", 5);
        assertEquals(Arrays.asList(n1, d1), upcoming);

        queue.markFailed("n1");
        assertEquals(Collections.singletonList(d1), queue.peekUpcoming("d2", 5));
    }

    @Test
    public void offlinePreviousSkipsHevcOnlyClipOnAvcDeviceAndAfterCodecFailure() {
        VistaClip a = clip("a");
        VistaClip b = clip("b");
        VistaClip c = clip("c");
        VistaPlaylistQueue queue = new VistaPlaylistQueue();
        queue.setClips(Arrays.asList(a, b, c), false);
        Map<String, Set<QualityTier>> cache = new HashMap<>();
        cache.put("a", EnumSet.of(QualityTier.FHD_AVC));
        cache.put("b", EnumSet.of(QualityTier.UHD_HDR, QualityTier.FHD_SDR));
        cache.put("c", EnumSet.of(QualityTier.FHD_AVC));
        VistaQualityPolicy policy = new VistaQualityPolicy();

        VistaPlaylistQueue.CacheLookup avcOnly = VistaPlayerEngine.playableCachedLookup(
                policy, VistaQualityPolicy.QualityMode.AUTO, false, false, false, true, false, cache);
        assertEquals("a", queue.selectInitial(true, avcOnly).id);
        assertEquals("c", queue.skip(-1, true, avcOnly).id);
        assertEquals("a", queue.skip(-1, true, avcOnly).id);

        VistaPlaylistQueue.CacheLookup afterFailure = VistaPlayerEngine.playableCachedLookup(
                policy, VistaQualityPolicy.QualityMode.UHD_HDR, true, true, true, true, true, cache);
        assertEquals("c", queue.skip(-1, true, afterFailure).id);
        assertEquals("a", queue.skip(-1, true, afterFailure).id);

        VistaPlaylistQueue.CacheLookup onlineFhd = VistaPlayerEngine.playableCachedLookup(
                policy, VistaQualityPolicy.QualityMode.FHD_SDR, true, true, true, false, false, cache);
        assertTrue(onlineFhd.cachedTiersFor(b).contains(QualityTier.FHD_SDR));
        Map<String, Set<QualityTier>> uhdOnly = Collections.singletonMap("b", EnumSet.of(QualityTier.UHD_HDR));
        assertTrue(VistaPlayerEngine.playableCachedLookup(
                policy, VistaQualityPolicy.QualityMode.FHD_SDR, true, true, true, false, false, uhdOnly)
                .cachedTiersFor(b).isEmpty());
    }

    @Test
    public void offlineSkipStepsAcrossEligibleCachedClipsForMultiDelta() {
        VistaClip a = clip("a");
        VistaClip b = clip("b");
        VistaClip c = clip("c");
        VistaClip d = clip("d");
        VistaPlaylistQueue queue = new VistaPlaylistQueue();
        queue.setClips(Arrays.asList(a, b, c, d), false);
        Map<String, Set<QualityTier>> cache = new HashMap<>();
        cache.put("a", EnumSet.of(QualityTier.FHD_AVC));
        cache.put("c", EnumSet.of(QualityTier.FHD_AVC));
        cache.put("d", EnumSet.of(QualityTier.FHD_AVC));
        VistaPlaylistQueue.CacheLookup lookup = item -> cache.getOrDefault(item.id, Collections.emptySet());

        assertEquals("a", queue.selectInitial(true, lookup).id);
        assertEquals("d", queue.skip(2, true, lookup).id);
        assertEquals("a", queue.skip(-2, true, lookup).id);
    }

    private static VistaClip clip(String id) {
        return clip(id, TimeOfDay.ANY);
    }

    private static VistaClip clip(String id, TimeOfDay timeOfDay) {
        return new VistaClip(
                id,
                id,
                VistaCategory.EARTH,
                id,
                id,
                "https://sylvan.apple.com/Aerials/" + id + "-hdr.mov",
                "https://sylvan.apple.com/Aerials/" + id + "-sdr.mov",
                "https://sylvan.apple.com/Aerials/" + id + "-fhd.mov",
                "https://sylvan.apple.com/Videos/" + id + "-avc.mov",
                60,
                50_000_000L,
                timeOfDay);
    }
}
