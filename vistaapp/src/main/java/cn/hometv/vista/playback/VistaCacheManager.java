package cn.hometv.vista.playback;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.datasource.cache.SimpleCache;

import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.data.QualityTier;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Per-owner handle onto the shared ref-counted Media3 {@link SimpleCache} coordinator.
 *
 * <p>Uses app-private storage ({@code getCacheDir()}, falling back to {@code getExternalFilesDir(null)})
 * so zero storage permissions are required. {@link SimpleCache} opens lazily off the main thread.
 */
@UnstableApi
public final class VistaCacheManager {
    private static final String CACHE_DIR_NAME = "vista_media";

    /** Raised when an offline clip cannot fit even in an otherwise empty cache. */
    public static final class CapacityExceededException extends IllegalStateException {
        CapacityExceededException() {
            super("cache_cap_too_small");
        }
    }

    /** Callbacks delivered on the main thread for offline clip downloads. */
    public interface Listener {
        void onProgress(VistaClip clip, QualityTier tier, long cachedBytes, long totalBytes);
        void onCompleted(VistaClip clip, QualityTier tier);
        void onFailed(VistaClip clip, QualityTier tier, Throwable error);
        void onCancelled(VistaClip clip, QualityTier tier);
    }

    /** Callback receiving cached tier sets resolved asynchronously on the cache worker. */
    public interface CachedMapCallback {
        void onResolved(Map<String, Set<QualityTier>> cachedByClipId);
    }

    /** Immutable snapshot combining cached tiers and lock-free used-byte count. */
    public static final class CacheSnapshot {
        public final Map<String, Set<QualityTier>> cachedByClipId;
        public final long usedBytes;

