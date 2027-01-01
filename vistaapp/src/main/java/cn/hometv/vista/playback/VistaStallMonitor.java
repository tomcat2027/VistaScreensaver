package cn.hometv.vista.playback;

/**
 * Pure-Java post-first-frame playback stall monitor.
 *
 * <p>Detects prolonged buffering or playback without position/frame advancement after the first
 * frame renders, while resetting cleanly on seek, pause, resume, or generation change.
 */
final class VistaStallMonitor {
    static final long POLL_INTERVAL_MS = 2_000L;
    static final long PLAYING_STALL_THRESHOLD_MS = 12_000L;
    static final long BUFFERING_STALL_THRESHOLD_MS = 18_000L;

    private boolean active;
    private int generation;
    private long lastProgressMs;
    private long lastPositionMs;
    private long lastRenderedFrames;
    private long bufferingSinceMs = -1L;
    private boolean wasBuffering = false;

    void start(int generation, long nowMs, long positionMs, long renderedFrames) {
        this.active = true;
        this.generation = generation;
        this.lastProgressMs = nowMs;
        this.lastPositionMs = Math.max(0L, positionMs);
        this.lastRenderedFrames = Math.max(0L, renderedFrames);
        this.bufferingSinceMs = -1L;
        this.wasBuffering = false;
    }

    void stop() {
        this.active = false;
        this.bufferingSinceMs = -1L;
        this.wasBuffering = false;
    }

    boolean isActive() {
        return active;
    }

    boolean evaluate(
            int currentGeneration,
            long nowMs,
            boolean isBuffering,
            boolean isReadyAndPlaying,
            long positionMs,
            long renderedFrames) {
        if (!active || currentGeneration != generation) {
            return false;
        }
        long safePos = Math.max(0L, positionMs);
        long safeFrames = Math.max(0L, renderedFrames);
        if (safePos > lastPositionMs || safeFrames > lastRenderedFrames || safePos < lastPositionMs) {
            lastPositionMs = safePos;
            lastRenderedFrames = safeFrames;
            lastProgressMs = nowMs;
            bufferingSinceMs = -1L;
            wasBuffering = isBuffering;
            return false;
        }
        if (isBuffering) {
            wasBuffering = true;
            if (bufferingSinceMs < 0L) {
                bufferingSinceMs = nowMs;
            }
            return (nowMs - bufferingSinceMs) >= BUFFERING_STALL_THRESHOLD_MS;
        }
        if (isReadyAndPlaying) {
            bufferingSinceMs = -1L;
            if (wasBuffering) {
                wasBuffering = false;
                lastProgressMs = nowMs;
                return false;
            }
            return (nowMs - lastProgressMs) >= PLAYING_STALL_THRESHOLD_MS;
        }
        wasBuffering = false;
        lastProgressMs = nowMs;
        bufferingSinceMs = -1L;
        return false;
    }
}
