package cn.hometv.vista.ui;

import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;

import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.poi.PoiDictionary;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Single-flight off-main asset loader for {@link VistaOverlayView}.
 *
 * <p>Loads catalog and Chinese POI dictionary on one managed daemon executor that shuts down
 * immediately upon completion or {@link #release()}.
 */
final class VistaOverlayAssets {
    static final class BundleData {
        final VistaCatalog catalog;
        final PoiDictionary poiDictionary;

        BundleData(VistaCatalog catalog, PoiDictionary poiDictionary) {
            this.catalog = catalog;
            this.poiDictionary = poiDictionary;
        }
    }

    interface Callback {
        void onLoaded(BundleData data);
    }

    private static final int MAX_ASSET_BYTES = 2 * 1024 * 1024;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean released = new AtomicBoolean(false);
    private final Object lock = new Object();
    private ExecutorService executor;
    private boolean loadStarted;
    private BundleData cached;
    private Callback pendingCallback;

    void loadAsync(AssetManager assets, Callback callback) {
        if (released.get()) {
            return;
        }
        BundleData ready;
        synchronized (lock) {
            ready = cached;
            if (ready == null) {
                pendingCallback = callback;
                if (loadStarted) {
                    return;
                }
                loadStarted = true;
                executor = Executors.newSingleThreadExecutor(r -> {
                    Thread t = new Thread(r, "vista-assets");
                    t.setDaemon(true);
                    return t;
                });
                executor.execute(() -> runLoad(assets));
                return;
            }
        }
        if (callback != null) {
            callback.onLoaded(ready);
        }
    }

    void release() {
        if (!released.compareAndSet(false, true)) {
            return;
        }
        synchronized (lock) {
            pendingCallback = null;
            if (executor != null) {
                executor.shutdownNow();
                executor = null;
            }
        }
    }

    private void runLoad(AssetManager assets) {
        VistaCatalog catalog = new VistaCatalog(null);
        PoiDictionary dictionary = PoiDictionary.EMPTY;
        try {
            if (!Thread.currentThread().isInterrupted() && !released.get()) {
                catalog = VistaCatalog.parseJson(readAssetText(assets, VistaCatalog.BUNDLED_ASSET_PATH));
            }
            if (!Thread.currentThread().isInterrupted() && !released.get()) {
                dictionary = PoiDictionary.parseJson(
                        readAssetText(assets, PoiDictionary.BUNDLED_ZH_CN_ASSET_PATH));
            }
        } finally {
            synchronized (lock) {
                if (executor != null) {
                    executor.shutdown();
                    executor = null;
                }
            }
        }
        final BundleData result = new BundleData(catalog, dictionary);
        mainHandler.post(() -> {
            if (released.get()) {
                return;
            }
            Callback cb;
            synchronized (lock) {
                cached = result;
                cb = pendingCallback;
                pendingCallback = null;
            }
            if (cb != null) {
                cb.onLoaded(result);
            }
        });
    }

    private static String readAssetText(AssetManager assets, String path) {
        try (InputStream in = assets.open(path);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > MAX_ASSET_BYTES) {
                    return "";
                }
                out.write(buf, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException ignored) {
            return "";
        }
    }
}
