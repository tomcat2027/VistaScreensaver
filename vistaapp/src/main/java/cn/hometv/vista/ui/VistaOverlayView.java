package cn.hometv.vista.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import cn.hometv.vista.R;
import cn.hometv.vista.calendar.SuishiDates;
import cn.hometv.vista.data.VistaCatalog;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.poi.PoiCaption;
import cn.hometv.vista.poi.PoiDictionary;
import cn.hometv.vista.poi.PoiLang;
import cn.hometv.vista.poi.PoiTimelineResolver;

import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Full-screen borderless Apple TV-style overlay positioned above the {@link android.view.SurfaceView}.
 *
 * <p>Uses {@link VistaOverlayAssets} for off-main loading, keeps {@link SuishiDates} strictly on
 * the main thread, renders pure white floating typography with glyph-hugging contour halos (zero
 * glass boxes, zero dark text-row scrims, zero {@code saveLayerAlpha}, zero GPU {@code clipPath}).
 */
@SuppressLint("ViewConstructor")
public final class VistaOverlayView extends FrameLayout {
    public interface PositionProvider {
        long currentPositionMs();
    }

    public interface CatalogCallback {
        void onCatalogLoaded(VistaCatalog catalog);
    }

    private static final long TICK_INTERVAL_MS = 1_000L;
    private static final long POI_FADE_MS = 240L;
    private static final long STATUS_HINT_VISIBLE_MS = 2_200L;
    private static final long STATUS_HINT_FADE_MS = 320L;
    private static final int INK_WHITE = 0xFFFFFFFF;
    private static final int INK_SECONDARY = 0xE6FFFFFF;
    private static final int INK_TERTIARY = 0xCCFFFFFF;

    private final float density;
    private final VistaSettings settings;
    private final VistaOverlayAssets assetLoader = new VistaOverlayAssets();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicBoolean released = new AtomicBoolean(false);

    private final FrameLayout driftContainer;
    private final int basePadX, basePadY;
    private int lastPadLeft, lastPadTop, lastPadRight, lastPadBottom;
    private final LinearLayout clockBlock, weatherBlock, musicBlock, rightStack, poiBlock;
    private final TextView clockView, dateView, festivalView;
    private final TextView weatherTempView, weatherMetaView, musicTitleView, musicMetaView;
    private final TextView poiTitleView, poiSubtitleView;
    private final TextView statusHintView;

    private VistaOverlaySnapshot snapshot = VistaOverlaySnapshot.empty();
    private OverlayPreset currentPreset = OverlayPreset.CINEMA;
    private PositionProvider positionProvider;
    private VistaClip currentClip;
    private PoiTimelineResolver poiResolver = new PoiTimelineResolver(PoiDictionary.EMPTY);
    private SuishiDates suishiDates; // Main thread only.

    private boolean active = false;
    private long sessionStartElapsedMs = 0L;
    private String lastTimeText = "", lastDateText = "", lastFestivalText = "";
    private LocalDate lastCalendarDate;
    private PoiCaption lastPoiCaption;
    private PoiCaption animatingToPoiCaption;
    private boolean unavailableNoticeActive;
    private int poiTransitionGen = 0;

    private final Runnable tickTask = new Runnable() {
        @Override
        public void run() {
            if (!active || released.get()) {
                return;
            }
            updateTick();
            mainHandler.postDelayed(this, TICK_INTERVAL_MS);
        }
    };

    private final Runnable hideHintTask = this::hideHint;

