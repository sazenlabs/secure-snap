# Secure Snap: project guide and history

Read this file first. It is the only handover. Do not create other handover files.
**After every task, add an entry to the History log at the bottom** (date, what changed, what was tested on a real phone, what is left).

## What the app is

Android app that screenshots screens other apps protect with FLAG_SECURE (banking, streaming, view-once chats).
It runs capture code as the shell user through Shizuku, using `setCaptureSecureLayers(true)`.
Owner: Zeshan. Personal tool. **Not for Google Play** (see Decisions).

## Folders

- Code (this folder): `E:/Secure Snap/1 Code`
- App source: `E:/Secure Snap/1 Code/app/src/main/java/com/zeshan/securesnap`
- Resources: `E:/Secure Snap/1 Code/app/src/main/res`
- Manifest: `E:/Secure Snap/1 Code/app/src/main/AndroidManifest.xml`
- AIDL: `E:/Secure Snap/1 Code/app/src/main/aidl/com/zeshan/securesnap/ICaptureService.aidl`
- Built APK: `E:/Secure Snap/1 Code/app/build/outputs/apk/debug/app-debug.apk`
- Git repo, private on GitHub: https://github.com/Sadloif/secure-snap (branch `main`). Commit and push normally with `git -C "E:/Secure Snap/1 Code" ...`.

## Build and install (Windows, offline)

Gradle works only offline: the cache has no Coil and no navigation-compose. Do not add dependencies that are not cached.

PowerShell:
```
$env:JAVA_HOME = 'C:\Program Files\Zulu\zulu-17'
$env:ANDROID_HOME = 'E:\Studio'
$env:GRADLE_USER_HOME = 'E:\NoOff\2 Gradle cache\gradle-home'
cd "E:\Secure Snap\1 Code"
.\gradlew.bat --offline :app:assembleDebug
```
Install: `adb -s 3C761M001MS00000 install -r app\build\outputs\apk\debug\app-debug.apk`
(adb is in `E:/Studio/platform-tools`). In Git Bash set `export MSYS_NO_PATHCONV=1` before adb shell commands.
Shell quirk: apostrophes inside bash heredocs break this tool. Write files with the Write tool, or run a Python script saved as a file.

## Devices

- OPPO, Android 16 (ColorOS), id `3C761M001MS00000`: main test phone, Shizuku 13.6 official installed.
- A second device `69ef2e21` is sometimes connected; not identified. Android 13 testing without Shizuku was planned and never done.

## How it works

1. **Shizuku user service** `CaptureService` runs as shell (AIDL `ICaptureService`):
   - `capture()`: PNG pipe. Android 14+ uses `ScreenCapture` via `IWindowManager.captureDisplay`; Android 12-13 uses `SurfaceControl.captureDisplay`. Hidden APIs through reflection.
     Android 12-13 can capture normal screens but is **refused outright on protected ones** (there is no system-server proxy for the request, so SurfaceFlinger sees the shell uid): `W/SurfaceFlinger: FB is protected: PERMISSION_DENIED`. See Known issues and the 2026-11-03 (later) history entry.
   - `watchLogcat(pattern)`: starts `logcat -T <now> -s WindowManager:D -e <pattern>` and returns a pipe. Kills older logcat processes first (they survive app kills).
   - `stopLogcat()`, `isTopWindowSecure()` (`dumpsys window` finds mCurrentFocus, `dumpsys window windows` checks `fl=` for SECURE).
2. **Trigger** (helper reports `SNAP_TRIGGER log|keys`, 3 s cooldown): (a) any logcat line, any tag, matching `SCREEN_SHOT|SCREENSHOT|[Ss]creen[Ss]hot|[Ss]martCapture` (OPPO logs SCREEN_SHOT, Xiaomi logs GlobalScreenshot; others unverified); lines mentioning securesnap/shizuku are ignored; (b) `getevent -l` sees power + volume down within 700 ms, on any brand. False triggers are harmless because `isTopWindowSecure()` gates the capture.
3. **`LogcatWatcher`** (foreground service): reads that line, checks `isTopWindowSecure()`, and only then calls `SnapClient.snap()`. Normal (non-secure) screenshots are ignored.
4. **`SnapClient`**: Shizuku status, one shared helper connection, saves to Pictures/Screenshots as `Secure_yyyyMMdd_HHmmss.png`, shows a pop-up from `SnapNotifier`.
5. Apps can only read their own logcat, so logs are read inside the shell helper and only the screenshot event reaches the app. Never give the app READ_LOGS.

