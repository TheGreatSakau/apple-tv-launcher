# Agent Setup Playbook — Apple TV Launcher for Android TV

This playbook runs whenever a user shares **`https://github.com/TheGreatSakau/apple-tv-launcher`** with **Antigravity** (or Claude Code, Codex, Gemini CLI, Cursor) to back up, safely debloat, and transform their Android TV / Google TV into the customized Apple TV tvOS 18 launcher.

Works on Android TV & Google TV sets (Sony BRAVIA, Google TV Streamer / Chromecast, Xiaomi, TCL, Hisense, Philips, Nvidia Shield, OnePlus, etc., Android 8.0 / API 26+). Not for Samsung Tizen, LG webOS, Roku OS, or Fire OS 5.

---

## Execution Procedure (Follow Step by Step)

If you are not already inside a local clone of this repository, clone it first:
```bash
git clone https://github.com/TheGreatSakau/apple-tv-launcher
cd apple-tv-launcher
```

### Phase 1 — Connect & Inspect the TV
1. Remind the user to enable **Developer options → USB / Network ADB debugging** on the TV (Settings → Device Preferences → About → press OK on Build 7 times) and stay on the same Wi-Fi/LAN.
2. Discover the TV on the LAN (ARP table / port 5555 probe / ask the user for the TV IP) and connect via `adb connect <TV_IP>:5555` (or `adb pair` if the TV uses Android 11+ Wireless debugging). Tell the user when the **"Allow USB debugging?"** prompt appears on the TV.
3. Verify the device is Android TV / Google TV (`getprop ro.product.manufacturer`, `ro.product.model`, `ro.build.version.release`, `ro.build.version.sdk`, `df -h /data`). Stop immediately if `sdk < 26` or if the TV is non-Android.
4. Check if someone is actively watching media (`dumpsys window | grep mCurrentFocus`) before interrupting the screen; ask if unsure.

### Phase 2 — MANDATORY Full Backup BEFORE Any Changes
**Never disable a single package or change Home before backing up.**
1. Run:
   ```bash
   python tools/backup_tv.py <TV_SERIAL>
   ```
2. Verify `backup/<model>-<timestamp>/` was created with:
   - `packages_all.txt`, `packages_enabled.txt`, `packages_disabled.txt`
   - `home_activity.txt` (original stock launcher)
   - `getprop.txt`, `settings_global.txt`, `settings_secure.txt`, `settings_system.txt`
   - `restore_tv.ps1` and `restore_tv.sh` (one-click recovery scripts)
3. Never commit `backup/` or `shots/` (they are gitignored and contain personal device identifiers).

### Phase 3 — Safe Android TV Debloat
1. Check [`examples/`](examples/) for a tested profile matching the TV brand/model, and inspect the TV's actual installed packages (`packages_enabled.txt` + `dumpsys package <pkg>` for unclear names).
2. Group candidates clearly into:
   - Manufacturer telemetry / analytics / ad & recommendation rows
   - Unused background services / preloaded bloatware
   - Optional user-facing services (streaming apps, voice assistant, Chromecast, Miracast, firmware updater)
3. **Ask the user with a checklist** before disabling any streaming app, voice assistant, Chromecast/Cast receiver, Miracast, or OTA updater.
4. **Non-Negotiable Safety Rules:**
   - **Disable only** via `pm disable-user --user 0 <pkg>` (one package per shell call) or via `tools/disable.ps1` / `tools/disable.sh` — **NEVER `pm uninstall` system packages**, never root, never flash.
   - **NEVER disable core Android or TV middleware packages** (`android`, `android.ext.services`, `android.ext.shared`, `com.android.systemui`, `com.android.shell`, `com.android.phone`, `com.android.settings`, `com.android.tv.settings`, `com.android.permissioncontroller`, `com.google.android.permissioncontroller`, `com.android.packageinstaller`, `com.google.android.packageinstaller`, `com.android.providers.*` except calendar/contacts/userdictionary/blockednumber, `com.google.android.overlay.modules*`, `com.cltv.mal`, `com.mediatek.tis`, `com.mediatek.tv.service`, `com.mediatek.tv.agent`).
   - **NEVER disable HDMI/tuner TV input services, Bluetooth/remote pairing, on-screen keyboard, Play Store, or Play Services.**
   - **Wi-Fi SetupWraith guard:** Before disabling `com.google.android.tungsten.setupwraith`, check `dumpsys wifi | grep -o 'cname=[^ ]*'`. If setupwraith owns the saved Wi-Fi network, skip it so the TV does not drop off Wi-Fi!
   - **NEVER launch factory/test/AT menu packages** (`*factory*`, `*fac.menu*`, `com.cvte.tv.hkcfac`, etc.).
   - **Home guard:** Do **NOT** disable the stock launcher until **Phase 4** has installed `com.gathin.tvhome` and verified it launches cleanly! On CVTE boards (`com.cvte.*`), keep the stock launcher enabled and switch Home using `cmd package set-home-activity` instead.
