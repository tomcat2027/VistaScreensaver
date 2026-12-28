package cn.hometv.vista.playback;

import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.playback.VistaPlaybackProfile.DisplayCapabilities;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;
import cn.hometv.vista.playback.VistaWarmupPolicy.WarmupTarget;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Lifecycle-bound controller that silently pre-warms up to
 * {@link VistaWarmupPolicy#MAX_WARMUP_CLIPS_PER_SESSION} upcoming clips after the active clip
 * renders its first frame. Uses a dedicated owner token so cancelling warmup never affects
 * manual downloads sharing the same {@link VistaCacheManager}.
 */
@UnstableApi
final class VistaWarmupController {
    private final VistaCacheManager cacheManager;
    private final VistaSettings settings;
    private final Object ownerToken = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Set<String> attemptedClipIds = new HashSet<>();

    private int generation = 0;
    private int attemptsThisSession = 0;
    private boolean released = false;
    private boolean downloadInFlight = false;
    private boolean codecFailureObserved = false;
    private List<VistaClip> pendingUpcoming = Collections.emptyList();
    private DisplayCapabilities pendingCaps;
    private Runnable scheduledTask;

    VistaWarmupController(VistaCacheManager cacheManager, VistaSettings settings) {
        this.cacheManager = Objects.requireNonNull(cacheManager, "cacheManager");
        this.settings = Objects.requireNonNull(settings, "settings");
    }

    void resetSession() {
        cancelPendingAndActive();
        attemptsThisSession = 0;
        attemptedClipIds.clear();
    }

    void onFirstFrameRendered(
            List<VistaClip> upcoming, DisplayCapabilities caps, boolean codecFailed) {
        this.codecFailureObserved = codecFailed;
        if (released || !settings.autoWarmup() || settings.offlineOnly()) {
            cancelPendingAndActive();
            return;
        }
        if (attemptsThisSession >= VistaWarmupPolicy.MAX_WARMUP_CLIPS_PER_SESSION
                || upcoming == null || upcoming.isEmpty() || caps == null) {
            return;
        }
        pendingUpcoming = upcoming;
        pendingCaps = caps;
        if (!downloadInFlight) {
            scheduleWarmup(upcoming, caps);
        }
    }

    void cancelPendingAndActive() {
        generation++;
        pendingUpcoming = Collections.emptyList();
        pendingCaps = null;
        if (scheduledTask != null) {
            mainHandler.removeCallbacks(scheduledTask);
            scheduledTask = null;
        }
        if (downloadInFlight) {
            downloadInFlight = false;
            cacheManager.cancelDownloadsForOwner(ownerToken);
        }
    }

    void release() {
        if (released) {
            return;
        }
        released = true;
        cancelPendingAndActive();
        cacheManager.cancelDownloadsForOwner(ownerToken);
    }

    private void scheduleWarmup(List<VistaClip> upcoming, DisplayCapabilities caps) {
        if (scheduledTask != null) {
            mainHandler.removeCallbacks(scheduledTask);
            scheduledTask = null;
        }
        final int gen = ++generation;
        Runnable task = () -> {
            scheduledTask = null;
            if (released || gen != generation || !settings.autoWarmup() || settings.offlineOnly()) {
                return;
            }
            cacheManager.queryCachedMapAsync(upcoming, cachedMap -> {
                if (released || gen != generation || downloadInFlight
                        || !settings.autoWarmup() || settings.offlineOnly()) {
                    return;
                }
                WarmupTarget target = VistaWarmupPolicy.selectNextTarget(
                        settings.autoWarmup(),
                        settings.offlineOnly(),
                        attemptsThisSession,
                        cacheManager.configuredMaxBytes(),
                        cacheManager.usedBytes(),
                        upcoming,
                        QualityMode.fromSetting(settings.qualityMode()),
                        caps.supportsHdr,
                        caps.supportsDolbyVision,
                        caps.supportsHevc10Bit,
                        codecFailureObserved,
                        cachedMap,
                        attemptedClipIds);
                if (target == null) {
                    return;
                }
                // Reserve the attempt budget at enqueue time so failures/cancels cannot loop.
                attemptsThisSession++;
                attemptedClipIds.add(target.clip.id);
                downloadInFlight = true;
                cacheManager.enqueueDownload(
                        ownerToken,
                        target.clip,
                        target.tier,
                        target.maxAllowedBytes,
                        listenerFor(gen));
            });
        };
        scheduledTask = task;
        mainHandler.postDelayed(task, VistaWarmupPolicy.WARMUP_DELAY_MS);
    }

    private VistaCacheManager.Listener listenerFor(int expectedGen) {
        return new VistaCacheManager.Listener() {
            @Override
            public void onProgress(VistaClip clip, QualityTier tier, long cachedBytes, long totalBytes) {
                // Silent background warmup.
            }

            @Override
            public void onCompleted(VistaClip clip, QualityTier tier) {
                if (released || expectedGen != generation) {
                    return;
                }
                downloadInFlight = false;
                if (attemptsThisSession < VistaWarmupPolicy.MAX_WARMUP_CLIPS_PER_SESSION
                        && !pendingUpcoming.isEmpty()
                        && pendingCaps != null) {
                    scheduleWarmup(pendingUpcoming, pendingCaps);
                }
            }

            @Override
            public void onFailed(VistaClip clip, QualityTier tier, Throwable error) {
                if (released || expectedGen != generation) {
                    return;
                }
                downloadInFlight = false;
            }

            @Override
            public void onCancelled(VistaClip clip, QualityTier tier) {
                if (expectedGen == generation) {
                    downloadInFlight = false;
                }
            }
        };
    }

    /** Test-visible snapshot of whether a generation callback would still be accepted. */
    boolean isGenerationActiveForTest(int gen) {
        return !released && gen == generation;
    }

    int currentGenerationForTest() {
        return generation;
    }
}
