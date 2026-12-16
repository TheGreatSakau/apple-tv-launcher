import os
import cv2
import numpy as np
import onnxruntime as ort

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MODEL_PATH = os.environ.get("DEPTH_MODEL_PATH", os.path.join(REPO_ROOT, "work", "depth_v2_small.onnx"))
THEME_DIR = os.path.join(REPO_ROOT, "themes", "apple-tv")
WALL_DIR = os.path.join(THEME_DIR, "wallpapers")
DEPTH_DIR = os.path.join(THEME_DIR, "depth")

MEAN = np.array([0.485, 0.456, 0.406], dtype=np.float32).reshape(1, 3, 1, 1)
STD = np.array([0.229, 0.224, 0.225], dtype=np.float32).reshape(1, 3, 1, 1)


def infer_depth(sess, inp_name, img_bgr):
    rgb = cv2.cvtColor(img_bgr, cv2.COLOR_BGR2RGB)
    resized = cv2.resize(rgb, (518, 518), interpolation=cv2.INTER_CUBIC).astype(np.float32) / 255.0
    tensor = resized.transpose(2, 0, 1)[None, ...]
    tensor = (tensor - MEAN) / STD
    out = sess.run(None, {inp_name: tensor})[0]
    depth = np.squeeze(out).astype(np.float32)
    # Normalize to [0, 1] (higher = closer foreground)
    dmin, dmax = float(depth.min()), float(depth.max())
    if dmax - dmin < 1e-5:
        return None
    depth = (depth - dmin) / (dmax - dmin)
    return depth


