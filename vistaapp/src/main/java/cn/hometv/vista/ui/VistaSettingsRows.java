package cn.hometv.vista.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Refined TV D-pad UI builders for the Cinema Stage home screen and 3-tab settings drawer.
 *
 * <p>Uses translucent obsidian surfaces, crisp luminous focus rings, tactile capsule switches,
 * and glyph-hugging halos — zero nested ghost cards, zero {@code saveLayerAlpha}, zero GPU
 * {@code clipPath}.
 */
final class VistaSettingsRows {
    static final int INK_PRIMARY = 0xFFFFFFFF;
    static final int INK_SECONDARY = 0xCCE2EBF6;
    static final int INK_MUTED = 0x8CC0CEE0;
    static final int INK_ACCENT = 0xFF7DD3FC;
    static final int INK_BADGE_ACTIVE = 0xFFEAF6FF;
    static final int INK_WARN = 0xFFFFD89B;
    static final int INK_DARK = 0xFF070C16;

    private VistaSettingsRows() {
    }

    static TextView createText(
            Context ctx, float sp, int color, boolean bold, boolean singleLine) {
        TextView tv = new TextView(ctx);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        if (singleLine) {
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
        }
        VistaGlassCard.applyTextHalo(tv, color);
        return tv;
    }

    static LinearLayout createBrandHeader(
            Context ctx, float density, String appName, String brandTag) {
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        // Glowing aurora dot (outer radial bloom + crisp inner core, zero clipPath/saveLayerAlpha).
        GradientDrawable glow = new GradientDrawable();
        glow.setShape(GradientDrawable.OVAL);
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientRadius(density * 7f);
        glow.setColors(new int[]{0x805CE1FF, 0x265CE1FF, 0x005CE1FF});

        GradientDrawable core = new GradientDrawable();
        core.setShape(GradientDrawable.OVAL);
        core.setColor(0xFF8BE4FF);

        LayerDrawable dotDrawable = new LayerDrawable(new GradientDrawable[]{glow, core});
        int coreInset = dp(density, 4);
        dotDrawable.setLayerInset(1, coreInset, coreInset, coreInset, coreInset);

        View dot = new View(ctx);
        dot.setBackground(dotDrawable);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                dp(density, 14), dp(density, 14));
        dotLp.rightMargin = dp(density, 8);
        header.addView(dot, dotLp);

        TextView brand = createText(ctx, 16.5f, INK_PRIMARY, true, true);
        brand.setText(appName);
        header.addView(brand);

