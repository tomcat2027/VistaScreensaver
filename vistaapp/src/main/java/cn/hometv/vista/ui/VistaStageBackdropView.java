package cn.hometv.vista.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

/**
 * Full-bleed scenic backdrop for the Cinema Stage home screen.
 *
 * <p>Cross-fades bitmaps directly with {@link Paint#setAlpha(int)} (zero {@code saveLayerAlpha},
 * zero GPU {@code clipPath}) beneath a smooth editorial obsidian vignette that guarantees crisp
 * foreground typography readability without boxing the Hero copy.
 */
final class VistaStageBackdropView extends View {
    private static final long FADE_DURATION_MS = 360L;

    private final Paint fallbackPaint = new Paint();
    private final Paint currentPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint outgoingPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint horizontalVignette = new Paint();
    private final Paint verticalVignette = new Paint();
    private final Matrix drawMatrix = new Matrix();

    private Bitmap currentBitmap;
    private Bitmap outgoingBitmap;
    private float fadeProgress = 1f;
    private ValueAnimator fadeAnimator;

    VistaStageBackdropView(Context context) {
        super(context);
        setFocusable(false);
        setClickable(false);
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setBackdrop(Bitmap next, boolean animate) {
        if (next == currentBitmap || (next != null && next.isRecycled())) {
            return;
        }
        cancelFade();
        if (!animate || currentBitmap == null || currentBitmap.isRecycled() || next == null) {
            outgoingBitmap = null;
            currentBitmap = next;
            fadeProgress = 1f;
            invalidate();
            return;
        }
        outgoingBitmap = currentBitmap;
        currentBitmap = next;
        fadeProgress = 0f;
        fadeAnimator = ValueAnimator.ofFloat(0f, 1f);
        fadeAnimator.setDuration(FADE_DURATION_MS);
        fadeAnimator.setInterpolator(new DecelerateInterpolator(1.6f));
        fadeAnimator.addUpdateListener(anim -> {
            fadeProgress = (float) anim.getAnimatedValue();
            invalidate();
        });
        fadeAnimator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                outgoingBitmap = null;
                fadeProgress = 1f;
                fadeAnimator = null;
                invalidate();
            }
        });
        fadeAnimator.start();
    }

    void clearOutgoingReference() {
        if (outgoingBitmap != null || fadeAnimator != null) {
            cancelFade();
            outgoingBitmap = null;
            fadeProgress = 1f;
            invalidate();
        }
    }

    void detachIfNot(Bitmap keep) {
        clearOutgoingReference();
        if (currentBitmap != null && currentBitmap != keep) {
            currentBitmap = null;
            invalidate();
        }
    }

    void clearReferences() {
        cancelFade();
        currentBitmap = null;
        outgoingBitmap = null;
        invalidate();
    }

    private void cancelFade() {
        if (fadeAnimator != null) {
            fadeAnimator.cancel();
            fadeAnimator = null;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            return;
        }
        fallbackPaint.setShader(new LinearGradient(
                0f, 0f, w, h,
                new int[]{0xFF070B12, 0xFF0D1727, 0xFF080C14},
                new float[]{0f, 0.55f, 1f},
                Shader.TileMode.CLAMP));
        // Left-weighted vignette keeps Hero typography sharp while revealing artwork on the right.
        horizontalVignette.setShader(new LinearGradient(
                0f, 0f, w, 0f,
                new int[]{0xE005080F, 0xA605080F, 0x3A05080F, 0x1005080F},
                new float[]{0f, 0.34f, 0.66f, 1f},
                Shader.TileMode.CLAMP));
        // Bottom vignette anchors the 5-card visual strip seamlessly onto deep obsidian.
        verticalVignette.setShader(new LinearGradient(
                0f, 0f, 0f, h,
                new int[]{0x6605080F, 0x0005080F, 0x3D05080F, 0xEE05080F},
                new float[]{0f, 0.20f, 0.56f, 1f},
                Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        canvas.drawRect(0f, 0f, w, h, fallbackPaint);

        if (outgoingBitmap != null && !outgoingBitmap.isRecycled()) {
            outgoingPaint.setAlpha(255);
            drawCenterCrop(canvas, outgoingBitmap, w, h, outgoingPaint);
        }
        if (currentBitmap != null && !currentBitmap.isRecycled()) {
            currentPaint.setAlpha(Math.round(fadeProgress * 255f));
            drawCenterCrop(canvas, currentBitmap, w, h, currentPaint);
        }
        canvas.drawRect(0f, 0f, w, h, horizontalVignette);
        canvas.drawRect(0f, 0f, w, h, verticalVignette);
    }

    private void drawCenterCrop(Canvas canvas, Bitmap bitmap, int w, int h, Paint paint) {
        int bw = bitmap.getWidth();
        int bh = bitmap.getHeight();
        if (bw <= 0 || bh <= 0) {
            return;
        }
        float scale = Math.max((float) w / bw, (float) h / bh);
        float dx = (w - bw * scale) * 0.5f;
        float dy = (h - bh * scale) * 0.5f;
        drawMatrix.setScale(scale, scale);
        drawMatrix.postTranslate(dx, dy);
        canvas.drawBitmap(bitmap, drawMatrix, paint);
    }
}
