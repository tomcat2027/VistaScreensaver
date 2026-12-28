package cn.hometv.vista.playback;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.QualityTier;

import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure-Java concurrency primitives for ref-counted cache tasks and multi-owner download listeners.
 */
@UnstableApi
final class CacheTaskSupport {
    /** Dispatches listener callbacks onto the appropriate thread (main thread in production). */
    interface Dispatcher {
        void post(Runnable action);
    }

    private CacheTaskSupport() {
    }

    /**
     * Distinguishes real cancellation from I/O timeouts such as {@code SocketTimeoutException}
     * (which extends {@link InterruptedIOException}).
     */
    static boolean isCancellationException(
            InterruptedIOException ex, boolean taskCancelled, boolean threadInterrupted) {
        return ex != null && (taskCancelled || threadInterrupted);
    }

    /** Tracks active references to a shared resource and rejects retains once closed. */
    static final class RefCount {
        private int count = 1;
        private boolean closed = false;

        boolean tryRetain() {
            if (closed || count <= 0) {
                return false;
            }
            count++;
            return true;
        }

        /** Decrements the count and returns true exactly once when the resource transitions to closed. */
        boolean releaseAndCheckClosed() {
            if (closed) {
                return false;
            }
            count--;
            if (count <= 0) {
                closed = true;
                return true;
            }
            return false;
        }

        boolean isClosed() {
            return closed;
        }
    }

    /** Identity-checked registry table preventing stale entries from removing newer replacements. */
    static final class RefTable<K, V> {
        private final Map<K, V> map = new HashMap<>();

        V get(K key) {
            return map.get(key);
        }

        void put(K key, V value) {
            map.put(key, value);
        }

        boolean removeIfSame(K key, V expected) {
            if (map.get(key) == expected) {
                map.remove(key);
                return true;
            }
            return false;
        }
    }

    /**
     * Wraps a worker task holding a retained cache reference so the reference is released
     * exactly once whether the task runs normally, throws, is rejected, or is dropped on shutdown.
     */
    static final class RetainedTask implements Runnable {
        private final Runnable work;
        private final Runnable onDropped;
        private final Runnable releaseRef;
        private final AtomicBoolean refReleased = new AtomicBoolean(false);

        RetainedTask(Runnable work, Runnable onDropped, Runnable releaseRef) {
            this.work = work;
            this.onDropped = onDropped;
            this.releaseRef = releaseRef;
        }

        @Override
        public void run() {
            try {
                work.run();
            } finally {
                releaseRefOnce();
            }
        }

        void cancelAndReleaseIfDropped() {
            if (refReleased.compareAndSet(false, true)) {
                try {
                    if (onDropped != null) {
                        onDropped.run();
                    }
                } finally {
                    if (releaseRef != null) {
                        releaseRef.run();
                    }
                }
            }
        }

        void releaseRefOnce() {
            if (refReleased.compareAndSet(false, true) && releaseRef != null) {
                releaseRef.run();
            }
        }
    }

    /**
     * Tracks owners and listeners attached to a single deduplicated download task.
     * Guarantees no progress after cancellation and at most one terminal callback per listener.
     */
    static final class DownloadSubscriptions {
        private final VistaClip clip;
        private final QualityTier tier;
        private final Dispatcher dispatcher;
        private final Set<Object> owners = new HashSet<>();
        private final List<Subscription> subscriptions = new ArrayList<>();
        private boolean terminated = false;

        DownloadSubscriptions(VistaClip clip, QualityTier tier, Dispatcher dispatcher) {
            this.clip = clip;
            this.tier = tier;
            this.dispatcher = dispatcher;
        }

        synchronized boolean attach(Object owner, VistaCacheManager.Listener listener) {
            if (terminated || owner == null) {
                return false;
            }
            owners.add(owner);
            if (listener != null) {
                subscriptions.add(new Subscription(owner, listener));
            }
            return true;
        }

        /**
         * Detaches {@code owner} and posts {@code onCancelled} once to its listeners.
         * Returns true when no owners remain and the underlying download should be cancelled.
         */
        boolean detachOwner(Object owner) {
            List<Subscription> detached = new ArrayList<>();
            boolean shouldCancel;
            synchronized (this) {
                if (terminated) {
                    return false;
                }
                owners.remove(owner);
                Iterator<Subscription> it = subscriptions.iterator();
                while (it.hasNext()) {
                    Subscription sub = it.next();
                    if (sub.owner == owner) {
                        it.remove();
                        detached.add(sub);
                    }
                }
                shouldCancel = owners.isEmpty();
                if (shouldCancel) {
                    terminated = true;
                }
            }
            postCancelled(detached);
            return shouldCancel;
        }

        /** Cancels all attached owners and delivers {@code onCancelled} once to every listener. */
        void cancelAll() {
            List<Subscription> detached = drainAll();
            postCancelled(detached);
        }

        void dispatchProgress(long cachedBytes, long totalBytes) {
            List<Subscription> snapshot;
            synchronized (this) {
                if (terminated || subscriptions.isEmpty()) {
                    return;
                }
                snapshot = new ArrayList<>(subscriptions);
            }
            for (Subscription sub : snapshot) {
                if (!sub.active.get()) {
                    continue;
                }
                dispatcher.post(() -> {
                    if (sub.active.get()) {
                        sub.listener.onProgress(clip, tier, cachedBytes, totalBytes);
                    }
                });
            }
        }

        void dispatchCompleted() {
            List<Subscription> targets = drainAll();
            for (Subscription sub : targets) {
                if (sub.markTerminal()) {
                    dispatcher.post(() -> sub.listener.onCompleted(clip, tier));
                }
            }
        }

        void dispatchFailed(Throwable error) {
            List<Subscription> targets = drainAll();
            for (Subscription sub : targets) {
                if (sub.markTerminal()) {
                    dispatcher.post(() -> sub.listener.onFailed(clip, tier, error));
                }
            }
        }

        private synchronized List<Subscription> drainAll() {
            if (terminated) {
                return new ArrayList<>(0);
            }
            terminated = true;
            owners.clear();
            List<Subscription> detached = new ArrayList<>(subscriptions);
            subscriptions.clear();
            return detached;
        }

        private void postCancelled(List<Subscription> detached) {
            for (Subscription sub : detached) {
                if (sub.markTerminal()) {
                    dispatcher.post(() -> sub.listener.onCancelled(clip, tier));
                }
            }
        }

        private static final class Subscription {
            final Object owner;
            final VistaCacheManager.Listener listener;
            final AtomicBoolean active = new AtomicBoolean(true);
            final AtomicBoolean terminalSent = new AtomicBoolean(false);

            Subscription(Object owner, VistaCacheManager.Listener listener) {
                this.owner = owner;
                this.listener = listener;
            }

            boolean markTerminal() {
                active.set(false);
                return terminalSent.compareAndSet(false, true);
            }
        }
    }
}
