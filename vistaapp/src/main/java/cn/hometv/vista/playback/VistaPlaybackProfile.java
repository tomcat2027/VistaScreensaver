package cn.hometv.vista.playback;

import android.app.ActivityManager;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;

import java.util.Locale;

/**
 * Hardware playback profile limits, timeouts, and capability probes for Vista playback.
 *
 * <p>Dual-player prebuffering stays disabled by default and is only permitted on devices with
 * at least 3.5 GiB RAM, explicit user opt-in, and no observed codec initialization/decoding error.
 */
public final class VistaPlaybackProfile {
    /** Maximum time to wait for the first rendered video frame before falling back. */
    public static final long FIRST_FRAME_TIMEOUT_MS = 10_000L;

    /** HTTP connect timeout for upstream Apple Vista HTTPS requests. */
    public static final long HTTP_CONNECT_TIMEOUT_MS = 10_000L;

    /** HTTP read timeout for upstream Apple Vista HTTPS requests. */
    public static final long HTTP_READ_TIMEOUT_MS = 10_000L;

    /** Minimum device RAM (3.5 GiB) required before dual-player prebuffering may be allowed. */
    public static final long MIN_DUAL_PREBUFFER_RAM_BYTES = (7L * 1024L * 1024L * 1024L) / 2L;

    private VistaPlaybackProfile() {
    }

    /** Immutable summary of display HDR and HEVC 10-bit decode capabilities. */
    public static final class DisplayCapabilities {
        public final boolean supportsHdr;
        public final boolean supportsDolbyVision;
        public final boolean supportsHevc10Bit;

        public DisplayCapabilities(boolean supportsHdr, boolean supportsDolbyVision) {
            this(supportsHdr, supportsDolbyVision, true);
        }

        public DisplayCapabilities(
                boolean supportsHdr, boolean supportsDolbyVision, boolean supportsHevc10Bit) {
            this.supportsHdr = supportsHdr;
            this.supportsDolbyVision = supportsDolbyVision;
            this.supportsHevc10Bit = supportsHevc10Bit;
        }
    }

    /**
     * Returns true only when total RAM is at least 3.5 GiB, the user explicitly opted in,
     * and no decoder failure has latched the session back to single-player mode.
     */
    public static boolean allowDualPrebuffer(
            long totalRamBytes, boolean userOptIn, boolean codecFailureObserved) {
        return userOptIn
                && !codecFailureObserved
                && totalRamBytes >= MIN_DUAL_PREBUFFER_RAM_BYTES;
    }

