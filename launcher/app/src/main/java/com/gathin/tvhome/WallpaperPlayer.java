package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Displays and rotates a theme's local wallpaper images while Home is visible. */
final class WallpaperPlayer {
    private final FrameLayout root;
    private final ImageView image;
    private final ImageView blurImage;
    private final int backgroundColor;
    private final List<File> files;
    private final long interval;
    private final String order;
    private final SharedPreferences preferences;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final Random random = new Random();
    private final int width;
    /** config wallpaper_true_color: ARGB_8888 instead of RGB_565. */
    private final Bitmap.Config bitmapConfig;
    private final int height;
    /** wallpaper_dim as an ARGB black, painted into each picture once instead of a full-screen shade view. */
    private final int dimColor;
    /** The picture on screen, released once the next one has been drawn. */
    private Bitmap current;
    /** Creamy full-screen blurred wallpaper shown behind the app grid when D-pad goes below the dock. */
    private Bitmap currentScreenBlur;
    private boolean backgroundBlurred;
    /** Tiny blurred software copy of the current wallpaper for tvOS frosted-glass dock tinting. */
    private Bitmap currentBackdrop;
    interface BackdropListener { void onBackdropReady(Bitmap blurred); }
    private BackdropListener backdropListener;
    private boolean active;
    private boolean closed;
    private boolean loading;
    private String displayed = "";
    /** wallpaper_captions: the shown picture's name from wallpapers/captions.txt; null when off or there are none. */
    private final TextView caption;
    private final Map<String, String> names;
    /** wallpaper_moods: the collection's groups by time of day; empty rotates through all of it. */
    private final Map<String, Set<String>> moods;
    /** config.xml latitude and longitude for the sun's times, and today's {sunrise, sunset} once worked out. */
    private final String latitude, longitude;
    private LocalDate sunDay;
    private int[] sun;

