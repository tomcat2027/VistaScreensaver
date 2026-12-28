package cn.hometv.vista.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Lightweight standalone liquid-glass container drawn with pure Canvas gradients and optical rims.
 *
 * <p>Avoids dark text-row scrims, {@code saveLayerAlpha}, and GPU {@code clipPath}. Readability
 * for text sitting on glass or directly over video is provided exclusively by glyph-hugging
 * contour halos via {@link #applyTextHalo(TextView)}.
 */
public final class VistaGlassCard extends FrameLayout {
    private static final float DEFAULT_CORNER_RADIUS_DP = 22f;
    private static final float RIM_STROKE_DP = 1.0f;
    private static final float OUTER_BEVEL_DP = 0.75f;
    private static final int HALO_COLOR = 0xA6000000;

    private final float density;
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bevelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private final RectF bevelRect = new RectF();
    private final RectF rimRect = new RectF();

    private float cornerRadiusPx;
    private boolean shellEnabled = true;
    private int glassStyle = 0;
    private int glassInk = 0;

    public VistaGlassCard(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.cornerRadiusPx = dp(DEFAULT_CORNER_RADIUS_DP);
        setWillNotDraw(false);
        setFocusable(false);
        setClickable(false);

        fillPaint.setStyle(Paint.Style.FILL);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, dp(RIM_STROKE_DP)));
        bevelPaint.setStyle(Paint.Style.STROKE);
        bevelPaint.setStrokeWidth(Math.max(1f, dp(OUTER_BEVEL_DP)));
        bevelPaint.setColor(0x24000000);
        sheenPaint.setStyle(Paint.Style.FILL);
    }

    public void setCornerRadiusDp(float radiusDp) {
        float next = Math.max(0f, dp(radiusDp));
        if (Math.abs(next - cornerRadiusPx) > 0.25f) {
            cornerRadiusPx = next;
            rebuildShaders(getWidth(), getHeight());
            invalidate();
        }
    }

    /** Toggles the translucent glass shell without altering child layout or halo rendering. */
    public void setShellEnabled(boolean enabled) {
        if (shellEnabled != enabled) {
            shellEnabled = enabled;
            invalidate();
        }
    }

    /**
     * Records host glass style/ink hints. Task 7 may refine concrete tint mappings; when
     * {@code glassInk == 0} the card renders default translucent dark-friendly vista glass.
     */
    public void setGlassAppearance(int glassStyle, int glassInk) {
        if (this.glassStyle != glassStyle || this.glassInk != glassInk) {
            this.glassStyle = glassStyle;
            this.glassInk = glassInk;
            rebuildShaders(getWidth(), getHeight());
            invalidate();
        }
    }

    /** Returns true when {@code color} is dark enough that a light ink drop-halo would hurt contrast. */
    public static boolean isDarkInk(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        double luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        return luminance < 0.45;
    }

    /** Applies the standard glyph-hugging dark contour halo for light text on glass or video. */
    public static void applyTextHalo(TextView view) {
        if (view == null) {
            return;
        }
        applyTextHalo(view, view.getCurrentTextColor());
    }

    /** Applies a glyph-hugging halo for light text, or clears shadow when rendering dark ink. */
    public static void applyTextHalo(TextView view, int inkColor) {
        if (view == null) {
            return;
        }
        if (isDarkInk(inkColor)) {
            setShadowIfChanged(view, 0f, 0f, 0);
            return;
        }
        float density = view.getResources().getDisplayMetrics().density;
        float radius = Math.max(density * 2f, view.getTextSize() * 0.12f);
        float offsetY = density * 0.25f;
        setShadowIfChanged(view, radius, offsetY, HALO_COLOR);
    }

    private static void setShadowIfChanged(TextView view, float radius, float offsetY, int color) {
        if (view.getShadowRadius() != radius
                || view.getShadowDx() != 0f
                || view.getShadowDy() != offsetY
                || view.getShadowColor() != color) {
            view.setShadowLayer(radius, 0f, offsetY, color);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildShaders(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!shellEnabled || getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        float r = Math.min(cornerRadiusPx, Math.min(cardRect.width(), cardRect.height()) * 0.5f);
        canvas.drawRoundRect(bevelRect, r, r, bevelPaint);
        canvas.drawRoundRect(cardRect, r, r, fillPaint);
        canvas.drawRoundRect(cardRect, r, r, sheenPaint);
        canvas.drawRoundRect(rimRect, Math.max(0f, r - rimPaint.getStrokeWidth() * 0.5f),
                Math.max(0f, r - rimPaint.getStrokeWidth() * 0.5f), rimPaint);
    }

    private void rebuildShaders(int width, int height) {
        if (width <= 0 || height <= 0) {
            return;
        }
        float bevelInset = bevelPaint.getStrokeWidth() * 0.5f;
        float cardInset = bevelPaint.getStrokeWidth();
        float rimInset = cardInset + rimPaint.getStrokeWidth() * 0.5f;
        bevelRect.set(bevelInset, bevelInset, width - bevelInset, height - bevelInset);
        cardRect.set(cardInset, cardInset, width - cardInset, height - cardInset);
        rimRect.set(rimInset, rimInset, width - rimInset, height - rimInset);

        boolean lightGlass = glassInk != 0 && isDarkInk(glassInk);
        int fillTop = lightGlass ? 0xC8F4F7FC : 0x34FFFFFF;
        int fillMid = lightGlass ? 0xA8E9EFF7 : 0x18FFFFFF;
        int fillBottom = lightGlass ? 0x9ADCE6F2 : 0x1F0C1422;
        int rimTop = lightGlass ? 0xD8FFFFFF : 0x62FFFFFF;
        int rimMid = lightGlass ? 0x70FFFFFF : 0x24FFFFFF;
        int rimBottom = lightGlass ? 0x489FB2C8 : 0x1AFFFFFF;
        int sheenTop = lightGlass ? 0x44FFFFFF : 0x24FFFFFF;
        int sheenMid = 0x00FFFFFF;

        fillPaint.setShader(new LinearGradient(
                0f, 0f, width, height,
                new int[]{fillTop, fillMid, fillBottom},
                new float[]{0f, 0.52f, 1f},
                Shader.TileMode.CLAMP));

        rimPaint.setShader(new LinearGradient(
                0f, 0f, width, height,
                new int[]{rimTop, rimMid, rimBottom},
                new float[]{0f, 0.45f, 1f},
                Shader.TileMode.CLAMP));

        sheenPaint.setShader(new LinearGradient(
                0f, 0f, 0f, height * 0.45f,
                sheenTop, sheenMid,
                Shader.TileMode.CLAMP));

        bevelPaint.setColor(lightGlass ? 0x18000000 : 0x2A000000);
    }

    private float dp(float value) {
        return value * density;
    }
}
