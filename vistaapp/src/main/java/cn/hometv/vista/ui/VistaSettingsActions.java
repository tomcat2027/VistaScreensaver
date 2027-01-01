package cn.hometv.vista.ui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.playback.VistaCacheManager;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;
import cn.hometv.vista.ui.VistaSettingsLogic.DownloadItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Cache query, clear, sequential per-category download, and Dream picker launcher. */
@UnstableApi
final class VistaSettingsActions {
    interface CacheSnapshotCallback {
        void onSnapshot(Map<String, Set<QualityTier>> cachedByClipId, long usedBytes);
    }

    interface DownloadListener {
        void onProgress(
                VistaCategory category,
                int currentItem,
                int totalItems,
                long cachedBytes,
                long totalBytes);

        void onClipCached(VistaClip clip, QualityTier tier, long usedBytes);

        void onFinished(VistaCategory category, int failedCount, boolean capExceeded, int evictedCount);

        void onCancelled(VistaCategory category, boolean userInitiated);

        void onAlreadyCached(VistaCategory category);

        default void onCapacityWarning(VistaCategory category, long estimatedBytes, long capBytes) {
        }
    }

    /** Main-thread barrier. Query callbacks arrive only after the worker drops its retain. */
    static final class CacheQueries {
        private int outstanding;
        private int generation;
        private Runnable pendingSwitch;

        int begin() {
            outstanding++;
            return ++generation;
        }

        boolean finish(int ticket) {
            outstanding--;
            if (pendingSwitch == null) {
                return ticket == generation;
            }
            if (outstanding == 0) {
                Runnable apply = pendingSwitch;
                pendingSwitch = null;
                apply.run();
            }
            return false;
        }

        void switchWhenIdle(Runnable apply) {
            generation++;
            if (outstanding == 0) {
                apply.run();
            } else {
                pendingSwitch = apply;
            }
        }
    }

    private final CacheQueries queries = new CacheQueries();
    private final Context appContext;
    private VistaCacheManager cacheManager;
    private boolean released = false;

    private VistaCategory activeCategory;
    private boolean reconciling = false;
    private List<DownloadItem> activeQueue = Collections.emptyList();
    private int activeIndex = 0;
    private boolean capExceeded;
    private int failedCount = 0;
    private final Set<String> failedClipIds = new HashSet<>();
    private List<DownloadItem> activePlanItems = Collections.emptyList();
    private List<VistaClip> activeCategoryClips = Collections.emptyList();
    private int downloadGeneration = 0;
    private long lastCachedBytes = 0L;
    private long lastTotalBytes = -1L;
    private long pendingCapBytes = -1L;
    private int pendingCapGeneration = 0;
    private List<VistaClip> pendingCapClips = Collections.emptyList();
    private CacheSnapshotCallback pendingCapCallback;
    private CacheSnapshotCallback lastSnapshotCallback;
    private List<VistaClip> lastSnapshotClips = Collections.emptyList();

    VistaSettingsActions(Context context, long cacheCapBytes) {
        this.appContext = Objects.requireNonNull(context, "context").getApplicationContext();
        this.cacheManager = new VistaCacheManager(appContext, cacheCapBytes);
    }

    void queryCacheAsync(List<VistaClip> clips, CacheSnapshotCallback callback) {
        if (released || callback == null) {
            return;
        }
        lastSnapshotClips = clips != null ? new ArrayList<>(clips) : Collections.emptyList();
        lastSnapshotCallback = callback;
        int ticket = queries.begin();
        cacheManager.queryCacheSnapshotAsync(clips, snapshot -> {
            if (!released && queries.finish(ticket)) {
                callback.onSnapshot(snapshot.cachedByClipId, snapshot.usedBytes);
            }
        }, () -> {
            if (!released) queries.finish(ticket);
        });
    }

    /**
     * Attempts to apply {@code newCapBytes} when no category download is active. Returns
     * {@code true} only if the live shared cache adopted {@code newCapBytes} immediately.
     */
    boolean updateCacheCap(
            long newCapBytes, List<VistaClip> clips, CacheSnapshotCallback callback) {
        if (released) {
            return false;
        }
        final int capGen = ++pendingCapGeneration;
        if (activeCategory != null || reconciling || cacheManager.hasActiveDownloads()) {
            pendingCapBytes = newCapBytes;
            pendingCapClips = clips != null ? new ArrayList<>(clips) : Collections.emptyList();
            pendingCapCallback = callback;
            cacheManager.whenDownloadsDrained(this::applyPendingCacheCapIfIdle);
            return false;
        }
        pendingCapBytes = -1L;
        pendingCapClips = Collections.emptyList();
        pendingCapCallback = null;
        queries.switchWhenIdle(() -> {
            if (released || capGen != pendingCapGeneration) {
                return;
            }
            if (activeCategory != null || reconciling || cacheManager.hasActiveDownloads()) {
                pendingCapBytes = newCapBytes;
                pendingCapClips = clips != null ? new ArrayList<>(clips) : Collections.emptyList();
                pendingCapCallback = callback;
                cacheManager.whenDownloadsDrained(this::applyPendingCacheCapIfIdle);
                return;
            }
            cacheManager.release();
            cacheManager = new VistaCacheManager(appContext, newCapBytes);
            queryCacheAsync(clips, callback);
        });
        return cacheManager.configuredMaxBytes() == newCapBytes;
    }