## Watcher rules (the owner asked for these)

- On/off is stored (`settings` prefs, `watcher_enabled`). **Only the user changes it**: app button, Quick Settings tile (`WatcherTileService`), home-screen widget (`WatcherWidget` via `WatcherToggleActivity`), or the notification's "Turn off".
- **Stop always wins**: nothing turns it back on by itself.
- While on: if Shizuku stops, state is `Waiting` (notification says "Waiting for Shizuku") and watching resumes when Shizuku returns (binder listeners, no polling).
- After reboot or app update, `BootReceiver` resumes the watcher only if it was left on.
- Turning on from tile or widget while Shizuku is stopped opens the Shizuku app; if permission is missing it opens Secure Snap.
- Notification IDs: watcher 2, screenshot result 4 (they must differ; one dismisses the other otherwise).

## UI

- Compose Material 3, no navigation library: two screens (Home, Settings) switched with `Crossfade`; system Back on Settings returns to Home.
- Home: Status card (Shizuku, Watcher, plus one action button when needed, and a "Finish setup" link), Start/Stop button, Recent Captures (MediaStore query for `Secure_%`, `loadThumbnail`, refreshed every 5 s).
- Settings: **Setup** checklist (6 steps, always visible), **Appearance**, How it works, Triggers, About.
- Appearance options in `Theme.kt`: System default (default), Light, Dark, Material You (wallpaper colours). Stored in prefs `theme`; applied with `UiModeManager.setApplicationNightMode`.
- Setup steps: install Shizuku, start Shizuku, allow Secure Snap, Shizuku start on boot (user taps Done; cannot be detected), battery exemption for Secure Snap, battery exemption for Shizuku.
- Shizuku app is found through its permission `moe.shizuku.manager.permission.API_V23`, so forks and Sui work. Do not hardcode the package name.
- Launcher icon: adaptive shield with a lens, plus a monochrome layer for themed icons.
- The widget follows wallpaper colours (system colour resources, API 31+).

## Decisions

- **Shizuku stays.** Replacing it with our own ADB pairing and shell helper was judged 2-3 sessions of work for little gain; not built.
- **Developer options must stay on** for Shizuku to run: tested on the OPPO, turning them off stops Shizuku. Only root (Sui) avoids this.
- **Option not built (owner said "not now")**: turn developer options and Wireless debugging on only while watching, using a one-time WRITE_SECURE_SETTINGS grant, and off again when watching stops.
- **Not for Google Play** (discussed 2026-11-01): it bypasses other apps' screenshot protection, which Play policy is likely to reject. The app also uses REQUEST_IGNORE_BATTERY_OPTIMIZATIONS and SYSTEM_ALERT_WINDOW (both restricted on Play) and a special-use foreground service. Distribution ideas: GitHub Releases, IzzyOnDroid, F-Droid, direct APK.

## Known issues and not yet tested

- **Not yet tested**: a real hardware-button screenshot on a protected app with the current build (simulated `input keyevent 120` does not write the trigger line, but does fire the new key-combo trigger via `getevent`); the home-screen widget; a real reboot (auto-resume and Shizuku start on boot); a Shizuku fork or Sui; the OPPO after the 2026-11-03 trigger changes; the physical power+volume-down combo on any device.
- **Android 13 and older cannot capture protected screens without root** (verified 2026-11-03 on the POCO). SurfaceFlinger refuses to put a visible secure layer into a screenshot unless the *calling* uid is 1000/1003 or holds `android.permission.CAPTURE_BLACKOUT_CONTENT` (protectionLevel `signature`, declared by `android`). The shell user that Shizuku runs as (uid 2000) and the app itself can never hold it, so `setCaptureSecureLayers(true)` + `setAllowProtected(true)` are both applied and still refused. Android 14+ works only because the capture is routed through `WindowManagerService.captureDisplay`, which system_server (uid 1000) executes. Root (uid 0, Shizuku in root/Sui mode) is the only way to make Android 13 work; run-time detection is not implemented, the failure shows up as the app's normal "system refused" pop-up.
- `OverlayService` (floating button) and `SnapTileService` (one-shot screenshot tile) are older features that still exist; the overlay permission is still in the manifest.
- Version is 0.1.0, debug-signed only. No release build, no README.
- The old `ic_snap` drawable is still used by the one-shot tile and the screenshot notification.

