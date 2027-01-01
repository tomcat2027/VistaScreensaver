package cn.hometv.vista.playback;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.cache.Cache;
import androidx.media3.datasource.cache.CacheDataSink;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheWriter;
import androidx.media3.datasource.cache.ContentMetadata;
import androidx.media3.datasource.cache.SimpleCache;

import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.playback.CacheTaskSupport.DownloadSubscriptions;
import cn.hometv.vista.playback.CacheTaskSupport.RefCount;
import cn.hometv.vista.playback.CacheTaskSupport.RefTable;
import cn.hometv.vista.playback.CacheTaskSupport.RetainedTask;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Process-wide ref-counted {@link SimpleCache} coordinator shared across overlapping managers.
 *
 * <p>Lock order is strictly acyclic: {@code taskLock -> task}, and {@code SHARED_LOCK -> cacheLock}.
 * {@link SimpleCache} is initialized and released lazily off the main thread on the managed worker
 * or Media3's loader thread, and every retained worker task releases its reference exactly once.
 */
@UnstableApi
final class SharedVistaCache {
    private static final long CACHE_FRAGMENT_BYTES = 2L * 1024L * 1024L;
    private static final long PROGRESS_THROTTLE_MS = 250L;

    private static final Object SHARED_LOCK = new Object();
    private static final RefTable<String, SharedVistaCache> SHARED_CACHES = new RefTable<>();
    private static final RefTable<String, CountDownLatch> PENDING_CLOSES = new RefTable<>();

    private final String key;
    private final Context appContext;
    private final File cacheDir;
    private final long maxBytes;
    private final CountDownLatch priorCloseLatch;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final DataSource.Factory upstreamFactory = VistaHttpDataSource::new;
    private final ExecutorService executor;
    private final ExecutorService queryExecutor;

    private final Object cacheLock = new Object();
    private SimpleCache cache;
    private StandaloneDatabaseProvider dbProvider;
    private boolean closed = false;
    private volatile boolean cacheUnavailable = false;
    private final Object spaceLock = new Object();
    private volatile long cachedUsedBytes = 0L;
    private final AtomicLong cacheRevision = new AtomicLong(0L);
    private final AtomicInteger inFlightDownloads = new AtomicInteger(0);
    private final List<Runnable> drainListeners = new ArrayList<>();

    private final Object taskLock = new Object();
    private final Set<DownloadTask> activeTasks = new HashSet<>();
    private final Map<String, DownloadTask> pendingTasks = new HashMap<>();

    private final RefCount refCount = new RefCount();

