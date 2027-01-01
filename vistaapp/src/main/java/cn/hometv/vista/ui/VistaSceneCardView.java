package cn.hometv.vista.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;

import cn.hometv.vista.data.VistaCategory;

/**
 * Focusable poster card for one of the five Vista scenic worlds on the Cinema Stage.
 *
 * <p>Uses {@link BitmapShader} with {@link Canvas#drawRoundRect} (zero GPU {@code clipPath}, zero
 * {@code saveLayerAlpha}) and renders crisp status, clip count, and hairline cache progress bar.
 */
final class VistaSceneCardView extends View {
    private static final float CORNER_RADIUS_DP = 14f;
    private static final float FOCUS_SCALE = 1.045f;
    private static final long FOCUS_ANIM_MS = 160L;

    final VistaCategory category;
    private final float density;
    private final Paint fallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint disabledVeilPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint focusGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint progressPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint titlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint metaPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pillTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF cardRect = new RectF();
    private final RectF rimRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF barRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private Bitmap bitmap;
    private BitmapShader shader;
    private String title = "";
    private String meta = "";
    private String statusText = "";
    private boolean enabledCategory = true;
    private float cacheRatio = 0f;

    VistaSceneCardView(Context context, VistaCategory category, Runnable onFocused, Runnable onClicked) {
        super(context);
        this.category = category;
        this.density = context.getResources().getDisplayMetrics().density;
        setFocusable(true);
        setFocusableInTouchMode(false);
        setDefaultFocusHighlightEnabled(false);
        setClickable(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w > 0 && h > 0) {
                    outline.setRoundRect(0, 0, w, h, dp(CORNER_RADIUS_DP));
                }
            }
        });

        rimPaint.setStyle(Paint.Style.STROKE);
        focusGlowPaint.setStyle(Paint.Style.STROKE);
        focusGlowPaint.setColor(0x557DD3FC);
        disabledVeilPaint.setColor(0x8806090F);
        trackPaint.setColor(0x30FFFFFF);
        progressPaint.setColor(0xFF7DD3FC);

        titlePaint.setColor(0xFFFFFFFF);
        titlePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titlePaint.setTextSize(sp(16f));
        titlePaint.setShadowLayer(dp(4f), 0f, dp(0.5f), 0xB8000000);

        metaPaint.setColor(0xD6E6EEF8);
        metaPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        metaPaint.setTextSize(sp(11.5f));
        metaPaint.setFontFeatureSettings("tnum");
        metaPaint.setShadowLayer(dp(3f), 0f, dp(0.5f), 0xB8000000);

        pillTextPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pillTextPaint.setTextSize(sp(10.5f));

        setOnFocusChangeListener((v, hasFocus) -> {
            animate().cancel();
            float scale = hasFocus ? FOCUS_SCALE : 1f;
            animate().scaleX(scale).scaleY(scale)
                    .setDuration(FOCUS_ANIM_MS)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
            setElevation(hasFocus ? dp(10f) : 0f);
            invalidate();
            if (hasFocus && onFocused != null) {
                onFocused.run();
            }
        });
        setOnClickListener(v -> {
            if (onClicked != null) {
                onClicked.run();
            }
        });
    }

    void bind(String title, String meta, String statusText, boolean enabled, float cacheRatio) {
        String safeTitle = title != null ? title : "";
        String safeMeta = meta != null ? meta : "";
        String safeStatus = statusText != null ? statusText : "";
        float safeRatio = Math.max(0f, Math.min(1f, cacheRatio));
        if (safeTitle.equals(this.title)
                && safeMeta.equals(this.meta)
                && safeStatus.equals(this.statusText)
                && enabled == this.enabledCategory
                && Float.compare(safeRatio, this.cacheRatio) == 0) {
            return;
        }
        this.title = safeTitle;
        this.meta = safeMeta;
        this.statusText = safeStatus;
        this.enabledCategory = enabled;
        this.cacheRatio = safeRatio;
        setContentDescription(this.title + ", " + this.meta + ", " + this.statusText);
        invalidate();
    }

    void setBackdrop(Bitmap next) {
        if (next == bitmap || (next != null && next.isRecycled())) {
            return;
        }
        bitmap = next;
        shader = next != null ? new BitmapShader(next, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) : null;
        imagePaint.setShader(shader);
        updateShaderMatrix(getWidth(), getHeight());
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            return;
        }
        cardRect.set(0f, 0f, w, h);
        fallbackPaint.setShader(new LinearGradient(
                0f, 0f, w, h,
                new int[]{0xFF141E30, 0xFF0C1422},
                null, Shader.TileMode.CLAMP));
        scrimPaint.setShader(new LinearGradient(
                0f, h * 0.34f, 0f, h,
                new int[]{0x0005080F, 0x8A05080F, 0xE605080F},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP));
        updateShaderMatrix(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float r = dp(CORNER_RADIUS_DP);
        boolean focused = hasFocus();

        canvas.drawRoundRect(cardRect, r, r, fallbackPaint);
        if (shader != null && bitmap != null && !bitmap.isRecycled()) {
            canvas.drawRoundRect(cardRect, r, r, imagePaint);
        }
        canvas.drawRoundRect(cardRect, r, r, scrimPaint);
        if (!enabledCategory) {
            canvas.drawRoundRect(cardRect, r, r, disabledVeilPaint);
        }

        // Top-right concise status pill (aurora cyan dot when enabled).
        if (!statusText.isEmpty()) {
            float dotR = dp(2.8f);
            float textW = pillTextPaint.measureText(statusText);
            float pillW = dp(10f) + dotR * 2f + dp(5f) + textW + dp(10f);
            float pillH = dp(21f);
            float pr = pillH * 0.5f;
            float left = w - dp(10f) - pillW;
            float top = dp(10f);
            pillRect.set(left, top, left + pillW, top + pillH);
            pillPaint.setColor(enabledCategory ? 0x990B1628 : 0x9912161E);
            canvas.drawRoundRect(pillRect, pr, pr, pillPaint);

            dotPaint.setColor(enabledCategory ? 0xFF38BDF8 : 0x8894A3B8);
            canvas.drawCircle(left + dp(10f) + dotR, top + pr, dotR, dotPaint);

            pillTextPaint.setColor(enabledCategory ? 0xFFEAF6FF : 0xB8CBD5E1);
            Paint.FontMetrics fm = pillTextPaint.getFontMetrics();
            float ty = top + pr - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(statusText, left + dp(10f) + dotR * 2f + dp(5f), ty, pillTextPaint);
        }

        // Bottom-left typography directly over soft editorial vignette.
        float textX = dp(14f);
        float metaBase = h - dp(cacheRatio > 0f ? 15f : 12f);
        float titleBase = metaBase - dp(18f);
        metaPaint.setColor(enabledCategory ? 0xD6E6EEF8 : 0x88CBD5E1);
        titlePaint.setColor(enabledCategory ? 0xFFFFFFFF : 0xB8E2E8F0);
        canvas.drawText(meta, textX, metaBase, metaPaint);
        canvas.drawText(title, textX, titleBase, titlePaint);

        // Optional hairline cache progress along the bottom edge.
        if (cacheRatio > 0f) {
            float inset = dp(14f);
            float barH = dp(2.5f);
            float top = h - dp(7f);
            barRect.set(inset, top, w - inset, top + barH);
            canvas.drawRoundRect(barRect, barH * 0.5f, barH * 0.5f, trackPaint);
            float fillEnd = inset + (w - inset * 2f) * cacheRatio;
            barRect.set(inset, top, Math.max(inset + barH, fillEnd), top + barH);
            canvas.drawRoundRect(barRect, barH * 0.5f, barH * 0.5f, progressPaint);
        }

        // Crisp optical rim; widens to luminous ice-white + subtle cyan aura on focus.
        float stroke = dp(focused ? 2.2f : 1f);
        float half = stroke * 0.5f;
        if (focused) {
            focusGlowPaint.setStrokeWidth(dp(4.5f));
            rimRect.set(dp(2f), dp(2f), w - dp(2f), h - dp(2f));
            canvas.drawRoundRect(rimRect, Math.max(0f, r - dp(1.5f)), Math.max(0f, r - dp(1.5f)), focusGlowPaint);
        }
        rimPaint.setStrokeWidth(stroke);
        rimPaint.setColor(focused ? 0xF5FFFFFF : (enabledCategory ? 0x38FFFFFF : 0x1EFFFFFF));
        rimRect.set(half, half, w - half, h - half);
        canvas.drawRoundRect(rimRect, Math.max(0f, r - half), Math.max(0f, r - half), rimPaint);
    }

    private void updateShaderMatrix(int w, int h) {
        if (shader == null || bitmap == null || bitmap.isRecycled() || w <= 0 || h <= 0) {
            return;
        }
        int bw = bitmap.getWidth();
        int bh = bitmap.getHeight();
        if (bw <= 0 || bh <= 0) {
            return;
        }
        float scale = Math.max((float) w / bw, (float) h / bh);
        float dx = (w - bw * scale) * 0.5f;
        float dy = (h - bh * scale) * 0.5f;
        shaderMatrix.setScale(scale, scale);
        shaderMatrix.postTranslate(dx, dy);
        shader.setLocalMatrix(shaderMatrix);
    }

    private float dp(float v) { return v * density; }
    private float sp(float v) { return v * getResources().getDisplayMetrics().scaledDensity; }
}
