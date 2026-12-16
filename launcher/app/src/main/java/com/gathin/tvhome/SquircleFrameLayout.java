package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

/**
 * FrameLayout clipped to an exact Apple tvOS G2-continuous squircle with true 8-bit anti-aliased
 * edges (via hardware saveLayer + EVEN_ODD DST_OUT corner erase mask, working identically on
 * Android 9 through 14) and a matching convex squircle elevation drop shadow.
 */
public class SquircleFrameLayout extends FrameLayout {

    private final Path clipPath = new Path();
    private final Path erasePath = new Path();
    private final Paint erasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float cornerRadiusPx = 0f;

    public SquircleFrameLayout(Context context) {
        this(context, null);
    }

    public SquircleFrameLayout(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SquircleFrameLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        erasePath.setFillType(Path.FillType.EVEN_ODD);
        erasePaint.setColor(0xFF000000);
        erasePaint.setStyle(Paint.Style.FILL);
        erasePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        setWillNotDraw(false);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int w = view.getWidth();
                int h = view.getHeight();
                if (w <= 0 || h <= 0) return;
                float r = cornerRadiusPx > 0f
                        ? cornerRadiusPx
                        : AppAdapter.cornerRadius(w, view.getResources().getDisplayMetrics().density);
                SquirclePath.build(clipPath, 0f, 0f, w, h, r);
                if (Build.VERSION.SDK_INT >= 30) {
                    outline.setPath(clipPath);
                } else {
                    try {
                        outline.setConvexPath(clipPath);
                    } catch (IllegalArgumentException e) {
                        outline.setRoundRect(0, 0, w, h, r);
                    }
                }
                outline.setAlpha(1.0f);
            }
        });
        // Elevation shadow uses the ViewOutlineProvider path; pixel clipping uses our anti-aliased
        // EVEN_ODD DST_OUT corner erase in draw() because Outline.canClip() is false for custom Paths.
        setClipToOutline(false);
    }

    public void setSquircleRadius(float px) {
        if (Math.abs(this.cornerRadiusPx - px) > 0.25f) {
            this.cornerRadiusPx = px;
            rebuildPath(getWidth(), getHeight());
            invalidateOutline();
            invalidate();
        }
    }

    private void rebuildPath(int w, int h) {
        if (w <= 0 || h <= 0) return;
        float r = cornerRadiusPx > 0f
                ? cornerRadiusPx
                : AppAdapter.cornerRadius(w, getResources().getDisplayMetrics().density);
        SquirclePath.build(clipPath, 0f, 0f, w, h, r);
        erasePath.reset();
        erasePath.setFillType(Path.FillType.EVEN_ODD);
        erasePath.addRect(-2f, -2f, w + 2f, h + 2f, Path.Direction.CW);
        erasePath.addPath(clipPath);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildPath(w, h);
    }

    @Override
    public void draw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            super.draw(canvas);
            return;
        }
        if (erasePath.isEmpty()) rebuildPath(w, h);
        int save = canvas.saveLayer(0f, 0f, w, h, null);
        super.draw(canvas);
        canvas.drawPath(erasePath, erasePaint);
        canvas.restoreToCount(save);
    }
}
