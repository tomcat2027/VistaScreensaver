package cn.hometv.vista.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.media3.common.util.UnstableApi;

import cn.hometv.vista.R;
import cn.hometv.vista.data.VistaCategory;
import cn.hometv.vista.ui.VistaSettingsLogic.Section;

/**
 * Right-anchored translucent obsidian preferences drawer hosting the consolidated 3-tab
 * settings hierarchy ({@code PLAYBACK}, {@code DISPLAY}, {@code CACHE_SYSTEM}).
 */
@UnstableApi
final class VistaSettingsDrawer extends FrameLayout {
    interface Callbacks {
        void onOpenChanged(boolean open);
        void onClosed();
    }

    private static final long ANIM_MS = 220L;

    private final float density;
    private final VistaSettingsSections.Host host;
    private final Callbacks callbacks;
    private final View scrim;
    private final LinearLayout panel;
    private final TextView[] tabViews = new TextView[Section.values().length];
    private final ScrollView scrollView;
    private final LinearLayout contentContainer;

    private Section currentSection = Section.PLAYBACK;
    private boolean open = false;
    private int animGen = 0;
    private View firstContentView;
    private Bitmap previewBackdrop;

    VistaSettingsDrawer(
            Context context,
            VistaSettingsSections.Host host,
            Callbacks callbacks) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.host = host;
        this.callbacks = callbacks;
        setVisibility(View.GONE);
        setClipChildren(false);

        scrim = new View(context);
        scrim.setBackgroundColor(0xB803060C);
        scrim.setFocusable(false);
        scrim.setClickable(true);
        scrim.setOnClickListener(v -> close());
        addView(scrim, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(28), dp(22), dp(28), dp(20));
        GradientDrawable panelBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFC0E1624, 0xFD090F19});
        float r = dp(24);
        panelBg.setCornerRadii(new float[]{r, r, 0f, 0f, 0f, 0f, r, r});
        panelBg.setStroke(Math.max(1, dp(1)), 0x2EFFFFFF);
        panel.setBackground(panelBg);
        panel.setClickable(true);
        panel.setClipChildren(false);
        panel.setClipToPadding(false);

        // Header + compact close hint.
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = VistaSettingsRows.createText(
                context, 21f, VistaSettingsRows.INK_PRIMARY, true, true);
        title.setText(R.string.drawer_title);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView hint = VistaSettingsRows.createText(
                context, 12f, VistaSettingsRows.INK_MUTED, false, true);
        hint.setText(R.string.drawer_back_hint);
        header.addView(hint);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = dp(16);
        panel.addView(header, headerLp);

        // Consolidated 3-tab segmented control.
        LinearLayout tabBar = VistaSettingsRows.createSegmentedTabBar(
                context, density, tabViews, sectionLabels(context),
                idx -> switchSection(Section.values()[idx], false),
                idx -> switchSection(Section.values()[idx], true));
        if (tabViews.length > 0 && tabViews[0] != null) {
            tabViews[0].setNextFocusLeftId(tabViews[0].getId());
            tabViews[tabViews.length - 1].setNextFocusRightId(
                    tabViews[tabViews.length - 1].getId());
        }
        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabLp.bottomMargin = dp(18);
        panel.addView(tabBar, tabLp);

        // Scrollable section body.
        scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setFillViewport(true);
        scrollView.setClipChildren(false);
        contentContainer = new LinearLayout(context);
        contentContainer.setOrientation(LinearLayout.VERTICAL);
        contentContainer.setClipChildren(false);
        contentContainer.setClipToPadding(false);
        contentContainer.setPadding(dp(2), dp(2), dp(2), dp(14));
        scrollView.addView(contentContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        int widthPx = Math.round(context.getResources().getDisplayMetrics().widthPixels * 0.62f);
        LayoutParams panelLp = new LayoutParams(
                widthPx, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        addView(panel, panelLp);
    }

    boolean isOpen() {
        return open;
    }

    boolean isShowing() {
        return open || getVisibility() == View.VISIBLE;
    }

    void setPreviewBackdrop(Bitmap bitmap) {
        this.previewBackdrop = bitmap;
        host.refreshOverlayPreview();
    }

    Bitmap previewBackdrop() {
        return previewBackdrop;
    }

    void open(Section initialSection) {
        Section target = initialSection != null ? initialSection : currentSection;
        boolean wasOpen = open;
        open = true;
        int gen = ++animGen;
        setVisibility(View.VISIBLE);
        if (!wasOpen && callbacks != null) {
            callbacks.onOpenChanged(true);
        }
        switchSection(target, false);
        focusTabOrContent(target);
        if (!wasOpen) {
            panel.animate().setListener(null).cancel();
            scrim.animate().cancel();
            float startX = Math.max(dp(120), panel.getWidth() * 0.3f);
            panel.setTranslationX(startX);
            panel.setAlpha(0f);
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(ANIM_MS).start();
            panel.animate().translationX(0f).alpha(1f)
                    .setDuration(ANIM_MS)
                    .setInterpolator(new DecelerateInterpolator(1.8f))
                    .withEndAction(() -> {
                        if (open && gen == animGen && findFocus() == null) {
                            focusTabOrContent(target);
                        }
                    }).start();
        }
    }

    void close() {
        if (!open) {
            return;
        }
        open = false;
        int gen = ++animGen;
        panel.animate().setListener(null).cancel();
        scrim.animate().cancel();
        float exitX = Math.max(dp(100), panel.getWidth() * 0.25f);
        scrim.animate().alpha(0f).setDuration(180L).start();
        panel.animate().translationX(exitX).alpha(0f)
                .setDuration(180L)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        panel.animate().setListener(null);
                        if (!open && gen == animGen) {
                            setVisibility(View.GONE);
                            if (callbacks != null) {
                                callbacks.onOpenChanged(false);
                                callbacks.onClosed();
                            }
                        }
                    }
                }).start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!open && isShowing()) {
            return true;
        }
        if (open && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                close();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    void switchSection(Section section, boolean focusContent) {
        currentSection = section;
        for (int i = 0; i < tabViews.length; i++) {
            VistaSettingsRows.setTabSelected(
                    tabViews[i], density, Section.values()[i] == section);
        }
        contentContainer.removeAllViews();
        host.onDrawerSectionClearing();
        int upId = tabViews[section.ordinal()].getId();
        firstContentView = VistaSettingsSections.render(
                getContext(), density, contentContainer, section, upId, host);
        if (firstContentView != null) {
            int firstId = View.generateViewId();
            firstContentView.setId(firstId);
            tabViews[section.ordinal()].setNextFocusDownId(firstId);
            if (focusContent) {
                firstContentView.requestFocus();
            }
        }
        scrollView.scrollTo(0, 0);
    }

    private void focusTabOrContent(Section section) {
        TextView tab = tabViews[section.ordinal()];
        if (tab != null) {
            tab.requestFocus();
        } else if (firstContentView != null) {
            firstContentView.requestFocus();
        }
    }

    private static String[] sectionLabels(Context ctx) {
        Section[] sections = Section.values();
        String[] labels = new String[sections.length];
        for (int i = 0; i < sections.length; i++) {
            labels[i] = VistaSettingsSections.sectionTitle(ctx, sections[i]);
        }
        return labels;
    }

    private int dp(int v) {
        return Math.round(v * density);
    }
}
