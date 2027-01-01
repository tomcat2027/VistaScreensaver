package cn.hometv.vista.ui;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.BuildConfig;
import cn.hometv.vista.R;
import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.data.VistaSettings;
import cn.hometv.vista.ui.VistaSettingsLogic.Section;

/** Builds the 3 consolidated TV settings drawer tabs ({@code PLAYBACK}, {@code DISPLAY}, {@code CACHE_SYSTEM}). */
@UnstableApi
final class VistaSettingsSections {
    interface Host {
        VistaSettings settings();
        long totalRamBytes();
        Bitmap previewBackdrop();
        void onDrawerSectionClearing();
        void onPlaybackSettingChanged();
        void onClearCacheClicked();
        void onCacheCapSelected(long capBytes);
        void onCategoryDownloadClicked(VistaCategory category);
        void onPresetChipRowCreated(LinearLayout presetRow);
        void onOverlayPreviewCreated(VistaOverlayPreviewCard preview);
        void refreshOverlayPreview();
        void onCacheUsageRowCreated(LinearLayout row);
        void onCategoryDownloadRowCreated(VistaCategory category, LinearLayout row);
        void showToast(String message);
    }

    private interface BooleanGetter { boolean get(); }
    private interface BooleanToggleHandler { void onToggle(boolean nextValue); }

    private VistaSettingsSections() {
    }

    static View render(
            Context ctx, float density, LinearLayout container,
            Section section, int upFocusId, Host host) {
        switch (section) {
            case PLAYBACK:
                return renderPlayback(ctx, density, container, upFocusId, host);
            case DISPLAY:
                return renderDisplay(ctx, density, container, upFocusId, host);
            case CACHE_SYSTEM:
            default:
                return renderCacheAndSystem(ctx, density, container, upFocusId, host);
        }
    }

    static String sectionTitle(Context ctx, Section section) {
        switch (section) {
            case PLAYBACK: return ctx.getString(R.string.tab_playback);
            case DISPLAY: return ctx.getString(R.string.tab_display);
            case CACHE_SYSTEM:
            default: return ctx.getString(R.string.tab_cache_system);
        }
    }

    static String categoryLabel(Context ctx, VistaCategory category) {
        switch (category) {
            case CITY: return ctx.getString(R.string.cat_city);
            case EARTH: return ctx.getString(R.string.cat_earth);
            case OCEAN: return ctx.getString(R.string.cat_ocean);
            case LANDSCAPE: return ctx.getString(R.string.cat_landscape);
            case UNDERWATER:
            default: return ctx.getString(R.string.cat_underwater);
        }
    }

    static String categoryTagline(Context ctx, VistaCategory category) {
        switch (category) {
            case CITY: return ctx.getString(R.string.cat_tagline_city);
            case EARTH: return ctx.getString(R.string.cat_tagline_earth);
            case OCEAN: return ctx.getString(R.string.cat_tagline_ocean);
            case LANDSCAPE: return ctx.getString(R.string.cat_tagline_landscape);
            case UNDERWATER:
            default: return ctx.getString(R.string.cat_tagline_underwater);
        }
    }

    static String qualityLabel(Context ctx, String mode) {
        if (VistaSettings.QUALITY_UHD_HDR.equals(mode)) return ctx.getString(R.string.quality_4k_hdr);
        if (VistaSettings.QUALITY_UHD_SDR.equals(mode)) return ctx.getString(R.string.quality_4k_sdr);
        if (VistaSettings.QUALITY_AUTO.equals(mode)) return ctx.getString(R.string.quality_auto);
        return ctx.getString(R.string.quality_1080_sdr);
    }

    static String formatDownloadProgress(Context ctx, VistaSettingsActions actions) {
        int item = actions.activeItemNumber();
        int total = actions.activeTotalItems();
        long cached = actions.lastCachedBytes();
        long totalBytes = actions.lastTotalBytes();
        if (totalBytes > 0L) {
            int pct = (int) Math.min(100L, (cached * 100L) / totalBytes);
            return ctx.getString(
                    R.string.download_progress_fmt, item, total, pct,
                    VistaSettingsLogic.formatBytes(cached),
                    VistaSettingsLogic.formatBytes(totalBytes));
        }
        return ctx.getString(
                R.string.download_progress_unknown_fmt, item, total,
                VistaSettingsLogic.formatBytes(cached));
    }

