package cn.hometv.vista.playback;

import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.QualityTier;
import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class CacheTaskSupportTest {
    @Test
    public void retainedTaskReleasesReferenceExactlyOnceAcrossRunDropAndException() {
        AtomicInteger releases = new AtomicInteger();
        AtomicInteger droppedCalls = new AtomicInteger();
        CacheTaskSupport.RetainedTask runTask = new CacheTaskSupport.RetainedTask(
                () -> { }, droppedCalls::incrementAndGet, releases::incrementAndGet);
        runTask.run();
        runTask.cancelAndReleaseIfDropped();
        runTask.releaseRefOnce();
        assertEquals(1, releases.get());

        AtomicInteger droppedReleases = new AtomicInteger();
        CacheTaskSupport.RetainedTask droppedTask = new CacheTaskSupport.RetainedTask(
                () -> { throw new AssertionError("dropped task must not run"); },
                droppedCalls::incrementAndGet,
                droppedReleases::incrementAndGet);
        droppedTask.cancelAndReleaseIfDropped();
        droppedTask.cancelAndReleaseIfDropped();
        assertEquals(1, droppedReleases.get());
        assertEquals(1, droppedCalls.get());

        AtomicInteger throwingReleases = new AtomicInteger();
        CacheTaskSupport.RetainedTask throwingTask = new CacheTaskSupport.RetainedTask(
                () -> { throw new IllegalStateException("boom"); },
                () -> { },
                throwingReleases::incrementAndGet);
        try {
            throwingTask.run();
        } catch (IllegalStateException expected) {
            // Expected propagation after ref release.
        }
        assertEquals(1, throwingReleases.get());
    }

    @Test
    public void duplicateListenersFanOutAndCancelIndependentlyWithoutPostCancelProgress() {
        VistaClip clip = sampleClip();
        Object ownerA = new Object();
        Object ownerB = new Object();
        List<String> eventsA = new ArrayList<>();
        List<String> eventsB = new ArrayList<>();

        CacheTaskSupport.DownloadSubscriptions subs = new CacheTaskSupport.DownloadSubscriptions(
                clip, QualityTier.UHD_SDR, Runnable::run);
        assertTrue(subs.attach(ownerA, recordingListener("A", eventsA)));
        assertTrue(subs.attach(ownerB, recordingListener("B", eventsB)));

        subs.dispatchProgress(50L, 100L);
        assertEquals(1, eventsA.size());
        assertEquals(1, eventsB.size());

        // Cancel ownerA only; ownerB continues and receives completion.
        boolean shouldCancelWriter = subs.detachOwner(ownerA);
        assertFalse(shouldCancelWriter);
        subs.dispatchProgress(80L, 100L);
        subs.dispatchCompleted();
        // Attempting another terminal callback or progress after completion is ignored.
        subs.dispatchProgress(100L, 100L);
        subs.dispatchFailed(new IOException("late"));
        assertFalse(subs.attach(ownerA, recordingListener("A2", eventsA)));

        assertEquals(2, eventsA.size());
        assertEquals("A:progress:50/100", eventsA.get(0));
        assertEquals("A:cancelled", eventsA.get(1));

        assertEquals(3, eventsB.size());
        assertEquals("B:progress:50/100", eventsB.get(0));
        assertEquals("B:progress:80/100", eventsB.get(1));
        assertEquals("B:completed", eventsB.get(2));
    }

    @Test
    public void cancelAllStopsWriterAndDeliversSingleCancellationPerListener() {
        VistaClip clip = sampleClip();
        Object ownerA = new Object();
        Object ownerB = new Object();
        List<String> eventsA = new ArrayList<>();
        List<String> eventsB = new ArrayList<>();

        CacheTaskSupport.DownloadSubscriptions subs = new CacheTaskSupport.DownloadSubscriptions(
                clip, QualityTier.FHD_SDR, Runnable::run);
        subs.attach(ownerA, recordingListener("A", eventsA));
        subs.attach(ownerB, recordingListener("B", eventsB));

        subs.cancelAll();
        subs.cancelAll();
        subs.dispatchCompleted();
        subs.dispatchProgress(10L, 100L);

        assertEquals(1, eventsA.size());
        assertEquals("A:cancelled", eventsA.get(0));
        assertEquals(1, eventsB.size());
        assertEquals("B:cancelled", eventsB.get(0));
    }

    @Test
    public void progressPostedBeforeCancelIsSuppressedAfterCancellation() {
        VistaClip clip = sampleClip();
        Object owner = new Object();
        List<String> events = new ArrayList<>();
        List<Runnable> deferredMain = new ArrayList<>();

        CacheTaskSupport.DownloadSubscriptions subs = new CacheTaskSupport.DownloadSubscriptions(
                clip, QualityTier.UHD_SDR, deferredMain::add);
        subs.attach(owner, recordingListener("A", events));

        subs.dispatchProgress(25L, 100L);
        subs.detachOwner(owner);
        for (Runnable runnable : deferredMain) {
            runnable.run();
        }

        assertEquals(1, events.size());
        assertEquals("A:cancelled", events.get(0));
    }

    @Test
    public void refCountRejectsRetainAfterCloseAndRefTableGuardsIdentity() {
        CacheTaskSupport.RefCount ref = new CacheTaskSupport.RefCount();
        assertTrue(ref.tryRetain());
        assertFalse(ref.releaseAndCheckClosed());
        assertTrue(ref.releaseAndCheckClosed());
        assertTrue(ref.isClosed());
        assertFalse(ref.tryRetain());
        assertFalse(ref.releaseAndCheckClosed());

        CacheTaskSupport.RefTable<String, Object> table = new CacheTaskSupport.RefTable<>();
        Object original = new Object();
        Object replacement = new Object();
        table.put("dir", replacement);
        assertFalse(table.removeIfSame("dir", original));
        assertEquals(replacement, table.get("dir"));
        assertTrue(table.removeIfSame("dir", replacement));
        assertEquals(null, table.get("dir"));
    }

    @Test
    public void classifiesSocketTimeoutAsFailureAndInterruptAsCancellation() {
        SocketTimeoutException timeout = new SocketTimeoutException("read timed out");
        InterruptedIOException cancelledIo = new InterruptedIOException("cancelled");

        assertFalse(CacheTaskSupport.isCancellationException(timeout, false, false));
        assertTrue(CacheTaskSupport.isCancellationException(timeout, true, false));
        assertTrue(CacheTaskSupport.isCancellationException(cancelledIo, false, true));
        assertFalse(CacheTaskSupport.isCancellationException(cancelledIo, false, false));
        assertFalse(CacheTaskSupport.isCancellationException(null, true, true));
    }

    private static VistaCacheManager.Listener recordingListener(String tag, List<String> log) {
        return new VistaCacheManager.Listener() {
            @Override
            public void onProgress(VistaClip clip, QualityTier tier, long cached, long total) {
                log.add(tag + ":progress:" + cached + "/" + total);
            }

            @Override
            public void onCompleted(VistaClip clip, QualityTier tier) {
                log.add(tag + ":completed");
            }

            @Override
            public void onFailed(VistaClip clip, QualityTier tier, Throwable error) {
                log.add(tag + ":failed");
            }

            @Override
            public void onCancelled(VistaClip clip, QualityTier tier) {
                log.add(tag + ":cancelled");
            }
        };
    }

    private static VistaClip sampleClip() {
        return new VistaClip(
                "clip-1",
                "shot-1",
                VistaCategory.OCEAN,
                "海洋",
                "Ocean",
                "https://sylvan.apple.com/Aerials/hdr.mov",
                "https://sylvan.apple.com/Aerials/sdr.mov",
                "https://sylvan.apple.com/Aerials/fhd.mov",
                90,
                100_000_000L);
    }
}