    public VistaOverlayView(Context context, VistaSettings settings) {
        super(context);
        this.settings = Objects.requireNonNull(settings, "settings");
        this.density = context.getResources().getDisplayMetrics().density;
        setFocusable(false);
        setClickable(false);
        setClipChildren(false);
        setClipToPadding(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        driftContainer = new FrameLayout(context);
        driftContainer.setClipChildren(false);
        driftContainer.setClipToPadding(false);
        basePadX = dp(56);
        basePadY = dp(46);
        lastPadLeft = lastPadRight = basePadX;
        lastPadTop = lastPadBottom = basePadY;
        driftContainer.setPadding(basePadX, basePadY, basePadX, basePadY);
        addView(driftContainer, VistaOverlayUiKit.matchParent());

        clockView = VistaOverlayUiKit.text(context, 46f, INK_WHITE, "sans-serif-light", false);
        clockView.setFontFeatureSettings("tnum");
        dateView = VistaOverlayUiKit.text(context, 14f, INK_SECONDARY, "sans-serif", true);
        festivalView = VistaOverlayUiKit.text(context, 12.5f, INK_TERTIARY, "sans-serif-medium", true);
        festivalView.setVisibility(View.GONE);
        clockBlock = VistaOverlayUiKit.column(context, density, Gravity.END, clockView, dateView, 2, festivalView, 3);
        driftContainer.addView(clockBlock, VistaOverlayUiKit.frameParams(Gravity.BOTTOM | Gravity.END));

        rightStack = new LinearLayout(context);
        rightStack.setOrientation(LinearLayout.VERTICAL);
        rightStack.setGravity(Gravity.END);
        rightStack.setClipChildren(false);
        rightStack.setClipToPadding(false);
        weatherTempView = VistaOverlayUiKit.text(context, 28f, INK_WHITE, "sans-serif-light", true);
        weatherTempView.setFontFeatureSettings("tnum");
        weatherMetaView = VistaOverlayUiKit.text(context, 13f, INK_SECONDARY, "sans-serif", true);
        weatherBlock = VistaOverlayUiKit.column(context, density, Gravity.END, weatherTempView, weatherMetaView, 2, null, 0);
        weatherBlock.setVisibility(View.GONE);
        rightStack.addView(weatherBlock, VistaOverlayUiKit.wrapLinear());

        musicTitleView = VistaOverlayUiKit.text(context, 15f, INK_WHITE, "sans-serif-medium", true);
        musicTitleView.setMaxWidth(dp(300));
        musicMetaView = VistaOverlayUiKit.text(context, 12.5f, INK_SECONDARY, "sans-serif", true);
        musicMetaView.setMaxWidth(dp(300));
        musicBlock = VistaOverlayUiKit.column(context, density, Gravity.END, musicTitleView, musicMetaView, 2, null, 0);
        musicBlock.setVisibility(View.GONE);
        LinearLayout.LayoutParams musicLp = VistaOverlayUiKit.wrapLinear();
        musicLp.topMargin = dp(12);
        rightStack.addView(musicBlock, musicLp);
        rightStack.setVisibility(View.GONE);
        driftContainer.addView(rightStack, VistaOverlayUiKit.frameParams(Gravity.TOP | Gravity.END));

        poiTitleView = VistaOverlayUiKit.text(context, 24f, INK_WHITE, "sans-serif-medium", true);
        poiTitleView.setMaxWidth(dp(480));
        poiSubtitleView = VistaOverlayUiKit.text(context, 14.5f, INK_SECONDARY, "sans-serif", false);
        poiSubtitleView.setMaxWidth(dp(480));
        poiSubtitleView.setMaxLines(2);
        poiSubtitleView.setEllipsize(TextUtils.TruncateAt.END);
        poiBlock = VistaOverlayUiKit.column(context, density, Gravity.START, poiTitleView, poiSubtitleView, 5, null, 0);
        poiBlock.setVisibility(View.GONE);
        driftContainer.addView(poiBlock, VistaOverlayUiKit.frameParams(Gravity.BOTTOM | Gravity.START));

        statusHintView = VistaOverlayUiKit.text(context, 15f, INK_WHITE, "sans-serif-medium", true);
        statusHintView.setVisibility(View.GONE);
        statusHintView.setAlpha(0f);
        driftContainer.addView(statusHintView, VistaOverlayUiKit.frameParams(Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        applyTypographyStyle();
        applySnapshot(VistaOverlaySnapshot.empty());
    }

    public void applySnapshot(VistaOverlaySnapshot nextSnapshot) {
        this.snapshot = nextSnapshot != null ? nextSnapshot : VistaOverlaySnapshot.empty();
        this.currentPreset = this.snapshot.resolvePreset(settings.overlayPreset());
        bindSnapshotBlocks();
        applyPresetLayout(currentPreset);
        updateCalendar(LocalDate.now());
        updatePoi(false);
    }

    public void setPositionProvider(PositionProvider provider) {
        this.positionProvider = provider;
    }

    public void setCurrentClip(VistaClip clip) {
        this.currentClip = clip;
        if (clip != null && unavailableNoticeActive) {
            unavailableNoticeActive = false;
            mainHandler.removeCallbacks(hideHintTask);
            statusHintView.animate().cancel();
            statusHintView.setAlpha(0f);
            statusHintView.setVisibility(View.GONE);
        }
        updatePoi(active && !snapshot.reduceMotion);
    }

    public void showUnavailableNotice() {
        unavailableNoticeActive = true;
        showHint(getResources().getString(R.string.vista_unavailable), true);
    }

    public OverlayPreset cyclePreset(int delta) {
        OverlayPreset next = VistaOverlayPolicy.nextPreset(currentPreset, delta);
        currentPreset = next;
        settings.setOverlayPreset(next.wireKey());
        applyPresetLayout(next);
        updateCalendar(LocalDate.now());
        updatePoi(false);
        showHint(presetLabel(next), false);
        return next;
    }

    public void loadAssetsAsync(CatalogCallback callback) {
        if (released.get()) {
            return;
        }
        assetLoader.loadAsync(getContext().getApplicationContext().getAssets(), data -> {
            if (released.get()) {
                return;
            }
            poiResolver = new PoiTimelineResolver(data.poiDictionary);
            updateCalendar(LocalDate.now());
            updatePoi(active && !snapshot.reduceMotion);
            if (callback != null) {
                callback.onCatalogLoaded(data.catalog);
            }
        });
    }

    public void start() {
        if (released.get() || active) {
            return;
        }
        active = true;
        sessionStartElapsedMs = SystemClock.elapsedRealtime();
        updateTick();
        mainHandler.removeCallbacks(tickTask);
        mainHandler.postDelayed(tickTask, TICK_INTERVAL_MS);
    }

    public void stop() {
        active = false;
        poiTransitionGen++;
        animatingToPoiCaption = null;
        lastPoiCaption = null;
        mainHandler.removeCallbacks(tickTask);
        mainHandler.removeCallbacks(hideHintTask);
        poiTitleView.animate().cancel();
        poiSubtitleView.animate().cancel();
        poiTitleView.setAlpha(1f);
        poiSubtitleView.setAlpha(1f);
        statusHintView.animate().cancel();
        restoreOrClearHint();
        applyDriftPadding(basePadX, basePadY, basePadX, basePadY);
    }

    public void release() {
        if (!released.compareAndSet(false, true)) {
            return;
        }
        stop();
        positionProvider = null;
        assetLoader.release();
    }

    private void updateTick() {
        String pattern = DateFormat.is24HourFormat(getContext()) ? "HH:mm" : "h:mm";
        String timeText = new SimpleDateFormat(pattern, Locale.getDefault()).format(new Date());
        if (!timeText.equals(lastTimeText)) {
            lastTimeText = timeText;
            clockView.setText(timeText);
        }
        LocalDate today = LocalDate.now();
        if (!today.equals(lastCalendarDate)) {
            updateCalendar(today);
        }
        updatePoi(active && !snapshot.reduceMotion);
        if (!settings.burnInDrift() || snapshot.reduceMotion) {
            applyDriftPadding(basePadX, basePadY, basePadX, basePadY);
            return;
        }
        long elapsed = Math.max(0L, SystemClock.elapsedRealtime() - sessionStartElapsedMs);
        float[] offset = VistaOverlayPolicy.burnInOffsetPx(elapsed, density);
        int[] pad = VistaOverlayPolicy.burnInPaddingPx(basePadX, basePadY, offset[0], offset[1]);
        applyDriftPadding(pad[0], pad[1], pad[2], pad[3]);
    }

    // Move during layout to keep the overlay aligned with its SurfaceView sibling.
    private void applyDriftPadding(int left, int top, int right, int bottom) {
        if (left == lastPadLeft && top == lastPadTop
                && right == lastPadRight && bottom == lastPadBottom) {
            return;
        }
        driftContainer.setPadding(left, top, right, bottom);
        lastPadLeft = left;
        lastPadTop = top;
        lastPadRight = right;
        lastPadBottom = bottom;
    }

    private void updateCalendar(LocalDate today) {
        if (!today.equals(lastCalendarDate)) {
            lastCalendarDate = today;
            if (suishiDates == null) {
                suishiDates = new SuishiDates();
            }
            SuishiDates.Day day = suishiDates.read(today, ZoneId.systemDefault());
            Locale locale = Locale.getDefault();
            String pattern = "zh".equalsIgnoreCase(locale.getLanguage())
                    ? "M月d日 EEEE"
                    : DateFormat.getBestDateTimePattern(locale, "MMMdEEEE");
            String gregorian = new SimpleDateFormat(pattern, locale).format(new Date());
            String dateLine = day.lunar.isEmpty() ? gregorian : gregorian + "  ·  " + day.lunar;
            if (!dateLine.equals(lastDateText)) {
                lastDateText = dateLine;
                dateView.setText(dateLine);
            }
            lastFestivalText = !day.festivals.isEmpty()
                    ? day.festivals.get(0) : (day.termDay ? day.term : "");
            festivalView.setText(lastFestivalText);
        }
        boolean ambient = currentPreset == OverlayPreset.AMBIENT;
        dateView.setVisibility(currentPreset == OverlayPreset.PURE ? View.GONE : View.VISIBLE);
        festivalView.setVisibility(ambient && !lastFestivalText.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void updatePoi(boolean animate) {
        if (currentPreset == OverlayPreset.PURE) {
            poiTransitionGen++;
            animatingToPoiCaption = null;
            lastPoiCaption = null;
            poiTitleView.animate().cancel();
            poiSubtitleView.animate().cancel();
            poiTitleView.setAlpha(1f);
            poiSubtitleView.setAlpha(1f);
            poiBlock.setVisibility(View.GONE);
            return;
        }
        PoiLang lang = PoiLang.fromCode(settings.poiLanguage());
        long posMs = positionProvider != null ? positionProvider.currentPositionMs() : 0L;
        PoiCaption next = poiResolver.resolve(currentClip, posMs, lang);
        boolean showSubtitle = !next.subtitle.isEmpty();
        boolean blockMatches = poiBlock.getVisibility() == (next.isEmpty() ? View.GONE : View.VISIBLE);
        boolean subMatches = next.isEmpty() || (poiSubtitleView.getVisibility() == View.VISIBLE) == showSubtitle;
        if (animatingToPoiCaption != null) {
            if (next.equals(animatingToPoiCaption)) return;
        } else if (next.equals(lastPoiCaption) && blockMatches && subMatches) {
            return;
        }
        final int gen = ++poiTransitionGen;
        poiTitleView.animate().cancel();
        poiSubtitleView.animate().cancel();
        if (next.isEmpty()) {
            animatingToPoiCaption = null;
            lastPoiCaption = next;
            poiTitleView.setAlpha(1f);
            poiSubtitleView.setAlpha(1f);
            poiBlock.setVisibility(View.GONE);
            return;
        }
        if (!animate) {
            animatingToPoiCaption = null;
            lastPoiCaption = next;
            applyPoiText(next, showSubtitle, false);
            return;
        }
        animatingToPoiCaption = next;
        if (poiBlock.getVisibility() != View.VISIBLE) {
            fadeInPoi(gen, next, showSubtitle);
            return;
        }
        // Animate leaf TextViews directly — avoids parent ViewGroup saveLayerAlpha.
        poiTitleView.animate().alpha(0f).setDuration(POI_FADE_MS / 2).withEndAction(() -> {
            if (released.get() || gen != poiTransitionGen || !active) return;
            fadeInPoi(gen, next, showSubtitle);
        }).start();
        if (poiSubtitleView.getVisibility() == View.VISIBLE) {
            poiSubtitleView.animate().alpha(0f).setDuration(POI_FADE_MS / 2).start();
        }
    }

    private void fadeInPoi(int gen, PoiCaption caption, boolean showSubtitle) {
        lastPoiCaption = caption;
        applyPoiText(caption, showSubtitle, true);
        poiTitleView.animate().alpha(1f).setDuration(POI_FADE_MS).withEndAction(() -> {
            if (gen == poiTransitionGen) animatingToPoiCaption = null;
        }).start();
        if (showSubtitle) poiSubtitleView.animate().alpha(1f).setDuration(POI_FADE_MS).start();
    }

    private void applyPoiText(PoiCaption caption, boolean showSubtitle, boolean startHidden) {
        float initialAlpha = startHidden ? 0f : 1f;
        poiTitleView.setText(caption.title);
        poiTitleView.setAlpha(initialAlpha);
        poiSubtitleView.setVisibility(showSubtitle ? View.VISIBLE : View.GONE);
        if (showSubtitle) {
            poiSubtitleView.setText(caption.subtitle);
            poiSubtitleView.setAlpha(initialAlpha);
        } else {
            poiSubtitleView.setAlpha(1f);
        }
        poiBlock.setVisibility(View.VISIBLE);
    }

    private void bindSnapshotBlocks() {
        if (snapshot.hasWeather()) {
            weatherTempView.setText(snapshot.weatherTemp.isEmpty() ? "--" : snapshot.weatherTemp);
            String meta = VistaOverlayUiKit.joinNonEmpty(" · ", snapshot.weatherCity, snapshot.weatherRange);
            weatherMetaView.setText(meta);
            weatherMetaView.setVisibility(meta.isEmpty() ? View.GONE : View.VISIBLE);
        }
        if (snapshot.hasMusic()) {
            int titleRes = snapshot.musicPlaying
                    ? R.string.music_title_playing : R.string.music_title_paused;
            musicTitleView.setText(getResources().getString(titleRes, snapshot.musicTitle));
            String meta = VistaOverlayUiKit.joinNonEmpty(" · ", snapshot.musicAppLabel, snapshot.musicArtist);
            musicMetaView.setText(meta);
            musicMetaView.setVisibility(meta.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private void applyTypographyStyle() {
        VistaOverlayUiKit.styleGroup(INK_WHITE, clockView, weatherTempView, musicTitleView, poiTitleView, statusHintView);
        VistaOverlayUiKit.styleGroup(INK_SECONDARY, dateView, weatherMetaView, musicMetaView, poiSubtitleView);
        VistaOverlayUiKit.styleGroup(INK_TERTIARY, festivalView);
    }

    private void applyPresetLayout(OverlayPreset preset) {
        boolean pure = preset == OverlayPreset.PURE;
        boolean ambient = preset == OverlayPreset.AMBIENT;

        clockBlock.setVisibility(pure ? View.GONE : View.VISIBLE);
        boolean showWeather = ambient && snapshot.hasWeather();
        boolean showMusic = ambient && snapshot.hasMusic();
        weatherBlock.setVisibility(showWeather ? View.VISIBLE : View.GONE);
        musicBlock.setVisibility(showMusic ? View.VISIBLE : View.GONE);
        rightStack.setVisibility(showWeather || showMusic ? View.VISIBLE : View.GONE);

        if (pure) {
            poiBlock.setVisibility(View.GONE);
            return;
        }

        int clockAlign = ambient ? Gravity.START : Gravity.END;
        clockBlock.setGravity(clockAlign);
        clockView.setGravity(clockAlign);
        dateView.setGravity(clockAlign);
        festivalView.setGravity(clockAlign);
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_SP, ambient ? 56f : 46f);
        VistaOverlayUiKit.setGravity(clockBlock, ambient
                ? (Gravity.TOP | Gravity.START)
                : (Gravity.BOTTOM | Gravity.END));
        VistaOverlayUiKit.setGravity(rightStack, Gravity.TOP | Gravity.END);
        VistaOverlayUiKit.setGravity(poiBlock, Gravity.BOTTOM | Gravity.START);
        applyTypographyStyle();
        dateView.setVisibility(View.VISIBLE);
        festivalView.setVisibility(ambient && !lastFestivalText.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void showHint(String message, boolean persistent) {
        if (released.get() || message == null || message.isEmpty()) return;
        mainHandler.removeCallbacks(hideHintTask);
        statusHintView.animate().cancel();
        statusHintView.setText(message);
        statusHintView.setVisibility(View.VISIBLE);
        if (snapshot.reduceMotion) {
            statusHintView.setAlpha(1f);
        } else {
            statusHintView.setAlpha(0f);
            statusHintView.animate().alpha(1f).setDuration(180L).start();
        }
        if (!persistent) mainHandler.postDelayed(hideHintTask, STATUS_HINT_VISIBLE_MS);
    }

    private void hideHint() {
        if (released.get()) return;
        if (snapshot.reduceMotion) {
            restoreOrClearHint();
            return;
        }
        statusHintView.animate().cancel();
        statusHintView.animate().alpha(0f).setDuration(STATUS_HINT_FADE_MS)
                .withEndAction(() -> {
                    if (!released.get()) restoreOrClearHint();
                }).start();
    }

    private void restoreOrClearHint() {
        if (unavailableNoticeActive) {
            statusHintView.setText(R.string.vista_unavailable);
            statusHintView.setAlpha(1f);
            statusHintView.setVisibility(View.VISIBLE);
        } else {
            statusHintView.setAlpha(0f);
            statusHintView.setVisibility(View.GONE);
        }
    }

    private String presetLabel(OverlayPreset preset) {
        int resId = preset == OverlayPreset.PURE ? R.string.preset_pure
                : preset == OverlayPreset.AMBIENT ? R.string.preset_ambient
                : R.string.preset_cinema;
        return getResources().getString(resId);
    }

    private int dp(int value) {
        return VistaOverlayUiKit.dp(density, value);
    }
}
