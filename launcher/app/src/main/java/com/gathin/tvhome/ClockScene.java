package com.gathin.tvhome;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.ImageView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Apple TV Depth Effect clock screensaver (layout dream_clock):
 * Layer 1 (dreamAmbient): Apple TV wallpaper
 * Layer 2 (dreamContent): Giant bold rounded numerals (Quicksand Bold)
 * Layer 3 (dreamForeground): AI depth cutout PNG placing peaks, skylines, and trees IN FRONT of the clock!
 */
final class ClockScene {

    private static final long MOVE_MS = 60_000L;
    private static final int GLOW_STEPS = 16;
    private static final long GLOW_STEP_MS = 500L;
    private static final int[] PALETTE = {0xFF2B5CFF, 0xFF00A39A, 0xFF8A3FFC, 0xFFE0661B, 0xFFD6336C};

    private static final class DepthSpec {
        final File cutoutFile;
        final float centerYRatio;
        DepthSpec(File cutoutFile, float centerYRatio) {
            this.cutoutFile = cutoutFile;
            this.centerYRatio = centerYRatio;
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final View content;
    private final ImageView ambient;
    private final ImageView foreground;
    private final View ampmView;
    private final View dateView;
    private final GradientDrawable glow;
    private int colorIndex;
    private int glowColor;
    private boolean wallpaperShown;
    private File wallpaperFile;
    private int wallpaperShade;
    private Resources wallpaperRes;
    private int wallpaperGeneration;
    private List<File> rotation;
    private long rotationMs;
    private long shownMs;
    private String order;
    private Map<String, Set<String>> moods;
    private String latitude, longitude;
    private final Map<String, DepthSpec> depthSpecs = new HashMap<>();
    private DepthSpec activeDepth;
    private Bitmap currentBgBmp;
    private Bitmap currentFgBmp;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (wallpaperFile == null && !wallpaperShown) moveClock();
            shiftGlow();
            advanceWallpaper();
            handler.postDelayed(this, MOVE_MS);
        }
    };

