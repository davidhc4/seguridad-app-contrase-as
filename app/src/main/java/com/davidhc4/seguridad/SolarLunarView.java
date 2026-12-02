package com.davidhc4.seguridad;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;

/** Compact sun-to-crescent mark used by the appearance selector. */
public final class SolarLunarView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path moon = new Path();
    private float progress;
    private int color;
    private ValueAnimator animator;

    public SolarLunarView(Context context, boolean dark, int color) {
        super(context);
        progress = dark ? 1f : 0f;
        this.color = color;
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public SolarLunarView(Context context, AttributeSet attrs) {
        super(context, attrs);
        color = 0xff0a84ff;
        setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public void animateTo(boolean dark, int targetColor, Runnable onFinished) {
        cancelAnimation();
        float target = dark ? 1f : 0f;
        if (progress == target || !ValueAnimator.areAnimatorsEnabled()) {
            progress = target;
            color = targetColor;
            invalidate();
            if (onFinished != null) onFinished.run();
            return;
        }

        final float startProgress = progress;
        final int startColor = color;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(560L);
        animator.setInterpolator(new AccelerateDecelerateInterpolator());
        animator.addUpdateListener(value -> {
            float fraction = (Float) value.getAnimatedValue();
            progress = startProgress + (target - startProgress) * fraction;
            color = blend(startColor, targetColor, fraction);
            postInvalidateOnAnimation();
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(android.animation.Animator animation) { cancelled = true; }
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (!cancelled) {
                    progress = target;
                    color = targetColor;
                    invalidate();
                }
                animator = null;
                if (!cancelled && onFinished != null) onFinished.run();
            }
        });
        animator.start();
    }

    public void cancelAnimation() {
        if (animator != null) {
            ValueAnimator current = animator;
            animator = null;
            current.cancel();
        }
    }

    float visualProgress() { return progress; }
    int visualColor() { return color; }

    void setVisualState(float progress, int color) {
        this.progress = Math.max(0f, Math.min(1f, progress));
        this.color = color;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        float scale = size / 28f;
        float cx = getWidth() * .5f;
        float cy = getHeight() * .5f;
        float sunAmount = 1f - progress;
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(Math.round(255f * progress));
        drawCrescent(canvas, cx, cy, 8.2f * scale);

        paint.setAlpha(Math.round(255f * sunAmount));
        canvas.drawCircle(cx, cy, 5.7f * scale * sunAmount, paint);
        if (sunAmount > 0f) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(1.8f * scale);
            paint.setAlpha(Math.round(255f * sunAmount));
            float inner = (7.2f + 2.2f * sunAmount) * scale;
            float outer = inner + (.8f + 3.4f * sunAmount) * scale;
            for (int i = 0; i < 8; i++) {
                double angle = Math.PI * i / 4d;
                float cos = (float) Math.cos(angle);
                float sin = (float) Math.sin(angle);
                canvas.drawLine(cx + cos * inner, cy + sin * inner,
                        cx + cos * outer, cy + sin * outer, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }
    }

    private void drawCrescent(Canvas canvas, float cx, float cy, float radius) {
        moon.reset();
        moon.addCircle(cx, cy, radius, Path.Direction.CW);
        Path cutout = new Path();
        cutout.addCircle(cx + radius * .48f, cy - radius * .3f, radius * .88f, Path.Direction.CW);
        moon.op(cutout, Path.Op.DIFFERENCE);
        canvas.drawPath(moon, paint);
    }

    private static int blend(int from, int to, float amount) {
        float inverse = 1f - amount;
        int a = Math.round(((from >>> 24) & 0xff) * inverse + ((to >>> 24) & 0xff) * amount);
        int r = Math.round(((from >>> 16) & 0xff) * inverse + ((to >>> 16) & 0xff) * amount);
        int g = Math.round(((from >>> 8) & 0xff) * inverse + ((to >>> 8) & 0xff) * amount);
        int b = Math.round((from & 0xff) * inverse + (to & 0xff) * amount);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

}