## Ideas (none approved)

- Developer options only while watching (see Decisions).
- Triggers for other phone brands.
- Release build and README for GitHub or IzzyOnDroid.
- Remove the unused overlay permission.

## History log (newest last)

### 2026-10-23 and earlier: first build
- Core capture proven on the OPPO (Android 16) with Shizuku.
- Logcat watcher added after fixing: logcat tag with brackets, app can only read its own logs (moved logcat into the Shizuku helper), a self-triggering log loop, normal screenshots triggering captures (added `isTopWindowSecure`).
- UI redesigned to Material 3: Home and Settings, status card, recent captures.
- Adaptive launcher icon and theme options (Material You, Light, Dark) added; Back on Settings fixed (it closed the app).
- Build system: offline Gradle only; no Coil, no navigation-compose.

### 2026-10-23: Shizuku smoothing (six changes)
- Remembered watcher state, resume after reboot only if left on, Stop always wins.
- "Waiting for Shizuku" state with a tappable notification.
- Setup checklist with shortcuts.
- Quick Settings watcher tile and home-screen widget.
- One shared Shizuku helper; stale logcat processes cleaned up; notification ID clash fixed.
- Shizuku found by permission so forks and Sui work.
- Tested on the OPPO: stays off after update when off; resumes after update when on; tile toggles; checklist ticks match real state; "Open Shizuku" opens Shizuku.
- Not tested: real button screenshot, widget, real reboot.

### 2026-10-23: UI changes
- Appearance: System default added as the first option and the default.
- Setup checklist moved into Settings (always visible); Home shows only a single Open Shizuku or Allow button plus a "Finish setup" link, so Home no longer jumps when Shizuku stops.
- Found with the owner: turning developer options off stops Shizuku, so the watcher waits.
- Not tested: the final "Finish setup" link tweak was installed without a new screenshot.

### 2026-11-01
- Discussed Google Play: not recommended (see Decisions). No code changes.
- Created this file as the single handover and history log.

### 2026-11-03: POCO X3 Pro (Xiaomi, Android 13) test and multi-brand triggers
- Device `69ef2e21` is a POCO X3 Pro (vayu), MIUI, Android 13. Installed the app and Shizuku (running); permissions allowed.
- MIUI does not write the OPPO line; it logs `GlobalScreenshot: takeScreenshot:`. Replaced the OPPO-only trigger with the generic log trigger plus the power + volume-down key trigger (see How it works, item 2). Online research found no documented per-brand log lines; only Xiaomi and OPPO are verified.
- Tested on the POCO: watcher resumes after update, trigger fires from a simulated screenshot (`input keyevent 120`), non-secure screen is skipped, secure screen (Brave private tab) is detected.
- **Capture did not work on Android 13**: SurfaceFlinger logs `FB is protected: PERMISSION_DENIED`. Tried `setAllowProtected` on the capture args — no change. The app now shows this reason in its error instead of the old generic message. Android 14+ (OPPO) is unaffected.
- Shizuku keeps the old helper running across reinstalls unless `.version(n)` in `SnapClient.kt` changes: now 4. Bump it whenever `CaptureService.kt` changes.
- Fixed `local.properties` and the toolchain paths above.
- Not tested: physical power + volume down on the POCO, Samsung, Pixel, other brands, the OPPO after these changes.

