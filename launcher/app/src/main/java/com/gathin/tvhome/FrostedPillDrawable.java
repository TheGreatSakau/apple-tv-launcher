package com.gathin.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Draws the same wallpaper-adaptive blurred-white frosted glass used by {@link DockDecoration}
 * for the top-left time capsule and top-right circular icon buttons.
 *
 * Uses floating-point matrix alignment against the blurred wallpaper backdrop, 8-bit anti-aliased
 * EVEN_ODD DST_OUT clipping, and a matching capsule/circle Outline for 3D elevation shadows.
 */
final class FrostedPillDrawable extends Drawable {

    private final View host;
    private final float density;
    private final Paint blurPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint tintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint erasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clipPath = new Path();
    private final Path erasePath = new Path();
    private final Path edgePath = new Path();
    private final RectF rect = new RectF();
    private final RectF edgeRect = new RectF();
    private final Matrix bgMatrix = new Matrix();
    private final int[] hostLoc = new int[2];

    private Bitmap backdrop;
    private boolean focused;
    private boolean activated;
    private float shaderHeight = -1f;
    private int shaderMode = -1;

    FrostedPillDrawable(View host, float density) {
        this.host = host;
        this.density = density;
        edgePaint.setStyle(Paint.Style.STROKE);
        erasePaint.setColor(0xFF000000);
        erasePaint.setStyle(Paint.Style.FILL);
        erasePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
    }

    void setBackdrop(@Nullable Bitmap blurred) {
        this.backdrop = blurred;
        invalidateSelf();
        host.invalidate();
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(@NonNull int[] state) {
        boolean f = false;
        boolean a = false;
        for (int s : state) {
            if (s == android.R.attr.state_focused) f = true;
            else if (s == android.R.attr.state_activated) a = true;
        }
        if (f != focused || a != activated) {
            focused = f;
            activated = a;
            shaderMode = -1;
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        super.onBoundsChange(bounds);
        rect.set(bounds);
        float r = rect.height() * 0.5f;
        clipPath.reset();
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW);
        // Outer erase rect extends 10px past saveLayer bounds so anti-aliasing never leaves a ghost box.
        erasePath.reset();
        erasePath.setFillType(Path.FillType.EVEN_ODD);
        erasePath.addRect(rect.left - 10f, rect.top - 10f, rect.right + 10f, rect.bottom + 10f, Path.Direction.CW);
        erasePath.addPath(clipPath);
        shaderHeight = -1f;
    }

    private void ensurePaints() {
        int mode = activated ? 2 : 0;
        float h = rect.height();
        if (mode == shaderMode && Math.abs(h - shaderHeight) < 0.5f) return;
        shaderMode = mode;
        shaderHeight = h;

        if (activated) {
            tintPaint.setShader(null);
            tintPaint.setColor(0x596EC1FF);
            edgePaint.setStrokeWidth(1.5f * density);
            edgePaint.setColor(0xFF6EC1FF);
        } else {
            // Identical frosted blurred-white glass whether resting or focused (focus shows via scale pop + shadow only).
            tintPaint.setShader(new LinearGradient(0f, rect.top, 0f, rect.bottom,
                    0x7AF2F2F7, 0x64E2E2EA, Shader.TileMode.CLAMP));
            edgePaint.setStrokeWidth(0.85f * density);
            edgePaint.setColor(0x38FFFFFF);
        }
        float halfStroke = edgePaint.getStrokeWidth() * 0.5f;
        edgeRect.set(rect.left + halfStroke, rect.top + halfStroke, rect.right - halfStroke, rect.bottom - halfStroke);
        float er = edgeRect.height() * 0.5f;
        edgePath.reset();
        edgePath.addRoundRect(edgeRect, er, er, Path.Direction.CW);
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (rect.width() <= 0f || rect.height() <= 0f) return;
        ensurePaints();

        if (backdrop != null && !backdrop.isRecycled()) {
            int save = canvas.saveLayer(rect.left, rect.top, rect.right, rect.bottom, null);
            host.getLocationInWindow(hostLoc);
            DisplayMetrics dm = host.getResources().getDisplayMetrics();
            float sw = Math.max(1f, dm.widthPixels);
            float sh = Math.max(1f, dm.heightPixels);
            float bw = Math.max(1f, backdrop.getWidth());
            float bh = Math.max(1f, backdrop.getHeight());
            float viewScaleX = Math.max(0.01f, host.getScaleX());
            float viewScaleY = Math.max(0.01f, host.getScaleY());

            bgMatrix.reset();
            bgMatrix.postScale(sw / bw / viewScaleX, sh / bh / viewScaleY);
            bgMatrix.postTranslate(-hostLoc[0] / viewScaleX, -hostLoc[1] / viewScaleY);

            canvas.drawBitmap(backdrop, bgMatrix, blurPaint);
            canvas.drawRect(rect, tintPaint);
            canvas.drawPath(erasePath, erasePaint);
            canvas.restoreToCount(save);
        } else {
            canvas.drawPath(clipPath, tintPaint);
        }
        canvas.drawPath(edgePath, edgePaint);
    }

    @Override
    public void getOutline(@NonNull Outline outline) {
        Rect b = getBounds();
        if (!b.isEmpty()) {
            outline.setRoundRect(b, b.height() * 0.5f);
            outline.setAlpha(1.0f);
        }
    }

    @Override
    public void setAlpha(int alpha) {
        tintPaint.setAlpha(alpha);
        edgePaint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        tintPaint.setColorFilter(colorFilter);
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
