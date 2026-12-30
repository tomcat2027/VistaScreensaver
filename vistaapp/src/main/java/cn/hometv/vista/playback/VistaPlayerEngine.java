package cn.hometv.vista.playback;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.SurfaceView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;

import cn.hometv.vista.calendar.SuishiDates;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.TimeOfDay;
import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.playback.VistaPlaybackProfile.DisplayCapabilities;
import cn.hometv.vista.playback.VistaQualityPolicy.FallbackAction;
import cn.hometv.vista.playback.VistaQualityPolicy.FallbackDecision;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;

import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Single-instance Media3 {@link ExoPlayer} engine bound exclusively to a {@link SurfaceView}
 * to preserve hardware 10-bit HDR10 / HLG / Dolby Vision pipelines.
 *
 * <p>Audio is muted ({@code 0f}) with {@code handleAudioFocus = false} and audio tracks disabled.
 * Cache lookups required for offline or fallback decisions run asynchronously off the main thread.
 */
@UnstableApi
public final class VistaPlayerEngine {
    /** Lifecycle and playback callbacks delivered on the main thread. */
    public interface Listener {
        void onClipChanged(VistaClip clip, QualityTier tier);
        void onFirstFrameRendered(VistaClip clip, QualityTier tier);
        void onTierFallback(VistaClip clip, QualityTier fromTier, QualityTier toTier);
        void onAllClipsUnavailable();
    }

    private final SurfaceView surfaceView;
    private final VistaCacheManager cacheManager;
    private final boolean ownsCache;
    private final VistaSettings settings;
    private final Listener listener;
    private final VistaQualityPolicy policy = new VistaQualityPolicy();
    private final VistaPlaylistQueue queue = new VistaPlaylistQueue();
    private final VistaWarmupController warmupController;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final long totalRamBytes;
    private DisplayCapabilities displayCapabilities;
    private boolean displayCapabilitiesResolved;

    private ExoPlayer player;
    private VistaClip currentClip;
    private QualityTier currentTier;
    private int attemptsForClip = 0;
    private int playGeneration = 0;
    private boolean awaitingFirstFrame = false;
    private boolean recoveryTriggeredForAttempt = false;
    private boolean paused = false;
    private boolean released = false;
    private boolean codecFailureObserved = false;
    private boolean frameRateApplied = false;

    private final Runnable firstFrameTimeoutTask = () -> {
        if (!released && !paused && awaitingFirstFrame && !recoveryTriggeredForAttempt) {
            handlePlaybackFailure(playGeneration);
        }
    };

    private final Player.Listener playerListener = new Player.Listener() {
        @Override
        public void onRenderedFirstFrame() {
            if (released) {
                return;
            }
            awaitingFirstFrame = false;
            cancelFirstFrameTimeout();
            maybeApplySurfaceFrameRate();
            if (!paused && currentClip != null) {
                warmupController.onFirstFrameRendered(
                        queue.peekUpcoming(currentClip.id, VistaWarmupPolicy.MAX_LOOKAHEAD),
                        currentDisplayCapabilities(),
                        codecFailureObserved);
            }
            if (listener != null && currentClip != null && currentTier != null) {
                listener.onFirstFrameRendered(currentClip, currentTier);
            }
        }

        @Override
        public void onPlaybackStateChanged(int playbackState) {
            if (!released && !paused && playbackState == Player.STATE_ENDED) {
                advanceAfterCompletion();
            }
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            if (released) {
                return;
            }
            if (isDecoderError(error)) {
                codecFailureObserved = true;
            }
            handlePlaybackFailure(playGeneration);
        }
    };

    public VistaPlayerEngine(
            Context context, SurfaceView surfaceView, VistaSettings settings, Listener listener) {
        this(context, surfaceView, new VistaCacheManager(
                Objects.requireNonNull(context, "context"),
                Objects.requireNonNull(settings, "settings").cacheCapBytes()),
                true, settings, listener);
    }

    public VistaPlayerEngine(
            Context context, SurfaceView surfaceView, VistaCacheManager cacheManager,
            VistaSettings settings, Listener listener) {
        this(context, surfaceView, cacheManager, false, settings, listener);
    }