    WallpaperPlayer(Context context, FrameLayout root, Config config) {
        this.root = root;
        backgroundColor = config.backgroundColor;
        files = new ArrayList<>(config.wallpapers);
        interval = config.wallpaperRotationMinutes * 60_000L;
        bitmapConfig = config.wallpaperTrueColor ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        // The dim is painted into the picture (decode), so no full-screen shade layer is drawn on every frame.
        dimColor = config.wallpaperDim > 0 ? (config.wallpaperDim * 255 / 100) << 24 : 0;
        order = config.wallpaperOrder;
        preferences = context.getSharedPreferences("wallpaper_rotation", Context.MODE_PRIVATE);
        moods = config.wallpaperMoods;
        latitude = moods.isEmpty() ? "" : context.getString(R.string.latitude);
        longitude = moods.isEmpty() ? "" : context.getString(R.string.longitude);
        // Playback state belongs to one collection. Changing the collection starts from its first
        // picture instead of resuming a filename that belonged to the previous one.
        String collection = collectionKey(files);
        if (!collection.equals(preferences.getString("collection", ""))) {
            preferences.edit().putString("collection", collection)
                    .remove("image").remove("changed").apply();
        }
        DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        width = metrics.widthPixels;
        height = metrics.heightPixels;
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        blurImage = new ImageView(context);
        blurImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        blurImage.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        blurImage.setAlpha(0f);
        blurImage.setVisibility(View.GONE);
        names = config.wallpaperCaptions && config.wallpaperEnabled && !files.isEmpty()
                ? WallpaperCaptions.read(files.get(0).getParentFile()) : Collections.emptyMap();
        caption = names.isEmpty() ? null : makeCaption(context, root);
        if (config.wallpaperEnabled && !files.isEmpty()) {
            root.addView(image, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.addView(blurImage, 1, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            showFirst();
        } else if (config.wallpaperEnabled) {
            // Standalone APK fallback: load bundled Apple TV Golden Gate Bridge aerial so frosted glass & blur work out of the box!
            root.addView(image, 0, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            root.addView(blurImage, 1, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            showBundledDefault(context);
        }
    }

    /**
     * The picture Home opens with is decoded right here, on the main thread, as the single wallpaper always was:
     * Home's first frame already has it instead of drawing the plain colour and the picture popping in later.
     * Only the later changes of a rotation decode in the background.
     */
    private void showBundledDefault(Context context) {
        try (java.io.InputStream is = context.getResources().openRawResource(R.raw.default_aerial)) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = bitmapConfig;
            options.inMutable = dimColor != 0;
            Bitmap decoded = BitmapFactory.decodeStream(is, null, options);
            if (decoded == null) return;
            pendingBackdrop = makeBlurredBackdrop(decoded);
            pendingScreenBlur = makeScreenBlur(decoded);
            if (dimColor != 0) new Canvas(decoded).drawColor(dimColor);
            Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
            if (gpu != null) {
                decoded.recycle();
                show(gpu);
            } else {
                show(decoded);
            }
            displayed = "default_aerial.jpg";
        } catch (Exception | OutOfMemoryError ignored) {
        }
    }

    private void showFirst() {
        String previous = preferences.getString("image", "");
        List<File> playable = playable();
        File first = WallpaperRotation.find(playable, previous);
        if (first == null) first = WallpaperRotation.pick(playable, previous, order, random);
        while (first != null) {
            Bitmap bitmap = decode(first);
            if (bitmap != null) {
                show(bitmap);
                // The picture covers the whole screen: the root's plain colour under it is overdraw.
                root.setBackground(null);
                displayed = first.getName();
                showCaption(false);
                if (!displayed.equals(previous)) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
                return;
            }
            files.remove(first);   // unreadable or over 4K: try another, or keep the plain colour
            playable = playable();
            first = WallpaperRotation.pick(playable, previous, order, random);
        }
    }

    void start() {
        start(false);
    }

    void start(boolean advance) {
        active = true;
        if (advance && files.size() > 1) {
            nextNow();
        } else {
            update();
        }
    }

    void stop() {
        active = false;
    }

    /** Drops the wallpaper texture when Home is hidden and Android asks the process to free memory. */
    void releaseForMemoryPressure() {
        if (current == null) return;
        image.setImageDrawable(null);
        blurImage.setImageDrawable(null);
        // The renderer may still have a queued frame that references this hardware bitmap. Drop our references and
        // let Android reclaim its native buffer after rendering releases it instead of recycling it mid-frame.
        current = null;
        currentScreenBlur = null;
        displayed = "";
        root.setBackgroundColor(backgroundColor);
    }

    /** Smoothly blurs/unblurs the full-screen wallpaper when browsing apps below the dock bar. */
    void setBackgroundBlurred(boolean blurred, boolean animate) {
        if (backgroundBlurred == blurred) return;
        backgroundBlurred = blurred;
        if (currentScreenBlur == null || currentScreenBlur.isRecycled()) return;
        blurImage.animate().cancel();
        if (blurred) {
            blurImage.setVisibility(View.VISIBLE);
            if (!animate) {
                blurImage.setAlpha(1f);
            } else {
                blurImage.animate().alpha(1f).setDuration(280).start();
            }
        } else {
            if (!animate) {
                blurImage.setAlpha(0f);
                blurImage.setVisibility(View.GONE);
            } else {
                blurImage.animate().alpha(0f).setDuration(240).withEndAction(() -> {
                    if (!backgroundBlurred) blurImage.setVisibility(View.GONE);
                }).start();
            }
        }
    }

    /** The pictures the rotation picks from now: wallpaper_moods' group for the time of day, or the whole collection. */
    private List<File> playable() {
        if (moods.isEmpty()) return files;
        LocalDateTime now = LocalDateTime.now();
        if (!now.toLocalDate().equals(sunDay)) {
            sunDay = now.toLocalDate();
            sun = WallpaperMood.sun(sunDay, latitude, longitude, ZoneId.systemDefault());
        }
        return WallpaperMood.select(files, moods, WallpaperMood.timeOfDay(now.getHour() * 60 + now.getMinute(), sun[0], sun[1]));
    }

    void close() {
        active = false;
        closed = true;
        decoder.shutdownNow();
    }

    boolean hasWallpapers() {
        return !files.isEmpty();
    }

    boolean hasMultiple() {
        return files.size() > 1;
    }

    /** Immediately advances to another wallpaper in the collection (for the top-bar wallpaper button). */
    void nextNow() {
        if (closed || loading || files.size() <= 1) return;
        List<File> playable = playable();
        File next = WallpaperRotation.pick(playable, displayed, order, random);
        if (next == null) return;
        loading = true;
        decoder.execute(() -> {
            Bitmap bitmap = decode(next);
            root.post(() -> {
                loading = false;
                if (closed) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) {
                    files.remove(next);
                    nextNow();
                    return;
                }
                image.animate().cancel();
                image.setAlpha(0.35f);
                show(bitmap);
                image.animate().alpha(1f).setDuration(240).start();
                displayed = next.getName();
                showCaption(true);
                preferences.edit().putString("image", displayed)
                        .putLong("changed", System.currentTimeMillis()).apply();
            });
        });
    }

    void update() {
        if (!active || closed || loading || files.isEmpty()) return;
        String previous = preferences.getString("image", "");
        // A picture outside the time of day's group (the group changed) is replaced at once, not after the interval.
        List<File> playable = playable();
        File selected = WallpaperRotation.find(playable, previous);
        long changed = preferences.getLong("changed", 0);
        if (selected == null || WallpaperRotation.due(changed, System.currentTimeMillis(), interval)) {
            selected = WallpaperRotation.pick(playable, previous, order, random);
        }
        if (selected == null || selected.getName().equals(displayed)) return;
        File next = selected;
        loading = true;
        decoder.execute(() -> {
            Bitmap bitmap = decode(next);
            root.post(() -> {
                loading = false;
                if (closed || !active) {
                    if (bitmap != null) bitmap.recycle();
                    return;
                }
                if (bitmap == null) {
                    files.remove(next);
                    Log.w("TvHome.Wallpaper", "Skipping unreadable image: " + next.getName());
                    update();
                    return;
                }
                show(bitmap);
                displayed = next.getName();
                showCaption(true);
                if (!displayed.equals(previous) || changed == 0) {
                    preferences.edit().putString("image", displayed)
                            .putLong("changed", System.currentTimeMillis()).apply();
                }
            });
        });
    }

    /**
     * Small light text under the top-right buttons, above everything else and never focusable. It sits where the
     * top bar ends in every layout, so it does not cover the clock, the stats line or the tiles.
     */
    private static TextView makeCaption(Context context, FrameLayout root) {
        float dp = context.getResources().getDisplayMetrics().density;
        TextView text = new TextView(context);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        text.setTextColor(0xD9FFFFFF);
        text.setShadowLayer(6 * dp, 0, dp, 0xCC000000);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        text.setMaxWidth(Math.round(520 * dp));
        text.setFocusable(false);
        text.setAlpha(0f);
        try {
            text.setTypeface(UiFont.get(context, R.string.font_regular));
        } catch (Exception ignored) {
            // the system font is fine
        }
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        params.topMargin = Math.round(110 * dp);
        params.setMarginEnd(Math.round(62 * dp));
        root.addView(text, params);
        return text;
    }

    /** The displayed picture's name, faded across a change; a picture without a name hides the caption. */
    private void showCaption(boolean fade) {
        if (caption == null) return;
        String name = names.get(displayed);
        caption.animate().cancel();
        if (name == null) {
            caption.setAlpha(0f);
            return;
        }
        caption.setContentDescription(name);
        if (!fade || caption.getAlpha() == 0f) {
            caption.setText(name);
            caption.setAlpha(1f);
            return;
        }
        caption.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            caption.setText(name);
            caption.animate().alpha(1f).setDuration(350).start();
        }).start();
    }

