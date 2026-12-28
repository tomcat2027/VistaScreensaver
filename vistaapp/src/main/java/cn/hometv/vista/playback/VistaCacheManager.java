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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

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

    private final Object instanceLock = new Object();
    private final SharedVistaCache shared;
    private final Object ownerToken = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean released = new AtomicBoolean(false);

    VistaCacheManager(SharedVistaCache shared) {
        this.shared = shared;
    }

    public VistaCacheManager(Context context, long maxBytes) {
        Context appContext = Objects.requireNonNull(context, "context").getApplicationContext();
        long safeMaxBytes = maxBytes > 0L ? maxBytes : VistaSettings.DEFAULT_CACHE_CAP_BYTES;
        File dir = resolveCacheDirectory(appContext);
        this.shared = SharedVistaCache.acquire(appContext, dir, safeMaxBytes);
    }

    /** Returns the configured maximum cache capacity in bytes of the active shared cache. */
    public long configuredMaxBytes() {
        return shared.maxBytes();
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
     * (initializing {@link SimpleCache} off the main thread if needed) and delivers on main thread.
     */
    public void queryCachedMapAsync(List<VistaClip> clips, CachedMapCallback callback) {
        if (callback == null) {
            return;
        }
        List<VistaClip> snapshot = clips != null ? new ArrayList<>(clips) : Collections.emptyList();
        synchronized (instanceLock) {
            if (released.get()) {
                return;
            }
            Map<String, Set<QualityTier>> resolved = new HashMap<>();
            shared.submitQuery(() -> {
                if (released.get()) {
                    return;
                }
                try {
                    SimpleCache ready = shared.awaitCache();
                    for (VistaClip clip : snapshot) {
                        if (released.get()) {
                            return;
                        }
                        if (clip != null) {
                            Set<QualityTier> tiers = SharedVistaCache.cachedTiersIn(ready, clip);
                            if (!tiers.isEmpty()) {
                                resolved.put(clip.id, tiers);
                            }
                        }
                    }
                } catch (RuntimeException ignored) {
                    // Fail open to empty cache map so playback falls back gracefully.
                }
            }, () -> {
                if (!released.get()) {
                    callback.onResolved(resolved);
                }
            });
        }
    }

    /**
     * Non-blocking read of total cached bytes. Returns 0 before the cache initializes off-main.
     */
    public long usedBytes() {
        if (released.get()) {
            return 0L;
        }
        SimpleCache ready = shared.cacheIfReady();
        if (ready == null) {
            return 0L;
        }
        try {
            return Math.max(0L, ready.getCacheSpace());
        } catch (RuntimeException ignored) {
            return 0L;
        }
    }

    /**
     * Cancels active downloads across all managers sharing this cache and wipes all cached entries
     * on the shared worker thread.
     */
    public void clear() {
        clear(null);
    }

    /**
     * Cancels active downloads across all managers sharing this cache, wipes all cached entries
     * on the shared worker thread, and posts {@code onComplete} on the main thread afterwards.
     */
    public void clear(Runnable onComplete) {
        synchronized (instanceLock) {
            if (released.get()) {
                return;
            }
            Runnable wrapped = onComplete == null ? null : () -> {
                if (!released.get()) {
                    onComplete.run();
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

    private static File resolveCacheDirectory(Context appContext) {
        File base = appContext.getCacheDir();
        if (base == null) {
            base = appContext.getExternalFilesDir(null);
        }
        if (base == null) {
            throw new IllegalStateException("No app-private cache directory available");
        }
        File dir = new File(base, CACHE_DIR_NAME);
        if (!dir.exists() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IllegalStateException("Unable to create cache directory: " + dir);
        }
        return dir;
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