        public CacheSnapshot(Map<String, Set<QualityTier>> cachedByClipId, long usedBytes) {
            Map<String, Set<QualityTier>> copy = new HashMap<>();
            if (cachedByClipId != null) {
                for (Map.Entry<String, Set<QualityTier>> entry : cachedByClipId.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isEmpty()) {
                        copy.put(entry.getKey(), Collections.unmodifiableSet(EnumSet.copyOf(entry.getValue())));
                    }
                }
            }
            this.cachedByClipId = Collections.unmodifiableMap(copy);
            this.usedBytes = Math.max(0L, usedBytes);
        }
    }

    /** Callback receiving both cached tiers and space snapshot from one worker pass. */
    public interface CacheSnapshotCallback {
        void onResolved(CacheSnapshot snapshot);
    }

    /** Structured outcome for verified asynchronous cache clearing. */
    public static final class ClearResult {
        public final boolean succeeded;
        public final int removedKeys;
        public final int failedKeys;
        public final long remainingBytes;
        public final Throwable error;

        public ClearResult(boolean succeeded, int removedKeys, int failedKeys, long remainingBytes, Throwable error) {
            this.succeeded = succeeded;
            this.removedKeys = removedKeys;
            this.failedKeys = failedKeys;
            this.remainingBytes = Math.max(0L, remainingBytes);
            this.error = error;
        }
    }

    /** Callback receiving verified outcome of {@link #clear(ClearCallback)}. */
    public interface ClearCallback {
        void onCompleted(ClearResult result);
    }

    private final Object instanceLock = new Object();
    private final SharedVistaCache shared;
    private final Object ownerToken = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean released = new AtomicBoolean(false);
    private final VistaCacheCoalescer.LatestOnlyQuerySlot querySlot = new VistaCacheCoalescer.LatestOnlyQuerySlot();
    private final VistaCacheCoalescer.SnapshotCache snapshotCache = new VistaCacheCoalescer.SnapshotCache();

    VistaCacheManager(SharedVistaCache shared) {
        this.shared = shared;
    }

    public VistaCacheManager(Context context, long maxBytes) {
        Context appContext = Objects.requireNonNull(context, "context").getApplicationContext();
        long safeMaxBytes = maxBytes > 0L ? maxBytes : VistaSettings.DEFAULT_CACHE_CAP_BYTES;
        // Defer filesystem directory resolution and canonicalization to the cache worker thread.
        this.shared = SharedVistaCache.acquire(appContext, null, safeMaxBytes);
    }

    /** Returns true if the cache directory/index failed to initialize on the worker thread. */
    public boolean isCacheUnavailable() {
        return !released.get() && shared.isCacheUnavailable();
    }

    /** Returns true if any download task on the shared coordinator is still running or cancelling. */
    public boolean hasActiveDownloads() { return !released.get() && shared.hasActiveDownloads(); }

    /** Returns the configured maximum cache capacity in bytes of the active shared cache. */
    public long configuredMaxBytes() {
        return shared.maxBytes();
    }

    public void whenDownloadsDrained(Runnable callback) {
        if (callback == null) return;
        if (released.get()) { mainHandler.post(callback); return; }
        shared.whenDownloadsDrained(() -> { if (!released.get()) callback.run(); });
    }

    /** Returns the deterministic cache key for {@code (clip, tier)}. */
    public static String cacheKeyFor(VistaClip clip, QualityTier tier) {
        return Objects.requireNonNull(clip, "clip").id + ":" + Objects.requireNonNull(tier, "tier").name();
    }

    /** Returns an online cache-through {@link DataSource.Factory} with per-hop HTTPS validation. */
    public DataSource.Factory dataSourceFactory() {
        return dataSourceFactory(false);
    }

    /**
     * Returns a lazy cache-backed {@link DataSource.Factory}; {@link SimpleCache} is opened on
     * Media3's loader thread. Offline mode disables upstream networking completely.
     */
    public DataSource.Factory dataSourceFactory(boolean offlineOnly) {
        return () -> new LazyCacheDataSource(shared, () -> shared.createPlaybackDataSource(offlineOnly));
    }

    /**
     * Non-blocking check for whether {@code (clip, tier)} is completely cached.
     * Returns false if the cache has not been opened yet on a worker thread.
     */
    public boolean isCached(VistaClip clip, QualityTier tier) {
        if (released.get()) {
            return false;
        }
        return SharedVistaCache.isCachedIn(shared.cacheIfReady(), clip, tier);
    }

    /**
     * Non-blocking lookup of completely cached tiers for {@code clip}.
     * Returns an empty set if the cache has not been opened yet on a worker thread.
     */
    public Set<QualityTier> cachedTiersFor(VistaClip clip) {
        if (released.get()) {
            return Collections.emptySet();
        }
        return SharedVistaCache.cachedTiersIn(shared.cacheIfReady(), clip);
    }

    /**
     * Resolves completely cached quality tiers for {@code clips} on the shared cache worker
     * (coalescing superseded requests) and delivers on main thread.
     */
    public void queryCachedMapAsync(List<VistaClip> clips, CachedMapCallback callback) {
        if (callback == null) {
            return;
        }
        queryCacheSnapshotAsync(clips, snapshot -> callback.onResolved(snapshot.cachedByClipId));
    }

    /** Resolves cached tiers and used-byte count together in one worker pass (latest-only). */
    public void queryCacheSnapshotAsync(List<VistaClip> clips, CacheSnapshotCallback callback) {
        queryCacheSnapshotAsync(clips, callback, null);
    }

    /**
     * Latest-only snapshot query guaranteeing {@code onSuperseded} runs on the main thread when a
     * pending query is replaced so caller barriers (e.g. {@code CacheQueries}) never deadlock.
     */
    public void queryCacheSnapshotAsync(
            List<VistaClip> clips, CacheSnapshotCallback callback, Runnable onSuperseded) {
        if (callback == null) {
            if (onSuperseded != null) mainHandler.post(onSuperseded);
            return;
        }
        if (released.get()) {
            return;
        }
        List<VistaClip> snapshot = clips != null ? new ArrayList<>(clips) : Collections.emptyList();
        Runnable supersededMain = onSuperseded == null ? null : () -> {
            if (!released.get()) mainHandler.post(onSuperseded);
        };
        final CacheSnapshot[] holder = new CacheSnapshot[1];
        final Runnable[] runner = new Runnable[1];
        runner[0] = () -> submitCoalesced(snapshot, holder, callback, supersededMain);
        Runnable start = querySlot.submit(runner[0], supersededMain);
        if (start != null) {
            start.run();
        }
    }

    /** Uncoalesced mandatory query (for post-download reconciliation / post-clear refresh). */
    public boolean queryCacheSnapshotRequiredAsync(List<VistaClip> clips, CacheSnapshotCallback callback) {
        if (callback == null) {
            return false;
        }
        List<VistaClip> snapshot = clips != null ? new ArrayList<>(clips) : Collections.emptyList();
        CacheSnapshot[] holder = new CacheSnapshot[1];
        synchronized (instanceLock) {
            if (released.get()) {
                return false;
            }
            return shared.submitQuery(() -> holder[0] = scanSnapshotOnWorker(snapshot), () -> {
                CacheSnapshot res = holder[0] != null ? holder[0] : new CacheSnapshot(Collections.emptyMap(), usedBytes());
                mainHandler.post(() -> {
                    if (!released.get()) callback.onResolved(res);
                });
            });
        }
    }

    private void submitCoalesced(
            List<VistaClip> snapshot,
            CacheSnapshot[] holder,
            CacheSnapshotCallback callback,
            Runnable supersededMain) {
        synchronized (instanceLock) {
            if (released.get()) {
                querySlot.clearPending();
                querySlot.finishAndTakePending();
                return;
            }
            boolean queued = shared.submitQuery(() -> holder[0] = scanSnapshotOnWorker(snapshot), () -> {
                // Deliver callback strictly AFTER SharedVistaCache.release() drops worker refcount.
                CacheSnapshot res = holder[0] != null ? holder[0] : new CacheSnapshot(Collections.emptyMap(), usedBytes());
                mainHandler.post(() -> {
                    if (!released.get()) callback.onResolved(res);
                });
                Runnable next = querySlot.finishAndTakePending();
                if (next != null) {
                    next.run();
                }
            });
            if (!queued) {
                if (supersededMain != null) supersededMain.run();
                querySlot.clearPending();
                querySlot.finishAndTakePending();
            }
        }
    }

    private CacheSnapshot scanSnapshotOnWorker(List<VistaClip> snapshot) {
        if (released.get()) {
            return new CacheSnapshot(Collections.emptyMap(), 0L);
        }
        List<String> signature = new ArrayList<>(snapshot.size());
        for (VistaClip clip : snapshot) {
            if (clip != null) signature.add(clip.id);
        }
        Map<String, Set<QualityTier>> resolved = new HashMap<>();
        long used = shared.cachedUsedBytesSnapshot();
        try {
            SimpleCache ready = shared.awaitCache();
            long revBefore = shared.cacheRevision();
            Map<String, Set<QualityTier>> cached = snapshotCache.getIfCurrent(revBefore, signature);
            if (cached != null) {
                resolved.putAll(cached);
                used = shared.refreshUsedBytes(ready);
                if (shared.cacheRevision() == revBefore) {
                    return new CacheSnapshot(resolved, used);
                }
            }
            boolean consistent = false;
            long stableRev = revBefore;
            for (int attempt = 0; attempt < 5; attempt++) {
                revBefore = shared.cacheRevision();
                resolved.clear();
                for (VistaClip clip : snapshot) {
                    if (released.get()) return new CacheSnapshot(Collections.emptyMap(), used);
                    if (clip != null) {
                        Set<QualityTier> tiers = SharedVistaCache.cachedTiersIn(ready, clip);
                        if (!tiers.isEmpty()) resolved.put(clip.id, tiers);
                    }
                }
                used = shared.refreshUsedBytes(ready);
                if (shared.cacheRevision() == revBefore) {
                    consistent = true;
                    stableRev = revBefore;
                    break;
                }
            }
            if (consistent && !signature.isEmpty()) {
                snapshotCache.put(stableRev, signature, resolved, used);
                return new CacheSnapshot(resolved, used);
            }
            // Fall back to the last complete versioned snapshot for this key signature.
            Map<String, Set<QualityTier>> last = snapshotCache.getIfCurrent(snapshotCache.lastRevision(), signature);
            if (last != null) {
                return new CacheSnapshot(last, snapshotCache.lastUsedBytes());
            }
            return new CacheSnapshot(Collections.emptyMap(), shared.cachedUsedBytesSnapshot());
        } catch (RuntimeException ignored) {
            // Fail open to empty cache map so playback falls back gracefully.
        }
        return new CacheSnapshot(resolved, used);
    }

    /**
     * Lock-free read of the last worker-refreshed cached byte count. Never contends with
     * {@link SimpleCache} commits on the main thread.
     */
    public long usedBytes() {
        return released.get() ? 0L : shared.cachedUsedBytesSnapshot();
    }

    /**
     * Cancels active downloads across all managers sharing this cache and wipes all cached entries
     * on the shared worker thread.
     */
    public void clear() {
        clear((ClearCallback) null);
    }

    /**
     * Cancels active downloads across all managers sharing this cache, wipes all cached entries
     * on the shared worker thread, and posts {@code onComplete} on the main thread afterwards.
     */
    public void clear(Runnable onComplete) {
        clear(onComplete == null ? null : result -> onComplete.run());
    }

    /**
     * Cancels active downloads, removes snapshot entries on the worker thread, and reports a
     * verified {@link ClearResult} on the main thread.
     */
    public void clear(ClearCallback callback) {
        synchronized (instanceLock) {
            if (released.get()) {
                return;
            }
            ClearCallback wrapped = callback == null ? null : result -> {
                if (!released.get()) {
                    callback.onCompleted(result);
                }
            };
            shared.clearAll(wrapped);
        }
    }

    /** Enqueues a validated HTTPS offline download, attaching duplicate callers to pending work. */
    public void enqueueDownload(VistaClip clip, QualityTier tier, Listener listener) {
        enqueueDownload(ownerToken, clip, tier, Long.MAX_VALUE, listener);
    }

    /**
     * Enqueues a validated HTTPS download under a caller-supplied {@code owner} token with an
     * optional per-download byte ceiling (enforced inside the download progress callback).
     */
    void enqueueDownload(
            Object owner,
            VistaClip clip,
            QualityTier tier,
            long maxAllowedBytes,
            Listener listener) {
        if (clip == null || tier == null) {
            postOnMain(listener, () -> listener.onFailed(
                    clip, tier, new IllegalArgumentException("clip/tier is null")));
            return;
        }
        String url = clip.urlForTier(tier);
        if (!VistaCatalog.isAllowedUrl(url)) {
            postOnMain(listener, () -> listener.onFailed(
                    clip, tier, new IllegalArgumentException("disallowed URL")));
            return;
        }
        synchronized (instanceLock) {
            if (released.get()) {
                if (listener != null) {
                    mainHandler.post(() -> listener.onCancelled(clip, tier));
                }
                return;
            }
            shared.enqueueDownload(owner != null ? owner : ownerToken,
                    clip, tier, url, maxAllowedBytes, listener);
        }
    }

    /** Detaches and cancels downloads owned by this manager without stopping other owners. */
    public void cancelDownloads() {
        shared.cancelDownloadsForOwner(ownerToken);
    }

    /** Detaches and cancels downloads owned by a specific sub-owner token. */
    void cancelDownloadsForOwner(Object owner) {
        if (owner != null) {
            shared.cancelDownloadsForOwner(owner);
        }
    }

    /** Detaches this manager's downloads and releases its reference on the shared cache. */
    public void release() {
        synchronized (instanceLock) {
            if (!released.compareAndSet(false, true)) {
                return;
            }
            querySlot.clearPending();
            shared.cancelDownloadsForOwner(ownerToken);
            shared.release();
        }
    }

    private void postOnMain(Listener listener, Runnable action) {
        if (listener == null || released.get()) {
            return;
        }
        mainHandler.post(() -> {
            if (!released.get()) {
                action.run();
            }
        });
    }

    static File candidateCacheDirectory(Context appContext) {
        File base = appContext.getCacheDir();
        if (base == null) {
            base = appContext.getExternalFilesDir(null);
        }
        return base != null ? new File(base, CACHE_DIR_NAME) : null;
    }

    interface PlaybackSourceFactory {
        DataSource create() throws IOException;
    }

    static final class LazyCacheDataSource implements DataSource {
        private final SharedVistaCache shared;
        private final PlaybackSourceFactory factory;
        private final AtomicBoolean retained = new AtomicBoolean();
        private final List<TransferListener> transferListeners = new ArrayList<>();
        private DataSource delegate;

        LazyCacheDataSource(SharedVistaCache shared, PlaybackSourceFactory factory) {
            this.shared = shared;
            this.factory = factory;
        }

        @Override
        public void addTransferListener(TransferListener transferListener) {
            if (transferListener == null) {
                return;
            }
            if (delegate != null) {
                delegate.addTransferListener(transferListener);
            } else {
                transferListeners.add(transferListener);
            }
        }

        @Override
        public synchronized long open(DataSpec dataSpec) throws IOException {
            if (retained.get()) {
                throw new IOException("Vista cache source already open");
            }
            if (!shared.tryRetain()) {
                throw new IOException("Vista cache closed");
            }
            retained.set(true);
            try {
                delegate = factory.create();
                for (TransferListener listener : transferListeners) {
                    delegate.addTransferListener(listener);
                }
                return delegate.open(dataSpec);
            } catch (IOException | RuntimeException | Error failure) {
                try {
                    close();
                } catch (IOException | RuntimeException closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
                throw failure;
            }
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            return delegate.read(buffer, offset, length);
        }

        @Override
        public Uri getUri() {
            return delegate != null ? delegate.getUri() : null;
        }

        @Override
        public Map<String, List<String>> getResponseHeaders() {
            return delegate != null ? delegate.getResponseHeaders() : Collections.emptyMap();
        }

        @Override
        public synchronized void close() throws IOException {
            if (!retained.getAndSet(false)) {
                return;
            }
            try {
                if (delegate != null) {
                    delegate.close();
                }
            } finally {
                delegate = null;
                shared.release();
            }
        }
    }
}