    private static View renderPlayback(
            Context ctx, float density, LinearLayout container, int upId, Host host) {
        VistaSettings settings = host.settings();
        String[] qualityLabels = {
            ctx.getString(R.string.quality_auto),
            ctx.getString(R.string.quality_4k_hdr),
            ctx.getString(R.string.quality_4k_sdr),
            ctx.getString(R.string.quality_1080_sdr)
        };
        LinearLayout qualityRow = VistaSettingsRows.createChipGroupRow(
                ctx, density, upId, ctx.getString(R.string.row_quality_title),
                qualityLabels, VistaSettingsLogic.indexOf(
                        VistaSettingsLogic.QUALITY_OPTIONS, settings.qualityMode()),
                idx -> {
                    settings.setQualityMode(VistaSettingsLogic.QUALITY_OPTIONS[idx]);
                    host.onPlaybackSettingChanged();
                });
        container.addView(qualityRow);

        String[] orderLabels = {
            ctx.getString(R.string.order_shuffle),
            ctx.getString(R.string.order_sequential)
        };
        container.addView(VistaSettingsRows.createChipGroupRow(
                ctx, density, View.NO_ID, ctx.getString(R.string.row_playback_order_title),
                orderLabels, settings.shuffle() ? 0 : 1,
                idx -> settings.setShuffle(idx == 0)));

        String[] durLabels = {
            ctx.getString(R.string.duration_15m),
            ctx.getString(R.string.duration_30m),
            ctx.getString(R.string.duration_60m),
            ctx.getString(R.string.duration_unlimited)
        };
        container.addView(VistaSettingsRows.createChipGroupRow(
                ctx, density, View.NO_ID, ctx.getString(R.string.row_duration_title),
                durLabels, VistaSettingsLogic.indexOfInt(
                        VistaSettingsLogic.DURATION_OPTIONS, settings.durationMinutes()),
                idx -> settings.setDurationMinutes(VistaSettingsLogic.DURATION_OPTIONS[idx])));

        addToggleRow(ctx, density, container, View.NO_ID,
                ctx.getString(R.string.row_day_night_title),
                ctx.getString(R.string.row_day_night_desc), true,
                settings::dayNightMatch, settings::setDayNightMatch, null);

        boolean afrSupported = VistaSettingsLogic.isAfrSupported(Build.VERSION.SDK_INT);
        addToggleRow(ctx, density, container, View.NO_ID,
                ctx.getString(R.string.row_afr_title),
                ctx.getString(afrSupported
                        ? R.string.row_afr_desc_supported : R.string.row_afr_desc_unsupported),
                afrSupported, () -> afrSupported && settings.afrEnabled(),
                settings::setAfrEnabled,
                () -> host.showToast(ctx.getString(R.string.row_afr_unsupported_toast)));
        return firstChipOf(qualityRow);
    }

    private static View renderDisplay(
            Context ctx, float density, LinearLayout container, int upId, Host host) {
        VistaSettings settings = host.settings();

        VistaOverlayPreviewCard preview = new VistaOverlayPreviewCard(ctx);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, VistaSettingsRows.dp(density, 126));
        prevLp.bottomMargin = VistaSettingsRows.dp(density, 10);
        container.addView(preview, prevLp);
        host.onOverlayPreviewCreated(preview);
        preview.update(host.previewBackdrop(),
                OverlayPreset.fromWireKey(settings.overlayPreset()),
                settings.poiLanguage());

        String[] presetLabels = {
            ctx.getString(R.string.preset_pure),
            ctx.getString(R.string.preset_cinema),
            ctx.getString(R.string.preset_ambient)
        };
        LinearLayout presetRow = VistaSettingsRows.createChipGroupRow(
                ctx, density, upId, ctx.getString(R.string.row_preset_title),
                presetLabels, VistaSettingsLogic.indexOf(
                        VistaSettingsLogic.PRESET_OPTIONS, settings.overlayPreset()),
                idx -> {
                    settings.setOverlayPreset(VistaSettingsLogic.PRESET_OPTIONS[idx]);
                    host.refreshOverlayPreview();
                });
        container.addView(presetRow);
        host.onPresetChipRowCreated(presetRow);

        String[] poiLabels = {
            ctx.getString(R.string.poi_lang_zh),
            ctx.getString(R.string.poi_lang_en),
            ctx.getString(R.string.poi_lang_off)
        };
        container.addView(VistaSettingsRows.createChipGroupRow(
                ctx, density, View.NO_ID, ctx.getString(R.string.row_poi_lang_title),
                poiLabels, VistaSettingsLogic.indexOf(
                        VistaSettingsLogic.POI_LANG_OPTIONS, settings.poiLanguage()),
                idx -> {
                    settings.setPoiLanguage(VistaSettingsLogic.POI_LANG_OPTIONS[idx]);
                    host.refreshOverlayPreview();
                }));

