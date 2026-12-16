import os
import subprocess
import sys
import tarfile
import uuid

THEME_DIR = r"C:\Users\2025\Desktop\cleanyourtv\themes\apple-tv"
ADB = os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe")
PKG = "com.gathin.tvhome"


def adb(serial, *args):
    cmd = [ADB, "-s", serial] + list(args)
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        print("ADB WARN:", cmd, r.stderr.strip()[:200])
    return r.stdout.strip()


def push_theme(serial, depth_only=False):
    tar_path = os.path.join(THEME_DIR, "_apple_tv_bundle.tar")
    print(f"Packing {THEME_DIR} (depth_only={depth_only})...", flush=True)
    with tarfile.open(tar_path, "w") as tf:
        tf.add(os.path.join(THEME_DIR, "config.json"), arcname="config.json")
        if not depth_only:
            wdir = os.path.join(THEME_DIR, "wallpapers")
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
    adb(serial, "push", tar_path, "/data/local/tmp/apple_tv_theme.tar")
    os.remove(tar_path)

    rev = uuid.uuid4().hex
    clear_wall = "" if depth_only else (
        'rm -f "$DIR/wallpaper.jpg" "$DIR/wallpapers/"* 2>/dev/null || true\n'
        'content delete --uri "$URI/wallpaper.jpg" >/dev/null 2>&1 || true\n'
        'content delete --uri "$URI/wallpapers" >/dev/null 2>&1 || true\n'
    )
    shell_script = f"""
set -e
STAGE=/data/local/tmp/apple_tv_stage
DIR=/sdcard/Android/data/{PKG}/files
URI=content://{PKG}.theme

rm -rf "$STAGE"
mkdir -p "$STAGE"
tar -xof /data/local/tmp/apple_tv_theme.tar -C "$STAGE" 2>/dev/null || true
rm -f /data/local/tmp/apple_tv_theme.tar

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

{clear_wall}
rm -f "$DIR/depth/"* 2>/dev/null || true
content delete --uri "$URI/depth" >/dev/null 2>&1 || true

put_file "config.json"

wcount=0
if [ -d "$STAGE/wallpapers" ]; then
  for f in "$STAGE"/wallpapers/*.jpg; do
    [ -f "$f" ] || continue
    put_file "wallpapers/$(basename "$f")"
    wcount=$((wcount + 1))
  done
  if [ -f "$STAGE/wallpapers/captions.txt" ]; then
    put_file "wallpapers/captions.txt"
  fi
fi

dcount=0
if [ -d "$STAGE/depth" ]; then
  for f in "$STAGE"/depth/*.png; do
    [ -f "$f" ] || continue
    put_file "depth/$(basename "$f")"
    dcount=$((dcount + 1))
  done
  if [ -f "$STAGE/depth/layout.txt" ]; then
    put_file "depth/layout.txt"
  fi
fi

printf '%s' '{rev}' > "$STAGE/theme_revision"
put_file "theme_revision"
rm -rf "$STAGE"

echo "INSTALLED_WALLPAPERS=$wcount INSTALLED_DEPTH=$dcount"
am force-stop {PKG}
am start -W -a android.intent.action.MAIN -c android.intent.category.HOME -n {PKG}/.MainActivity
"""
    print("Applying via ThemeProvider & restarting CleanYourTV Home...", flush=True)
    r = subprocess.run([ADB, "-s", serial, "shell", "sh"], input=shell_script, text=True, capture_output=True)
    print(r.stdout.strip())
    if r.stderr.strip():
        print("STDERR:", r.stderr.strip()[:300])


if __name__ == "__main__":
    serial = sys.argv[1] if len(sys.argv) > 1 and not sys.argv[1].startswith("--") else "emulator-5554"
    depth_only = "--depth-only" in sys.argv
    push_theme(serial, depth_only=depth_only)
