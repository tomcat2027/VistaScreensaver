package cn.hometv.vista.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.R;
import cn.hometv.vista.data.QualityTier;
import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaClip;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.playback.VistaPlaybackProfile;
import cn.hometv.vista.playback.VistaPlaybackProfile.DisplayCapabilities;
import cn.hometv.vista.playback.VistaQualityPolicy.QualityMode;
import cn.hometv.vista.ui.VistaHomePresenter.HomePresentationSnapshot;
import cn.hometv.vista.ui.VistaSettingsLogic.CategoryStats;
import cn.hometv.vista.ui.VistaSettingsLogic.Section;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cinema Stage TV home screen for Vista Screensaver (极境屏保).
 *
 * <p>Presents a full-bleed scenic backdrop, borderless Hero CTA, bottom 5-world visual strip,
 * and a right-anchored 3-tab preferences drawer — keeping D-pad focus effortless from a couch.
 */
@UnstableApi
public class VistaHomeActivity extends Activity implements VistaSettingsSections.Host {
    private static final long CLEAR_CONFIRM_RESET_MS = 4_000L;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final VistaOverlayAssets assetLoader = new VistaOverlayAssets();
    private final Map<VistaCategory, VistaSceneCardView> sceneCards =
            new EnumMap<>(VistaCategory.class);
    private final Map<VistaCategory, LinearLayout> categoryDownloadRows =
            new EnumMap<>(VistaCategory.class);

    private float density;
    private VistaSettings settings;
    private VistaSettingsActions actions;
    private VistaBackdropLoader backdropLoader;
    private DisplayCapabilities displayCaps = new DisplayCapabilities(false, false);

    private VistaStageBackdropView stageBackdrop;
    private TextView statusPillView, heroTitleView, heroSubtitleView, offlineHintView;
    private LinearLayout enterBtn, prefsBtn, stage, presetChipRow, cacheUsageRow;
    private VistaSettingsDrawer drawer;
    private VistaOverlayPreviewCard overlayPreview;

    private VistaCategory activeWorld = VistaCategory.EARTH;
    private List<VistaClip> allClips = Collections.emptyList();
    private boolean catalogLoaded = false;
    private boolean skipNextResumeRefresh = false;
    private Map<String, Set<QualityTier>> cachedByClipId = new HashMap<>();
    private long usedCacheBytes = 0L;
    private boolean backdropsTrimmed = false;
    private boolean resumed = false;
    private HomePresentationSnapshot currentSnapshot =
            VistaHomePresenter.build(Collections.emptyList(), Collections.emptySet(), false,
                    QualityMode.AUTO, false, false, true, Collections.emptyMap());
    private boolean clearConfirmPending = false;
    private Toast activeToast;

    private final Runnable resetClearConfirmTask = () -> {
        clearConfirmPending = false;
        refreshCacheUsageRow();
    };

    private final VistaSettingsActions.DownloadListener downloadListener =
            new VistaSettingsActions.DownloadListener() {
                @Override public void onProgress(VistaCategory c, int i, int t, long cb, long tb) {
                    if (!isInactive()) refreshCategoryDownloadRow(c);
                }
                @Override public void onClipCached(VistaClip clip, QualityTier tier, long usedBytes) {
                    if (isInactive()) return;
                    cachedByClipId.computeIfAbsent(clip.id, k -> EnumSet.noneOf(QualityTier.class)).add(tier);
                    usedCacheBytes = usedBytes;
                    refreshDynamicViews();
                }
                @Override public void onFinished(VistaCategory c, int failed, boolean cap, int evicted) {
                    if (isInactive()) return;
                    refreshCacheSnapshot();
                    if (evicted > 0) showToast(getString(R.string.download_evicted_toast, evicted));
                    else if (cap) showToast(getString(R.string.cache_cap_too_small));
                    else showToast(failed == 0 ? getString(R.string.download_complete_toast)
                            : getString(R.string.download_partial_toast, failed));
                }
                @Override public void onCancelled(VistaCategory c, boolean userInitiated) {
                    if (isInactive()) return;
                    refreshCategoryDownloadRow(c);
                    if (userInitiated) { refreshCacheSnapshot(); showToast(getString(R.string.download_cancelled_toast)); }
                }
                @Override public void onCapacityWarning(VistaCategory c, long estBytes, long capBytes) {
                    if (!isInactive()) showToast(getString(R.string.cache_cap_warning_est_toast,
                            VistaSettingsLogic.formatBytes(estBytes), VistaSettingsLogic.formatBytes(capBytes)));
                }
                @Override public void onAlreadyCached(VistaCategory c) {
                    if (!isInactive()) showToast(getString(R.string.download_already_cached_toast));
                }
            };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        settings = VistaSettings.from(this);
        actions = new VistaSettingsActions(this, settings.cacheCapBytes());
        backdropLoader = new VistaBackdropLoader(getAssets());
        displayCaps = VistaPlaybackProfile.detectDisplayCapabilities(
                VistaPlaybackProfile.resolveDisplay(this, null));

