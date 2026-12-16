# Apple TV Launcher for Android TV

Turn any Android TV or Google TV into a fast, ad-free **Apple TV tvOS 18** experience — complete with live wallpaper-adaptive frosted glass, true G2-continuous squircle app tiles, below-dock blurred app browsing, 114 official Apple TV 1080p Aerials, a curated AI Depth Effect clock screensaver, full pre-debloat backups, and safe bloatware removal.

Built to run smoothly even on low-RAM sets (tested live on **Sony BRAVIA 4K Android 9 / 2 GB RAM** and **Android 14 Google TV**).

![Apple TV Launcher Home Screen](docs/screenshots/home.jpg)

## One-Prompt Setup with Antigravity (or Claude Code / Codex / Gemini CLI)

Just paste this repository link into **Antigravity** (or any coding agent with terminal access on the same Wi-Fi as your TV) and say:

> **Set up https://github.com/TheGreatSakau/apple-tv-launcher on my Android TV**

The agent automatically reads [`PROMPT.md`](PROMPT.md) and [`AGENTS.md`](AGENTS.md) and handles the entire workflow step by step:

1. **Connect over ADB** — Discovers your Android TV on Wi-Fi/Ethernet and verifies model, Android version, and free storage.
2. **Full Backup First (Mandatory)** — Runs [`tools/backup_tv.py`](tools/backup_tv.py) before touching a single setting, saving your complete package list, enabled/disabled states, device properties, settings, and auto-generated **one-click restore scripts** (`restore_tv.ps1` & `restore_tv.sh`) to `backup/`.
3. **Safe Android TV Debloat** — Disables manufacturer telemetry, recommendation rows, and ad bloat using `pm disable-user --user 0` (never uninstalls system packages) with built-in boot-safety guards and interactive confirmation before touching streaming apps, Chromecast, voice assistant, or firmware updates.
4. **Install Prebuilt `AppleTVLauncher.apk`** — Downloads the prebuilt release APK from **Releases** (or builds from `launcher/`), installs it, and sets it as your default Home screen.
5. **Apply 114 Apple TV Aerials + 15 Curated Depth Effect Cutouts** — Downloads all 114 official 1080p Apple TV Aerials (`tools/fetch_apple_tv_wallpapers.py`), fetches the pre-generated depth cutouts from Releases, pushes the full theme via `tools/push_apple_tv_theme.py`, and verifies live on your TV with a screenshot check.

---

## UI Showcase

| Wallpaper-Adaptive Frosted Glass & Pop-Up Icons | Below-Dock Browse Mode (Blurred Background) |
| :---: | :---: |
| ![Frosted Glass Top Bar](docs/screenshots/home_ocean.jpg) | ![Below-Dock Browse Mode](docs/screenshots/browse_blur.jpg) |

| Curated Apple TV Depth Effect Screensaver | Clean Dead-Center Fallback Screensaver |
| :---: | :---: |
| ![Depth Effect Clock Screensaver](docs/screenshots/screensaver_depth.jpg) | ![Centered Clock Screensaver](docs/screenshots/screensaver_center.jpg) |

---

## Highlights