    private VistaPlayerEngine(
            Context context, SurfaceView surfaceView, VistaCacheManager cacheManager,
            boolean ownsCache, VistaSettings settings, Listener listener) {
        Context appContext = Objects.requireNonNull(context, "context").getApplicationContext();
        this.surfaceView = Objects.requireNonNull(surfaceView, "surfaceView");
        this.cacheManager = Objects.requireNonNull(cacheManager, "cacheManager");
        this.ownsCache = ownsCache;
        this.settings = Objects.requireNonNull(settings, "settings");
        this.listener = listener;
        this.warmupController = new VistaWarmupController(cacheManager, settings);
        this.totalRamBytes = VistaPlaybackProfile.readTotalRamBytes(appContext);
        Display display = VistaPlaybackProfile.resolveDisplay(context, surfaceView);
        this.displayCapabilities = VistaPlaybackProfile.detectDisplayCapabilities(display);
        this.displayCapabilitiesResolved = display != null;
        this.player = createPlayer(appContext);
    }

    private ExoPlayer createPlayer(Context appContext) {
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build();
        int afrStrategy = settings.afrEnabled()
                ? C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
                : C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF;
        ExoPlayer exo = new ExoPlayer.Builder(appContext)
                .setAudioAttributes(attrs, false)
                .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING)
                .setVideoChangeFrameRateStrategy(afrStrategy)
                .build();
        exo.setVolume(0f);
        exo.setRepeatMode(Player.REPEAT_MODE_OFF);
        TrackSelectionParameters tracks = exo.getTrackSelectionParameters()
                .buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build();
        exo.setTrackSelectionParameters(tracks);
        exo.setVideoSurfaceView(surfaceView);
        exo.addListener(playerListener);
        return exo;
    }

    /** Replaces the active playlist, optionally shuffling and matching local day/night. */
    public void setPlaylist(List<VistaClip> clips, boolean shuffle) {
        TimeOfDay preferred = settings.dayNightMatch()
                ? (SuishiDates.isNight(ZonedDateTime.now()) ? TimeOfDay.NIGHT : TimeOfDay.DAY)
                : null;
        setPlaylist(clips, shuffle, preferred);
    }

    /** Replaces the active playlist with an explicit optional day/night ordering hint. */
    public void setPlaylist(List<VistaClip> clips, boolean shuffle, TimeOfDay preferredTimeOfDay) {
        playGeneration++;
        warmupController.resetSession();
        queue.setClips(clips, shuffle, preferredTimeOfDay);
    }

    /** Starts playback, preferring the earliest compatible cached clip for instant startup. */
    public void start() {
        if (released) {
            return;
        }
        paused = false;
        queue.resetFailures();
        if (queue.isEmpty()) {
            notifyUnavailable();
            return;
        }
        final boolean offlineOnly = settings.offlineOnly();
        final int gen = ++playGeneration;
        cacheManager.queryCachedMapAsync(queue.snapshot(), cachedMap -> {
            if (released || gen != playGeneration) {
                return;
            }
            VistaPlaylistQueue.CacheLookup playableLookup = playableCachedLookup(cachedMap, offlineOnly);
            VistaClip first = queue.selectInitialPreferCached(offlineOnly, playableLookup);
            if (first == null) {
                notifyUnavailable();
            } else {
                boolean preferCached = offlineOnly || !playableLookup.cachedTiersFor(first).isEmpty();
                startClip(first, preferCached, cachedMap);
            }
        });
    }

    /** Explicitly plays {@code clip}, resetting per-pass retry tracking. */
    public void playClip(VistaClip clip) {
        if (released || clip == null) {
            return;
        }
        paused = false;
        queue.resetFailures();
        queue.focusClipIfPresent(clip.id);
        boolean offlineOnly = settings.offlineOnly();
        if (!offlineOnly) {
            startClip(clip, false, Collections.emptyMap());
            return;
        }
        int gen = ++playGeneration;
        cacheManager.queryCachedMapAsync(clipsIncluding(clip), cachedMap -> {
            if (released || gen != playGeneration) {
                return;
            }
            startClip(clip, true, cachedMap);
        });
    }

    /** Skips relative to the current clip with wrap-around ({@code +1} next, {@code -1} prev). */
    public void skip(int delta) {
        if (released || queue.isEmpty()) {
            return;
        }
        paused = false;
        warmupController.cancelPendingAndActive();
        queue.resetFailures();
        boolean offlineOnly = settings.offlineOnly();
        if (!offlineOnly) {
            VistaClip next = queue.skip(delta, false, unused -> Collections.emptySet());
            if (next == null) {
                notifyUnavailable();
            } else {
                startClip(next, false, Collections.emptyMap());
            }
            return;
        }
        int gen = ++playGeneration;
        cacheManager.queryCachedMapAsync(queue.snapshot(), cachedMap -> {
            if (released || gen != playGeneration) {
                return;
            }
            VistaClip next = queue.skip(delta, true, playableCachedLookup(cachedMap));
            if (next == null) {
                notifyUnavailable();
            } else {
                startClip(next, true, cachedMap);
            }
        });
    }

    /** Pauses playback and stops the first-frame timeout until {@link #resume()}. */
    public void pause() {
        if (released) {
            return;
        }
        paused = true;
        cancelFirstFrameTimeout();
        warmupController.cancelPendingAndActive();
        if (player != null) {
            player.pause();
        }
    }

    /** Resumes playback and restarts the first-frame timeout if still awaiting a first frame. */
    public void resume() {
        if (released) {
            return;
        }
        paused = false;
        if (player != null) {
            player.play();
            if (currentClip != null && awaitingFirstFrame) {
                scheduleFirstFrameTimeout();
            } else if (currentClip != null) {
                warmupController.onFirstFrameRendered(
                        queue.peekUpcoming(currentClip.id, VistaWarmupPolicy.MAX_LOOKAHEAD),
                        currentDisplayCapabilities(),
                        codecFailureObserved);
            }
        }
    }

    /** Releases the ExoPlayer instance, surface binding, pending callbacks, and owned cache. */
    public void release() {
        if (released) {
            return;
        }
        released = true;
        playGeneration++;
        awaitingFirstFrame = false;
        cancelFirstFrameTimeout();
        warmupController.release();
        resetSurfaceFrameRateIfNeeded();
        if (player != null) {
            player.removeListener(playerListener);
            player.clearVideoSurfaceView(surfaceView);
            player.release();
            player = null;
        }
        if (ownsCache) {
            cacheManager.release();
        }
    }

    public VistaClip currentClip() { return currentClip; }
    public QualityTier currentTier() { return currentTier; }
    public long currentPositionMs() { return released || player == null ? 0L : Math.max(0L, player.getCurrentPosition()); }
    public boolean isPlaying() { return !released && player != null && player.isPlaying(); }
    public boolean isCodecFailureObserved() { return codecFailureObserved; }
    public VistaCacheManager cacheManager() { return cacheManager; }

    public boolean isDualPrebufferAllowed() {
        return VistaPlaybackProfile.allowDualPrebuffer(
                totalRamBytes, settings.dualPrebufferEnabled(), codecFailureObserved);
    }

    private void startClip(VistaClip clip, boolean preferCached, Map<String, Set<QualityTier>> cachedMap) {
        boolean offlineOnly = settings.offlineOnly();
        DisplayCapabilities caps = currentDisplayCapabilities();
        Set<QualityTier> cachedForClip = tiersFor(cachedMap, clip);
        QualityTier tier = policy.selectSessionTier(
                clip, QualityMode.fromSetting(settings.qualityMode()),
                caps.supportsHdr, caps.supportsDolbyVision, caps.supportsHevc10Bit,
                offlineOnly, preferCached, cachedForClip, codecFailureObserved);
        if (tier == null) {
            queue.markFailed(clip.id);
            advanceToFallbackClip(preferCached || offlineOnly, cachedMap);
            return;
        }
        attemptsForClip = 0;
        prepareClip(clip, tier, offlineOnly);
    }

    private void prepareClip(VistaClip clip, QualityTier tier, boolean offlineOnly) {
        if (released || player == null) {
            return;
        }
        playGeneration++;
        recoveryTriggeredForAttempt = false;
        warmupController.cancelPendingAndActive();
        String url = clip.urlForTier(tier);
        if (!VistaCatalog.isAllowedUrl(url)) {
            currentClip = clip;
            currentTier = tier;
            handlePlaybackFailure(playGeneration);
            return;
        }
        awaitingFirstFrame = true;
        currentClip = clip;
        currentTier = tier;
        MediaItem item = new MediaItem.Builder()
                .setUri(Uri.parse(url))
                .setCustomCacheKey(VistaCacheManager.cacheKeyFor(clip, tier))
                .build();
        MediaSource source = new DefaultMediaSourceFactory(cacheManager.dataSourceFactory(offlineOnly))
                .createMediaSource(item);
        player.setMediaSource(source);
        player.prepare();
        player.setPlayWhenReady(!paused);
        if (!paused) {
            scheduleFirstFrameTimeout();
        }
        if (listener != null) {
            listener.onClipChanged(clip, tier);
        }
    }

    private void handlePlaybackFailure(int generation) {
        if (released || generation != playGeneration || recoveryTriggeredForAttempt
                || currentClip == null) {
            return;
        }
        recoveryTriggeredForAttempt = true;
        awaitingFirstFrame = false;
        cancelFirstFrameTimeout();
        attemptsForClip++;
        final int queryGen = ++playGeneration;
        final VistaClip failedClip = currentClip;
        final QualityTier failedTier = currentTier;
        final int attempts = attemptsForClip;
        final boolean offlineOnly = settings.offlineOnly();

        cacheManager.queryCachedMapAsync(clipsIncluding(failedClip), cachedMap -> {
            if (released || queryGen != playGeneration || currentClip != failedClip) {
                return;
            }
            VistaPlaylistQueue.CacheLookup lookup = lookupFrom(cachedMap);
            boolean hasCachedAlt = queue.hasCachedAlternative(failedClip, failedTier, lookup);
            FallbackDecision decision = policy.onFailure(failedTier, attempts, hasCachedAlt);
            if (decision.action == FallbackAction.SWITCH_TIER) {
                QualityTier nextTier = selectFallbackTier(
                        failedClip, failedTier, offlineOnly, decision.preferCached, lookup);
                if (nextTier != null) {
                    if (listener != null) {
                        listener.onTierFallback(failedClip, failedTier, nextTier);
                    }
                    prepareClip(failedClip, nextTier, offlineOnly);
                    return;
                }
            }
            queue.markFailed(failedClip.id);
            advanceToFallbackClip(decision.preferCached || offlineOnly, cachedMap);
        });
    }

    private QualityTier selectFallbackTier(
            VistaClip clip, QualityTier current, boolean offlineOnly,
            boolean preferCached, VistaPlaylistQueue.CacheLookup lookup) {
        Set<QualityTier> cached = lookup.cachedTiersFor(clip);
        if (preferCached) {
            QualityTier cachedLower = policy.nextFallbackTier(clip, current, true, cached);
            if (cachedLower != null) {
                return cachedLower;
            }
        }
        return offlineOnly ? null : policy.nextFallbackTier(clip, current, false, cached);
    }

    private void advanceAfterCompletion() {
        if (queue.isEmpty()) {
            return;
        }
        queue.resetFailures();
        boolean offlineOnly = settings.offlineOnly();
        if (!offlineOnly) {
            VistaClip next = queue.selectNext(false, false, unused -> Collections.emptySet());
            if (next == null) {
                notifyUnavailable();
            } else {
                startClip(next, false, Collections.emptyMap());
            }
            return;
        }
        int gen = ++playGeneration;
        cacheManager.queryCachedMapAsync(queue.snapshot(), cachedMap -> {
            if (released || gen != playGeneration) {
                return;
            }
            VistaClip next = queue.selectNext(true, true, playableCachedLookup(cachedMap));
            if (next == null) {
                notifyUnavailable();
            } else {
                startClip(next, true, cachedMap);
            }
        });
    }

    private void advanceToFallbackClip(boolean preferCached, Map<String, Set<QualityTier>> cachedMap) {
        VistaClip next = queue.selectNext(preferCached, settings.offlineOnly(),
                playableCachedLookup(cachedMap, settings.offlineOnly()));
        if (next == null) {
            notifyUnavailable();
            return;
        }
        startClip(next, preferCached, cachedMap);
    }

    private List<VistaClip> clipsIncluding(VistaClip clip) {
        List<VistaClip> all = queue.snapshot();
        if (clip != null) {
            boolean found = false;
            for (VistaClip item : all) {
                if (item.id.equals(clip.id)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                all.add(clip);
            }
        }
        return all;
    }

    private VistaPlaylistQueue.CacheLookup playableCachedLookup(Map<String, Set<QualityTier>> map) {
        return playableCachedLookup(map, true);
    }

    private VistaPlaylistQueue.CacheLookup playableCachedLookup(Map<String, Set<QualityTier>> map, boolean offlineOnly) {
        DisplayCapabilities caps = currentDisplayCapabilities();
        return playableCachedLookup(policy, QualityMode.fromSetting(settings.qualityMode()),
                caps.supportsHdr, caps.supportsDolbyVision, caps.supportsHevc10Bit, offlineOnly, codecFailureObserved, map);
    }

    static VistaPlaylistQueue.CacheLookup playableCachedLookup(
            VistaQualityPolicy policy, QualityMode mode, boolean supportsHdr, boolean supportsDolbyVision,
            boolean supportsHevc10Bit, boolean offlineOnly, boolean codecFailureObserved, Map<String, Set<QualityTier>> map) {
        return clip -> {
            Set<QualityTier> cached = tiersFor(map, clip);
            if (cached.isEmpty()) return Collections.emptySet();
            QualityTier playable = policy.selectSessionTier(clip, mode, supportsHdr, supportsDolbyVision,
                    supportsHevc10Bit, offlineOnly, true, cached, codecFailureObserved);
            return (playable == null || (!offlineOnly && !cached.contains(playable)))
                    ? Collections.emptySet() : Collections.singleton(playable);
        };
    }

    private static VistaPlaylistQueue.CacheLookup lookupFrom(Map<String, Set<QualityTier>> map) {
        return clip -> tiersFor(map, clip);
    }

    private static Set<QualityTier> tiersFor(Map<String, Set<QualityTier>> map, VistaClip clip) {
        if (map == null || clip == null) {
            return Collections.emptySet();
        }
        Set<QualityTier> tiers = map.get(clip.id);
        return tiers != null ? tiers : Collections.emptySet();
    }

    private void notifyUnavailable() {
        awaitingFirstFrame = false;
        cancelFirstFrameTimeout();
        if (player != null) {
            player.stop();
        }
        if (listener != null) {
            listener.onAllClipsUnavailable();
        }
    }

    private void scheduleFirstFrameTimeout() {
        cancelFirstFrameTimeout();
        mainHandler.postDelayed(firstFrameTimeoutTask, VistaPlaybackProfile.FIRST_FRAME_TIMEOUT_MS);
    }

    private void cancelFirstFrameTimeout() { mainHandler.removeCallbacks(firstFrameTimeoutTask); }

    private void maybeApplySurfaceFrameRate() {
        if (!settings.afrEnabled() || player == null) {
            return;
        }
        Format format = player.getVideoFormat();
        if (format != null && format.frameRate > 0f) {
            frameRateApplied = VistaPlaybackProfile.applySurfaceFrameRate(surfaceView, format.frameRate);
        }
    }

    private void resetSurfaceFrameRateIfNeeded() {
        if (frameRateApplied) {
            VistaPlaybackProfile.applySurfaceFrameRate(surfaceView, 0f);
            frameRateApplied = false;
        }
    }

    private DisplayCapabilities currentDisplayCapabilities() {
        if (!displayCapabilitiesResolved) {
            Display attached = surfaceView.getDisplay();
            if (attached != null) {
                displayCapabilities = VistaPlaybackProfile.detectDisplayCapabilities(attached);
                displayCapabilitiesResolved = true;
            }
        }
        return displayCapabilities;
    }

    private static boolean isDecoderError(PlaybackException error) {
        if (error == null) {
            return false;
        }
        int code = error.errorCode;
        return code == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                || code == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED
                || code == PlaybackException.ERROR_CODE_DECODING_FAILED
                || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED
                || code == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES;
    }
}