5. Disable in small batches, wait ~15 seconds (`adb shell sync`) after the final batch so Android persists package state to disk, and verify with a screenshot.

### Phase 4 — Install Customized Apple TV Launcher (`com.gathin.tvhome`)
1. Obtain the release APK:
   - **Fastest (recommended):** Download `AppleTVLauncher.apk` from the latest GitHub Release:
     ```bash
     gh release download --repo TheGreatSakau/apple-tv-launcher --pattern "AppleTVLauncher.apk" --clobber
     ```
     (or curl from `https://github.com/TheGreatSakau/apple-tv-launcher/releases/latest/download/AppleTVLauncher.apk`).
   - **Or build from source:** Run `./gradlew assembleRelease --no-daemon` inside `launcher/` (requires JDK 17+ and Android SDK 34) to produce `launcher/app/build/outputs/apk/release/app-release.apk`.
2. Install onto the TV:
   ```bash
   adb -s <TV_SERIAL> install -r AppleTVLauncher.apk
   ```
   *(If `adb install` hangs on Android 14 waiting for confirmation, push to `/data/local/tmp/` and run `pm install -r /data/local/tmp/AppleTVLauncher.apk`.)*
3. Set as default Home launcher:
   ```bash
   adb -s <TV_SERIAL> shell cmd package set-home-activity com.gathin.tvhome/.MainActivity
   ```
   Launch `com.gathin.tvhome/.MainActivity` and confirm it renders cleanly with zero crashes in `logcat` (`AndroidRuntime:E`) before optionally disabling the stock launcher (only if the user wants it disabled and the board is not CVTE).

### Phase 5 — Download 114 Official Apple TV Aerials + Apply 15 Curated Depth Cutouts
1. Download all **114 official 1080p Apple TV Aerial wallpapers** (requires `ffmpeg`):
   ```bash
   python tools/fetch_apple_tv_wallpapers.py
   ```
2. Download the **15 curated Depth Effect cutout PNGs + `layout.txt`** from Releases into `themes/apple-tv/depth/`:
   ```bash
   gh release download --repo TheGreatSakau/apple-tv-launcher --pattern "apple-tv-depth-cutouts.zip" --clobber
   ```
   Extract into `themes/apple-tv/depth/` (or download from `https://github.com/TheGreatSakau/apple-tv-launcher/releases/latest/download/apple-tv-depth-cutouts.zip`).
3. Push `config.json` + all 114 wallpapers + 15 curated depth cutouts to the TV and restart Home:
   ```bash
   python tools/push_apple_tv_theme.py <TV_SERIAL>
   ```
4. Verify live on the TV:
   - Check `INSTALLED_WALLPAPERS=114 INSTALLED_DEPTH=15` in the script output.
   - Capture a live screenshot (`adb -s <TV_SERIAL> exec-out screencap -p`) and visually verify the frosted time pill, top-right circular icons, 5-column Apple squircle dock, and Apple TV aerial wallpaper rendered cleanly with zero crashes in `logcat`.

### Phase 6 — Security Wrap-Up & Hand-Off
1. Tell the user the exact path to their one-click restore scripts (`backup/<device>/restore_tv.ps1` and `restore_tv.sh`).
2. Remind the user to turn off **Wireless / Network ADB debugging** (and USB debugging if they don't need it) once they finish testing, and offer to check port 5555 is closed with `python tools/adb-closed.py <TV_IP>`.