- **Exact Apple G2-Continuous Squircles (`SquirclePath` & `SquircleFrameLayout`)** — 3-segment continuous-curvature corners (`CALayerCornerCurve.continuous`, 60% smoothing) with 8-bit anti-aliased `DST_OUT` masking and matching convex 3D elevation drop shadows across Android 9–14.
- **Live Wallpaper-Adaptive Frosted Glass (`FrostedPillDrawable` & `DockDecoration`)** — The minimal top-left time capsule (no date clutter), top-right circular icons (Inputs, Wi-Fi/Ethernet, Wallpaper switcher, Settings), and 5-column bottom dock all dynamically sample the blurred wallpaper behind them and shift tint together whenever the wallpaper changes.
- **Pure Pop-Up Focus (Zero White Tint / Wireframe Borders)** — Focused app tiles and top-right icons lift forward with a crisp spring pop and soft drop shadow instead of washing artwork out with white overlays or harsh borders.
- **tvOS Below-Dock Browse Mode** — Pressing **Down** below the dock smoothly hides the top time pill and icons, glides the frosted dock bar to the top of the screen, reveals the rest of your apps below the bar, and crossfades the background into a creamy off-thread 3-pass Gaussian blur (`240×135`, zero lag even on 2 GB RAM TVs).
- **114 Official Apple TV Aerials + Manual / Return-Home Switching** — No distracting timer rotation: switch wallpapers manually via the top-right **Wallpaper** icon button, or get a fresh shuffled aerial automatically every time you return Home from any app.
- **Smart Curated Depth Effect Screensaver (`ClockScene`)** — Press **Back** on Home (or leave idle for 3 minutes) to open the giant rounded-numeral clock screensaver:
  - Uses AI depth cutouts **only** on 15 audited scenes where a real mountain ridge, dune, skyline, or narrow spire (like the Golden Gate Bridge tower) cleanly overlaps `≤ 20%` of the bottom of the numerals or stays delicately spread.
  - Automatically skips depth and centers the rounded clock cleanly at `50%` on all other wallpapers.
- **Zero Internet Permission & Full Privacy** — The launcher APK itself has **no `INTERNET` permission**, zero ads, zero telemetry, and zero background trackers.

---

## Manual Quick Start

> **TV Prerequisite:** On your TV go to **Settings → Device Preferences → About → click "Build" 7 times**, then **Developer options → turn on USB / Network debugging**.

### 1. Back up your TV first
```bash
python tools/backup_tv.py <TV_IP>
```
This saves a complete snapshot and writes `backup/<TV_MODEL>/restore_tv.ps1` (Windows) and `restore_tv.sh` (macOS/Linux).

### 2. Install the prebuilt APK (or build from source)
Download `AppleTVLauncher.apk` and `apple-tv-depth-cutouts.zip` from the [**Releases**](https://github.com/TheGreatSakau/apple-tv-launcher/releases/latest) page:
```bash
adb connect <TV_IP>:5555
adb install -r AppleTVLauncher.apk
```
*(Or build from source inside `launcher/` with JDK 17+ & Android SDK 34: `./gradlew assembleRelease`.)*

### 3. Download 114 Apple TV Aerials & push the theme
Requires Python 3 and `ffmpeg`:
```bash
# Download all 114 official 1080p Apple TV Aerials
python tools/fetch_apple_tv_wallpapers.py

# Extract apple-tv-depth-cutouts.zip from Releases into themes/apple-tv/depth/
# Then push config.json + all 114 wallpapers + 15 curated depth cutouts to your TV:
python tools/push_apple_tv_theme.py <TV_IP>:5555
```

### 4. (Optional) Safe TV Debloat
Pick a matching TV profile in [`examples/`](examples/) or inspect your TV packages with an agent following [`PROMPT.md`](PROMPT.md):
```powershell
# Windows (PowerShell)
.\tools\disable.ps1 -TvHost <TV_IP> examples\<your-tv>\debloat.txt

# macOS / Linux
TV_HOST=<TV_IP> ./tools/disable.sh examples/<your-tv>/debloat.txt
```

### 5. Restore Anytime (100% Reversible)
Everything disabled uses `pm disable-user --user 0` (nothing is ever uninstalled or flashed). To undo all changes and restore your original stock launcher:
```powershell
# Windows
.\backup\<your-tv-backup>\restore_tv.ps1

# macOS / Linux
bash backup/<your-tv-backup>/restore_tv.sh
```

---

## Credits & License

- Built on top of the lightweight Android TV launcher core and safe debloat tooling from [CleanYourTV](https://github.com/Gathin23/cleanyourtv), heavily customized for an authentic Apple TV tvOS 18 visual design, continuous squircles, live wallpaper-adaptive frosted glass, below-dock blurred browsing, and curated AI Depth Effect screensaver.
- Released under the [MIT License](LICENSE).
