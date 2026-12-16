#!/usr/bin/env python3
"""
Full pre-debloat Android TV backup & one-click restore script generator.

Saves the TV's complete package state, enabled/disabled lists, default Home launcher,
device properties, and system/secure/global settings into backup/<model>-<timestamp>/
(gitignored) and writes ready-to-run restore_tv.ps1 and restore_tv.sh scripts.

Usage:
    python tools/backup_tv.py <TV_IP_OR_SERIAL>
"""
import datetime
import os
import re
import shutil
import subprocess
import sys


def find_adb():
    adb = shutil.which("adb")
    if adb:
        return adb
    win_adb = os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe")
    if os.path.isfile(win_adb):
        return win_adb
    raise FileNotFoundError("adb not found on PATH or in %LOCALAPPDATA%\\Android\\Sdk\\platform-tools\\adb.exe")


def run_adb(adb, serial, *args):
    cmd = [adb, "-s", serial] + list(args)
    r = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8", errors="replace")
    return r.stdout.strip(), r.stderr.strip(), r.returncode


def sanitize(name):
    return re.sub(r"[^A-Za-z0-9._-]+", "_", name).strip("_") or "android_tv"


def main():
    if len(sys.argv) < 2:
        print("Usage: python tools/backup_tv.py <TV_IP[:5555] | ADB_SERIAL>")
        sys.exit(1)

    target = sys.argv[1].strip()
    adb = find_adb()

    if ":" not in target and re.match(r"^\d+\.\d+\.\d+\.\d+$", target):
        target = f"{target}:5555"

    if re.match(r"^\d+\.\d+\.\d+\.\d+:\d+$", target):
        subprocess.run([adb, "connect", target], check=False, capture_output=True)

    model, _, rc = run_adb(adb, target, "shell", "getprop", "ro.product.model")
    if rc != 0:
        print(f"ERROR: Could not reach ADB device '{target}'. Check Developer options / ADB debugging.")
        sys.exit(2)

    mfr, _, _ = run_adb(adb, target, "shell", "getprop", "ro.product.manufacturer")
    rel, _, _ = run_adb(adb, target, "shell", "getprop", "ro.build.version.release")
    sdk, _, _ = run_adb(adb, target, "shell", "getprop", "ro.build.version.sdk")

    repo_root = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    stamp = datetime.datetime.now().strftime("%Y%m%d-%H%M%S")
    folder_name = f"{sanitize(mfr)}_{sanitize(model)}_{stamp}"
    out_dir = os.path.join(repo_root, "backup", folder_name)
    os.makedirs(out_dir, exist_ok=True)

    dumps = {
        "packages_all.txt": ("shell", "pm", "list", "packages", "-f"),
        "packages_enabled.txt": ("shell", "pm", "list", "packages", "-e"),
        "packages_disabled.txt": ("shell", "pm", "list", "packages", "-d"),
        "home_activity.txt": ("shell", "cmd", "package", "resolve-activity", "--brief",
                              "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME"),
        "getprop.txt": ("shell", "getprop"),
        "settings_global.txt": ("shell", "settings", "list", "global"),
        "settings_secure.txt": ("shell", "settings", "list", "secure"),
        "settings_system.txt": ("shell", "settings", "list", "system"),
    }

    saved = {}
    for fname, args in dumps.items():
        stdout, stderr, _ = run_adb(adb, target, *args)
        content = stdout if stdout else stderr
        with open(os.path.join(out_dir, fname), "w", encoding="utf-8", newline="\n") as f:
            f.write(content + "\n")
        saved[fname] = content

    # Parse enabled packages & original home activity for one-click restore scripts
    enabled_pkgs = sorted(
        line.replace("package:", "").strip()
        for line in saved["packages_enabled.txt"].splitlines()
        if line.strip().startswith("package:")
    )
    home_lines = [l.strip() for l in saved["home_activity.txt"].splitlines() if "/" in l and not l.startswith("priority=")]
    orig_home = home_lines[-1] if home_lines else ""

    # Write PowerShell one-click restore script
    ps_lines = [
        f"# Auto-generated restore script for {mfr} {model} (Android {rel} / API {sdk}) — {stamp}",
        'param([string]$Serial = "' + target + '")',
        '$adb = if (Get-Command adb -ErrorAction SilentlyContinue) { "adb" } else { "$env:LOCALAPPDATA\\Android\\Sdk\\platform-tools\\adb.exe" }',
        'if ($Serial -match "^\\d+\\.\\d+\\.\\d+\\.\\d+:\\d+$") { & $adb connect $Serial | Out-Null }',
        'Write-Host "Re-enabling packages that were enabled at backup time..."',
        '$currentlyDisabled = (& $adb -s $Serial shell pm list packages -d) | ForEach-Object { ($_ -replace "^package:", "").Trim() }',
        '$backupEnabled = Get-Content (Join-Path $PSScriptRoot "packages_enabled.txt") | ForEach-Object { ($_ -replace "^package:", "").Trim() } | Where-Object { $_ }',
        'foreach ($pkg in $currentlyDisabled) {',
        '    if ($backupEnabled -contains $pkg) {',
        '        Write-Host "  Enabling $pkg"',
        '        & $adb -s $Serial shell pm enable $pkg | Out-Null',
        '    }',
        '}',
    ]
    if orig_home:
        ps_lines.append(f'Write-Host "Restoring original Home launcher: {orig_home}"')
        ps_lines.append(f'& $adb -s $Serial shell cmd package set-home-activity "{orig_home}"')
    ps_lines.append('Write-Host "Restore complete! Reboot your TV if needed."')
    with open(os.path.join(out_dir, "restore_tv.ps1"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(ps_lines) + "\n")

    # Write Bash one-click restore script (macOS / Linux)
    sh_lines = [
        "#!/usr/bin/env bash",
        "set -euo pipefail",
        f"# Auto-generated restore script for {mfr} {model} (Android {rel} / API {sdk}) — {stamp}",
        f'SERIAL="${{1:-{target}}}"',
        'DIR="$(cd "$(dirname "$0")" && pwd)"',
        'if [[ "$SERIAL" =~ ^[0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+:[0-9]+$ ]]; then adb connect "$SERIAL" >/dev/null || true; fi',
        'echo "Re-enabling packages that were enabled at backup time..."',
        'adb -s "$SERIAL" shell pm list packages -d | tr -d "\\r" | sed "s/^package://" | while read -r pkg; do',
        '  [ -z "$pkg" ] && continue',
        '  if grep -qx "package:$pkg" "$DIR/packages_enabled.txt"; then',
        '    echo "  Enabling $pkg"',
        '    adb -s "$SERIAL" shell pm enable "$pkg" >/dev/null || true',
        '  fi',
        'done',
    ]
    if orig_home:
        sh_lines.append(f'echo "Restoring original Home launcher: {orig_home}"')
        sh_lines.append(f'adb -s "$SERIAL" shell cmd package set-home-activity "{orig_home}" || true')
    sh_lines.append('echo "Restore complete! Reboot your TV if needed."')
    with open(os.path.join(out_dir, "restore_tv.sh"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(sh_lines) + "\n")

    print(f"BACKUP COMPLETE: {out_dir}")
    print(f"  Device:            {mfr} {model} (Android {rel}, API {sdk})")
    print(f"  Enabled packages:  {len(enabled_pkgs)}")
    print(f"  Original Home:     {orig_home or '(unknown)'}")
    print(f"  One-click restore: {os.path.join(out_dir, 'restore_tv.ps1')} / restore_tv.sh")


if __name__ == "__main__":
    main()