    /** Reads total device RAM in bytes via {@link ActivityManager}, returning 0 if unavailable. */
    public static long readTotalRamBytes(Context context) {
        if (context == null) {
            return 0L;
        }
        try {
            ActivityManager manager =
                    (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) {
                return 0L;
            }
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            return Math.max(0L, info.totalMem);
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }

    /** Resolves the most accurate {@link Display} for a view, even before window attachment. */
    @SuppressWarnings("deprecation")
    public static Display resolveDisplay(Context context, SurfaceView surfaceView) {
        if (surfaceView != null) {
            Display attached = surfaceView.getDisplay();
            if (attached != null) {
                return attached;
            }
        }
        if (context == null) {
            return null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Display ctxDisplay = context.getDisplay();
                if (ctxDisplay != null) {
                    return ctxDisplay;
                }
            } catch (UnsupportedOperationException ignored) {
                // Non-visual context; try the default display below.
            }
        }
        try {
            DisplayManager manager = context.getSystemService(DisplayManager.class);
            Display display = manager != null ? manager.getDisplay(Display.DEFAULT_DISPLAY) : null;
            if (display != null) {
                return display;
            }
        } catch (RuntimeException ignored) {
            // Some TV firmware only exposes the display via WindowManager.
        }
        try {
            WindowManager wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
            return wm != null ? wm.getDefaultDisplay() : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * Applies an optional API 30+ seamless frame-rate hint to a {@link SurfaceView}'s surface.
     * Pass {@code frameRate <= 0f} to reset back to system default. Returns true when applied.
     */
    public static boolean applySurfaceFrameRate(SurfaceView surfaceView, float frameRate) {
        if (surfaceView == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return false;
        }
        SurfaceHolder holder = surfaceView.getHolder();
        Surface surface = holder != null ? holder.getSurface() : null;
        if (surface == null || !surface.isValid()) {
            return false;
        }
        int compatibility = frameRate > 0f
                ? Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                : Surface.FRAME_RATE_COMPATIBILITY_DEFAULT;
        float targetRate = Math.max(0f, frameRate);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surface.setFrameRate(
                        targetRate, compatibility, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
            } else {
                surface.setFrameRate(targetRate, compatibility);
            }
            return targetRate > 0f;
        } catch (IllegalArgumentException | IllegalStateException ignored) {
            // OEM TV ROMs may reject seamless rate switches on certain surfaces.
            return false;
        }
    }

    /** Probes HDR, Dolby Vision, and HEVC Main10 decode support, failing closed safely. */
    public static DisplayCapabilities detectDisplayCapabilities(Display display) {
        boolean hevc10Bit = detectHevc10BitSupport();
        if (display == null) {
            return new DisplayCapabilities(false, false, hevc10Bit);
        }
        try {
            Display.HdrCapabilities capabilities = display.getHdrCapabilities();
            if (capabilities == null) {
                return new DisplayCapabilities(false, false, hevc10Bit);
            }
            int[] types = capabilities.getSupportedHdrTypes();
            return new DisplayCapabilities(
                    supportsHdr(types), supportsDolbyVision(types), hevc10Bit);
        } catch (RuntimeException ignored) {
            return new DisplayCapabilities(false, false, hevc10Bit);
        }
    }

    /** Returns true if a non-encoder HEVC decoder advertises Main10 (10-bit) profile support. */
    public static boolean detectHevc10BitSupport() {
        try {
            MediaCodecInfo[] infos = new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
            for (MediaCodecInfo info : infos) {
                if (info.isEncoder() || isSoftwareDecoder(info)) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if (!MediaFormat.MIMETYPE_VIDEO_HEVC.equalsIgnoreCase(type)) {
                        continue;
                    }
                    MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(type);
                    if (caps == null || caps.profileLevels == null) {
                        continue;
                    }
                    for (MediaCodecInfo.CodecProfileLevel pl : caps.profileLevels) {
                        if (isHevc10BitProfile(pl.profile)) {
                            return true;
                        }
                    }
                }
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        return false;
    }

    private static boolean isSoftwareDecoder(MediaCodecInfo info) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return !info.isHardwareAccelerated();
        }
        return isLegacySoftwareDecoderName(info.getName());
    }

    static boolean isLegacySoftwareDecoderName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.startsWith("c2.android.") || lower.startsWith("omx.google.");
    }

    private static boolean isHevc10BitProfile(int profile) {
        if (profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                || profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10) {
            return true;
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus;
    }

    /** Returns true if any reported display HDR type indicates HDR10, HDR10+, HLG, or DV. */
    public static boolean supportsHdr(int[] supportedHdrTypes) {
        if (supportedHdrTypes == null || supportedHdrTypes.length == 0) {
            return false;
        }
        for (int type : supportedHdrTypes) {
            if (type == Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION
                    || type == Display.HdrCapabilities.HDR_TYPE_HDR10
                    || type == Display.HdrCapabilities.HDR_TYPE_HLG) {
                return true;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && type == Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS) {
                return true;
            }
        }
        return false;
    }

    /** Returns true if {@link Display.HdrCapabilities#HDR_TYPE_DOLBY_VISION} is supported. */
    public static boolean supportsDolbyVision(int[] supportedHdrTypes) {
        if (supportedHdrTypes == null || supportedHdrTypes.length == 0) {
            return false;
        }
        for (int type : supportedHdrTypes) {
            if (type == Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION) {
                return true;
            }
        }
        return false;
    }
}
