# AGENTS.md — Apple TV Launcher (`TheGreatSakau/apple-tv-launcher`)

Instructions for **Antigravity**, Claude Code, Codex, Gemini CLI, and other coding agents working with this repository.

## When a User Pastes This Repo Link to Set Up Their TV

Follow **[`PROMPT.md`](PROMPT.md)** end to end on the user's real Android TV / Google TV:

1. **Connect via ADB** and inspect TV manufacturer, model, Android SDK (`>= 26`), and free storage.
2. **Back up FIRST (non-negotiable):** Run `python tools/backup_tv.py <TV_SERIAL>` before disabling any package or changing Home. Confirm `backup/<device>/restore_tv.ps1` and `restore_tv.sh` exist.
3. **Safely debloat:** Use `pm disable-user --user 0` (or `tools/disable.ps1` / `tools/disable.sh`), never `pm uninstall` system packages. Enforce all core-Android, TV-middleware, Wi-Fi `setupwraith`, CVTE, factory-menu, and Home safety guards detailed in [`PROMPT.md`](PROMPT.md). Ask the user before disabling streaming apps, Cast, voice assistant, or OTA updaters.
4. **Install the customized Apple TV Launcher:** Pull `AppleTVLauncher.apk` from [Releases](https://github.com/TheGreatSakau/apple-tv-launcher/releases/latest) (or build from `launcher/`), install with `adb install -r`, set `com.gathin.tvhome/.MainActivity` as default Home, and confirm zero crashes.
5. **Install the Apple TV Aerials & Depth Effect theme:** Fetch all 114 official 1080p Aerials (`python tools/fetch_apple_tv_wallpapers.py`), extract `apple-tv-depth-cutouts.zip` from Releases into `themes/apple-tv/depth/`, run `python tools/push_apple_tv_theme.py <TV_SERIAL>`, and verify with a live screenshot from the TV.
6. **Finish safely:** Share the exact `backup/.../restore_tv.ps1` / `restore_tv.sh` path and remind the user to disable Network/Wireless ADB debugging when done (`tools/adb-closed.py`).

## Repository Map

| Path | Purpose |
|---|---|
| `README.md` | Project overview, UI screenshots, and quick-start guide |
| `PROMPT.md` | Complete 6-phase automated agent setup playbook (backup → debloat → install → theme → verify) |
| `launcher/` | Customized Android TV launcher (`com.gathin.tvhome`, `minSdk 26`, zero `INTERNET` permission): `SquirclePath`, `SquircleFrameLayout`, `FrostedPillDrawable`, `DockDecoration`, `WallpaperPlayer` (blur + return-from-app rotation), `ClockScene` (curated Depth Effect + dead-center fallback) |
| `themes/apple-tv/` | Pre-tuned Apple TV `config.json`, `wallpapers/captions.txt`, and `depth/layout.txt` (15 curated cutouts) |
| `tools/backup_tv.py` | Full pre-debloat TV snapshot + auto-generated `restore_tv.ps1` & `restore_tv.sh` |
| `tools/fetch_apple_tv_wallpapers.py` | Downloads all 114 official 1080p Apple TV Aerials via `ffmpeg` |
| `tools/generate_depth_masks.py` | Optional Depth Anything V2 ONNX mask generator (prebuilt 15 curated cutouts are in Releases) |
| `tools/push_apple_tv_theme.py` | Pushes `config.json`, wallpapers, and depth cutouts cleanly on Android 9–14 |
| `tools/disable.ps1`, `tools/disable.sh`, `tools/restore.ps1`, `tools/restore.sh` | Guarded batch debloat & restore scripts |
| `tools/adb-closed.py`, `tools/privacy.py`, `tools/tv.py`, `tools/recovery.py` | ADB security check, privacy toggles, and TV recovery utilities |
| `examples/` | Tested per-model Android TV debloat profiles (Sony, Google TV, Xiaomi, TCL, Hisense, Philips, Nvidia Shield, etc.) |
| `docs/screenshots/` | Live 1080p UI screenshots rendered in `README.md` |
| `docs/TROUBLESHOOTING.md` | Firmware quirks and recovery notes |

## Key Design Constraints (If Modifying the Launcher)
- Keep `minSdk 26` (must run smoothly on Android 9 / 2 GB RAM Sony BRAVIA TVs as well as Android 14 Google TV).
- Keep zero `INTERNET` permission in `launcher/app/src/main/AndroidManifest.xml`.
- Never commit `backup/`, `shots/`, `work/`, `launcher/local.properties`, `*.apk`, or downloaded Apple TV `.jpg`/`.png` media assets.