    private SharedVistaCache(
            String key,
            Context appContext,
            File cacheDir,
            long maxBytes,
            CountDownLatch priorCloseLatch) {
        this.key = key;
        this.appContext = appContext;
        this.cacheDir = cacheDir;
        this.maxBytes = maxBytes;
        this.priorCloseLatch = priorCloseLatch;
        this.executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "vista-cache-io");
            thread.setDaemon(true);
            return thread;
        });
        this.queryExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "vista-cache-query");
            thread.setDaemon(true);
            return thread;
        });
    }

    static SharedVistaCache acquire(Context appContext, File dir, long maxBytes) {
        String key;
        if (dir == null) {
            key = "default:" + appContext.getPackageName();
        } else {
            try { key = dir.getCanonicalPath(); } catch (IOException ignored) { key = dir.getAbsolutePath(); }
        }
        synchronized (SHARED_LOCK) {
            SharedVistaCache existing = SHARED_CACHES.get(key);
            if (existing != null && existing.tryRetain()) {
                return existing;
            }
            CountDownLatch priorClose = PENDING_CLOSES.get(key);
            SharedVistaCache created = new SharedVistaCache(
                    key, appContext, dir, maxBytes, priorClose);
            SHARED_CACHES.put(key, created);
            return created;
        }
    }

    long maxBytes() { return maxBytes; }
    boolean isCacheUnavailable() { return cacheUnavailable; }
    long cachedUsedBytesSnapshot() { return cachedUsedBytes; }
    long cacheRevision() { return cacheRevision.get(); }
    boolean hasActiveDownloads() { return inFlightDownloads.get() > 0; }
    void whenDownloadsDrained(Runnable cb) {
        if (cb == null) return; boolean idle; synchronized (taskLock) { idle = inFlightDownloads.get() == 0; if (!idle) drainListeners.add(cb); }
        if (idle) mainHandler.post(cb);
    }
    private void notifyDownloadFinished() {
        List<Runnable> ready = null; synchronized (taskLock) { if (inFlightDownloads.decrementAndGet() == 0 && !drainListeners.isEmpty()) { ready = new ArrayList<>(drainListeners); drainListeners.clear(); } }
        if (ready != null) for (Runnable r : ready) mainHandler.post(r);
    }
    private void recordMutation(long space) { synchronized (spaceLock) { cachedUsedBytes = Math.max(0L, space); cacheRevision.incrementAndGet(); } }
    long refreshUsedBytes(SimpleCache ready) {
        if (ready == null) return cachedUsedBytes;
        long expectedRev = cacheRevision.get();
        long used = Math.max(0L, ready.getCacheSpace());
        synchronized (spaceLock) {
            if (cacheRevision.get() == expectedRev) cachedUsedBytes = used;
        }
        return used;
    }

    boolean tryRetain() {
        synchronized (SHARED_LOCK) {
            return refCount.tryRetain();
        }
    }

    void release() {
        List<Runnable> dropped = Collections.emptyList();
        boolean closeAsync = false;
        CountDownLatch closeLatch = null;
        synchronized (SHARED_LOCK) {
            if (!refCount.releaseAndCheckClosed()) {
                return;
            }
            SHARED_CACHES.removeIfSame(key, this);
            boolean hasOpenCache;
            synchronized (cacheLock) {
                closed = true;
                hasOpenCache = (cache != null || dbProvider != null);
            }
            if (hasOpenCache) {
                closeLatch = new CountDownLatch(1);
                PENDING_CLOSES.put(key, closeLatch);
                closeAsync = true;
            } else {
                dropped = new ArrayList<>();
                dropped.addAll(executor.shutdownNow());
                dropped.addAll(queryExecutor.shutdownNow());
            }
        }
        if (closeAsync) {
            queryExecutor.shutdown();
            final CountDownLatch latch = closeLatch;
            try {
                executor.execute(() -> finishAsyncRelease(latch));
                executor.shutdown();
            } catch (RejectedExecutionException ignored) {
                finishAsyncRelease(latch);
            }
        } else {
            drainDropped(dropped);
        }
    }

    private void finishAsyncRelease(CountDownLatch latch) {
        try { releaseCacheSync(); } finally {
            latch.countDown();
            synchronized (SHARED_LOCK) { PENDING_CLOSES.removeIfSame(key, latch); }
        }
    }

    private void releaseCacheSync() {
        synchronized (cacheLock) {
            if (cache != null) {
                try { cache.release(); } finally {
                    cache = null;
                    if (dbProvider != null) { dbProvider.close(); dbProvider = null; }
                }
            } else if (dbProvider != null) { dbProvider.close(); dbProvider = null; }
        }
    }

    SimpleCache awaitCache() {
        if (priorCloseLatch != null) {
            try {
                priorCloseLatch.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted waiting for prior cache release", ex);
            }
        }
        synchronized (cacheLock) {
            if (closed) {
                throw new IllegalStateException("Vista SimpleCache is already released");
            }
            if (cache != null) return cache;
            File dir = cacheDir != null ? cacheDir : VistaCacheManager.candidateCacheDirectory(appContext);
            if (dir == null || (!dir.exists() && !dir.mkdirs()) || !dir.isDirectory()) {
                cacheUnavailable = true;
                throw new IllegalStateException("No writable Vista cache directory");
            }
            StandaloneDatabaseProvider db = new StandaloneDatabaseProvider(appContext);
            SimpleCache created = null;
            try {
                created = new SimpleCache(dir, new TrackingCacheEvictor(maxBytes, this::recordMutation), db);
                created.checkInitialization();
            } catch (Cache.CacheException | RuntimeException | Error ex) {
                cacheUnavailable = true;
                if (created != null) { try { created.release(); } catch (RuntimeException ignored) {} }
                db.close();
                if (ex instanceof RuntimeException) throw (RuntimeException) ex;
                if (ex instanceof Error) throw (Error) ex;
                throw new IllegalStateException("SimpleCache initialization failed", ex);
            }
            this.dbProvider = db;
            this.cache = created;
            this.cacheUnavailable = false;
            refreshUsedBytes(created);
            return created;
        }
    }

    SimpleCache cacheIfReady() {
        synchronized (cacheLock) {
            return closed ? null : cache;
        }
    }

    DataSource createPlaybackDataSource(boolean offlineOnly) throws IOException {
        SimpleCache ready;
        try {
            ready = awaitCache();
        } catch (RuntimeException ex) {
            if (offlineOnly) {
                throw new IOException("Offline cache unavailable", ex);
            }
            return upstreamFactory.createDataSource();
        }
        CacheDataSource.Factory factory = new CacheDataSource.Factory().setCache(ready);
        if (offlineOnly) {
            return factory.setUpstreamDataSourceFactory(null)
                    .setCacheWriteDataSinkFactory(null)
                    .setFlags(0)
                    .createDataSource();
        }
        CacheDataSink.Factory sink = new CacheDataSink.Factory()
                .setCache(ready)
                .setFragmentSize(CACHE_FRAGMENT_BYTES);
        return factory.setUpstreamDataSourceFactory(upstreamFactory)
                .setCacheWriteDataSinkFactory(sink)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .createDataSource();
    }

    static boolean isCachedIn(SimpleCache target, VistaClip clip, QualityTier tier) {
        if (target == null || clip == null || tier == null || !VistaCatalog.isAllowedUrl(clip.urlForTier(tier))) return false;
        try {
            String key = VistaCacheManager.cacheKeyFor(clip, tier);
            long contentLength = ContentMetadata.getContentLength(target.getContentMetadata(key));
            return contentLength > 0L && target.isCached(key, 0L, contentLength);
        } catch (RuntimeException ignored) { return false; }
    }

    static Set<QualityTier> cachedTiersIn(SimpleCache target, VistaClip clip) {
        EnumSet<QualityTier> result = EnumSet.noneOf(QualityTier.class);
        if (target == null || clip == null) return result;
        for (QualityTier tier : QualityTier.values()) if (isCachedIn(target, clip, tier)) result.add(tier);
        return result;
    }

    boolean submitQuery(Runnable work, Runnable onReleased) {
        if (!tryRetain()) {
            return false;
        }
        RetainedTask task = new RetainedTask(work, null, () -> {
            release();
            onReleased.run();
        });
        try {
            queryExecutor.execute(task);
            return true;
        } catch (RejectedExecutionException ignored) {
            task.cancelAndReleaseIfDropped();
            return false;
        }
    }

    void clearAll(VistaCacheManager.ClearCallback onComplete) {
        if (!tryRetain()) {
            if (onComplete != null) {
                mainHandler.post(() -> onComplete.onCompleted(
                        new VistaCacheManager.ClearResult(false, 0, 0, cachedUsedBytes, null)));
            }
            return;
        }
        final VistaCacheManager.ClearResult[] holder = new VistaCacheManager.ClearResult[1];
        RetainedTask wipeTask = new RetainedTask(() -> holder[0] = clearCacheOnWorker(), null, () -> {
            release();
            if (onComplete != null) {
                VistaCacheManager.ClearResult res = holder[0] != null ? holder[0]
                        : new VistaCacheManager.ClearResult(false, 0, 0, cachedUsedBytes, null);
                mainHandler.post(() -> onComplete.onCompleted(res));
            }
        });
        boolean rejected = false;
        synchronized (taskLock) {
            List<DownloadTask> snapshot = new ArrayList<>(activeTasks);
            activeTasks.clear();
            pendingTasks.clear();
            for (DownloadTask task : snapshot) {
                task.cancelAll();
            }
            try {
                executor.execute(wipeTask);
            } catch (RejectedExecutionException ignored) {
                rejected = true;
            }
        }
        if (rejected) {
            wipeTask.cancelAndReleaseIfDropped();
        }
    }

    void cancelDownloadsForOwner(Object owner) {
        List<DownloadTask> snapshot;
        synchronized (taskLock) { snapshot = new ArrayList<>(activeTasks); }
        for (DownloadTask task : snapshot) {
            if (task.cancelOwner(owner)) synchronized (taskLock) { removeTaskLocked(task); }
        }
    }

    void enqueueDownload(Object owner, VistaClip clip, QualityTier tier, String url, VistaCacheManager.Listener listener) {
        enqueueDownload(owner, clip, tier, url, Long.MAX_VALUE, listener);
    }

    void enqueueDownload(
            Object owner,
            VistaClip clip,
            QualityTier tier,
            String url,
            long maxAllowedBytes,
            VistaCacheManager.Listener listener) {
        long effectiveMax = maxAllowedBytes > 0L ? maxAllowedBytes : Long.MAX_VALUE;
        boolean speculative = VistaCacheBudget.isSpeculative(effectiveMax, maxBytes);
        String taskKey = VistaCacheManager.cacheKeyFor(clip, tier);
        String pendingKey = taskKey + (speculative ? ":spec" : ":manual");
        if (!tryRetain()) {
            if (listener != null) {
                mainHandler.post(() -> listener.onCancelled(clip, tier));
            }
            return;
        }
        boolean refTransferred = false;
        RetainedTask rejectedTask = null;
        try {
            synchronized (taskLock) {
                DownloadTask existing = pendingTasks.get(pendingKey);
                if (existing != null && existing.subscriptions.attach(owner, listener)) {
                    return;
                }
                DownloadSubscriptions subs = new DownloadSubscriptions(clip, tier, mainHandler::post);
                subs.attach(owner, listener);
                DownloadTask task = new DownloadTask(taskKey, pendingKey, clip, tier, url, effectiveMax, subs);
                pendingTasks.put(pendingKey, task);
                activeTasks.add(task);
                inFlightDownloads.incrementAndGet();
                RetainedTask retained = new RetainedTask(
                        () -> runDownload(task),
                        task::cancelAll,
                        () -> { try { release(); } finally { notifyDownloadFinished(); } });
                refTransferred = true;
                try {
                    executor.execute(retained);
                } catch (RejectedExecutionException ex) {
                    removeTaskLocked(task);
                    rejectedTask = retained;
                }
            }
        } finally {
            if (rejectedTask != null) {
                rejectedTask.cancelAndReleaseIfDropped();
            } else if (!refTransferred) {
                release();
            }
        }
    }

    private void removeTaskLocked(DownloadTask task) {
        activeTasks.remove(task);
        if (pendingTasks.get(task.pendingKey) == task) {
            pendingTasks.remove(task.pendingKey);
        }
    }

    private VistaCacheManager.ClearResult clearCacheOnWorker() {
        int removed = 0;
        int failed = 0;
        Throwable firstError = null;
        long remaining = cachedUsedBytes;
        try {
            SimpleCache ready = awaitCache();
            List<String> keys = new ArrayList<>(ready.getKeys());
            for (String cacheKey : keys) {
                if (Thread.currentThread().isInterrupted()) {
                    failed += Math.max(1, keys.size() - removed - failed);
                    break;
                }
                try {
                    ready.removeResource(cacheKey);
                    if (ready.getKeys().contains(cacheKey)) failed++; else removed++;
                } catch (RuntimeException ex) {
                    failed++;
                    if (firstError == null) firstError = ex;
                }
            }
            long expectedRev = cacheRevision.get();
            long afterSpace = Math.max(0L, ready.getCacheSpace());
            boolean keysEmpty = ready.getKeys().isEmpty();
            remaining = afterSpace;
            synchronized (spaceLock) {
                if (cacheRevision.get() == expectedRev) cachedUsedBytes = afterSpace;
                cacheRevision.incrementAndGet();
            }
            boolean verifiedEmpty = failed == 0 && remaining == 0L && keysEmpty;
            return new VistaCacheManager.ClearResult(verifiedEmpty, removed, failed, remaining, firstError);
        } catch (RuntimeException ex) {
            return new VistaCacheManager.ClearResult(false, removed, failed, remaining, ex);
        }
    }

    static void checkCapacity(long total, long cached, long maxBytes) {
        if (!VistaCacheBudget.withinPerClipLimit(total, cached, maxBytes)) throw new VistaCacheManager.CapacityExceededException();
    }

    private static void checkSpeculative(long used, long maxBytes, long total, long cached, long reserve) {
        if (!VistaCacheBudget.hasSpeculativeHeadroom(used, maxBytes, total, cached, reserve)) throw new VistaCacheManager.CapacityExceededException();
    }

    private void runDownload(DownloadTask task) {
        long reserve = VistaCacheBudget.speculativeReserveBytes(CACHE_FRAGMENT_BYTES);
        try {
            if (task.cancelled.get() || Thread.currentThread().isInterrupted()) {
                task.cancelAll();
                return;
            }
            SimpleCache ready = awaitCache();
            if (isCachedIn(ready, task.clip, task.tier)) {
                task.subscriptions.dispatchCompleted();
                return;
            }
            boolean speculative = VistaCacheBudget.isSpeculative(task.maxAllowedBytes, maxBytes);
            if (speculative) {
                checkSpeculative(ready.getCacheSpace(), maxBytes, C.LENGTH_UNSET, 0L, reserve);
            }
            DataSpec dataSpec = new DataSpec.Builder().setUri(Uri.parse(task.url))
                    .setKey(task.key).setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build();
            SpeculativeCacheSink[] specSink = new SpeculativeCacheSink[1];
            androidx.media3.datasource.DataSink.Factory sinkFactory = speculative
                    ? () -> (specSink[0] = new SpeculativeCacheSink(ready, CACHE_FRAGMENT_BYTES, maxBytes, reserve))
                    : new CacheDataSink.Factory().setCache(ready).setFragmentSize(CACHE_FRAGMENT_BYTES);
            CacheDataSource downloadSource = new CacheDataSource.Factory().setCache(ready)
                    .setUpstreamDataSourceFactory(upstreamFactory).setCacheWriteDataSinkFactory(sinkFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR).createDataSourceForDownloading();
            long[] lastProgressAt = new long[] {0L};
            CacheWriter.ProgressListener progress = (total, cached, delta) -> {
                if (task.cancelled.get()) {
                    return;
                }
                long taskMax = task.maxAllowedBytes;
                long effectiveLimit = Math.min(maxBytes, taskMax);
                try {
                    checkCapacity(total, cached, effectiveLimit);
                    if (VistaCacheBudget.isSpeculative(taskMax, maxBytes)) {
                        checkSpeculative(ready.getCacheSpace(), maxBytes, total, cached, reserve);
                    }
                } catch (VistaCacheManager.CapacityExceededException ex) {
                    if (specSink[0] != null) specSink[0].reject();
                    throw ex;
                }
                long now = System.currentTimeMillis();
                boolean complete = total != C.LENGTH_UNSET && cached >= total;
                if (complete || now - lastProgressAt[0] >= PROGRESS_THROTTLE_MS) {
                    lastProgressAt[0] = now;
                    task.subscriptions.dispatchProgress(cached, total);
                }
            };
            CacheWriter writer = new CacheWriter(downloadSource, dataSpec, null, progress);
            if (!task.attachWriter(writer)) {
                return;
            }
            try {
                writer.cache();
            } finally {
                // A capacity rejection can interrupt CacheWriter inside its progress callback.
                downloadSource.close();
            }
            if (task.cancelled.get()) {
                return;
            }
            refreshUsedBytes(ready);
            cacheRevision.incrementAndGet();
            if (isCachedIn(ready, task.clip, task.tier)) {
                task.subscriptions.dispatchCompleted();
            } else {
                task.subscriptions.dispatchFailed(
                        new IOException("Downloaded media incomplete or evicted by cache cap"));
            }
        } catch (VistaCacheManager.CapacityExceededException ex) {
            cacheRevision.incrementAndGet();
            // Never call removeResource(task.key) here: pre-existing or concurrent playback spans share it.
            if (!task.cancelled.get()) {
                task.subscriptions.dispatchFailed(ex);
            }
        } catch (InterruptedIOException ex) {
            if (CacheTaskSupport.isCancellationException(
                    ex, task.cancelled.get(), Thread.currentThread().isInterrupted())) {
                task.cancelAll();
            } else {
                task.subscriptions.dispatchFailed(ex);
            }
        } catch (IOException | RuntimeException ex) {
            if (!task.cancelled.get()) {
                task.subscriptions.dispatchFailed(ex);
            }
        } finally {
            synchronized (taskLock) {
                removeTaskLocked(task);
            }
        }
    }

    private static void drainDropped(List<Runnable> dropped) {
        for (Runnable item : dropped) if (item instanceof RetainedTask) ((RetainedTask) item).cancelAndReleaseIfDropped();
    }

    private static final class DownloadTask {
        final String key, pendingKey, url;
        final VistaClip clip;
        final QualityTier tier;
        final long maxAllowedBytes;
        final DownloadSubscriptions subscriptions;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        private CacheWriter writer;

        DownloadTask(String key, String pendingKey, VistaClip clip, QualityTier tier,
                String url, long maxAllowedBytes, DownloadSubscriptions subscriptions) {
            this.key = key; this.pendingKey = pendingKey; this.clip = clip;
            this.tier = tier; this.url = url; this.maxAllowedBytes = maxAllowedBytes;
            this.subscriptions = subscriptions;
        }
        synchronized boolean attachWriter(CacheWriter w) {
            if (cancelled.get()) { w.cancel(); return false; }
            this.writer = w; return true;
        }
        boolean cancelOwner(Object owner) {
            boolean empty = subscriptions.detachOwner(owner);
            if (empty) cancelWriter();
            return empty;
        }
        void cancelAll() { subscriptions.cancelAll(); cancelWriter(); }
        private synchronized void cancelWriter() { cancelled.set(true); if (writer != null) writer.cancel(); }
    }
}
