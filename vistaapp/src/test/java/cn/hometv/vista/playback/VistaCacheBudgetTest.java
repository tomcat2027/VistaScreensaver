package cn.hometv.vista.playback;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class VistaCacheBudgetTest {
    private static final long MIB = 1024L * 1024L;

    @Test
    public void speculativeWarmupStopsWhenConcurrentPlaybackConsumesHeadroom() {
        long maxCache = 512L * MIB;
        long reserve = VistaCacheBudget.speculativeReserveBytes(2L * MIB);
        assertEquals(4L * MIB, reserve);
        assertTrue(VistaCacheBudget.isSpeculative(112L * MIB, maxCache));
        assertFalse(VistaCacheBudget.isSpeculative(Long.MAX_VALUE, maxCache));
        assertFalse(VistaCacheBudget.isSpeculative(maxCache, maxCache));

        // 400 / 512 MiB used -> 100 MiB warmup fits with 8 MiB spare above 4 MiB reserve.
        assertTrue(VistaCacheBudget.hasSpeculativeHeadroom(400L * MIB, maxCache, 100L * MIB, 0L, reserve));

        // Foreground playback adds 60 MiB -> 460 MiB used -> remaining 100 MiB would exceed cap.
        assertFalse(VistaCacheBudget.hasSpeculativeHeadroom(460L * MIB, maxCache, 100L * MIB, 0L, reserve));
        assertFalse(VistaCacheBudget.hasSpeculativeHeadroom(460L * MIB, maxCache, 100L * MIB, 40L * MIB, reserve));
    }

    @Test
    public void unknownTotalStillRespectsReserveAndManualDownloadBypassesReserve() {
        long maxCache = 512L * MIB;
        long reserve = 4L * MIB;
        assertTrue(VistaCacheBudget.hasSpeculativeHeadroom(507L * MIB, maxCache, -1L, 0L, reserve));
        assertFalse(VistaCacheBudget.hasSpeculativeHeadroom(508L * MIB, maxCache, -1L, 0L, reserve));
        assertTrue(VistaCacheBudget.withinPerClipLimit(512L * MIB, 508L * MIB, maxCache));
        assertFalse(VistaCacheBudget.withinPerClipLimit(513L * MIB, 10L * MIB, maxCache));
        assertEquals(Long.MAX_VALUE, VistaCacheBudget.speculativeReserveBytes(Long.MAX_VALUE));
        assertFalse(VistaCacheBudget.hasSpeculativeHeadroom(Long.MAX_VALUE - 1L, Long.MAX_VALUE, 10L, 0L, 4L * MIB));
        assertFalse(VistaCacheBudget.hasSpeculativeHeadroom(0L, 512L * MIB, Long.MAX_VALUE, 0L, 4L * MIB));
    }
}
