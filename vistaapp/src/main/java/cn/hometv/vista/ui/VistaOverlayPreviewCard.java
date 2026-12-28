package cn.hometv.vista.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

import cn.hometv.vista.R;
import cn.hometv.vista.data.VistaSettings;

/**
 * Miniature 16:9 preview frame inside the Display drawer tab that faithfully reflects the
 * selected borderless {@link OverlayPreset} and POI language with zero card chrome over video.
 */
final class VistaOverlayPreviewCard extends View {
    private static final float CORNER_RADIUS_DP = 14f;

    private final float density;
    private final Paint fallbackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF frameRect = new RectF();
    private final RectF rimRect = new RectF();
    private final Matrix shaderMatrix = new Matrix();

    private Bitmap bitmap;
    private BitmapShader shader;
    private OverlayPreset preset = OverlayPreset.CINEMA;
    private String poiLang = VistaSettings.POI_LANG_ZH;

    VistaOverlayPreviewCard(Context context) {
        super(context);
        this.density = context.getResources().getDisplayMetrics().density;
        setFocusable(false);
        setClickable(false);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, dp(1f)));
        rimPaint.setColor(0x40FFFFFF);
        textPaint.setShadowLayer(dp(3f), 0f, dp(0.5f), 0xB8000000);
    }

    void update(Bitmap backdrop, OverlayPreset nextPreset, String nextPoiLang) {
        if (backdrop != bitmap && (backdrop == null || !backdrop.isRecycled())) {
            bitmap = backdrop;
            shader = backdrop != null
                    ? new BitmapShader(backdrop, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) : null;
            imagePaint.setShader(shader);
            updateShaderMatrix(getWidth(), getHeight());
        }
        this.preset = nextPreset != null ? nextPreset : OverlayPreset.CINEMA;
        this.poiLang = nextPoiLang != null ? nextPoiLang : VistaSettings.POI_LANG_ZH;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            return;
        }
        frameRect.set(0f, 0f, w, h);
        fallbackPaint.setShader(new LinearGradient(
                0f, 0f, w, h,
                new int[]{0xFF14243B, 0xFF0A1220, 0xFF0E1D30},
                null, Shader.TileMode.CLAMP));
        scrimPaint.setShader(new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{0x4D04070D, 0x0004070D, 0x7A04070D},
                new float[]{0f, 0.45f, 1f},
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
        canvas.drawRoundRect(frameRect, r, r, fallbackPaint);
        if (shader != null && bitmap != null && !bitmap.isRecycled()) {
            canvas.drawRoundRect(frameRect, r, r, imagePaint);
        }
        canvas.drawRoundRect(frameRect, r, r, scrimPaint);

        // Always show a subtle non-empty sample backdrop aligned with the real Vista overlay feel.
        float padH = dp(18f);
        float padV = dp(14f);

        if (preset == OverlayPreset.CINEMA || preset == OverlayPreset.AMBIENT) {
            // Optional landmark text at bottom-left unless POI language is off.
            if (!VistaSettings.POI_LANG_OFF.equals(poiLang)) {
                boolean en = VistaSettings.POI_LANG_EN.equals(poiLang);
                String title = getContext().getString(
                        en ? R.string.preview_poi_title_en : R.string.preview_poi_title_zh);
                String sub = getContext().getString(
                        en ? R.string.preview_poi_sub_en : R.string.preview_poi_sub_zh);
                textPaint.setTextAlign(Paint.Align.LEFT);
                textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                textPaint.setTextSize(sp(13f));
                textPaint.setColor(0xFFFFFFFF);
                canvas.drawText(title, padH, h - padV - dp(14f), textPaint);
                textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                textPaint.setTextSize(sp(9.5f));
                textPaint.setColor(0xD8FFFFFF);
                canvas.drawText(sub, padH, h - padV, textPaint);
            }

            if (preset == OverlayPreset.CINEMA) {
                textPaint.setTextAlign(Paint.Align.RIGHT);
                textPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                textPaint.setTextSize(sp(20f));
                textPaint.setColor(0xFFFFFFFF);
                canvas.drawText("20:42", w - padH, h - padV - dp(14f), textPaint);
                textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                textPaint.setTextSize(sp(9f));
                textPaint.setColor(0xD8FFFFFF);
                canvas.drawText(getContext().getString(R.string.preview_date_sample),
                        w - padH, h - padV, textPaint);
            } else {
                // AMBIENT: top-left clock + date, top-right subtle weather hint.
                textPaint.setTextAlign(Paint.Align.LEFT);
                textPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                textPaint.setTextSize(sp(22f));
                textPaint.setColor(0xFFFFFFFF);
                canvas.drawText("20:42", padH, padV + dp(18f), textPaint);
                textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                textPaint.setTextSize(sp(9f));
                textPaint.setColor(0xD8FFFFFF);
                canvas.drawText(getContext().getString(R.string.preview_date_sample),
                        padH, padV + dp(31f), textPaint);

                textPaint.setTextAlign(Paint.Align.RIGHT);
                textPaint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
                textPaint.setTextSize(sp(14f));
                textPaint.setColor(0xFFFFFFFF);
                canvas.drawText("22°", w - padH, padV + dp(15f), textPaint);
                textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                textPaint.setTextSize(sp(8.5f));
                textPaint.setColor(0xD0FFFFFF);
                canvas.drawText(getContext().getString(R.string.preview_weather_sample),
                        w - padH, padV + dp(27f), textPaint);
            }
        } else {
            // PURE: unobstructed scenic frame with subtle label in top-right corner only in preview.
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            textPaint.setTextSize(sp(10f));
            textPaint.setColor(0x99FFFFFF);
            canvas.drawText(getContext().getString(R.string.preview_pure_hint),
                    w * 0.5f, h - dp(12f), textPaint);
        }

        float half = rimPaint.getStrokeWidth() * 0.5f;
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
