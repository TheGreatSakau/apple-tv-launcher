import concurrent.futures
import io
import json
import os
import plistlib
import re
import ssl
import subprocess
import tarfile
import urllib.request

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT_DIR = os.path.join(REPO_ROOT, "themes", "apple-tv")
WALL_DIR = os.path.join(OUT_DIR, "wallpapers")
FEED_URL = "https://sylvan.apple.com/Aerials/resources-16.tar"


def slugify(s):
    s = re.sub(r"[^a-zA-Z0-9]+", "_", s.strip().lower()).strip("_")
    return s[:48] or "aerial"


def fetch_catalog():
    ctx = ssl.create_default_context()
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_NONE
    req = urllib.request.Request(FEED_URL, headers={"User-Agent": "Mozilla/5.0"})
    data = urllib.request.urlopen(req, context=ctx, timeout=30).read()
    tf = tarfile.open(fileobj=io.BytesIO(data))
    ej = json.loads(tf.extractfile("entries.json").read().decode("utf-8"))
    en_strings = {}
    for m in tf.getnames():
        if m.endswith("en.lproj/Localizable.nocache.strings") or m.endswith("en.lproj/Localizable.strings"):
            try:
                en_strings = plistlib.loads(tf.extractfile(m).read())
            except Exception:
                pass
    return ej, en_strings


def pick_caption(asset, en_strings):
    poi = asset.get("pointsOfInterest") or {}
    if poi:
        # Pick earliest timestamp caption
        try:
            first_key = sorted(poi.keys(), key=lambda x: int(x))[0]
        except Exception:
            first_key = next(iter(poi.keys()))
        text = en_strings.get(poi[first_key], "")
        if text:
            return text.replace("\u00a0", " ").strip()
    label = (asset.get("accessibilityLabel") or "").replace("\u00a0", " ").strip()
    return label


def pick_url(asset):
    for k in ("url-1080-H264", "url-1080-SDR", "url-4K-SDR", "url-1080-HDR", "url-4K-HDR"):
        u = asset.get(k)
        if u:
            return u
    return None


def grab_one(item):
    idx, fname, url, caption = item
    out_path = os.path.join(WALL_DIR, fname)
    if os.path.exists(out_path) and os.path.getsize(out_path) > 30_000:
        return (idx, fname, caption, True, "cached")
    # Try https first (Apple CDN), fallback to http if TLS issue in ffmpeg
    for try_url in (url, url.replace("https://", "http://", 1)):
        cmd = [
            "ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-tls_verify", "0",
            "-ss", "00:00:08",
            "-i", try_url,
            "-frames:v", "1", "-update", "1",
            "-vf", "scale=1920:1080:force_original_aspect_ratio=increase,crop=1920:1080",
            "-q:v", "2",
            out_path
        ]
        try:
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=40)
            if r.returncode == 0 and os.path.exists(out_path) and os.path.getsize(out_path) > 20_000:
                return (idx, fname, caption, True, f"{os.path.getsize(out_path)//1024}KB")
        except Exception as e:
            err = str(e)
            continue
    return (idx, fname, caption, False, "failed")


def main():
    os.makedirs(WALL_DIR, exist_ok=True)
    print("Fetching Apple TV Aerials catalog...", flush=True)
    ej, en_strings = fetch_catalog()
    assets = ej.get("assets", [])
    print(f"Found {len(assets)} Apple TV Aerials. Extracting 1920x1080 wallpapers with 12 workers...", flush=True)

    tasks = []
    seen_urls = set()
    seq = 1
    for a in assets:
        url = pick_url(a)
        if not url or url in seen_urls:
            continue
        seen_urls.add(url)
        label = a.get("accessibilityLabel") or f"aerial_{seq}"
        caption = pick_caption(a, en_strings)
        fname = f"{seq:03d}_{slugify(label)}.jpg"
        tasks.append((seq, fname, url, caption))
        seq += 1

    ok_rows = []
    failed = []
    done = 0
    with concurrent.futures.ThreadPoolExecutor(max_workers=12) as ex:
        for res in ex.map(grab_one, tasks):
            idx, fname, caption, ok, info = res
            done += 1
            if ok:
                ok_rows.append((idx, fname, caption))
            else:
                failed.append((idx, fname, info))
            if done % 15 == 0 or done == len(tasks):
                print(f"  Progress: {done}/{len(tasks)} (ok={len(ok_rows)}, fail={len(failed)})", flush=True)

    ok_rows.sort(key=lambda x: x[0])
    # Write captions.txt
    cap_path = os.path.join(WALL_DIR, "captions.txt")
    with open(cap_path, "w", encoding="utf-8", newline="\n") as cf:
        cf.write("# Official Apple TV Aerial location captions\n")
        for _, fname, caption in ok_rows:
            if caption:
                cf.write(f"{fname}\t{caption}\n")

    # Write Apple TV theme config.json
    config = {
        "wallpaper": True,
        "wallpaper_true_color": True,
        "wallpaper_rotation_minutes": 5,
        "wallpaper_order": "shuffle",
        "wallpaper_captions": True,
        "wallpaper_dim": 18,
        "dock_opacity": 60,
        "glass_style": "glass",
        "app_glow": False,
        "clock_wallpaper": True,
        "clock_wallpaper_dim": 35,
        "home_idle_clock_minutes": 3,
        "back_opens_clock": True
    }
    with open(os.path.join(OUT_DIR, "config.json"), "w", encoding="utf-8", newline="\n") as jf:
        json.dump(config, jf, indent=2)
        jf.write("\n")

    total_bytes = sum(os.path.getsize(os.path.join(WALL_DIR, f)) for _, f, _ in ok_rows)
    print(f"DONE! Saved {len(ok_rows)}/{len(tasks)} Apple TV 1080p wallpapers ({total_bytes/1048576:.1f} MB total) to {OUT_DIR}", flush=True)
    if failed:
        print("Failed items:", failed[:10], flush=True)


if __name__ == "__main__":
    main()
