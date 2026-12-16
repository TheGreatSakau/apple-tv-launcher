#!/usr/bin/env python3
"""
Pushes the Apple TV launcher theme (config.json, 114 wallpapers, 15 curated depth cutouts)
to an Android TV or emulator over ADB. Works on both Android 9 (direct storage copy) and
Android 11-14 (ThemeProvider content write).

Usage:
    python tools/push_apple_tv_theme.py <TV_IP[:5555] | ADB_SERIAL> [--depth-only]
"""
import os
import re
import shutil
import subprocess
import sys
import tarfile
import uuid

REPO_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
THEME_DIR = os.path.join(REPO_ROOT, "themes", "apple-tv")
PKG = "com.gathin.tvhome"


def find_adb():
    adb = shutil.which("adb")
    if adb:
        return adb
    win_adb = os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe")
    if os.path.isfile(win_adb):
        return win_adb
    raise FileNotFoundError("adb not found on PATH or in %LOCALAPPDATA%\\Android\\Sdk\\platform-tools\\adb.exe")


def adb_cmd(adb, serial, *args):
    cmd = [adb, "-s", serial] + list(args)
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        print("ADB WARN:", cmd, r.stderr.strip()[:200])
    return r.stdout.strip()


def push_theme(serial, depth_only=False):
    adb = find_adb()
    if ":" not in serial and re.match(r"^\d+\.\d+\.\d+\.\d+$", serial):
        serial = f"{serial}:5555"
    if re.match(r"^\d+\.\d+\.\d+\.\d+:\d+$", serial):
        subprocess.run([adb, "connect", serial], check=False, capture_output=True)

    tar_path = os.path.join(THEME_DIR, "_apple_tv_bundle.tar")
    print(f"Packing {THEME_DIR} (depth_only={depth_only})...", flush=True)
    with tarfile.open(tar_path, "w") as tf:
        tf.add(os.path.join(THEME_DIR, "config.json"), arcname="config.json")
        if not depth_only:
            wdir = os.path.join(THEME_DIR, "wallpapers")
            if os.path.isdir(wdir):
                for f in sorted(os.listdir(wdir)):
                    fp = os.path.join(wdir, f)
                    if os.path.isfile(fp):
                        tf.add(fp, arcname=f"wallpapers/{f}")
        ddir = os.path.join(THEME_DIR, "depth")
        if os.path.isdir(ddir):
            for f in sorted(os.listdir(ddir)):
                fp = os.path.join(ddir, f)
                if os.path.isfile(fp):
                    tf.add(fp, arcname=f"depth/{f}")

    print(f"Pushing {os.path.getsize(tar_path)/1048576:.1f} MB bundle to {serial}...", flush=True)
    adb_cmd(adb, serial, "push", tar_path, "/data/local/tmp/apple_tv_theme.tar")
    os.remove(tar_path)

    rev = uuid.uuid4().hex
    clear_wall = "" if depth_only else (
        'rm -rf "$DIR/wallpaper.jpg" "$DIR/wallpapers" 2>/dev/null || true\n'
        'content delete --uri "$URI/wallpaper.jpg" >/dev/null 2>&1 || true\n'
        'content delete --uri "$URI/wallpapers" >/dev/null 2>&1 || true\n'
    )
    shell_script = f"""
STAGE=/data/local/tmp/apple_tv_stage
DIR=/sdcard/Android/data/{PKG}/files
URI=content://{PKG}.theme
SDK=$(getprop ro.build.version.sdk | tr -d '\\r')

rm -rf "$STAGE"
mkdir -p "$STAGE"
tar -xof /data/local/tmp/apple_tv_theme.tar -C "$STAGE" 2>/dev/null || true
rm -f /data/local/tmp/apple_tv_theme.tar

{clear_wall}
rm -rf "$DIR/depth" 2>/dev/null || true
content delete --uri "$URI/depth" >/dev/null 2>&1 || true

# Android 10 and below: direct /sdcard/Android/data/ copy is fast and reliable.
# Android 11+: write via ThemeProvider (content write) to satisfy Scoped Storage.
if [ "${{SDK:-30}}" -le 29 ] && mkdir -p "$DIR/wallpapers" "$DIR/depth" 2>/dev/null; then
  cp "$STAGE/config.json" "$DIR/config.json"
  if [ -d "$STAGE/wallpapers" ]; then cp "$STAGE/wallpapers/"* "$DIR/wallpapers/" 2>/dev/null || true; fi
  if [ -d "$STAGE/depth" ]; then cp "$STAGE/depth/"* "$DIR/depth/" 2>/dev/null || true; fi
  printf '%s' '{rev}' > "$DIR/theme_revision"
  wcount=$(ls "$DIR/wallpapers"/*.jpg 2>/dev/null | wc -l)
  dcount=$(ls "$DIR/depth"/*.png 2>/dev/null | wc -l)
else
  put_file() {{
    rel="$1"
    src="$STAGE/$rel"
    rm -f "$DIR/$rel" 2>/dev/null || true
    out=$(content write --uri "$URI/$rel" < "$src" 2>&1) || true
    case "$out" in
      *"Unsupported operation"*|*"Error while accessing provider"*|*"Exception"*|*"Error"*)
        mkdir -p "$DIR/$(dirname "$rel")" 2>/dev/null || true
        cp "$src" "$DIR/$rel" 2>/dev/null || true
        ;;
    esac
  }}
  put_file "config.json"
  wcount=0
  if [ -d "$STAGE/wallpapers" ]; then
    for f in "$STAGE"/wallpapers/*.jpg; do
      [ -f "$f" ] || continue
      put_file "wallpapers/$(basename "$f")"
      wcount=$((wcount + 1))
    done
    [ -f "$STAGE/wallpapers/captions.txt" ] && put_file "wallpapers/captions.txt"
  fi
  dcount=0
  if [ -d "$STAGE/depth" ]; then
    for f in "$STAGE"/depth/*.png; do
      [ -f "$f" ] || continue
      put_file "depth/$(basename "$f")"
      dcount=$((dcount + 1))
    done
    [ -f "$STAGE/depth/layout.txt" ] && put_file "depth/layout.txt"
  fi
  printf '%s' '{rev}' > "$STAGE/theme_revision"
  put_file "theme_revision"
fi

rm -rf "$STAGE"
echo "INSTALLED_WALLPAPERS=$wcount INSTALLED_DEPTH=$dcount (SDK=$SDK)"
am force-stop {PKG}
am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n {PKG}/.MainActivity
"""
    print("Applying Apple TV theme & restarting Home...", flush=True)
    r = subprocess.run([adb, "-s", serial, "shell", "sh"], input=shell_script, text=True, capture_output=True)
    print(r.stdout.strip())
    if r.stderr.strip():
        print("STDERR:", r.stderr.strip()[:300])


if __name__ == "__main__":
    serial = sys.argv[1] if len(sys.argv) > 1 and not sys.argv[1].startswith("--") else "emulator-5554"
    depth_only = "--depth-only" in sys.argv
    push_theme(serial, depth_only=depth_only)
