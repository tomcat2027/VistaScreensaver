package cn.hometv.vista.ui;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import cn.hometv.vista.data.VistaCategory;

import java.io.IOException;
import java.io.InputStream;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Lifecycle-bound off-main loader and cache for the five original scenic WebP backdrops bundled
 * in {@code assets/backdrops/}. Mirrors {@link VistaOverlayAssets}: runs on a single daemon
 * executor that shuts down immediately when work completes or on {@link #release()}, keeping zero
 * idle background threads alive.
 */
final class VistaBackdropLoader {
    interface Callback {
        void onLoaded(VistaCategory category, Bitmap bitmap);
    }

    private final AssetManager assets;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean released = new AtomicBoolean(false);
    private final Map<VistaCategory, Bitmap> cache = new EnumMap<>(VistaCategory.class);
    private final Map<VistaCategory, Integer> inFlightGen = new EnumMap<>(VistaCategory.class);
    private final Object lock = new Object();
    private ExecutorService executor;
    private int pendingTasks = 0;
    private int trimGeneration = 0;

    VistaBackdropLoader(AssetManager assets) {
        this.assets = assets;
    }

    static String assetPathFor(VistaCategory category) {
        VistaCategory safe = category != null ? category : VistaCategory.EARTH;
        return "backdrops/vista_bg_" + safe.wireKey() + ".webp";
    }

    Bitmap getCached(VistaCategory category) {
        if (released.get() || category == null) {
            return null;
        }
        Bitmap bm = cache.get(category);
        return (bm != null && !bm.isRecycled()) ? bm : null;
    }

    void preloadAll(Callback callback) {
        for (VistaCategory category : VistaCategory.values()) {
            loadAsync(category, callback);
        }
    }

    void loadAsync(VistaCategory category, Callback callback) {
        if (released.get() || category == null) {
            return;
        }
        Bitmap ready = getCached(category);
        if (ready != null) {
            if (callback != null) {
                callback.onLoaded(category, ready);
            }
            return;
        }
        if (inFlightGen.containsKey(category)) {
            return;
        }
        final int taskGen;
        String path = assetPathFor(category);
        synchronized (lock) {
            if (released.get()) {
                return;
            }
            taskGen = trimGeneration;
            inFlightGen.put(category, taskGen);
            if (executor == null || executor.isShutdown()) {
                executor = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "vista-backdrops");
                    t.setDaemon(true);
                    return t;
                });
            }
            pendingTasks++;
            try {
                executor.execute(() -> runDecode(category, path, taskGen, callback));
            } catch (RejectedExecutionException ignored) {
                pendingTasks = Math.max(0, pendingTasks - 1);
                inFlightGen.remove(category);
            }
        }
    }

    private void runDecode(VistaCategory category, String path, int taskGen, Callback callback) {
        Bitmap decoded = null;
        boolean stale;
        synchronized (lock) {
            stale = released.get() || taskGen != trimGeneration;
        }
        try {
            if (!stale && !Thread.currentThread().isInterrupted()) {
                decoded = decodeQuietly(path);
            }
        } finally {
            synchronized (lock) {
                if (taskGen == trimGeneration) {
                    pendingTasks = Math.max(0, pendingTasks - 1);
                    if (pendingTasks == 0 && executor != null) {
                        executor.shutdown();
                        executor = null;
                    }
                }
            }
        }
        final Bitmap result = decoded;
        mainHandler.post(() -> {
            Integer activeGen = inFlightGen.get(category);
            boolean current;
            synchronized (lock) {
                current = !released.get() && activeGen != null && activeGen == taskGen && taskGen == trimGeneration;
            }
            if (!current) {
                if (activeGen != null && activeGen == taskGen) {
                    inFlightGen.remove(category);
                }
                if (result != null && !result.isRecycled()) {
                    result.recycle();
                }
                return;
            }
            inFlightGen.remove(category);
            if (result != null) {
                cache.put(category, result);
            }
            if (callback != null) {
                callback.onLoaded(category, result);
            }
        });
    }

    /**
     * Releases cached bitmaps outside {@code keepCategories} and invalidates in-flight decodes for
     * trimmed categories. Callers must detach view references before invoking this method.
     */
    void trimUnused(Set<VistaCategory> keepCategories) {
        if (released.get()) {
            return;
        }
        synchronized (lock) {
            trimGeneration++;
            pendingTasks = 0;
            if (executor != null) {
                executor.shutdownNow();
                executor = null;
            }
        }
        mainHandler.removeCallbacksAndMessages(null);
        inFlightGen.clear();
        Iterator<Map.Entry<VistaCategory, Bitmap>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<VistaCategory, Bitmap> entry = it.next();
            if (keepCategories != null && keepCategories.contains(entry.getKey())) {
                continue;
            }
            Bitmap bm = entry.getValue();
            if (bm != null && !bm.isRecycled()) {
                bm.recycle();
            }
            it.remove();
        }
    }

    void release() {
        if (!released.compareAndSet(false, true)) {
            return;
        }
        mainHandler.removeCallbacksAndMessages(null);
        synchronized (lock) {
            trimGeneration++;
            pendingTasks = 0;
            if (executor != null) {
                executor.shutdownNow();
                executor = null;
            }
        }
        for (Bitmap bitmap : cache.values()) {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
        cache.clear();
        inFlightGen.clear();
    }

    private Bitmap decodeQuietly(String path) {
        try (InputStream in = assets.open(path)) {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(in, null, opts);
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            return null;
        }
    }
}