    private boolean applyPendingCacheCapIfIdle() {
        if (released || pendingCapBytes <= 0L || activeCategory != null || reconciling
                || cacheManager.hasActiveDownloads()) {
            return false;
        }
        long cap = pendingCapBytes;
        List<VistaClip> clips = pendingCapClips;
        CacheSnapshotCallback cb = pendingCapCallback;
        pendingCapBytes = -1L;
        pendingCapClips = Collections.emptyList();
        pendingCapCallback = null;
        updateCacheCap(cap, clips, cb);
        return true;
    }

    long activeCacheCapBytes() {
        return released ? 0L : cacheManager.configuredMaxBytes();
    }

    void clearCache(
            List<VistaClip> clips,
            VistaCacheManager.ClearCallback clearCallback,
            CacheSnapshotCallback snapshotCallback) {
        if (released) {
            return;
        }
        downloadGeneration++;
        activeCategory = null;
        activeQueue = Collections.emptyList();
        activePlanItems = Collections.emptyList();
        activeCategoryClips = Collections.emptyList();
        activeIndex = 0;
        failedCount = 0;
        failedClipIds.clear();
        int ticket = queries.begin();
        cacheManager.clear(result -> {
            if (released) {
                return;
            }
            queries.finish(ticket);
            if (clearCallback != null) {
                clearCallback.onCompleted(result);
            }
            if (!applyPendingCacheCapIfIdle()) {
                queryCacheAsync(clips, snapshotCallback);
            }
        });
    }

    void toggleCategoryDownload(
            VistaCategory category,
            List<VistaClip> allClips,
            QualityMode mode,
            boolean supportsHdr,
            boolean supportsDv,
            boolean supportsHevc10Bit,
            Map<String, Set<QualityTier>> cachedMap,
            DownloadListener listener) {
        if (released || category == null) {
            return;
        }
        if (activeCategory == category) {
            cancelActiveDownloads();
            if (listener != null) {
                listener.onCancelled(category, true);
            }
            return;
        }
        if (activeCategory != null) {
            VistaCategory previousCategory = activeCategory;
            cancelActiveDownloads();
            if (listener != null) {
                listener.onCancelled(previousCategory, false);
            }
        }
        List<DownloadItem> fullCategoryTargets = VistaSettingsLogic.buildCategoryDownloadQueue(
                allClips, category, mode, supportsHdr, supportsDv, supportsHevc10Bit, Collections.emptyMap());
        VistaSettingsLogic.CategoryDownloadPlan plan =
                VistaSettingsLogic.planCategoryDownload(fullCategoryTargets, cacheManager.configuredMaxBytes());
        List<DownloadItem> queue = VistaSettingsLogic.buildCategoryDownloadQueue(
                allClips, category, mode, supportsHdr, supportsDv, supportsHevc10Bit, cachedMap);
        if (queue.isEmpty()) {
            if (listener != null) {
                listener.onAlreadyCached(category);
            }
            return;
        }
        if (plan.exceedsCap && listener != null) {
            listener.onCapacityWarning(category, plan.totalEstimatedBytes, cacheManager.configuredMaxBytes());
        }
        capExceeded = false;
        activeCategory = category;
        activeQueue = queue;
        activePlanItems = plan.items;
        activeCategoryClips = new ArrayList<>();
        for (DownloadItem item : plan.items) {
            activeCategoryClips.add(item.clip);
        }
        activeIndex = 0;
        failedCount = 0;
        failedClipIds.clear();
        lastCachedBytes = 0L;
        lastTotalBytes = -1L;
        final int gen = ++downloadGeneration;
        enqueueNext(gen, listener);
    }

    void cancelActiveDownloads() {
        downloadGeneration++;
        activeCategory = null;
        activeQueue = Collections.emptyList();
        activePlanItems = Collections.emptyList();
        activeCategoryClips = Collections.emptyList();
        activeIndex = 0;
        failedCount = 0;
        failedClipIds.clear();
        lastCachedBytes = 0L;
        lastTotalBytes = -1L;
        if (!released) {
            cacheManager.cancelDownloads();
            cacheManager.whenDownloadsDrained(() -> {
                if (released) return;
                if (!applyPendingCacheCapIfIdle() && lastSnapshotCallback != null) {
                    queryCacheAsync(lastSnapshotClips, lastSnapshotCallback);
                }
            });
        }
    }