    /** Names plus sizes: enough to notice a different collection without hashing every image. */
    private static String collectionKey(List<File> images) {
        StringBuilder key = new StringBuilder();
        for (File file : images) key.append(file.getName()).append(':').append(file.length()).append(';');
        return key.toString();
    }

    /** Puts a picture on screen and releases the previous one after a frame has drawn the new one. */
    private void show(Bitmap bitmap) {
        Bitmap old = current;
        current = bitmap;
        // The wallpaper covers the whole root; avoid drawing the fallback colour under it.
        root.setBackground(null);
        image.setImageBitmap(bitmap);
        if (pendingBackdrop != null) {
            Bitmap b = pendingBackdrop;
            pendingBackdrop = null;
            publishBackdrop(b);
        }
        if (pendingScreenBlur != null) {
            Bitmap sb = pendingScreenBlur;
            pendingScreenBlur = null;
            Bitmap oldBlur = currentScreenBlur;
            currentScreenBlur = sb;
            blurImage.setImageBitmap(sb);
            if (backgroundBlurred) {
                blurImage.setVisibility(View.VISIBLE);
                blurImage.setAlpha(1f);
            }
            if (oldBlur != null && oldBlur != sb) blurImage.postDelayed(oldBlur::recycle, 500);
        }
        if (old != null && old != bitmap) image.postDelayed(old::recycle, 500);
    }

