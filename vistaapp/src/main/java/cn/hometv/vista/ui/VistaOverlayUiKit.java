package cn.hometv.vista.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Stateless view construction and styling helpers shared by {@link VistaOverlayView}. */
final class VistaOverlayUiKit {
    private VistaOverlayUiKit() {
    }

    static TextView text(Context ctx, float sp, int color, String family, boolean singleLine) {
        TextView tv = new TextView(ctx);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setTypeface(Typeface.create(family, Typeface.NORMAL));
        float d = ctx.getResources().getDisplayMetrics().density;
        int padH = Math.max(2, Math.round(d * 4f));
        int padV = Math.max(1, Math.round(d * 2f));
        tv.setPadding(padH, padV, padH, padV);
        if (singleLine) {
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
        }
        VistaGlassCard.applyTextHalo(tv, color);
        return tv;
    }

    static LinearLayout column(
            Context ctx, float density, int gravity,
            View a, View b, int gapBDp, View c, int gapCDp) {
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(gravity);
        col.setClipChildren(false);
        col.setClipToPadding(false);
        col.addView(a, wrapLinear());
        if (b != null) {
            LinearLayout.LayoutParams lp = wrapLinear();
            lp.topMargin = dp(density, gapBDp);
            col.addView(b, lp);
        }
        if (c != null) {
            LinearLayout.LayoutParams lp = wrapLinear();
            lp.topMargin = dp(density, gapCDp);
            col.addView(c, lp);
        }
        return col;
    }

    static void styleGroup(int color, TextView... views) {
        for (TextView view : views) {
            view.setTextColor(color);
            VistaGlassCard.applyTextHalo(view, color);
        }
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    static String joinNonEmpty(String sep, String a, String b) {
        return a.isEmpty() ? b : (b.isEmpty() ? a : a + sep + b);
    }

    static void setGravity(View view, int gravity) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (lp != null && lp.gravity != gravity) {
            lp.gravity = gravity;
            view.setLayoutParams(lp);
        }
    }

    static int dp(float density, int value) {
        return Math.round(value * density);
    }

    static FrameLayout.LayoutParams matchParent() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    static FrameLayout.LayoutParams wrap() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static FrameLayout.LayoutParams frameParams(int gravity) {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity);
    }

    static LinearLayout.LayoutParams wrapLinear() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}