        if (brandTag != null && !brandTag.isEmpty()
                && !appName.toLowerCase(Locale.ROOT).contains(brandTag.toLowerCase(Locale.ROOT))) {
            TextView tag = createText(ctx, 11.5f, 0x999AD5F5, true, true);
            tag.setText(brandTag);
            tag.setLetterSpacing(0.14f);
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tagLp.leftMargin = dp(density, 10);
            tagLp.topMargin = dp(density, 1);
            header.addView(tag, tagLp);
        }
        return header;
    }

    static TextView createSubsectionLabel(Context ctx, float density, String title) {
        TextView tv = createText(ctx, 13f, INK_MUTED, true, true);
        tv.setText(title);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(density, 14);
        lp.bottomMargin = dp(density, 8);
        tv.setLayoutParams(lp);
        return tv;
    }

    static LinearLayout createHeroButton(
            Context ctx, float density, String label, boolean primary, Runnable onClick) {
        LinearLayout btn = new LinearLayout(ctx);
        btn.setOrientation(LinearLayout.HORIZONTAL);
        btn.setGravity(Gravity.CENTER);
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(false);
        btn.setClickable(true);
        btn.setMinimumHeight(dp(density, 48));
        btn.setPadding(dp(density, primary ? 26 : 22), dp(density, 12),
                dp(density, primary ? 26 : 22), dp(density, 12));

        TextView tv = createText(ctx, 15.5f, primary ? INK_PRIMARY : INK_PRIMARY, true, true);
        tv.setText(label);
        btn.addView(tv);
        btn.setTag(new HeroBtnTag(tv, primary));
        applyHeroButtonChrome(btn, density, false, primary);

        btn.setOnFocusChangeListener((v, hasFocus) -> {
            HeroBtnTag tag = (HeroBtnTag) v.getTag();
            applyHeroButtonChrome(v, density, hasFocus, tag.primary);
            v.animate().cancel();
            float s = hasFocus ? 1.045f : 1f;
            v.animate().scaleX(s).scaleY(s).setDuration(150L)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        });
        btn.setOnClickListener(v -> {
            if (onClick != null) {
                onClick.run();
            }
        });
        return btn;
    }

    private static void applyHeroButtonChrome(
            View view, float density, boolean focused, boolean primary) {
        HeroBtnTag tag = (HeroBtnTag) view.getTag();
        if (primary) {
            int fill = focused ? 0xFFF5F9FF : 0x2EFFFFFF;
            int stroke = focused ? 0xFFFFFFFF : 0x99FFFFFF;
            int ink = focused ? INK_DARK : INK_PRIMARY;
            view.setBackground(createRimDrawable(density, 24f, fill, stroke, focused ? 0f : 1.25f));
            tag.label.setTextColor(ink);
            VistaGlassCard.applyTextHalo(tag.label, ink);
        } else {
            int fill = focused ? 0x2EFFFFFF : 0x160C1422;
            int stroke = focused ? 0xF0FFFFFF : 0x4DFFFFFF;
            view.setBackground(createRimDrawable(density, 24f, fill, stroke, focused ? 1.75f : 1f));
            tag.label.setTextColor(INK_PRIMARY);
            VistaGlassCard.applyTextHalo(tag.label, INK_PRIMARY);
        }
    }

    interface OnTabEvent {
        void onTab(int index);
    }

    static LinearLayout createSegmentedTabBar(
            Context ctx, float density, TextView[] outTabs, String[] labels,
            OnTabEvent onFocused, OnTabEvent onClicked) {
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(density, 4), dp(density, 4), dp(density, 4), dp(density, 4));
        bar.setBackground(createRimDrawable(density, 16f, 0x12FFFFFF, 0x22FFFFFF, 1f));

        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView tab = createText(ctx, 14f, INK_SECONDARY, true, true);
            tab.setId(View.generateViewId());
            tab.setText(labels[i]);
            tab.setGravity(Gravity.CENTER);
            tab.setFocusable(true);
            tab.setFocusableInTouchMode(false);
            tab.setClickable(true);
            tab.setMinimumHeight(dp(density, 40));
            tab.setTag(Boolean.FALSE);
            tab.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus && onFocused != null) {
                    onFocused.onTab(idx);
                }
                applyTabChrome((TextView) v, density, Boolean.TRUE.equals(v.getTag()), hasFocus);
            });
            tab.setOnClickListener(v -> {
                if (onClicked != null) {
                    onClicked.onTab(idx);
                }
            });
            outTabs[i] = tab;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                lp.leftMargin = dp(density, 4);
            }
            bar.addView(tab, lp);
        }
        return bar;
    }

    static void setTabSelected(TextView tab, float density, boolean selected) {
        tab.setTag(selected);
        applyTabChrome(tab, density, selected, tab.hasFocus());
    }

    private static void applyTabChrome(
            TextView tab, float density, boolean selected, boolean focused) {
        int fill = focused ? 0x33FFFFFF : (selected ? 0x247DD3FC : Color.TRANSPARENT);
        int stroke = focused ? 0xF0FFFFFF : (selected ? 0x807DD3FC : Color.TRANSPARENT);
        int color = (focused || selected) ? INK_PRIMARY : INK_SECONDARY;
        tab.setBackground(createRimDrawable(density, 12f, fill, stroke, focused ? 1.5f : 1f));
        tab.setTextColor(color);
        VistaGlassCard.applyTextHalo(tab, color);
    }

    static LinearLayout createActionRow(
            Context ctx, float density, int upFocusId, String title, String subtitle,
            String badgeText, boolean emphasized, boolean enabled, Runnable onClick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setFocusable(true);
        row.setFocusableInTouchMode(false);
        row.setClickable(true);
        if (upFocusId != View.NO_ID) {
            row.setNextFocusUpId(upFocusId);
        }
        int padH = dp(density, 16);
        int padV = dp(density, 12);
        row.setPadding(padH, padV, padH, padV);
        row.setMinimumHeight(dp(density, 56));

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = createText(
                ctx, 15.5f, enabled ? INK_PRIMARY : INK_MUTED, true, true);
        titleView.setText(title);
        textCol.addView(titleView);

        TextView subView = createText(
                ctx, 12.5f, enabled ? INK_SECONDARY : INK_MUTED, false, false);
        if (subtitle != null && !subtitle.isEmpty()) {
            subView.setText(subtitle);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.topMargin = dp(density, 2);
            textCol.addView(subView, subLp);
        } else {
            subView.setVisibility(View.GONE);
            textCol.addView(subView);
        }

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.rightMargin = dp(density, 14);
        row.addView(textCol, colLp);

        TextView badgeView = createBadgeView(ctx, density, badgeText, emphasized, enabled);
        if (badgeText == null || badgeText.isEmpty()) {
            badgeView.setVisibility(View.GONE);
        }
        row.addView(badgeView);

        row.setTag(new RowTag(subView, badgeView, emphasized, enabled));
        applyRowChrome(row, density, false, emphasized, enabled);
        row.setOnFocusChangeListener((v, hasFocus) -> {
            RowTag refs = (RowTag) v.getTag();
            applyRowChrome(v, density, hasFocus, refs.emphasized, refs.enabled);
        });
        row.setOnClickListener(v -> {
            if (onClick != null) {
                onClick.run();
            }
        });

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.bottomMargin = dp(density, 8);
        row.setLayoutParams(rowLp);
        return row;
    }

    static void updateActionRow(
            LinearLayout row, float density, String subtitle, String badgeText,
            boolean activeBadge, boolean warnBadge) {
        RowTag refs = (RowTag) row.getTag();
        if (subtitle != null && !subtitle.isEmpty()) {
            refs.subView.setText(subtitle);
            refs.subView.setVisibility(View.VISIBLE);
        } else {
            refs.subView.setVisibility(View.GONE);
        }
        if (badgeText != null && !badgeText.isEmpty()) {
            refs.badgeView.setText(badgeText);
            refs.badgeView.setVisibility(View.VISIBLE);
            styleBadge(refs.badgeView, density, activeBadge, warnBadge, refs.enabled);
        } else {
            refs.badgeView.setVisibility(View.GONE);
        }
    }

    interface OnChipSelected {
        void onSelected(int index);
    }

    static LinearLayout createChipGroupRow(
            Context ctx, float density, int upFocusId, String title,
            String[] labels, int selectedIndex, OnChipSelected listener) {
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        int padH = dp(density, 4);
        container.setPadding(padH, dp(density, 4), padH, dp(density, 6));

        TextView titleView = createText(ctx, 14f, INK_PRIMARY, true, true);
        titleView.setText(title);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.leftMargin = dp(density, 6);
        titleLp.bottomMargin = dp(density, 6);
        container.addView(titleView, titleLp);

        LinearLayout chipsRow = new LinearLayout(ctx);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView[] chipViews = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView chip = createText(ctx, 13.5f, INK_PRIMARY, true, true);
            chip.setText(labels[i]);
            chip.setGravity(Gravity.CENTER);
            chip.setFocusable(true);
            chip.setFocusableInTouchMode(false);
            chip.setClickable(true);
            chip.setMinimumHeight(dp(density, 40));
            chip.setPadding(dp(density, 12), dp(density, 8), dp(density, 12), dp(density, 8));
            if (upFocusId != View.NO_ID) {
                chip.setNextFocusUpId(upFocusId);
            }
            chipViews[i] = chip;
            applyChipChrome(chip, density, i == selectedIndex, false);
            chip.setOnFocusChangeListener((v, hasFocus) -> {
                ChipsTag tag = (ChipsTag) chipsRow.getTag();
                applyChipChrome((TextView) v, density, idx == tag.selectedIndex, hasFocus);
            });
            chip.setOnClickListener(v -> {
                updateChipSelection(container, density, idx);
                if (listener != null) {
                    listener.onSelected(idx);
                }
            });
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) {
                chipLp.leftMargin = dp(density, 8);
            }
            chipsRow.addView(chip, chipLp);
        }
        chipsRow.setTag(new ChipsTag(chipViews, selectedIndex));
        container.addView(chipsRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.setTag(chipsRow);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(density, 4);
        container.setLayoutParams(lp);
        return container;
    }

    static void updateChipSelection(LinearLayout container, float density, int selectedIndex) {
        if (container == null || !(container.getTag() instanceof LinearLayout)) {
            return;
        }
        LinearLayout chipsRow = (LinearLayout) container.getTag();
        if (!(chipsRow.getTag() instanceof ChipsTag)) {
            return;
        }
        ChipsTag tag = (ChipsTag) chipsRow.getTag();
        tag.selectedIndex = selectedIndex;
        for (int i = 0; i < tag.chips.length; i++) {
            applyChipChrome(tag.chips[i], density, i == selectedIndex, tag.chips[i].hasFocus());
        }
    }

    static TextView createInfoCard(
            Context ctx, float density, String bodyText, int color, float sp) {
        TextView tv = createText(ctx, sp, color, false, false);
        tv.setText(bodyText);
        tv.setLineSpacing(dp(density, 3), 1f);
        tv.setPadding(dp(density, 12), dp(density, 8), dp(density, 12), dp(density, 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(density, 4);
        tv.setLayoutParams(lp);
        return tv;
    }

    static void styleBadge(
            TextView badge, float density, boolean active, boolean warn, boolean enabled) {
        int fill = !enabled ? 0x0CFFFFFF
                : (warn ? 0x33FFC168 : (active ? 0x2E38BDF8 : 0x14FFFFFF));
        int stroke = !enabled ? 0x20FFFFFF
                : (warn ? 0xB3FFD58A : (active ? 0xAA7DD3FC : 0x2EFFFFFF));
        int textColor = !enabled ? INK_MUTED
                : (warn ? INK_WARN : (active ? INK_BADGE_ACTIVE : INK_SECONDARY));
        badge.setTextColor(textColor);
        VistaGlassCard.applyTextHalo(badge, textColor);
        badge.setBackground(createRimDrawable(density, 14f, fill, stroke, 1f));
    }

    private static TextView createBadgeView(
            Context ctx, float density, String text, boolean active, boolean enabled) {
        TextView badge = createText(ctx, 12.5f, INK_PRIMARY, true, true);
        badge.setText(text != null ? text : "");
        badge.setGravity(Gravity.CENTER);
        badge.setMinWidth(dp(density, 62));
        badge.setPadding(dp(density, 14), dp(density, 7), dp(density, 14), dp(density, 7));
        styleBadge(badge, density, active, false, enabled);
        return badge;
    }

    private static void applyRowChrome(
            View view, float density, boolean focused, boolean emphasized, boolean enabled) {
        int fill = focused ? 0x24FFFFFF : (emphasized ? 0x16FFFFFF : (enabled ? 0x0CFFFFFF : 0x06FFFFFF));
        int stroke = focused ? 0xEBFFFFFF : (emphasized ? 0x45FFFFFF : 0x1BFFFFFF);
        view.setBackground(createRimDrawable(density, 14f, fill, stroke, focused ? 1.6f : 1f));
    }

    private static void applyChipChrome(
            TextView chip, float density, boolean selected, boolean focused) {
        int fill = focused ? 0x30FFFFFF : (selected ? 0x2838BDF8 : 0x0EFFFFFF);
        int stroke = focused ? 0xF0FFFFFF : (selected ? 0xAA7DD3FC : 0x24FFFFFF);
        chip.setBackground(createRimDrawable(density, 12f, fill, stroke, focused ? 1.6f : 1f));
        int color = (focused || selected) ? INK_PRIMARY : INK_SECONDARY;
        chip.setTextColor(color);
        VistaGlassCard.applyTextHalo(chip, color);
    }

    static GradientDrawable createRimDrawable(
            float density, float radiusDp, int fillColor, int strokeColor, float strokeDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(radiusDp * density);
        gd.setColor(fillColor);
        if (strokeDp > 0f && strokeColor != Color.TRANSPARENT) {
            gd.setStroke(Math.max(1, Math.round(strokeDp * density)), strokeColor);
        }
        return gd;
    }

    private static final class HeroBtnTag {
        final TextView label;
        final boolean primary;
        HeroBtnTag(TextView label, boolean primary) { this.label = label; this.primary = primary; }
    }

    private static final class RowTag {
        final TextView subView;
        final TextView badgeView;
        final boolean emphasized;
        final boolean enabled;

        RowTag(TextView subView, TextView badgeView, boolean emphasized, boolean enabled) {
            this.subView = subView;
            this.badgeView = badgeView;
            this.emphasized = emphasized;
            this.enabled = enabled;
        }
    }

    private static final class ChipsTag {
        final TextView[] chips;
        int selectedIndex;

        ChipsTag(TextView[] chips, int selectedIndex) {
            this.chips = chips;
            this.selectedIndex = selectedIndex;
        }
    }

    static int dp(float density, int value) {
        return Math.round(value * density);
    }
}
