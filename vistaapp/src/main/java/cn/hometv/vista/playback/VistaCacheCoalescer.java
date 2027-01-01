package cn.hometv.vista.playback;

import cn.hometv.vista.data.QualityTier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java coalescing helpers for cache-map queries and rapid offline navigation.
 *
 * <p>Keeps at most one active query and one replaceable pending query so rapid D-pad repeats
 * never build an unbounded queue of full-catalog cache scans.
 */
final class VistaCacheCoalescer {
    private VistaCacheCoalescer() {
    }

    /**
     * Single-active, latest-pending query slot with guaranteed terminal accounting for any
     * superseded pending task. Thread-safe and lock-free of Android UI types.
     */
    static final class LatestOnlyQuerySlot {
        private final Object lock = new Object();
        private boolean running;
        private Runnable pending;
        private Runnable pendingOnSuperseded;

        Runnable submit(Runnable task) {
            return submit(task, null);
        }

        /**
         * Returns {@code task} if caller should execute immediately, or {@code null} if {@code task}
         * replaced the pending slot (invoking the previous task's {@code onSuperseded} outside the
         * lock so caller barriers never stall).
         */
        Runnable submit(Runnable task, Runnable onSuperseded) {
            if (task == null) {
                return null;
            }
            Runnable evicted = null;
            synchronized (lock) {
                if (!running) {
                    running = true;
                    return task;
                }
                evicted = pendingOnSuperseded;
                pending = task;
                pendingOnSuperseded = onSuperseded;
            }
            if (evicted != null) {
                evicted.run();
            }
            return null;
        }

        /** Returns the latest pending task after the active task finishes, or null when idle. */
        Runnable finishAndTakePending() {
            synchronized (lock) {
                Runnable next = pending;
                pending = null;
                pendingOnSuperseded = null;
                if (next == null) {
                    running = false;
                }
                return next;
            }
        }

        void clearPending() {
            Runnable evicted;
            synchronized (lock) {
                evicted = pendingOnSuperseded;
                pending = null;
                pendingOnSuperseded = null;
            }
            if (evicted != null) {
                evicted.run();
            }
        }

        boolean isRunning() {
            synchronized (lock) {
                return running;
            }
        }
    }

    /** Accumulates rapid offline skip requests while a single cache snapshot resolves. */
    static final class PendingOfflineSkip {
        private boolean pending;
        private int accumulatedDelta;

        void accumulate(int delta) {
            if (!pending) {
                pending = true;
                accumulatedDelta = delta;
            } else {
                accumulatedDelta += delta;
            }
        }

        boolean hasPending() {
            return pending;
        }

        int consumeDelta() {
            int delta = accumulatedDelta;
            pending = false;
            accumulatedDelta = 0;
            return delta;
        }

        void reset() {
            pending = false;
            accumulatedDelta = 0;
        }
    }

    /** Revision- and key-signature-guarded immutable cache-map + used-byte snapshot. */
    static final class SnapshotCache {
        private final Object lock = new Object();
        private long revision = -1L;
        private long usedBytes = 0L;
        private List<String> signature = Collections.emptyList();
        private Map<String, Set<QualityTier>> snapshot = Collections.emptyMap();

        Map<String, Set<QualityTier>> getIfCurrent(long currentRevision) {
            synchronized (lock) {
                return (revision == currentRevision) ? snapshot : null;
            }
        }

        Map<String, Set<QualityTier>> getIfCurrent(long currentRevision, List<String> keySignature) {
            synchronized (lock) {
                return (revision == currentRevision && signature.equals(keySignature)) ? snapshot : null;
            }
        }

        long lastUsedBytes() {
            synchronized (lock) {
                return usedBytes;
            }
        }

        void put(long newRevision, Map<String, Set<QualityTier>> tiersByClipId) {
            put(newRevision, Collections.emptyList(), tiersByClipId, 0L);
        }

        void put(long newRevision, List<String> keySignature, Map<String, Set<QualityTier>> tiersByClipId) {
            put(newRevision, keySignature, tiersByClipId, 0L);
        }

        void put(long newRevision, List<String> keySignature,
                Map<String, Set<QualityTier>> tiersByClipId, long newUsedBytes) {
            Map<String, Set<QualityTier>> copy = new HashMap<>();
            if (tiersByClipId != null) {
                for (Map.Entry<String, Set<QualityTier>> entry : tiersByClipId.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isEmpty()) {
                        copy.put(entry.getKey(), Collections.unmodifiableSet(EnumSet.copyOf(entry.getValue())));
                    }
                }
            }
            List<String> sigCopy = keySignature != null
                    ? Collections.unmodifiableList(new ArrayList<>(keySignature))
                    : Collections.emptyList();
            Map<String, Set<QualityTier>> immutable = Collections.unmodifiableMap(copy);
            synchronized (lock) {
                if (newRevision >= revision) {
                    revision = newRevision;
                    usedBytes = Math.max(0L, newUsedBytes);
                    signature = sigCopy;
                    snapshot = immutable;
                }
            }
        }

        long lastRevision() {
            synchronized (lock) {
                return revision;
            }
        }

        void clear() {
            synchronized (lock) {
                revision = -1L;
                usedBytes = 0L;
                signature = Collections.emptyList();
                snapshot = Collections.emptyMap();
            }
        }
    }
}