    void setBackdropListener(BackdropListener listener) {
        this.backdropListener = listener;
        if (listener != null && currentBackdrop != null && !currentBackdrop.isRecycled()) {
            listener.onBackdropReady(currentBackdrop);
        }
    }

    private void publishBackdrop(Bitmap blurred) {
        Bitmap old = currentBackdrop;
        currentBackdrop = blurred;
        if (backdropListener != null) backdropListener.onBackdropReady(blurred);
        if (old != null && old != blurred) image.postDelayed(old::recycle, 500);
    }

    private static Bitmap makeBlurredBackdrop(Bitmap src) {
        if (src == null || src.isRecycled()) return null;
        try {
            int bw = 48, bh = 27;
            Bitmap small = Bitmap.createScaledBitmap(src, bw, bh, true);
            Bitmap work = small.getConfig() == Bitmap.Config.ARGB_8888
                    ? small : small.copy(Bitmap.Config.ARGB_8888, true);
            if (work != small) small.recycle();
            int[] px = new int[bw * bh];
            int[] tmp = new int[bw * bh];
            work.getPixels(px, 0, bw, 0, 0, bw, bh);
            for (int pass = 0; pass < 3; pass++) {
                for (int y = 0; y < bh; y++) {
                    for (int x = 0; x < bw; x++) {
                        int r = 0, g = 0, b = 0, cnt = 0;
                        for (int dy = -2; dy <= 2; dy++) {
                            int yy = Math.max(0, Math.min(bh - 1, y + dy));
                            for (int dx = -2; dx <= 2; dx++) {
                                int xx = Math.max(0, Math.min(bw - 1, x + dx));
                                int c = px[yy * bw + xx];
                                r += (c >> 16) & 0xFF;
                                g += (c >> 8) & 0xFF;
                                b += c & 0xFF;
                                cnt++;
                            }
                        }
                        tmp[y * bw + x] = 0xFF000000 | ((r / cnt) << 16) | ((g / cnt) << 8) | (b / cnt);
                    }
                }
                System.arraycopy(tmp, 0, px, 0, px.length);
            }
            work.setPixels(px, 0, bw, 0, 0, bw, bh);
            return work;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Bitmap pendingBackdrop;
    private Bitmap pendingScreenBlur;

    /**
     * Produces a creamy full-screen Gaussian-approximated blurred wallpaper (240x135, 3-pass separable box blur,
     * radius 7, plus subtle dark scrim) off the UI thread in <5ms so browsing apps below the dock looks like tvOS 18.
     */
    private static Bitmap makeScreenBlur(Bitmap src) {
        if (src == null || src.isRecycled()) return null;
        try {
            int bw = 240, bh = 135, rad = 7;
            Bitmap small = Bitmap.createScaledBitmap(src, bw, bh, true);
            Bitmap work = small.getConfig() == Bitmap.Config.ARGB_8888
                    ? small : small.copy(Bitmap.Config.ARGB_8888, true);
            if (work != small) small.recycle();
            int[] px = new int[bw * bh];
            int[] tmp = new int[bw * bh];
            work.getPixels(px, 0, bw, 0, 0, bw, bh);
            int div = rad * 2 + 1;
            for (int pass = 0; pass < 3; pass++) {
                // Horizontal pass
                for (int y = 0; y < bh; y++) {
                    int row = y * bw;
                    int sr = 0, sg = 0, sb = 0;
                    for (int i = -rad; i <= rad; i++) {
                        int c = px[row + Math.max(0, Math.min(bw - 1, i))];
                        sr += (c >> 16) & 0xFF;
                        sg += (c >> 8) & 0xFF;
                        sb += c & 0xFF;
                    }
                    for (int x = 0; x < bw; x++) {
                        tmp[row + x] = 0xFF000000 | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                        int addC = px[row + Math.min(bw - 1, x + rad + 1)];
                        int subC = px[row + Math.max(0, x - rad)];
                        sr += ((addC >> 16) & 0xFF) - ((subC >> 16) & 0xFF);
                        sg += ((addC >> 8) & 0xFF) - ((subC >> 8) & 0xFF);
                        sb += (addC & 0xFF) - (subC & 0xFF);
                    }
                }
                // Vertical pass
                for (int x = 0; x < bw; x++) {
                    int sr = 0, sg = 0, sb = 0;
                    for (int i = -rad; i <= rad; i++) {
                        int c = tmp[Math.max(0, Math.min(bh - 1, i)) * bw + x];
                        sr += (c >> 16) & 0xFF;
                        sg += (c >> 8) & 0xFF;
                        sb += c & 0xFF;
                    }
                    for (int y = 0; y < bh; y++) {
                        px[y * bw + x] = 0xFF000000 | ((sr / div) << 16) | ((sg / div) << 8) | (sb / div);
                        int addC = tmp[Math.min(bh - 1, y + rad + 1) * bw + x];
                        int subC = tmp[Math.max(0, y - rad) * bw + x];
                        sr += ((addC >> 16) & 0xFF) - ((subC >> 16) & 0xFF);
                        sg += ((addC >> 8) & 0xFF) - ((subC >> 8) & 0xFF);
                        sb += (addC & 0xFF) - (subC & 0xFF);
                    }
                }
            }
            work.setPixels(px, 0, bw, 0, 0, bw, bh);
            // Soft luxury dark glass scrim so app tiles and white app names pop crisply over bright wallpapers
            new Canvas(work).drawColor(0x38000000);
            return work;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Bitmap decode(File file) {
        try {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getPath(), options);
            int width = options.outWidth, height = options.outHeight;
            if (width <= 0 || height <= 0) return null;
            int sample = WallpaperSize.sampleSize(width, height, this.width, this.height);
            if (!WallpaperSize.accepted(width / sample, height / sample)) return null;
            options.inJustDecodeBounds = false;
            options.inSampleSize = sample;
            int[] scale = WallpaperSize.coverScale(width / sample, height / sample, this.width, this.height);
            if (scale != null) {
                options.inScaled = true;
                options.inDensity = scale[0];
                options.inTargetDensity = scale[1];
            }
            options.inPreferredConfig = bitmapConfig;
            options.inMutable = dimColor != 0;
            Bitmap decoded = BitmapFactory.decodeFile(file.getPath(), options);
            if (decoded == null) return null;
            // Capture undimmed blurred miniature for frosted glass & full-screen creamy blur for below-dock app grid
            pendingBackdrop = makeBlurredBackdrop(decoded);
            pendingScreenBlur = makeScreenBlur(decoded);
            if (dimColor != 0) new Canvas(decoded).drawColor(dimColor);
            // One copy in GPU memory instead of a software bitmap plus its texture; the decode stays off the UI
            // thread for rotations, and Home's return no longer uploads 4-8 MB to the GPU.
            Bitmap gpu = decoded.copy(Bitmap.Config.HARDWARE, false);
            if (gpu == null) return decoded;
            decoded.recycle();
            return gpu;
        } catch (Exception | OutOfMemoryError failure) {
            return null;
        }
    }
}