def build_depth_cutout(img_bgr, depth_518):
    H, W = img_bgr.shape[:2]
    d = cv2.resize(depth_518, (W, H), interpolation=cv2.INTER_CUBIC)

    # 1. Require a genuine distant sky/upper background + closer lower foreground
    top_band = d[:int(H * 0.20), :]
    bot_band = d[int(H * 0.72):, :]
    sky_level = float(np.percentile(top_band, 35))
    fg_level = float(np.percentile(bot_band, 65))
    sky_frac = float(np.mean(top_band < (sky_level + 0.14)))

    # Must have clear open sky near top and real depth jump to foreground
    if sky_level > 0.35 or (fg_level - sky_level) < 0.24 or sky_frac < 0.45:
        return None, None

    # 2. Separate foreground structures (mountains, skylines, bridges, trees) from sky
    thresh = sky_level + max(0.14, (fg_level - sky_level) * 0.30)
    raw_mask = (d > thresh).astype(np.uint8)

    # Keep ONLY foreground connected components that anchor to the lower half (y >= 65%)
    # Eliminates floating clouds/glare blobs in the sky completely!
    num_labels, labels, stats, _ = cv2.connectedComponentsWithStats(raw_mask, connectivity=8)
    clean_mask = np.zeros_like(raw_mask)
    anchor_y = int(H * 0.65)
    for lbl in range(1, num_labels):
        area = stats[lbl, cv2.CC_STAT_AREA]
        y_bot = stats[lbl, cv2.CC_STAT_TOP] + stats[lbl, cv2.CC_STAT_HEIGHT]
        if area > (W * H * 0.015) and y_bot >= anchor_y:
            clean_mask[labels == lbl] = 1

    # Also close tiny pinholes inside buildings/trees
    k_close = cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (9, 9))
    clean_mask = cv2.morphologyEx(clean_mask, cv2.MORPH_CLOSE, k_close)

    # 3. Inspect silhouette across the center clock region (x = 20%..80%)
    x0, x1 = int(W * 0.20), int(W * 0.80)
    center_mask = clean_mask[:, x0:x1]
    # Find topmost foreground y for each column
    col_has_fg = center_mask.any(axis=0)
    if np.mean(col_has_fg) < 0.55:
        return None, None

    top_ys = np.argmax(center_mask[:, col_has_fg], axis=0) / float(H)
    horizon_p25 = float(np.percentile(top_ys, 25))  # tallest peaks/buildings
    horizon_med = float(np.percentile(top_ys, 55))  # typical skyline/ridge

    # Must leave clear sky above the horizon (at least 20% top sky) and not be flat at the very bottom (>82%)
    if horizon_p25 < 0.16 or horizon_med > 0.78 or horizon_med < 0.24:
        return None, None

    # 4. Compute optimal clock vertical center y_ratio so bottom ~24-34% of giant clock (~32% of screen height)
    # tucks cleanly BEHIND the peaks/skyline while top ~68% stands crystal-clear against the sky!
    clock_h_frac = 0.34
    # Place clock bottom roughly 10% below the horizon_med (so peaks/trees reach 25-40% up into the numerals)
    clock_center_y = horizon_med - (clock_h_frac * 0.24)
    clock_center_y = max(0.24, min(0.56, clock_center_y))

    # Verify actual overlap inside the placed clock box is in the sweet spot (10%..52%)
    cy0 = max(0, int((clock_center_y - clock_h_frac * 0.5) * H))
    cy1 = min(H, int((clock_center_y + clock_h_frac * 0.5) * H))
    overlap = float(np.mean(clean_mask[cy0:cy1, x0:x1]))
    if overlap < 0.08 or overlap > 0.56:
        return None, None

    # Verify upper 35% of clock box stays mostly open sky (so digits stay unmistakably legible!)
    top_clock_overlap = float(np.mean(clean_mask[cy0:cy0 + max(1, (cy1 - cy0) // 3), x0:x1]))
    if top_clock_overlap > 0.38:
        return None, None

    # 5. Smooth anti-aliased alpha mask (crisp yet silky edges on trees/peaks/buildings)
    alpha = (clean_mask.astype(np.float32) * 255.0)
    alpha = cv2.GaussianBlur(alpha, (5, 5), 1.1)
    # Keep ONLY the band that can possibly overlap the clock (plus margin) — wait: full frame with alpha=0 above/below
    # compresses super small in PNG while keeping exact 1:1 pixel alignment with centerCrop!
    # Also zero out bottom below cy1 + 40px since clock doesn't reach there -> saves 60% PNG size!
    cut_bottom = min(H, cy1 + int(H * 0.06))
    alpha[cut_bottom:, :] = 0.0
    alpha_u8 = np.clip(alpha, 0, 255).astype(np.uint8)

    # Zero RGB where alpha == 0 for ultra-compact PNG compression
    rgba = np.zeros((H, W, 4), dtype=np.uint8)
    nz = alpha_u8 > 2
    rgba[nz, :3] = img_bgr[nz]
    rgba[:, :, 3] = alpha_u8
    return rgba, round(clock_center_y, 3)


def main():
    os.makedirs(DEPTH_DIR, exist_ok=True)
    print("Loading Depth Anything V2 Small ONNX...", flush=True)
    sess = ort.InferenceSession(MODEL_PATH, providers=["CPUExecutionProvider"])
    inp_name = sess.get_inputs()[0].name
    print("Model input:", inp_name, sess.get_inputs()[0].shape, flush=True)

    files = sorted(f for f in os.listdir(WALL_DIR) if f.lower().endswith(".jpg"))
    layout_lines = ["# <wallpaper_filename>\t<depth_png>\t<clock_center_y_ratio>"]
    kept = 0
    total_bytes = 0

    for i, fname in enumerate(files, 1):
        fp = os.path.join(WALL_DIR, fname)
        img = cv2.imread(fp, cv2.IMREAD_COLOR)
        if img is None:
            continue
        depth = infer_depth(sess, inp_name, img)
        if depth is None:
            continue
        rgba, cy = build_depth_cutout(img, depth)
        if rgba is not None:
            stem = os.path.splitext(fname)[0]
            out_name = f"depth_{stem}.png"
            out_fp = os.path.join(DEPTH_DIR, out_name)
            cv2.imwrite(out_fp, rgba, [cv2.IMWRITE_PNG_COMPRESSION, 7])
            sz = os.path.getsize(out_fp)
            total_bytes += sz
            kept += 1
            layout_lines.append(f"{fname}\t{out_name}\t{cy}")
            print(f"  [{i:3d}/{len(files)}] DEPTH OK: {fname:42s} y={cy:.3f} ({sz//1024} KB)", flush=True)
        elif i % 20 == 0:
            print(f"  [{i:3d}/{len(files)}] processed... (depth masks so far: {kept})", flush=True)

    with open(os.path.join(DEPTH_DIR, "layout.txt"), "w", encoding="utf-8", newline="\n") as lf:
        lf.write("\n".join(layout_lines) + "\n")

    print(f"DONE! Generated {kept}/{len(files)} Depth Effect cutouts ({total_bytes/1048576:.1f} MB total) in {DEPTH_DIR}", flush=True)


if __name__ == "__main__":
    main()