### 2026-11-03 (later): root cause of the Android 13 capture failure, and MIUI/ADB dead ends
- Reproduced on `69ef2e21` (MIUI 14, Android 13, SDK 33): watcher, log trigger and `isTopWindowSecure()` all work; only the capture is refused. Logcat: `W/SurfaceFlinger: FB is protected: PERMISSION_DENIED`.
- Cause, from AOSP 13 `services/surfaceflinger/SurfaceFlinger.cpp`: `hasCaptureBlackoutContentPermission()` returns true only for uid 1000/1003 or holders of `android.permission.CAPTURE_BLACKOUT_CONTENT`; `renderScreenImpl` returns PERMISSION_DENIED whenever a visible secure layer was traversed and that check fails. Called from the Shizuku helper, the caller uid is 2000 (shell), so the capture is always refused — `setCaptureSecureLayers(true)` and `setAllowProtected(true)` are both applied and make no difference, because the check is on the caller's uid, not on the arguments.
- Why Android 14+ works: the app calls `IWindowManager.captureDisplay`, and `WindowManagerService.captureDisplay` (AOSP 14, `WMS14:9428`) only enforces `READ_FRAME_BUFFER` (shell has it), then captures from *inside* system_server (uid 1000) where the blackout check passes. Android 13's WMS has no `captureDisplay` and no other exposed proxy — every other entry point (`requestScrollCapture`, `snapshotTaskForRecents`, `requestAssistScreenshot`, `mirrorDisplay`) either blackens secure content or ends in the same uid check.
- MIUI's developer options were enumerated on the phone (uiautomator dump of the whole screen, top to bottom): the only MIUI extras are Install via USB, USB debugging (Security settings), Enable viewing attributes, Sensors HAL logs, Allow mock modem, Floating clock, Input log level, apps from unverified developers, bug report handler, home-screen backup password, don't-lock-screen, skip-screen-lock, Bluetooth HCI snoop. None touch screenshots or secure windows.
- ADB was tested directly: `pm grant ... android.permission.CAPTURE_BLACKOUT_CONTENT` fails with "is not a changeable permission type", both for the app and for `com.android.shell`. Shell cannot raise its own uid (no `su`, no `setuidgid`), and the phone is a locked user build (`ro.debuggable=0`, `ro.boot.flash.locked=1`). Dumping all three settings namespaces found no key SurfaceFlinger reads for this.
- The "USB debugging (Security settings)" toggle is already on (a `pm grant` of a runtime permission succeeds, exit 0); it only governs ADB permission grants and input simulation, not capture.
- MIUI's own screenshot of the same protected Brave window saved no file at all, so there is no vendor channel to reuse either.
- Other rootless routes were tested and are all blocked on this phone: `adb shell screencap` on the protected window writes a **0-byte** PNG (the same command on a normal screen writes 1.2 MB), there are no `/dev/graphics/fb0` or `/dev/fb0` nodes to read, `screenrecord`/casting mirror through a non-secure virtual display, and Mi Unlock shows the bootloader is locked (`ro.boot.flash.locked=1`) so no custom kernel path either. The accessibility path was then tested for real, not just read: a throwaway `AccessibilityService` with `android:canTakeScreenshot="true"` was added to the app, enabled with `settings put secure enabled_accessibility_services`, and made to screenshot every 4 s while logging mean brightness. The call always succeeds (1080x2400, full screen, status and nav bars included), so the system-server render works — but the protected window comes out **pure black**: mean luma **1.2** with the Brave private tab in front, against **161.6** for MIUI Settings as a control. Secure layers are dropped by the same policy, so this route is dead too. The probe was removed afterwards, the manifest restored from `_working\AndroidManifest.backup.xml`, and the clean APK reinstalled (watcher verified running again).
- **Only real fix on Android 13: root.** With Magisk, Shizuku in root/Sui mode gives the helper uid 0, which passes the blackout check — no app change needed (untested, the POCO is unrooted). The alternative is putting Android 14+ on the phone (custom ROM, same bootloader unlock) or using a phone that already runs 14+. No code changes in this session beyond this documentation.

### 2026-11-07: Git and private GitHub repo
- Initialised a git repo in `E:/Secure Snap/1 Code` (branch `main`) and pushed it to the private GitHub repo https://github.com/Sadloif/secure-snap. Repo-local identity is `Zeshan <136297767+Sadloif@users.noreply.github.com>` (no global git identity was set).
- Added `.gitignore`: `.gradle/`, `.kotlin/`, `build/`, `local.properties`, `.idea/`, `*.iml`, `*.apk`, `*.aab`, `captures/`, OS junk. So the 48.9 MB `app/build` and the SDK path never go up; `gradle/wrapper/gradle-wrapper.jar` is committed on purpose.
- 44 files in the first commit: all source, resources, AIDL, Gradle wrapper and the `_working` notes (probe files and the POCO log). No keystore or secret exists in the tree; the only signing config reads optional `DEBUG_KEYSTORE_*` env vars.
- No code changes, nothing built or installed.