    ClockScene(View root) {
        content = root.findViewById(R.id.dreamContent);
        ambient = root.findViewById(R.id.dreamAmbient);
        foreground = root.findViewById(R.id.dreamForeground);
        ampmView = root.findViewById(R.id.dreamAmpm);
        dateView = root.findViewById(R.id.dreamDate);
        glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        ambient.setBackground(glow);
        ambient.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
                glow.setGradientRadius((r - l) * 0.55f));
        colorIndex = random.nextInt(PALETTE.length);
        setGlow(PALETTE[colorIndex]);
    }

    void start() {
        content.setAlpha(0f);
        content.post(() -> {
            placeClock();
            content.animate().alpha(1f).setDuration(900).start();
        });
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, MOVE_MS);
        if (wallpaperFile != null && !wallpaperShown) loadWallpaper();
        else if (wallpaperFile == null && !wallpaperShown && wallpaperRes != null) loadBundledDefault();
    }

    private void loadBundledDefault() {
        Resources res = wallpaperRes;
        int generation = ++wallpaperGeneration;
        new Thread(() -> {
            Bitmap bg = null;
            try (java.io.InputStream is = res.openRawResource(R.raw.default_aerial)) {
                bg = BitmapFactory.decodeStream(is);
            } catch (Exception | OutOfMemoryError ignored) {}
            if (bg == null) return;
            Bitmap finalBg = bg;
            handler.post(() -> {
                if (generation != wallpaperGeneration) {
                    finalBg.recycle();
                    return;
                }
                wallpaperShown = true;
                activeDepth = null;
                ambient.setBackground(null);
                ambient.setImageBitmap(finalBg);
                if (foreground != null) foreground.setVisibility(View.GONE);
                if (ampmView != null) ampmView.setVisibility(View.GONE);
                if (dateView != null) dateView.setVisibility(View.GONE);
                placeClock();
                Bitmap oldBg = currentBgBmp;
                currentBgBmp = finalBg;
                if (oldBg != null && oldBg != finalBg) handler.postDelayed(oldBg::recycle, 400);
            });
        }, "clock-default-wallpaper").start();
    }

    void stop() {
        handler.removeCallbacksAndMessages(null);
        content.animate().cancel();
        wallpaperGeneration++;
    }

    void useHomeWallpaper(Context ctx) {
        Config cfg;
        try {
            cfg = Config.load(ctx);
        } catch (RuntimeException e) {
            return;
        }
        if (!cfg.clockWallpaper) {
            if (!cfg.clockGlow) {
                wallpaperShown = true;
                ambient.setBackground(null);
            }
            return;
        }
        loadDepthManifest(ctx);

        if (cfg.wallpapers.isEmpty()) {
            wallpaperFile = null;
        } else {
            rotation = new ArrayList<>(cfg.wallpapers);

            String shown = ctx.getSharedPreferences("wallpaper_rotation", Context.MODE_PRIVATE)
                    .getString("image", "");
            File current = WallpaperRotation.find(rotation, shown);
            wallpaperFile = current != null ? current : rotation.get(random.nextInt(rotation.size()));
            activeDepth = depthSpecs.get(wallpaperFile.getName());

            // Respect wallpaper_rotation_minutes = 0 (manual / return-to-home only; no automatic timer switching).
            rotationMs = cfg.wallpaperRotationMinutes > 0 ? cfg.wallpaperRotationMinutes * 60_000L : 0L;
            order = cfg.wallpaperOrder;
            moods = cfg.wallpaperMoods;
            latitude = moods.isEmpty() ? "" : ctx.getString(R.string.latitude);
            longitude = moods.isEmpty() ? "" : ctx.getString(R.string.longitude);
        }
        wallpaperShade = (cfg.clockWallpaperDim * 255 / 100) << 24;
        wallpaperRes = ctx.getResources();
    }

    /** Lets DPAD Left/Right in ClockActivity flip cleanly between Depth Effect wallpapers. */
    void stepWallpaper(int delta) {
        if (rotation == null || rotation.size() < 2 || wallpaperFile == null) return;
        int idx = rotation.indexOf(wallpaperFile);
        if (idx < 0) idx = 0;
        int nextIdx = (idx + delta + rotation.size()) % rotation.size();
        wallpaperFile = rotation.get(nextIdx);
        activeDepth = depthSpecs.get(wallpaperFile.getName());
        shownMs = 0;
        wallpaperShown = false;
        loadWallpaper();
    }

    private void loadDepthManifest(Context ctx) {
        depthSpecs.clear();
        File themeDir = Config.dir(ctx);
        if (themeDir == null) return;
        File depthDir = new File(themeDir, ThemeFiles.DEPTH);
        File layout = new File(depthDir, ThemeFiles.DEPTH_LAYOUT);
        if (!layout.isFile()) return;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(layout), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split("\t");
                if (parts.length < 3) continue;
                File png = new File(depthDir, parts[1].trim());
                if (png.isFile() && png.length() > 1000) {
                    try {
                        float yRatio = Float.parseFloat(parts[2].trim());
                        depthSpecs.put(parts[0].trim(), new DepthSpec(png, yRatio));
                    } catch (NumberFormatException ignored) {}
                }
            }
        } catch (Exception ignored) {}
    }

    private void loadWallpaper() {
        File file = wallpaperFile;
        DepthSpec depth = depthSpecs.get(file.getName());
        int shade = depth != null ? 0 : wallpaperShade;
        Resources res = wallpaperRes;
        DisplayMetrics dm = res.getDisplayMetrics();
        int w = dm.widthPixels, h = dm.heightPixels;
        int generation = ++wallpaperGeneration;
        new Thread(() -> {
            Bitmap bg = decode(file, w, h, Bitmap.Config.ARGB_8888);
            if (bg == null) return;
            Bitmap fg = depth != null ? decode(depth.cutoutFile, w, h, Bitmap.Config.ARGB_8888) : null;
            handler.post(() -> {
                if (generation != wallpaperGeneration) {
                    bg.recycle();
                    if (fg != null) fg.recycle();
                    return;
                }
                wallpaperShown = true;
                activeDepth = fg != null ? depth : null;

                ambient.setBackground(null);
                if (shade != 0) {
                    ambient.setImageDrawable(new LayerDrawable(new Drawable[]{
                            new BitmapDrawable(res, bg), new ColorDrawable(shade)}));
                } else {
                    ambient.setImageBitmap(bg);
                }

                if (foreground != null) {
                    if (fg != null) {
                        foreground.setImageBitmap(fg);
                        foreground.setVisibility(View.VISIBLE);
                    } else {
                        foreground.setImageDrawable(null);
                        foreground.setVisibility(View.GONE);
                    }
                }

                // Pure Apple TV Depth Clock style: giant clean numerals without AM/PM or date clutter
                if (ampmView != null) ampmView.setVisibility(View.GONE);
                if (dateView != null) dateView.setVisibility(View.GONE);

                placeClock();

                Bitmap oldBg = currentBgBmp;
                Bitmap oldFg = currentFgBmp;
                currentBgBmp = bg;
                currentFgBmp = fg;
                if (oldBg != null && oldBg != bg) handler.postDelayed(oldBg::recycle, 400);
                if (oldFg != null && oldFg != fg) handler.postDelayed(oldFg::recycle, 400);
            });
        }, "clock-wallpaper").start();
    }

    private static Bitmap decode(File file, int screenW, int screenH, Bitmap.Config config) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), options);
            int width = options.outWidth, height = options.outHeight;
            if (width <= 0 || height <= 0) return null;
            int sample = WallpaperSize.sampleSize(width, height, screenW, screenH);
            if (!WallpaperSize.accepted(width / sample, height / sample)) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            int[] scale = WallpaperSize.coverScale(width / sample, height / sample, screenW, screenH);
            if (scale != null) {
                options.inScaled = true;
                options.inDensity = scale[0];
                options.inTargetDensity = scale[1];
            }
            options.inPreferredConfig = config;
            return BitmapFactory.decodeFile(file.getPath(), options);
        } catch (Exception | OutOfMemoryError failure) {
            return null;
        }
    }

    private void advanceWallpaper() {
        if (rotation == null || rotationMs <= 0 || rotation.size() < 2) return;
        shownMs += MOVE_MS;
        if (shownMs < rotationMs) return;
        shownMs = 0;
        File next = WallpaperRotation.pick(playable(), wallpaperFile.getName(), order, random);
        if (next == null || next.equals(wallpaperFile)) return;
        wallpaperFile = next;
        activeDepth = depthSpecs.get(wallpaperFile.getName());
        wallpaperShown = false;
        loadWallpaper();
    }

    private List<File> playable() {
        if (moods == null || moods.isEmpty()) return rotation;
        LocalDateTime now = LocalDateTime.now();
        int[] sun = WallpaperMood.sun(now.toLocalDate(), latitude, longitude, ZoneId.systemDefault());
        return WallpaperMood.select(rotation, moods,
                WallpaperMood.timeOfDay(now.getHour() * 60 + now.getMinute(), sun[0], sun[1]));
    }

    private void moveClock() {
        content.animate().alpha(0f).setDuration(900).withLayer().withEndAction(() -> {
            placeClock();
            content.animate().alpha(1f).setDuration(1200).withLayer().start();
        }).start();
    }

    private void placeClock() {
        View parent = (View) content.getParent();
        int pw = parent.getWidth();
        int ph = parent.getHeight();
        if (pw <= 0 || ph <= 0) return;

        int cw = content.getWidth();
        int ch = content.getHeight();
        if (activeDepth != null || wallpaperFile != null || wallpaperShown) {
            // Compensate Quicksand TextClock's ~2.7% top metric offset so non-depth clocks sit dead-center (50.0%)
            // and depth-enabled clocks align to the exact audited <=20% / sparse-spread overlap target.
            float yCenterRatio = activeDepth != null ? Math.max(0.22f, activeDepth.centerYRatio - 0.027f) : 0.473f;
            float x = Math.max(0f, (pw - cw) / 2f);
            float y = Math.max(0f, Math.min(ph - ch, ph * yCenterRatio - ch / 2f));
            content.setX(x);
            content.setY(y);
            return;
        }

        int maxX = Math.max(0, pw - cw);
        int maxY = Math.max(0, ph - ch);
        float x = maxX * (0.1f + 0.8f * random.nextFloat());
        float y = maxY * (0.1f + 0.8f * random.nextFloat());
        content.setX(x);
        content.setY(y);
        glow.setGradientCenter((x + cw / 2f) / pw, (y + ch / 2f) / ph);
    }

    private void shiftGlow() {
        if (wallpaperShown) return;
        int from = glowColor;
        colorIndex = (colorIndex + 1) % PALETTE.length;
        int to = PALETTE[colorIndex];
        ArgbEvaluator eval = new ArgbEvaluator();
        for (int i = 1; i <= GLOW_STEPS; i++) {
            final int c = (int) eval.evaluate(i / (float) GLOW_STEPS, from, to);
            handler.postDelayed(() -> setGlow(c), i * GLOW_STEP_MS);
        }
    }

    private void setGlow(int rgb) {
        glowColor = rgb;
        int c = rgb & 0xFFFFFF;
        glow.setColors(new int[]{0x42000000 | c, 0x16000000 | c, 0x00000000});
    }
}
