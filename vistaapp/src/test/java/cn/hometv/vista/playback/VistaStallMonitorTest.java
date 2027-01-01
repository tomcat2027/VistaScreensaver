package cn.hometv.vista.playback;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class VistaStallMonitorTest {
    @Test
    public void detectsPlayingStallAfterThresholdAndResetsOnProgressOrFrameAdvance() {
        VistaStallMonitor m = new VistaStallMonitor();
        m.start(1, 1000L, 5000L, 100L);
        assertFalse(m.evaluate(1, 12_999L, false, true, 5000L, 100L));
        assertTrue(m.evaluate(1, 13_000L, false, true, 5000L, 100L));

        // Frame count advance resets stall timer even if position briefly lags.
        m.start(2, 1000L, 5000L, 100L);
        assertFalse(m.evaluate(2, 10_000L, false, true, 5000L, 101L));
        assertFalse(m.evaluate(2, 21_999L, false, true, 5000L, 101L));
        assertTrue(m.evaluate(2, 22_000L, false, true, 5000L, 101L));
    }

    @Test
    public void detectsBufferingStallSeparatelyFromPlayingStall() {
        VistaStallMonitor m = new VistaStallMonitor();
        m.start(3, 0L, 1000L, 10L);
        assertFalse(m.evaluate(3, 12_000L, true, false, 1000L, 10L));
        assertFalse(m.evaluate(3, 29_999L, true, false, 1000L, 10L));
        assertTrue(m.evaluate(3, 30_000L, true, false, 1000L, 10L));
    }

    @Test
    public void ignoresStaleGenerationPausedAndBackwardSeek() {
        VistaStallMonitor m = new VistaStallMonitor();
        m.start(5, 0L, 8000L, 50L);
        assertFalse(m.evaluate(4, 100_000L, false, true, 8000L, 50L));
        // Paused state resets progress baseline.
        assertFalse(m.evaluate(5, 20_000L, false, false, 8000L, 50L));
        assertFalse(m.evaluate(5, 31_999L, false, true, 8000L, 50L));
        // Backward seek resets progress baseline.
        assertFalse(m.evaluate(5, 35_000L, false, true, 2000L, 50L));
        assertFalse(m.evaluate(5, 46_999L, false, true, 2000L, 50L));
        m.stop();
        assertFalse(m.evaluate(5, 100_000L, false, true, 2000L, 50L));
    }

    @Test
    public void bufferingTransitionResetsPlayingStallBaseline() {
        VistaStallMonitor m = new VistaStallMonitor();
        m.start(7, 0L, 1000L, 10L);
        // 14s buffering (below 30s buffering threshold, above 12s playing threshold).
        assertFalse(m.evaluate(7, 14_000L, true, false, 1000L, 10L));
        // Transitioning to READY/playing must reset baseline rather than tripping immediately.
        assertFalse(m.evaluate(7, 14_100L, false, true, 1000L, 10L));
        assertFalse(m.evaluate(7, 26_099L, false, true, 1000L, 10L));
        assertTrue(m.evaluate(7, 26_100L, false, true, 1000L, 10L));
    }
}