        buildCinemaStage();
        refreshHeroCopy(false);
        refreshSceneCards();
        refreshStatusPill();

        skipNextResumeRefresh = true;
        mainHandler.post(() -> { if (!isInactive() && enterBtn != null) enterBtn.requestFocus(); });
        reloadBackdrops();
        assetLoader.loadAsync(getAssets(), data -> {
            if (isInactive()) return;
            allClips = data != null && data.catalog != null ? data.catalog.clips() : Collections.emptyList();
            catalogLoaded = true; refreshDynamicViews(); refreshCacheSnapshot();
        });
    }
    @Override protected void onResume() {
        super.onResume(); resumed = true;
        if (backdropsTrimmed && backdropLoader != null) { backdropsTrimmed = false; reloadBackdrops(); }
        if (skipNextResumeRefresh) { skipNextResumeRefresh = false; return; }
        if (presetChipRow != null) VistaSettingsRows.updateChipSelection(presetChipRow, density, VistaSettingsLogic.indexOf(VistaSettingsLogic.PRESET_OPTIONS, settings.overlayPreset()));
        refreshOverlayPreview(); refreshDynamicViews();
        if (catalogLoaded) refreshCacheSnapshot();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && drawer != null && drawer.isShowing()) {
            if (event.getAction() == KeyEvent.ACTION_UP && drawer.isOpen()) drawer.close();
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_MENU
                && event.getAction() == KeyEvent.ACTION_UP && drawer != null) {
            if (drawer.isOpen()) drawer.close();
            else drawer.open(Section.PLAYBACK);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onPause() {
        resumed = false;
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (isFinishing() && actions != null) actions.cancelActiveDownloads();
        if (!isChangingConfigurations() && backdropLoader != null) {
            trimBackdrops(EnumSet.of(activeWorld));
        }
        super.onStop();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (backdropLoader == null) return;
        boolean dropAll = !resumed && (level >= TRIM_MEMORY_BACKGROUND
                || level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL);
        if (dropAll || level >= TRIM_MEMORY_UI_HIDDEN || level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            trimBackdrops(dropAll ? Collections.emptySet() : EnumSet.of(activeWorld));
        }
    }

    private void reloadBackdrops() {
        backdropLoader.preloadAll((category, bitmap) -> {
            if (isInactive() || bitmap == null) return;
            VistaSceneCardView card = sceneCards.get(category);
            if (card != null) card.setBackdrop(bitmap);
            if (category == activeWorld) {
                stageBackdrop.setBackdrop(bitmap, false);
                if (drawer != null) drawer.setPreviewBackdrop(bitmap);
            }
        });
    }

    private void trimBackdrops(Set<VistaCategory> keep) {
        for (Map.Entry<VistaCategory, VistaSceneCardView> entry : sceneCards.entrySet()) {
            if (!keep.contains(entry.getKey()) && entry.getValue() != null) entry.getValue().setBackdrop(null);
        }
        Bitmap kept = keep.contains(activeWorld) ? backdropLoader.getCached(activeWorld) : null;
        if (drawer != null) drawer.setPreviewBackdrop(kept);
        if (stageBackdrop != null) {
            if (keep.isEmpty()) stageBackdrop.clearReferences();
            else stageBackdrop.detachIfNot(kept);
        }
        backdropLoader.trimUnused(keep);
        if (keep.contains(activeWorld) && kept == null) reloadActiveWorldBackdrop();
        backdropsTrimmed = true;
    }
    private void reloadActiveWorldBackdrop() {
        backdropLoader.loadAsync(activeWorld, (c, bm) -> {
            if (isInactive() || bm == null) return;
            VistaSceneCardView card = sceneCards.get(c); if (card != null) card.setBackdrop(bm);
            if (c == activeWorld) { stageBackdrop.setBackdrop(bm, false); if (drawer != null) drawer.setPreviewBackdrop(bm); }
        });
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacksAndMessages(null);
        for (VistaSceneCardView card : sceneCards.values()) if (card != null) card.setBackdrop(null);
        if (drawer != null) drawer.setPreviewBackdrop(null);
        if (stageBackdrop != null) stageBackdrop.clearReferences();
        if (backdropLoader != null) { backdropLoader.release(); backdropLoader = null; }
        assetLoader.release();
        if (actions != null) { actions.release(); actions = null; }
        super.onDestroy();
    }

    private void buildCinemaStage() {
        FrameLayout root = new FrameLayout(this);
        noClip(root);
        root.setBackgroundColor(0xFF060A11);

        stageBackdrop = new VistaStageBackdropView(this);
        root.addView(stageBackdrop, matchParent());

        stage = new LinearLayout(this);
        stage.setOrientation(LinearLayout.VERTICAL);
        noClip(stage);
        stage.setPadding(dp(48), dp(28), dp(48), dp(24));

        // 1. Minimal Top Bar: glowing aurora brand mark on left, live inline status pill on right.
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout brandHeader = VistaSettingsRows.createBrandHeader(
                this, density, getString(R.string.app_name), "VISTA");
        topBar.addView(brandHeader, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        statusPillView = VistaSettingsRows.createText(
                this, 12.5f, VistaSettingsRows.INK_SECONDARY, false, true);
        statusPillView.setFontFeatureSettings("tnum");
        statusPillView.setPadding(dp(14), dp(6), dp(14), dp(6));
        statusPillView.setBackground(
                VistaSettingsRows.createRimDrawable(density, 14f, 0x1A0B1424, 0x33FFFFFF, 1f));
        topBar.addView(statusPillView);
        stage.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2. Center-left borderless Hero zone.
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        noClip(hero);
        hero.setPadding(0, dp(16), 0, dp(18));

        heroTitleView = new TextView(this);
        heroTitleView.setTextSize(38f);
        heroTitleView.setTextColor(0xFFFFFFFF);
        heroTitleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heroTitleView.setLetterSpacing(-0.02f);
        heroTitleView.setSingleLine(true);
        VistaGlassCard.applyTextHalo(heroTitleView, 0xFFFFFFFF);
        hero.addView(heroTitleView);

        heroSubtitleView = VistaSettingsRows.createText(
                this, 15.5f, VistaSettingsRows.INK_SECONDARY, false, false);
        heroSubtitleView.setMaxWidth(dp(460));
        heroSubtitleView.setLineSpacing(dp(3), 1f);
        hero.addView(heroSubtitleView, wrapLp(0, 8));

        offlineHintView = VistaSettingsRows.createText(
                this, 13f, VistaSettingsRows.INK_WARN, false, false);
        offlineHintView.setText(R.string.play_offline_empty_hint);
        offlineHintView.setVisibility(View.GONE);
        hero.addView(offlineHintView, wrapLp(0, 8));

        LinearLayout ctaRow = new LinearLayout(this);
        ctaRow.setOrientation(LinearLayout.HORIZONTAL);
        ctaRow.setGravity(Gravity.CENTER_VERTICAL);
        noClip(ctaRow);

        enterBtn = VistaSettingsRows.createHeroButton(
                this, density, getString(R.string.hero_enter_cta), true,
                () -> startActivity(new Intent(this, VistaPlayerActivity.class)));
        enterBtn.setId(View.generateViewId());
        ctaRow.addView(enterBtn);

        prefsBtn = VistaSettingsRows.createHeroButton(
                this, density, getString(R.string.hero_prefs_cta), false,
                () -> drawer.open(Section.PLAYBACK));
        prefsBtn.setId(View.generateViewId());
        ctaRow.addView(prefsBtn, wrapLp(12, 0));
        hero.addView(ctaRow, wrapLp(0, 22));

        stage.addView(hero, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // 3. Bottom 5-world visual poster strip.
        LinearLayout cardStrip = new LinearLayout(this);
        cardStrip.setOrientation(LinearLayout.HORIZONTAL);
        noClip(cardStrip);
        cardStrip.setPadding(0, dp(4), 0, dp(10));

        VistaCategory[] cats = VistaCategory.values();
        for (int i = 0; i < cats.length; i++) {
            final VistaCategory cat = cats[i];
            VistaSceneCardView card = new VistaSceneCardView(this, cat,
                    () -> onWorldFocused(cat),
                    () -> onWorldToggled(cat));
            card.setId(View.generateViewId());
            card.setNextFocusUpId(enterBtn.getId());
            sceneCards.put(cat, card);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(116), 1f);
            if (i > 0) lp.leftMargin = dp(12);
            cardStrip.addView(card, lp);
        }
        stage.addView(cardStrip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView remoteHint = VistaSettingsRows.createText(
                this, 12f, VistaSettingsRows.INK_MUTED, false, true);
        remoteHint.setText(R.string.stage_remote_hint);
        stage.addView(remoteHint, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(stage, matchParent());

        drawer = new VistaSettingsDrawer(this, this, new VistaSettingsDrawer.Callbacks() {
            @Override public void onOpenChanged(boolean open) {
                if (stage == null) return;
                stage.setDescendantFocusability(open
                        ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
                if (open) stage.clearFocus();
            }
            @Override public void onClosed() {
                resetClearConfirm();
                refreshDynamicViews();
                if (prefsBtn != null) prefsBtn.requestFocus();
            }
        });
        root.addView(drawer, matchParent());
        setContentView(root);
    }

    private void onWorldFocused(VistaCategory cat) {
        activeWorld = cat;
        refreshHeroCopy(true);
        Bitmap cached = backdropLoader.getCached(cat);
        if (cached != null) {
            VistaSceneCardView card = sceneCards.get(cat); if (card != null) card.setBackdrop(cached);
            stageBackdrop.setBackdrop(cached, true);
            if (drawer != null) drawer.setPreviewBackdrop(cached);
        } else {
            backdropLoader.loadAsync(cat, (c, bm) -> {
                if (isInactive() || bm == null) return;
                VistaSceneCardView card = sceneCards.get(c); if (card != null) card.setBackdrop(bm);
                if (c == activeWorld) { stageBackdrop.setBackdrop(bm, true); if (drawer != null) drawer.setPreviewBackdrop(bm); }
            });
        }
    }

    private void onWorldToggled(VistaCategory cat) {
        Set<VistaCategory> next = VistaSettingsLogic.toggleCategory(
                settings.enabledCategories(), cat);
        if (next == null) {
            showToast(getString(R.string.cat_last_required_toast));
            return;
        }
        settings.setEnabledCategories(next);
        refreshDynamicViews();
    }

    private void refreshHeroCopy(boolean showWorld) {
        if (heroTitleView == null || heroSubtitleView == null) return;
        if (showWorld) {
            heroTitleView.setText(VistaSettingsSections.categoryLabel(this, activeWorld));
            heroSubtitleView.setText(VistaSettingsSections.categoryTagline(this, activeWorld));
        } else {
            heroTitleView.setText(R.string.hero_brand_title);
            heroSubtitleView.setText(R.string.hero_brand_subtitle);
        }
    }

    private void refreshDynamicViews() {
        currentSnapshot = VistaHomePresenter.build(
                allClips, settings.enabledCategories(), settings.offlineOnly(),
                QualityMode.fromSetting(settings.qualityMode()),
                displayCaps.supportsHdr, displayCaps.supportsDolbyVision,
                displayCaps.supportsHevc10Bit, cachedByClipId);
        refreshStatusPill();
        refreshSceneCards();
        refreshCacheUsageRow();
        for (VistaCategory cat : VistaCategory.values()) refreshCategoryDownloadRow(cat);
    }

    private void refreshStatusPill() {
        if (statusPillView == null) return;
        String quality = VistaSettingsSections.qualityLabel(this, settings.qualityMode());
        if (!catalogLoaded) {
            statusPillView.setText(getString(R.string.play_ready_loading, quality));
            if (offlineHintView != null) offlineHintView.setVisibility(View.GONE);
            return;
        }
        int ready = currentSnapshot.readyClips;
        statusPillView.setText(getString(R.string.play_ready_summary,
                ready, quality, VistaSettingsLogic.formatBytes(usedCacheBytes)));
        if (offlineHintView != null) {
            offlineHintView.setVisibility(
                    (settings.offlineOnly() && ready == 0) ? View.VISIBLE : View.GONE);
        }
    }

    private void refreshSceneCards() {
        Set<VistaCategory> enabled = settings.enabledCategories();
        for (VistaCategory cat : VistaCategory.values()) {
            VistaSceneCardView card = sceneCards.get(cat);
            if (card == null) continue;
            CategoryStats stats = currentSnapshot.statsFor(cat);
            boolean on = enabled.contains(cat);
            String meta = catalogLoaded
                    ? getString(R.string.card_meta_short, stats.totalClips, stats.cachedClips)
                    : getString(R.string.card_meta_loading);
            float ratio = (stats.totalClips > 0)
                    ? (float) stats.cachedClips / stats.totalClips : 0f;
            card.bind(VistaSettingsSections.categoryLabel(this, cat), meta,
                    getString(on ? R.string.card_status_on : R.string.card_status_off), on, ratio);
        }
    }

    @Override public VistaSettings settings() { return settings; }
    @Override public long totalRamBytes() { return VistaPlaybackProfile.readTotalRamBytes(this); }
    @Override public Bitmap previewBackdrop() { return drawer != null ? drawer.previewBackdrop() : null; }

    @Override public void onDrawerSectionClearing() {
        resetClearConfirm(); categoryDownloadRows.clear();
        presetChipRow = null; cacheUsageRow = null; overlayPreview = null;
    }
    @Override public void onPlaybackSettingChanged() { refreshDynamicViews(); }
    @Override public void onPresetChipRowCreated(LinearLayout row) { this.presetChipRow = row; }
    @Override public void onOverlayPreviewCreated(VistaOverlayPreviewCard p) { this.overlayPreview = p; }
    @Override public void refreshOverlayPreview() {
        if (overlayPreview != null) {
            overlayPreview.update(previewBackdrop(),
                    OverlayPreset.fromWireKey(settings.overlayPreset()), settings.poiLanguage());
        }
    }
    @Override public void onCacheUsageRowCreated(LinearLayout row) { this.cacheUsageRow = row; refreshCacheUsageRow(); }
    @Override public void onCategoryDownloadRowCreated(VistaCategory cat, LinearLayout row) {
        categoryDownloadRows.put(cat, row); refreshCategoryDownloadRow(cat);
    }

    @Override
    public void onCacheCapSelected(long capBytes) {
        settings.setCacheCapBytes(capBytes);
        boolean applied = actions.updateCacheCap(capBytes, allClips, this::applyCacheSnapshot);
        refreshCacheUsageRow();
        if (!applied) showToast(getString(R.string.cache_cap_deferred_toast));
    }

    @Override
    public void onCategoryDownloadClicked(VistaCategory category) {
        if (!catalogLoaded) return;
        actions.toggleCategoryDownload(
                category, allClips, QualityMode.fromSetting(settings.qualityMode()),
                displayCaps.supportsHdr, displayCaps.supportsDolbyVision,
                displayCaps.supportsHevc10Bit, cachedByClipId, downloadListener);
    }

    @Override
    public void onClearCacheClicked() {
        if (!clearConfirmPending) {
            clearConfirmPending = true;
            refreshCacheUsageRow();
            mainHandler.removeCallbacks(resetClearConfirmTask);
            mainHandler.postDelayed(resetClearConfirmTask, CLEAR_CONFIRM_RESET_MS);
            return;
        }
        resetClearConfirm();
        actions.clearCache(allClips, r -> {
            if (!isInactive()) showToast(getString(r.succeeded ? R.string.cache_cleared_toast : R.string.cache_clear_failed_toast));
        }, this::applyCacheSnapshot);
    }

    private void resetClearConfirm() {
        clearConfirmPending = false;
        mainHandler.removeCallbacks(resetClearConfirmTask);
    }

    private void refreshCacheSnapshot() {
        if (actions != null) actions.queryCacheAsync(allClips, this::applyCacheSnapshot);
    }

    private void applyCacheSnapshot(Map<String, Set<QualityTier>> map, long used) {
        if (isInactive()) return;
        Map<String, Set<QualityTier>> mutableCopy = new HashMap<>();
        if (map != null) {
            for (Map.Entry<String, Set<QualityTier>> entry : map.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null && !entry.getValue().isEmpty()) {
                    mutableCopy.put(entry.getKey(), EnumSet.copyOf(entry.getValue()));
                }
            }
        }
        cachedByClipId = mutableCopy;
        usedCacheBytes = used;
        refreshDynamicViews();
    }

    private void refreshCacheUsageRow() {
        if (cacheUsageRow == null) return;
        long targetCap = settings.cacheCapBytes();
        long enforcedCap = actions != null ? actions.activeCacheCapBytes() : targetCap;
        if (enforcedCap <= 0L) enforcedCap = targetCap;
        String desc = enforcedCap != targetCap
                ? getString(R.string.cache_usage_desc_pending,
                        VistaSettingsLogic.formatBytes(usedCacheBytes),
                        VistaSettingsLogic.formatBytes(enforcedCap),
                        VistaSettingsLogic.formatBytes(targetCap))
                : getString(R.string.cache_usage_desc,
                        VistaSettingsLogic.formatBytes(usedCacheBytes),
                        VistaSettingsLogic.formatBytes(enforcedCap));
        String badge = getString(clearConfirmPending
                ? R.string.action_clear_cache_confirm : R.string.action_clear_cache);
        VistaSettingsRows.updateActionRow(
                cacheUsageRow, density, desc, badge, false, clearConfirmPending);
    }

    private void refreshCategoryDownloadRow(VistaCategory category) {
        LinearLayout row = categoryDownloadRows.get(category);
        if (row == null) return;
        if (actions != null && actions.activeCategory() == category) {
            VistaSettingsRows.updateActionRow(
                    row, density, VistaSettingsSections.formatDownloadProgress(this, actions),
                    getString(R.string.action_cancel), false, true);
            return;
        }
        CategoryStats stats = currentSnapshot.statsFor(category);
        String summary = getString(R.string.cat_count_summary, stats.totalClips, stats.cachedClips);
        boolean allCached = stats.totalClips > 0 && stats.cachedClips >= stats.totalClips;
        String badge = getString(allCached ? R.string.action_all_cached : R.string.action_download);
        VistaSettingsRows.updateActionRow(row, density, summary, badge, allCached, false);
    }

    @Override public void showToast(String message) {
        if (activeToast != null) activeToast.cancel();
        activeToast = Toast.makeText(this, message, Toast.LENGTH_SHORT);
        activeToast.show();
    }
    private boolean isInactive() { return isFinishing() || isDestroyed(); }
    private int dp(int v) { return Math.round(v * density); }
    private static void noClip(ViewGroup g) { g.setClipChildren(false); g.setClipToPadding(false); }
    private static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
    private LinearLayout.LayoutParams wrapLp(int leftDp, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(leftDp); lp.topMargin = dp(topDp); return lp;
    }
}