    VistaCategory activeCategory() {
        return activeCategory;
    }

    int activeItemNumber() {
        return Math.min(activeIndex + 1, activeQueue.size());
    }

    int activeTotalItems() {
        return activeQueue.size();
    }

    long lastCachedBytes() {
        return lastCachedBytes;
    }

    long lastTotalBytes() {
        return lastTotalBytes;
    }

    static void openDreamSettings(Activity activity, Runnable onUnavailable) {
        if (activity == null) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_DREAM_SETTINGS);
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException ex) {
            if (onUnavailable != null) {
                onUnavailable.run();
            }
        }
    }

    void release() {
        if (released) {
            return;
        }
        released = true;
        downloadGeneration++;
        activeCategory = null;
        activeQueue = Collections.emptyList();
        cacheManager.release();
    }

    private void enqueueNext(int gen, DownloadListener listener) {
        if (released || gen != downloadGeneration || activeCategory == null) {
            return;
        }
        if (activeIndex >= activeQueue.size()) {
            final VistaCategory finishedCat = activeCategory;
            final List<DownloadItem> fullTargets = new ArrayList<>(activePlanItems);
            final List<VistaClip> verifyClips = new ArrayList<>(activeCategoryClips);
            final Set<String> failedIds = new HashSet<>(failedClipIds);
            final boolean hitCap = capExceeded;
            activeCategory = null;
            activeQueue = Collections.emptyList();
            activePlanItems = Collections.emptyList();
            activeCategoryClips = Collections.emptyList();
            activeIndex = 0;
            failedCount = 0;
            failedClipIds.clear();
            if (listener != null) {
                reconciling = true;
                int ticket = queries.begin();
                boolean queued = cacheManager.queryCacheSnapshotRequiredAsync(verifyClips, snap -> {
                    if (released) {
                        return;
                    }
                    reconciling = false;
                    queries.finish(ticket);
                    if (gen != downloadGeneration) {
                        applyPendingCacheCapIfIdle();
                        return;
                    }
                    VistaSettingsLogic.CategoryReconcileResult rec =
                            VistaSettingsLogic.reconcileCategoryDownload(
                                    fullTargets, failedIds, hitCap, snap.cachedByClipId);
                    listener.onFinished(finishedCat, rec.failedCount, rec.capExceeded, rec.evictedCount);
                    applyPendingCacheCapIfIdle();
                });
                if (!queued) {
                    reconciling = false;
                    queries.finish(ticket);
                    applyPendingCacheCapIfIdle();
                }
            }
            return;
        }
        final VistaCategory category = activeCategory;
        final DownloadItem item = activeQueue.get(activeIndex);
        final int total = activeQueue.size();
        lastCachedBytes = 0L;
        lastTotalBytes = item.clip.estimatedBytes > 0L ? item.clip.estimatedBytes : -1L;
        if (listener != null) {
            listener.onProgress(category, activeIndex + 1, total, 0L, lastTotalBytes);
        }
        cacheManager.enqueueDownload(item.clip, item.tier, new VistaCacheManager.Listener() {
            @Override
            public void onProgress(
                    VistaClip clip, QualityTier tier, long cachedBytes, long totalBytes) {
                if (released || gen != downloadGeneration) {
                    return;
                }
                lastCachedBytes = cachedBytes;
                lastTotalBytes = totalBytes;
                if (listener != null) {
                    listener.onProgress(category, activeIndex + 1, total, cachedBytes, totalBytes);
                }
            }

            @Override
            public void onCompleted(VistaClip clip, QualityTier tier) {
                if (released || gen != downloadGeneration) {
                    return;
                }
                if (listener != null) {
                    listener.onClipCached(clip, tier, cacheManager.usedBytes());
                }
                activeIndex++;
                enqueueNext(gen, listener);
            }

            @Override
            public void onFailed(VistaClip clip, QualityTier tier, Throwable error) {
                if (released || gen != downloadGeneration) {
                    return;
                }
                capExceeded |= error instanceof VistaCacheManager.CapacityExceededException;
                failedCount++;
                failedClipIds.add(item.clip.id);
                activeIndex++;
                enqueueNext(gen, listener);
            }

            @Override
            public void onCancelled(VistaClip clip, QualityTier tier) {
                if (released || gen != downloadGeneration) {
                    return;
                }
                VistaCategory cancelledCat = activeCategory;
                activeCategory = null;
                activeQueue = Collections.emptyList();
                activeIndex = 0;
                failedCount = 0;
                if (listener != null && cancelledCat != null) {
                    listener.onCancelled(cancelledCat, true);
                }
            }
        });
    }
}
