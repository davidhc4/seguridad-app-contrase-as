package com.davidhc4.seguridad;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** Soft layered glass surface with a restrained highlight and fine outline. */
final class LiquidSurfaceDrawable extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final float radius;
    private final int fill;
    private final int outline;
    private final int highlight;
    private final boolean elevated;

    LiquidSurfaceDrawable(float radius, int fill, int outline, int highlight, boolean elevated) {
        this.radius = radius;
        this.fill = fill;
        this.outline = outline;
        this.highlight = highlight;
        this.elevated = elevated;
    }

    @Override public void draw(Canvas canvas) {
        bounds.set(getBounds());
        if (bounds.isEmpty()) return;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawRoundRect(bounds, radius, radius, paint);
        if (elevated) {
            Path top = new Path();
            RectF cap = new RectF(bounds.left + 1, bounds.top + 1, bounds.right - 1,
                    bounds.top + Math.min(bounds.height() * .52f, radius * 1.35f));
            top.addRoundRect(cap, radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(top);
            paint.setColor(highlight);
            canvas.drawRoundRect(cap, radius, radius, paint);
            canvas.restore();
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        paint.setColor(outline);
        canvas.drawRoundRect(bounds.left + .5f, bounds.top + .5f, bounds.right - .5f,
                bounds.bottom - .5f, radius, radius, paint);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
    @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
}
