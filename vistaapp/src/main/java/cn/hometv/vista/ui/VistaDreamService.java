package cn.hometv.vista.ui;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.playback.VistaPlayerEngine;
import cn.hometv.vista.ui.VistaOverlayPolicy.KeyAction;

import java.util.List;

/**
 * System {@link DreamService} reusing {@link VistaPlayerEngine} ({@link SurfaceView}) and
 * {@link VistaOverlayView} with {@code setInteractive(true)} for D-pad skip, preset cycling,
 * and clean exit.
 */
@UnstableApi
public class VistaDreamService extends DreamService implements VistaPlayerEngine.Listener {
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private VistaSettings settings;
    private SurfaceView surfaceView;
    private VistaOverlayView overlayView;
    private VistaPlayerEngine engine;
    private boolean dreaming = false;
    private int sessionGeneration = 0;

    private final Runnable timeoutTask = this::exitDream;

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(true);
        setFullscreen(true);
        // Default off so unlimited Dream sessions never hold FLAG_KEEP_SCREEN_ON implicitly.
        setScreenBright(false);

        settings = VistaSettings.from(this);
        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setBackgroundColor(Color.BLACK);

        surfaceView = new SurfaceView(this);
        root.addView(surfaceView, matchParent());

        overlayView = new VistaOverlayView(this, settings);
        overlayView.applySnapshot(VistaOverlaySnapshot.empty());
        root.addView(overlayView, matchParent());

        setContentView(root);
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        dreaming = true;
        final int gen = ++sessionGeneration;
        scheduleTimeout();
        if (overlayView == null) {
            return;
        }
        overlayView.start();
        overlayView.loadAssetsAsync(catalog -> {
            if (!dreaming || gen != sessionGeneration) {
                return;
            }
            startEngine(catalog);
        });
    }

    @Override
    public void onDreamingStopped() {
        dreaming = false;
        sessionGeneration++;
        cancelTimeout();
        setScreenBright(false);
        if (overlayView != null) {
            overlayView.stop();
        }
        releaseEngine();
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        dreaming = false;
        sessionGeneration++;
        cancelTimeout();
        releaseEngine();
        if (overlayView != null) {
            overlayView.release();
            overlayView = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        KeyAction action = VistaOverlayPolicy.decideKey(event.getKeyCode());
        if (action == KeyAction.NONE) {
            return super.dispatchKeyEvent(event);
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            handleKeyAction(action);
        }
        return true;
    }

    @Override
    public void onClipChanged(VistaClip clip, QualityTier tier) {
        if (overlayView != null) {
            overlayView.setCurrentClip(clip);
        }
    }

    @Override
    public void onFirstFrameRendered(VistaClip clip, QualityTier tier) {
        if (overlayView != null) {
            overlayView.setCurrentClip(clip);
        }
    }

    @Override
    public void onTierFallback(VistaClip clip, QualityTier fromTier, QualityTier toTier) {
        // Transparent fallback without interrupting screensaver visuals.
    }

    @Override
    public void onAllClipsUnavailable() {
        if (overlayView != null) {
            overlayView.showUnavailableNotice();
        }
    }

    private void handleKeyAction(KeyAction action) {
        switch (action) {
            case SKIP_NEXT:
                if (engine != null) {
                    engine.skip(1);
                }
                break;
            case SKIP_PREV:
                if (engine != null) {
                    engine.skip(-1);
                }
                break;
            case PRESET_NEXT:
                if (overlayView != null) {
                    overlayView.cyclePreset(1);
                }
                break;
            case PRESET_PREV:
                if (overlayView != null) {
                    overlayView.cyclePreset(-1);
                }
                break;
            case EXIT:
                exitDream();
                break;
            case NONE:
            default:
                break;
        }
    }

    private void startEngine(VistaCatalog catalog) {
        releaseEngine();
        if (settings == null || surfaceView == null || overlayView == null) {
            return;
        }
        List<VistaClip> clips = catalog != null
                ? catalog.clipsFor(settings.enabledCategories()) : null;
        if (clips == null || clips.isEmpty()) {
            onAllClipsUnavailable();
            return;
        }
        engine = new VistaPlayerEngine(this, surfaceView, settings, this);
        overlayView.setPositionProvider(engine::currentPositionMs);
        engine.setPlaylist(clips, settings.shuffle());
        engine.start();
    }

    private void releaseEngine() {
        if (overlayView != null) {
            overlayView.setPositionProvider(null);
        }
        if (engine != null) {
            engine.release();
            engine = null;
        }
    }

    private void exitDream() {
        dreaming = false;
        sessionGeneration++;
        cancelTimeout();
        setScreenBright(false);
        if (overlayView != null) {
            overlayView.stop();
        }
        releaseEngine();
        finish();
    }

    private void scheduleTimeout() {
        cancelTimeout();
        if (settings == null) {
            setScreenBright(false);
            return;
        }
        long timeoutMs = VistaOverlaySnapshot.empty().resolveTimeoutMs(settings.durationMinutes());
        if (timeoutMs > 0L) {
            setScreenBright(true);
            mainHandler.postDelayed(timeoutTask, timeoutMs);
        } else {
            setScreenBright(false);
        }
    }

    private void cancelTimeout() {
        mainHandler.removeCallbacks(timeoutTask);
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
