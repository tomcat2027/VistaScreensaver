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

import java.util.Collections;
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

        void onFinished(VistaCategory category, int failedCount, boolean capExceeded);

        void onCancelled(VistaCategory category, boolean userInitiated);

        void onAlreadyCached(VistaCategory category);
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
    private List<DownloadItem> activeQueue = Collections.emptyList();
    private int activeIndex = 0;
    private boolean capExceeded;
    private int failedCount = 0;
    private int downloadGeneration = 0;
    private long lastCachedBytes = 0L;
    private long lastTotalBytes = -1L;

    VistaSettingsActions(Context context, long cacheCapBytes) {
        this.appContext = Objects.requireNonNull(context, "context").getApplicationContext();
        this.cacheManager = new VistaCacheManager(appContext, cacheCapBytes);
    }

    void queryCacheAsync(List<VistaClip> clips, CacheSnapshotCallback callback) {
        if (released || callback == null) {
            return;
        }
        int ticket = queries.begin();
        cacheManager.queryCachedMapAsync(clips, cachedMap -> {
            if (!released && queries.finish(ticket)) {
                callback.onSnapshot(cachedMap, cacheManager.usedBytes());
            }
        });
    }

    /**
     * Attempts to apply {@code newCapBytes} when no category download is active. Returns
     * {@code true} only if the live shared cache adopted {@code newCapBytes} immediately.
     */
    boolean updateCacheCap(
            long newCapBytes, List<VistaClip> clips, CacheSnapshotCallback callback) {
        if (released || activeCategory != null) {
            return false;
        }
        queries.switchWhenIdle(() -> {
            if (released || activeCategory != null) {
                return;
            }
            cacheManager.release();
            cacheManager = new VistaCacheManager(appContext, newCapBytes);
            queryCacheAsync(clips, callback);
        });
        return cacheManager.configuredMaxBytes() == newCapBytes;
    }

    long activeCacheCapBytes() {
        return released ? 0L : cacheManager.configuredMaxBytes();
    }

    void clearCache(List<VistaClip> clips, CacheSnapshotCallback callback) {
        if (released) {
            return;
        }
        downloadGeneration++;
        activeCategory = null;
        activeQueue = Collections.emptyList();
        activeIndex = 0;
        failedCount = 0;
        cacheManager.clear(() -> {
            if (!released) {
                queryCacheAsync(clips, callback);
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
        List<DownloadItem> queue = VistaSettingsLogic.buildCategoryDownloadQueue(
                allClips, category, mode, supportsHdr, supportsDv, supportsHevc10Bit, cachedMap);
        if (queue.isEmpty()) {
            if (listener != null) {
                listener.onAlreadyCached(category);
            }
            return;
        }
        capExceeded = false;
        activeCategory = category;
        activeQueue = queue;
        activeIndex = 0;
        failedCount = 0;
        lastCachedBytes = 0L;
        lastTotalBytes = -1L;
        final int gen = ++downloadGeneration;
        enqueueNext(gen, listener);
    }

    void cancelActiveDownloads() {
        downloadGeneration++;
        activeCategory = null;
        activeQueue = Collections.emptyList();
        activeIndex = 0;
        failedCount = 0;
        lastCachedBytes = 0L;
        lastTotalBytes = -1L;
        if (!released) {
            cacheManager.cancelDownloads();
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
            VistaCategory finishedCat = activeCategory;
            int failures = failedCount;
            activeCategory = null;
            activeQueue = Collections.emptyList();
            activeIndex = 0;
            failedCount = 0;
            if (listener != null) {
                listener.onFinished(finishedCat, failures, capExceeded);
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
