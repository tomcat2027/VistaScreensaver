package cn.hometv.vista.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.bridge.VistaLaunchContract;
import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.playback.VistaPlayerEngine;
import cn.hometv.vista.ui.VistaOverlayPolicy.KeyAction;

import java.util.List;

/**
 * Full-screen foreground Vista player activity.
 *
 * <p>Uses a {@link SurfaceView} directly behind {@link VistaOverlayView} to preserve 10-bit
 * HDR10 / HLG / Dolby Vision hardware pipelines. Accepts overlay snapshots only when launched
 * internally by {@code VistaLaunchActivity} with {@link VistaLaunchContract#EXTRA_TRUSTED_INTERNAL};
 * direct or untrusted launches fall back to {@link VistaOverlaySnapshot#empty()}.
 * Releases {@link VistaPlayerEngine} cleanly on {@link #onPause()} and {@link #onDestroy()} and
 * exits strictly when {@code protectionTimeoutMs} expires without keeping the screen on beyond
 * the active timeout.
 */
@UnstableApi
public class VistaPlayerActivity extends Activity implements VistaPlayerEngine.Listener {
    private static final String STATE_TIMEOUT_DEADLINE_MS = "timeout_deadline_elapsed_ms";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private VistaSettings settings;
    private VistaOverlaySnapshot snapshot = VistaOverlaySnapshot.empty();
    private SurfaceView surfaceView;
    private VistaOverlayView overlayView;
    private VistaPlayerEngine engine;
    private long timeoutDeadlineElapsedMs = 0L;
    private boolean sessionActive = false;
    private int sessionGeneration = 0;

    private final Runnable timeoutTask = this::exitPlayer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().setBackgroundColor(Color.BLACK);
        applyImmersiveFullscreen();

        settings = VistaSettings.from(this);
        snapshot = VistaLaunchContract.snapshotFromIntent(getIntent());
        initTimeoutDeadline(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setClipToPadding(false);
        root.setBackgroundColor(Color.BLACK);
        surfaceView = new SurfaceView(this);
        root.addView(surfaceView, matchParent());

        overlayView = new VistaOverlayView(this, settings);
        overlayView.applySnapshot(snapshot);
        root.addView(overlayView, matchParent());
        setContentView(root);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putLong(STATE_TIMEOUT_DEADLINE_MS, timeoutDeadlineElapsedMs);
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        snapshot = VistaLaunchContract.snapshotFromIntent(intent);
        initTimeoutDeadline(null);
        if (overlayView != null) {
            overlayView.applySnapshot(snapshot);
        }
        if (sessionActive && !scheduleTimeoutOrFinish()) {
            sessionActive = false;
            sessionGeneration++;
            if (overlayView != null) {
                overlayView.stop();
            }
            releaseEngine();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersiveFullscreen();
        if (!scheduleTimeoutOrFinish()) {
            return;
        }
        sessionActive = true;
        final int gen = ++sessionGeneration;
        overlayView.start();
        overlayView.loadAssetsAsync(catalog -> {
            if (!sessionActive || gen != sessionGeneration || isFinishing() || isDestroyed()) {
                return;
            }
            startEngine(catalog);
        });
    }

    @Override
    protected void onPause() {
        sessionActive = false;
        sessionGeneration++;
        cancelTimeout();
        clearKeepScreenOn();
        if (overlayView != null) {
            overlayView.stop();
        }
        releaseEngine();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        sessionActive = false;
        sessionGeneration++;
        cancelTimeout();
        clearKeepScreenOn();
        releaseEngine();
        if (overlayView != null) {
            overlayView.release();
            overlayView = null;
        }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveFullscreen();
        }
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
        // Fallback transitions happen transparently without flashing error banners.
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
                exitPlayer();
                break;
            case NONE:
            default:
                break;
        }
    }

    private void startEngine(VistaCatalog catalog) {
        releaseEngine();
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

    private void exitPlayer() {
        sessionActive = false;
        sessionGeneration++;
        cancelTimeout();
        clearKeepScreenOn();
        if (overlayView != null) {
            overlayView.stop();
        }
        releaseEngine();
        if (!isFinishing() && !isDestroyed()) {
            finish();
        }
    }

    private void initTimeoutDeadline(Bundle savedInstanceState) {
        boolean hasSaved = savedInstanceState != null
                && savedInstanceState.containsKey(STATE_TIMEOUT_DEADLINE_MS);
        long savedDeadline = hasSaved ? savedInstanceState.getLong(STATE_TIMEOUT_DEADLINE_MS, 0L) : 0L;
        long timeoutMs = snapshot.resolveTimeoutMs(settings.durationMinutes());
        timeoutDeadlineElapsedMs = VistaOverlayPolicy.resolveTimeoutDeadline(
                hasSaved, savedDeadline, SystemClock.elapsedRealtime(), timeoutMs);
    }

    /** Returns {@code true} if playback may proceed, or {@code false} if timeout already elapsed. */
    private boolean scheduleTimeoutOrFinish() {
        cancelTimeout();
        if (timeoutDeadlineElapsedMs <= 0L) {
            // Unlimited duration: do not hold FLAG_KEEP_SCREEN_ON so system sleep governs.
            clearKeepScreenOn();
            return true;
        }
        long remainingMs = timeoutDeadlineElapsedMs - SystemClock.elapsedRealtime();
        if (remainingMs <= 0L) {
            clearKeepScreenOn();
            finish();
            return false;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        mainHandler.postDelayed(timeoutTask, remainingMs);
        return true;
    }

    private void cancelTimeout() {
        mainHandler.removeCallbacks(timeoutTask);
    }

    private void clearKeepScreenOn() {
        Window window = getWindow();
        if (window != null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @SuppressWarnings("deprecation")
    private void applyImmersiveFullscreen() {
        Window window = getWindow();
        if (window == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