        addToggleRow(ctx, density, container, View.NO_ID,
                ctx.getString(R.string.row_drift_title),
                ctx.getString(R.string.row_drift_desc), true,
                settings::burnInDrift, settings::setBurnInDrift, null);
        return firstChipOf(presetRow);
    }

    private static View renderCacheAndSystem(
            Context ctx, float density, LinearLayout container, int upId, Host host) {
        VistaSettings settings = host.settings();
        LinearLayout offlineRow = addToggleRow(ctx, density, container, upId,
                ctx.getString(R.string.row_offline_only_title),
                ctx.getString(R.string.row_offline_only_desc), true,
                settings::offlineOnly, v -> {
                    settings.setOfflineOnly(v);
                    host.onPlaybackSettingChanged();
                }, null);

        addToggleRow(ctx, density, container, View.NO_ID,
                ctx.getString(R.string.row_auto_warmup_title),
                ctx.getString(R.string.row_auto_warmup_desc), true,
                settings::autoWarmup, settings::setAutoWarmup, null);

        String[] capLabels = {
            ctx.getString(R.string.cap_512m),
            ctx.getString(R.string.cap_1g),
            ctx.getString(R.string.cap_2g),
            ctx.getString(R.string.cap_4g)
        };
        container.addView(VistaSettingsRows.createChipGroupRow(
                ctx, density, View.NO_ID, ctx.getString(R.string.row_cache_cap_title),
                capLabels, VistaSettingsLogic.indexOfLong(
                        VistaSettingsLogic.CACHE_CAP_OPTIONS, settings.cacheCapBytes()),
                idx -> host.onCacheCapSelected(VistaSettingsLogic.CACHE_CAP_OPTIONS[idx])));

        LinearLayout usageRow = VistaSettingsRows.createActionRow(
                ctx, density, View.NO_ID, ctx.getString(R.string.row_cache_usage_title), "",
                ctx.getString(R.string.action_clear_cache), false, true,
                host::onClearCacheClicked);
        container.addView(usageRow);
        host.onCacheUsageRowCreated(usageRow);

        container.addView(VistaSettingsRows.createSubsectionLabel(
                ctx, density, ctx.getString(R.string.cache_download_section_title)));
        for (VistaCategory cat : VistaCategory.values()) {
            LinearLayout row = VistaSettingsRows.createActionRow(
                    ctx, density, View.NO_ID, categoryLabel(ctx, cat), "",
                    ctx.getString(R.string.action_download), false, true,
                    () -> host.onCategoryDownloadClicked(cat));
            container.addView(row);
            host.onCategoryDownloadRowCreated(cat, row);
        }

        container.addView(VistaSettingsRows.createSubsectionLabel(
                ctx, density, ctx.getString(R.string.section_system_about)));
        Activity activity = ctx instanceof Activity ? (Activity) ctx : null;
        container.addView(VistaSettingsRows.createActionRow(
                ctx, density, View.NO_ID, ctx.getString(R.string.row_dream_title),
                ctx.getString(R.string.row_dream_desc), ctx.getString(R.string.action_open_dream),
                false, true, () -> VistaSettingsActions.openDreamSettings(
                        activity, () -> host.showToast(ctx.getString(R.string.dream_unavailable_toast)))));

        String aboutText = ctx.getString(R.string.about_version_fmt, BuildConfig.VERSION_NAME)
                + " · " + ctx.getString(R.string.about_apache_notice)
                + "\n" + ctx.getString(R.string.about_copyright_disclaimer);
        TextView info = VistaSettingsRows.createInfoCard(
                ctx, density, aboutText, VistaSettingsRows.INK_MUTED, 12f);
        container.addView(info);
        return offlineRow;
    }

    private static LinearLayout addToggleRow(
            Context ctx, float density, LinearLayout container, int upId,
            String title, String desc, boolean supported,
            BooleanGetter getter, BooleanToggleHandler onToggle, Runnable onUnsupported) {
        boolean initial = supported && getter.get();
        LinearLayout[] holder = new LinearLayout[1];
        holder[0] = VistaSettingsRows.createActionRow(
                ctx, density, upId, title, desc,
                ctx.getString(initial ? R.string.state_on : R.string.state_off),
                false, supported, () -> {
                    if (!supported) {
                        if (onUnsupported != null) onUnsupported.run();
                        return;
                    }
                    boolean next = !getter.get();
                    onToggle.onToggle(next);
                    VistaSettingsRows.updateActionRow(holder[0], density, desc,
                            ctx.getString(next ? R.string.state_on : R.string.state_off),
                            next, false);
                });
        VistaSettingsRows.updateActionRow(holder[0], density, desc,
                ctx.getString(initial ? R.string.state_on : R.string.state_off), initial, false);
        container.addView(holder[0]);
        return holder[0];
    }

    private static View firstChipOf(LinearLayout chipGroupContainer) {
        if (chipGroupContainer.getChildCount() > 1) {
            View row = chipGroupContainer.getChildAt(1);
            if (row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0) {
                return ((ViewGroup) row).getChildAt(0);
            }
        }
        return null;
    }
}
