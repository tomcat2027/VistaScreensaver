package cn.hometv.vista.playback;

import android.view.Display;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class VistaPlaybackProfileTest {
    private static final long GIB = 1024L * 1024L * 1024L;

    @Test
    public void forcesSinglePlayerOnLowRamDevices() {
        assertEquals(10_000L, VistaPlaybackProfile.FIRST_FRAME_TIMEOUT_MS);

        long belowThreshold = VistaPlaybackProfile.MIN_DUAL_PREBUFFER_RAM_BYTES - 1L;
        long atThreshold = VistaPlaybackProfile.MIN_DUAL_PREBUFFER_RAM_BYTES;

        // Low RAM (< 3.5 GiB) always forces single player even when user opted in.
        assertFalse(VistaPlaybackProfile.allowDualPrebuffer(0L, true, false));
        assertFalse(VistaPlaybackProfile.allowDualPrebuffer(-1L, true, false));
        assertFalse(VistaPlaybackProfile.allowDualPrebuffer(2L * GIB, true, false));
        assertFalse(VistaPlaybackProfile.allowDualPrebuffer(3L * GIB, true, false));
        assertFalse(VistaPlaybackProfile.allowDualPrebuffer(belowThreshold, true, false));

        // High RAM (>= 3.5 GiB) requires explicit opt-in and zero codec failure latch.
        assertFalse(VistaPlaybackProfile.allowDualPrebuffer(4L * GIB, false, false));
        assertTrue(VistaPlaybackProfile.allowDualPrebuffer(atThreshold, true, false));
        assertTrue(VistaPlaybackProfile.allowDualPrebuffer(4L * GIB, true, false));

        // Codec failure permanently latches back to single player for the session.
        assertFalse(VistaPlaybackProfile.allowDualPrebuffer(atThreshold, true, true));
        assertFalse(VistaPlaybackProfile.allowDualPrebuffer(8L * GIB, true, true));
    }

    @Test
    public void detectsHdrAndDolbyVisionFromSupportedTypes() {
        assertFalse(VistaPlaybackProfile.supportsHdr(null));
        assertFalse(VistaPlaybackProfile.supportsHdr(new int[0]));
        assertFalse(VistaPlaybackProfile.supportsDolbyVision(null));

        int[] hdr10Only = new int[] {Display.HdrCapabilities.HDR_TYPE_HDR10};
        assertTrue(VistaPlaybackProfile.supportsHdr(hdr10Only));
        assertFalse(VistaPlaybackProfile.supportsDolbyVision(hdr10Only));

        int[] hlgOnly = new int[] {Display.HdrCapabilities.HDR_TYPE_HLG};
        assertTrue(VistaPlaybackProfile.supportsHdr(hlgOnly));
        assertFalse(VistaPlaybackProfile.supportsDolbyVision(hlgOnly));

        int[] dv = new int[] {Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION};
        assertTrue(VistaPlaybackProfile.supportsHdr(dv));
        assertTrue(VistaPlaybackProfile.supportsDolbyVision(dv));
    }

    @Test
    public void identifiesLegacySoftwareHevcDecoders() {
        assertTrue(VistaPlaybackProfile.isLegacySoftwareDecoderName("OMX.google.hevc.decoder"));
        assertTrue(VistaPlaybackProfile.isLegacySoftwareDecoderName("c2.android.hevc.decoder"));
        assertTrue(VistaPlaybackProfile.isLegacySoftwareDecoderName("C2.ANDROID.HEVC.DECODER"));
        assertFalse(VistaPlaybackProfile.isLegacySoftwareDecoderName("OMX.qcom.video.decoder.hevc"));
        assertFalse(VistaPlaybackProfile.isLegacySoftwareDecoderName("c2.mtk.hevc.decoder"));
        assertFalse(VistaPlaybackProfile.isLegacySoftwareDecoderName(null));
    }
}
