package com.gathin.tvhome;

import android.graphics.Path;
import android.graphics.RectF;

/**
 * Builds an exact Apple iOS/tvOS G2-continuous squircle ({@code CALayerCornerCurve.continuous},
 * 60% corner smoothing).
 *
 * Each corner uses three strictly convex cubic segments:
 * 1) G2 ease-in from the straight edge (curvature ramps smoothly from 0 -> 1/R, zero kink),
 * 2) 36-degree circular apex arc (constant curvature 1/R),
 * 3) G2 ease-out onto the perpendicular edge (curvature ramps smoothly from 1/R -> 0).
 *
 * The entire control polygon is strictly convex so Android's ViewOutlineProvider casts a
 * matching hardware elevation shadow on API 26-34.
 */
final class SquirclePath {

    // Normalized Apple continuous-corner constants for unit radius R = 1 (s = 0.60, theta = 27 deg).
    private static final float P   = 1.528665f; // corner entry distance along straight edge
    private static final float C1  = 0.950359f; // ease-in control point 1 along straight edge
    private static final float C2  = 0.759921f; // ease-in control point 2 along straight edge
    private static final float P1X = 0.546010f; // arc start X offset from corner vertex
    private static final float P1Y = 0.108993f; // arc start Y offset from corner vertex
    private static final float A1X = 0.357847f; // apex arc cubic handle X offset from corner vertex
    private static final float A1Y = 0.204867f; // apex arc cubic handle Y offset from corner vertex

    private SquirclePath() {}

    static void build(Path out, float left, float top, float right, float bottom, float radius) {
        out.reset();
        float w = right - left;
        float h = bottom - top;
        if (w <= 0f || h <= 0f) return;

        // Ensure P * r never exceeds half of either side so the shape remains smooth and strictly convex.
        float r = Math.max(0f, Math.min(radius, Math.min(w, h) * 0.5f / P));
        if (r <= 0.1f) {
            out.addRect(left, top, right, bottom, Path.Direction.CW);
            return;
        }

        float p   = P   * r;
        float c1  = C1  * r;
        float c2  = C2  * r;
        float p1x = P1X * r;
        float p1y = P1Y * r;
        float a1x = A1X * r;
        float a1y = A1Y * r;

        // Start on top edge after top-left corner
        out.moveTo(left + p, top);

        // Top edge -> Top-right corner
        out.lineTo(right - p, top);
        out.cubicTo(right - c1, top,        right - c2, top,        right - p1x, top + p1y);
        out.cubicTo(right - a1x, top + a1y, right - a1y, top + a1x, right - p1y, top + p1x);
        out.cubicTo(right, top + c2,        right, top + c1,        right, top + p);

        // Right edge -> Bottom-right corner
        out.lineTo(right, bottom - p);
        out.cubicTo(right, bottom - c1,        right, bottom - c2,        right - p1y, bottom - p1x);
        out.cubicTo(right - a1y, bottom - a1x, right - a1x, bottom - a1y, right - p1x, bottom - p1y);
        out.cubicTo(right - c2, bottom,        right - c1, bottom,        right - p, bottom);

        // Bottom edge -> Bottom-left corner
        out.lineTo(left + p, bottom);
        out.cubicTo(left + c1, bottom,        left + c2, bottom,        left + p1x, bottom - p1y);
        out.cubicTo(left + a1x, bottom - a1y, left + a1y, bottom - a1x, left + p1y, bottom - p1x);
        out.cubicTo(left, bottom - c2,        left, bottom - c1,        left, bottom - p);

        // Left edge -> Top-left corner
        out.lineTo(left, top + p);
        out.cubicTo(left, top + c1,        left, top + c2,        left + p1y, top + p1x);
        out.cubicTo(left + a1y, top + a1x, left + a1x, top + a1y, left + p1x, top + p1y);
        out.cubicTo(left + c2, top,        left + c1, top,        left + p, top);

        out.close();
    }

    static void build(Path out, RectF rect, float radius) {
        build(out, rect.left, rect.top, rect.right, rect.bottom, radius);
    }
}
