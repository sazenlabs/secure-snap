# Secure Snap: project guide and history

Read this file first. It is the only handover. Do not create other handover files.
**After every task, add an entry to the History log at the bottom** (date, what changed, what was tested on a real phone, what is left).

## Current state (2026-12-23)

- **v0.1.2 (versionCode 7, helper v19) is public** at sazenlabs/secure-snap and is the same file as on the OPPO. v0.1.1 (versionCode 5) stays available as an older release.
- **Samsung:** normal screenshots of protected apps should now trigger (One UI prints window flags as a hex number). Checked on real One UI 6.1, 7 and 9 for ordinary screens only; **not confirmed with a protected app on a Samsung**.

## Next steps

1. Get the Samsung tester's result for v0.1.2: buttons, palm swipe and the quick panel button in a protected app. The owner has a ready message to send. If it fails, ask for `adb logcat -d -v uid` lines with "screenshot" and the `fl=` line of the app's window in `dumpsys window windows`.
2. **Version rule from the owner: raise versionCode only after a version is published on GitHub, not for each test build.** The next build is versionCode 8. `HELPER_VERSION` is separate and goes up whenever `CaptureService.kt` changes.
3. The repo has no licence; suggested to the owner (MIT or GPL), not decided.
4. The owner has the command to delete `E:/AndroidAvd-snaptest` (one Android 17 emulator; the safety check blocks us). Check whether it is gone.
5. The owner's website page sazen.net/labs/secure-snap still says 0.1.1. `E:/Secure Snap/Website brief.md` is updated to 0.1.2 for their website agent.
6. The owner plans a Reddit post: `E:/Secure Snap/Reddit post.md`. It still says only an OPPO and emulators were tested, which is true.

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
- Built APK: `E:/Secure Snap/1 Code/app/build/outputs/apk/debug/securesnap-<versionName>-debug.apk`
- Git repo, **public** on GitHub: https://github.com/sazenlabs/secure-snap (branch `main`; moved from Sadloif/secure-snap). Releases carry the signed release APK. Commit and push normally with `git -C "E:/Secure Snap/1 Code" ...`.

## Build and install (Windows, offline)

Build offline when possible. Do not add dependencies. Gradle deletes cached libraries unused for about 30 days; if `--offline` reports "No cached version available", run the same build once without `--offline` to restore the pinned versions (needed on 2026-12-22).

PowerShell:
```
$env:JAVA_HOME = 'C:\Program Files\Zulu\zulu-17'
$env:ANDROID_HOME = 'E:\Studio'
$env:GRADLE_USER_HOME = 'E:\NoOff\2 Gradle cache\gradle-home'
cd "E:\Secure Snap\1 Code"
.\gradlew.bat --offline :app:assembleDebug
```
Install: `adb -s 3C761M001MS00000 install -r app\build\outputs\apk\debug\securesnap-0.1.1-debug.apk`
Release: `.\gradlew.bat --offline :app:assembleRelease` → `app\build\outputs\apk\release\securesnap-0.1.1-release.apk`. It is signed with `_working/release.keystore` (alias `securesnap`, cert SHA-256 `1e802e0057b57cfd6df5832a532997a308c01fba33a5afaa08cb52cef67b7405`) via `_working/release-keystore.properties`; both files are gitignored — **back them up**, losing the key blocks future updates. Without the properties file, release falls back to the debug key.
(adb is in `E:/Studio/platform-tools`). In Git Bash set `export MSYS_NO_PATHCONV=1` before adb shell commands.
Shell quirk: apostrophes inside bash heredocs break this tool. Write files with the Write tool, or run a Python script saved as a file.

## Devices

- OPPO, Android 17 (ColorOS; was 16 until late 2026), id `3C761M001MS00000`: main test phone, Shizuku 13.6 official installed.
- A second device `69ef2e21` is sometimes connected; not identified. Android 13 testing without Shizuku was planned and never done.

## How it works

1. **Shizuku user service** `CaptureService` runs as shell (AIDL `ICaptureService`):
   - `capture()`: PNG pipe. Android 17 uses `IWindowManager.screenCapture(ScreenCaptureParams, IScreenCaptureCallback)`; Android 14-16 uses `ScreenCapture` via `IWindowManager.captureDisplay`; Android 12-13 uses `SurfaceControl.captureDisplay`. Hidden APIs through reflection.
     Android 12-13 can capture normal screens but is **refused outright on protected ones** (there is no system-server proxy for the request, so SurfaceFlinger sees the shell uid): `W/SurfaceFlinger: FB is protected: PERMISSION_DENIED`. See Known issues and the 2026-11-03 (later) history entry.
   - `watchLogcat(pattern)`: starts `logcat -v uid -T <now> -e <pattern>` and returns a pipe. Kills older logcat processes first (they survive app kills).
   - `stopLogcat()`, `isTopWindowSecure()` (`dumpsys window` finds mCurrentFocus, `dumpsys window windows` checks `fl=` for SECURE).
2. **Trigger** (helper reports `SNAP_TRIGGER log <uid>` or `SNAP_TRIGGER keys`, 1.5 s cooldown): (a) any logcat line, any tag, matching `Processing screenshot data|takeScreenshot|start screenshot: #|SCREEN_SHOT` (stock Android and Samsung 14-17 log the first, OPPO the other three, Xiaomi `takeScreenshot`; others unverified). Each part must record a screenshot being taken, never the bare word; lines mentioning securesnap/shizuku are ignored, and log lines are only trusted when the emitter is uid <= 1003 or a system app (vendor screenshot services are system apps) — `logcat -v uid` supplies the uid; (b) `getevent -l` sees power + volume down within 700 ms, on any brand. False triggers are **not** harmless: `isTopWindowSecure()` only filters out normal screens, so one on a protected screen saves an unwanted capture.
3. **`LogcatWatcher`** (foreground service): reads that line, checks `isTopWindowSecure()`, and only then calls `SnapClient.snap()`. Normal (non-secure) screenshots are ignored.
4. **`SnapClient`**: Shizuku status, one shared helper connection, saves to Pictures/Screenshots or to app-private `files/captures` depending on Settings > Captures, and shows a result notification from `SnapNotifier`.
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
- Home: **Watcher card** with one title and switch (`Watching is on` / `Watching is off` / `Waiting for Shizuku` / `Starting…`), then Shizuku and Protected screens rows. The card turns amber (`LocalAttentionColors`) when watching is switched on but blocked. The switch shows the user's stored choice, so it stays on while waiting. Below it: **Capture in 5 seconds** (`SnapClient.snapLater`, tap again to cancel, hidden when it cannot work), How it works and setup links, then Your captures (2-column grid, time under each). A failure/compatibility card sits above it with an assertive live region, "How to fix", and a remembered dismiss.
- Captures open in an in-app full-screen viewer (`Dialog`) with paging, double-tap zoom/pan, share, location/time metadata, and a single delete action with confirmation. Status bar stays visible.
- Result notifications never include the screenshot image and are `VISIBILITY_SECRET`; captures are not previewed on the lock screen. Failures are expandable notifications that open the app.
- Settings: **Setup** (folds to one line when all 6 steps are done; otherwise amber, open, next step first), **Save captures to** (Gallery or Secure Snap only), **Privacy** (allow screenshots of Secure Snap; default off adds `FLAG_SECURE` to the app's own window), **Appearance**, How it works (folded, includes the triggers text), About.
- Appearance options in `Theme.kt`: System default (default), Light, Dark, Material You (wallpaper colours). Stored in prefs `theme`; applied with `UiModeManager.setApplicationNightMode`.
- Setup steps: install Shizuku, start Shizuku, allow Secure Snap, Shizuku start on boot (user taps Done; cannot be detected), battery exemption for Secure Snap, battery exemption for Shizuku.
- Shizuku app is found through its permission `moe.shizuku.manager.permission.API_V23`, so forks and Sui work. Do not hardcode the package name.
- Launcher icon: adaptive shield with a lens, plus a monochrome layer for themed icons.
- The widget follows wallpaper colours (system colour resources, API 31+).

## Decisions

- **Shizuku stays.** Replacing it with our own ADB pairing and shell helper was judged 2-3 sessions of work for little gain; not built.
- **Developer options must stay on** for Shizuku to run: tested on the OPPO, turning them off stops Shizuku. Only root (Sui) avoids this.
- **Option not built (owner said "not now")**: turn developer options and Wireless debugging on only while watching, using a one-time WRITE_SECURE_SETTINGS grant, and off again when watching stops.
- **Not for Google Play** (discussed 2026-11-01): it bypasses other apps' screenshot protection, which Play policy is likely to reject. The app also uses REQUEST_IGNORE_BATTERY_OPTIMIZATIONS and a special-use foreground service (both restricted on Play). Distribution ideas: GitHub Releases, IzzyOnDroid, F-Droid, direct APK.

## Known issues and not yet tested

- **Not yet tested**: the 2026-11-07 UI pass (Watcher card, failure/compatibility card, in-app viewer) has been compiled but not run on a device; also a real hardware-button screenshot on a protected app with the current build (simulated `input keyevent 120` does not write the trigger line, but does fire the new key-combo trigger via `getevent`); the home-screen widget; a real reboot (auto-resume and Shizuku start on boot); a Shizuku fork or Sui; the OPPO after the 2026-11-03 trigger changes; the physical power+volume-down combo on any device.
- **Android 13 and older cannot capture protected screens** (verified 2026-11-03 on the POCO and 2026-11-07 on a stock API 33 emulator). SurfaceFlinger refuses to put a visible secure layer into a screenshot unless the *calling* uid is 1000/1003 or holds `android.permission.CAPTURE_BLACKOUT_CONTENT` (protectionLevel `signature`, declared by `android`). The shell user that Shizuku runs as (uid 2000) and the app itself can never hold it. **Root (uid 0) is not on that allowlist either** (checked in AOSP 12/13 `SurfaceFlinger.cpp`), and Android 12-13 expose no `IWindowManager.captureDisplay` proxy (checked `IWindowManager.aidl` in 12.0, 12.1, 13.0 and 13 QPR). Android 14+ works only because the capture is routed through `WindowManagerService.captureDisplay`, which system_server (uid 1000) executes. The only ways on 12-13 are an OS-level module that removes FLAG_SECURE (LSPosed/Magisk) or Android 14+. The app now says this in Settings and in the capture error.
- `SnapTileService` (one-shot screenshot tile) is an older feature that still exists; `OverlayService` and the `SYSTEM_ALERT_WINDOW` permission were removed on 2026-11-07.
- Version is 0.1.2 (versionCode 7). Debug builds use the debug key; release builds use the private `_working/release.keystore` (gitignored). No README yet.
- **Android 17 (API 37) is supported** (fixed 2026-11-07). The release renamed the capture API: `CaptureService` now builds `ScreenCaptureParams` (secure/protected policies both CAPTURE, `CAPTURE_MODE_NONE`) and calls `IWindowManager.screenCapture(params, IScreenCaptureCallback)` through the `ServiceManager` binder, with a `Proxy` implementing the callback interface and a real `Binder` behind it. The result is decoded as `ScreenCaptureResult` and converted with `Bitmap.wrapHardwareBuffer`. The 14-16 `CaptureArgs`/`captureDisplay` path is unchanged. Verified on API 37 (98.8% of the capture matched the secure target) and re-verified on API 34. Helper version was 14 then; see `HELPER_VERSION` for the current one.
- The old `ic_snap` drawable is still used by the one-shot tile and the screenshot notification.

## Ideas (none approved)

- Developer options only while watching (see Decisions).
- Triggers for other phone brands.
- README for GitHub or IzzyOnDroid.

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
- **Android 13 cannot be fixed in the app.** AOSP 12/13 `hasCaptureBlackoutContentPermission()` allows only AID_GRAPHICS, AID_SYSTEM, or holders of `CAPTURE_BLACKOUT_CONTENT`; uid 0 (root) is not included. There is also no `IWindowManager.captureDisplay` before API 34. Shizuku-as-root therefore does not help by itself: an LSPosed/Magisk module that clears `FLAG_SECURE`, or Android 14+, is required.

### 2026-11-07: Git and private GitHub repo
- Initialised a git repo in `E:/Secure Snap/1 Code` (branch `main`) and pushed it to the private GitHub repo https://github.com/Sadloif/secure-snap. Repo-local identity is `Zeshan <136297767+Sadloif@users.noreply.github.com>` (no global git identity was set).
- Added `.gitignore`: `.gradle/`, `.kotlin/`, `build/`, `local.properties`, `.idea/`, `*.iml`, `*.apk`, `*.aab`, `captures/`, OS junk. So the 48.9 MB `app/build` and the SDK path never go up; `gradle/wrapper/gradle-wrapper.jar` is committed on purpose.
- 44 files in the first commit: all source, resources, AIDL, Gradle wrapper and the `_working` notes (probe files and the POCO log). No keystore or secret exists in the tree; the only signing config reads optional `DEBUG_KEYSTORE_*` env vars.
- No code changes, nothing built or installed.

### 2026-11-07: compatibility probe and Android 13/17 results
- Added `_working/securetarget`: a tiny app with `SecureActivity` (FLAG_SECURE, green) and `ControlActivity` (blue), both showing a live clock, so a capture is deterministic and provably fresh. Built offline like the main app.
- Added `_working/compat/`: `COMPATIBILITY.md` (matrix and method), `run-device.ps1` (one command per connected phone/emulator: install, start Shizuku, grant access through the UI, open the protected screen, click the one-shot tile, pull the PNG and measure it), `download-images.ps1` (resumable image download from the Tencent mirror) and `apks/shizuku-13.6.0.apk`.
- Verified on stock AOSP emulators and the OPPO. **Android 13 (API 33) refuses secure capture** with the same error as the POCO, which proves the limit is SurfaceFlinger policy, not MIUI. **Android 14 (API 34) and 15 (API 35) work**, and **Android 16 (API 36) works on the OPPO**: each captured the full `SECURE TARGET` screen (1080x2400 / 1256x2760 PNG, luma 85-92, 93%+ pixels matching the target's green). **Android 17 (API 37 preview) fails earlier**: `ClassNotFoundException: android.window.ScreenCapture$CaptureArgs$Builder` (see Known issues).
- Harness fixes worth keeping: wait for `pm list packages` to pass 100 before installing (boot races), open the shade with `expand-settings` before `click-tile`, keep an existing install when the signing key differs instead of uninstalling, and start Shizuku on phones whose APK does not extract native libs by pushing `lib/<abi>/libshizuku.so` to `/data/local/tmp` and running it.
- The OPPO run used the build already installed there (2026-11-03) because its debug key no longer exists on this machine. The source has not changed since, so the result stands.
- Emulator notes: AVDs must live on E: (`ANDROID_AVD_HOME=E:\AndroidAvd`) because the default 12 GB data partition does not fit on C:; force curl to IPv4 when downloading images (IPv6 stalls); Shizuku 13.6 has no `start.sh`, start it with the app's `lib/<abi>/libshizuku.so` when that file exists.
- No app code changed; the test target app remains installed on the OPPO.

### 2026-11-07 (later): Android 17 capture fixed; Android 12-13 limit confirmed
- Reverse-engineered the API 37 capture API on the emulator: `ScreenCapture` now exposes `ScreenCaptureParams` / `ScreenCaptureResult`, and `IWindowManager` gained `screenCapture(ScreenCaptureParams, IScreenCaptureCallback)`. The old `CaptureArgs` path moved to `ScreenCaptureInternal`, and `SurfaceControl.getInternalDisplayToken()` is gone.
- `CaptureService` now detects API 37 and uses `IWindowManager.screenCapture` through the `ServiceManager` binder (WindowManagerGlobal fails with `ApplicationSharedMemory not initialized` in a Shizuku helper). Params are built with the verified constructor order `(displayId, secureContentPolicy, pixelFormat, captureMode, protectedContentPolicy, useDisplayInstallationOrientation, preserveDisplayColors, includeSystemOverlays)`. The callback is a `Proxy` implementing `IScreenCaptureCallback` whose `asBinder()` returns a real `Binder`; transaction 1 is `onSuccess(ScreenCaptureResult)`, 2 is `onFailure(int)`. The result becomes a Bitmap via `Bitmap.wrapHardwareBuffer`.
- Android 12-13 cannot be fixed in the app. AOSP 12/13 allow only uid 1000/1003 or `CAPTURE_BLACKOUT_CONTENT` for secure layers, **uid 0 is not allowed**, and there is no `IWindowManager.captureDisplay` before API 34. Settings > About and the capture error now say Android 14+ is required (or an LSPosed/Magisk FLAG_SECURE bypass).
- Verified on the API 37 emulator (98.8% of the capture matched the secure target) and re-verified on API 34 after the change (91.4%). No change to the 14-16 path.
- Helper version bumped to 6. Test images on E: remain (34/35/36/37) for future runs.

### 2026-11-07 (review fixes): storage choice, trigger authentication, resource leaks
- **Storage option**: new `CaptureStore` + Settings > Captures chooses between the shared gallery (`Pictures/Screenshots`) and app-private `files/captures` (exposed for view/share through a `FileProvider`, authority `${applicationId}.files`). Recent Captures lists both locations, so switching does not hide old files. App-only files are 0600 and invisible to gallery/media apps.
- **Trigger authentication**: the helper now runs `logcat -v uid` and reports the emitter uid. `LogcatWatcher` accepts log triggers only from uid <= 1003 or a system app (vendor screenshot services are system apps); a third-party app's log line is ignored. Verified on API 34: a log line from the target app (uid 10194) was ignored, a real system screenshot still captured.
- **Privacy**: result notifications no longer carry the screenshot bitmap and use `VISIBILITY_SECRET`; failures are `BigText` notifications instead of long toasts (Toast only when notifications are disabled). `MainActivity` sets `FLAG_SECURE`. `READ_MEDIA_IMAGES` removed from the manifest and the runtime request (own media is always readable).
- **Correctness fixes**: `HardwareBuffer` is closed and wrapped Bitmaps recycled; the capture pipe is closed on every path and is a reliable pipe; `compress()` failure and empty/non-PNG output are rejected (PNG magic check); the capture fallback chain catches exceptions; the API 37 callback reports a distinct timeout and closes late buffers; `SnapClient.connect` binds once and unbinds instead of leaking a connection per retry; `status()` moved inside the error path; the helper kills its logcat/getevent children in `destroy()`.
- **Naming**: root project and APK are `securesnap` (`securesnap-<versionName>-debug.apk`); at this point the app was still debug-signed — the private release key came in the P2 entry below.
- Verified on API 34 (tile capture, real screenshot trigger, trusted/untrusted uids, app-only 126 KB PNG) and API 37 (still 98.8% target green).

### 2026-11-07 (P2 cleanup): parsing, widget, polling, strings, signing
- `isTopWindowSecure()` now parses `dumpsys window windows` into per-window blocks and checks the `fl=SECURE` of the focused package's own block, with `ProcessBuilder` and merged stderr. Logcat reader re-checks the trigger regex in Kotlin, skips `---------` headers and `adbd` command echoes (both could fire false captures).
- Widget receiver now requires `BIND_APPWIDGET`, ignores attacker-supplied ids, and wraps updates. Widget layout min height 56 dp, two text lines, inner TextViews hidden from TalkBack, `tools:` placeholder instead of saved "Off".
- Recent Captures uses `ContentObserver` (MediaStore) + `FileObserver` (app storage) instead of polling every 5 s.
- All user-facing strings moved to `strings.xml` (UI, notifications, tiles, widget, theme labels, capture errors); dark-theme contrast fixed (primary `#1A73E8`, error `#B3261E`, outline `#8E9099`; status dot uses error); `supportsRtl=true`, `allowBackup=false`.
- Removed `OverlayService` and `SYSTEM_ALERT_WINDOW` entirely.
- Private release signing: `_working/release.keystore` + `release-keystore.properties` (gitignored), release build uses it, certificate SHA-256 `1e802e...`. Release APK is `securesnap-0.1.0-release.apk` and is not debuggable. A clean install is required on any phone that has the old debug-signed build.
- Helper version 9. Verified on API 37: tile capture 98.7% target green, real screenshot trigger accepted (uid 1000), app-generated log rejected (uid 10237), new UI strings render.

### 2026-11-07 (Realme test): Android 13 OEM confirmation
- Realme RMX3491 (Android 13, Realme UI) connected as `d56da283`. Shizuku 13.6 was installed but not
  running, and its APK does not extract native libs; started it from the extracted
  `lib/arm64-v8a/libshizuku.so` pushed to `/data/local/tmp`, same as the OPPO.
- Installed the release APK and `_working/securetarget`. Shizuku status Connected, watcher Active.
- Test with a protected window: the log trigger came from uid 10209 (the vendor screenshot service,
  a system app, so accepted by the trigger allowlist); `isTopWindowSecure()` detected the secure
  window and `SnapClient` attempted the capture. It was refused by SurfaceFlinger with the documented
  Android 12-13 message; no `Secure_*` file was created and normal screens were skipped. This
  confirms the Android 13 limit on a second OEM, not just AOSP/MIUI.
- No code changes.

### 2026-11-07 (own-window privacy toggle)
- The app could not be screenshotted because `MainActivity` sets `FLAG_SECURE` (added so capture thumbnails never leak into recents/screen capture). It is now optional: Settings > Privacy > "Allow screenshots of Secure Snap", default **off** (protected). The choice is stored in the `settings` prefs as `allow_own_screenshots`, applied immediately and in `onCreate`.
- Removed both apps from the Realme (`com.zeshan.securesnap` and `com.zeshan.securetarget`); Shizuku (`moe.shizuku.privileged.api`) was left installed as requested.

### 2026-11-07 (UI critique pass): recovery, capture-first Home, viewer
- Ran an Impeccable critique on `_working/mockups/securesnap-ui.html` (24/40). Implemented the chosen direction in the Compose app: failure recovery first, watcher as state, capture as the primary action, all five findings.
- **Home**: `WatcherCard` replaces the big Stop/Start button. It shows Watching/Paused/Waiting with a state chip, Shizuku ("shell access") and protected-capture rows, a "Watch for screenshots" switch, one filled "Capture this screen" action, hint copy, and How it works/setup links. Capture is disabled while Shizuku is not ready or on Android 12-13.
- **Failure recovery**: new `CaptureStatus.kt` persists the last result (manual and watcher captures, recorded in `SnapClient.snap`). Home shows an `errorContainer` card with an assertive live region, the actual failure message, "How to fix" (help dialog with the trigger model and the Android 12-13 note), and a remembered dismiss. Android 12-13 also get a persistent compatibility card before any capture is attempted. Failure notifications now open the app.
- **Capture list**: 2-column cards with a "Protected" provenance badge and relative time; empty state teaches the screenshot gesture and links to help; in-app viewer replaces the system gallery intent.
- **Viewer**: full-screen `Dialog` (modal focus, status bar retained) with pager, double-tap zoom + pan, share, location/time metadata, and a single delete action behind a confirmation dialog. No duplicate trash icon, no auto-expiring-only undo.
- **Copy/theme**: passive-interceptor loop on Home, Shizuku gloss, "Watch for screenshots", updated How it works step 3; dark error changed to M3 `#F2B8B5`, light outline darkened to `#6F7276` for non-text contrast. Material You still uses the system dynamic scheme, so semantic roles are not hand-tinted.
- Built debug + release. Not run on a device (no emulator per instruction); verify on the OPPO when free.
- **Live emulator review (API 37, 2026-11-08)**: verified Home (light + dark), Settings (light + dark), and the viewer. Found and fixed: the viewer action bar was clipped under the system navigation bar (reserved 56 dp bottom space); the two-line Material You row pushed its radio off the title (replaced `RadioButton` with a 20 dp `RadioMark`, top-aligned rows); the dark hero title inherited the card's muted content colour (now `onSurface`); the hero was over-tall (removed the protected-capture detail line, the ready-state hint, and shortened the switch copy); dark/light `secondaryContainer` now matches the blue brand instead of the default lavender. The emulator host crashed repeatedly under load, so the final compaction/radio changes were compiled but not re-captured; install on the OPPO to confirm.

### 2026-11-08 (OPPO auto-capture loop): helper v12
- On the OPPO CPH2825, the watcher captured continuously every ~3 s (106 files). Root cause: ColorOS logs `SensorFeature: name=ssc_screenshot_info` every ~300 ms and `ActivityManager: freezing com.oplus.screenshot` about 10 s after a shot. Both match the screenshot regex, come from uid 1000, and were trusted; media-scanner and notification lines matched too.
- Helper v12 filters `SensorFeature`, `screenshot_info`, `.screenshot`, `Pictures/Screenshots`, `MediaProvider`, `MediaStore`, `Secure_`, `NotificationService` and `NotificationManager`. `LogcatWatcher` also ignores any trigger within 4 s of a completed capture as a safety net.
- A second OPPO loop remained on any UI tap/dialog: `WindowManager: attachImeScreenshotOnTargetIfNeeded...` matches "Screenshot" and fires when the IME/window changes. Helper v14 filters `ImeScreenshot` too. The helper now logs each accepted trigger line for diagnosis.
- Verified on the OPPO: one real screenshot produced exactly one capture; the count stayed stable for 25 s, and the delayed `com.oplus.screenshot` log was ignored. Release reinstalled over the release (same key, data kept). The FLAG_SECURE test app was not installed, per instruction.

### 2026-11-08 (multi-select, sharp viewer)
- The in-app viewer was showing an 800 px thumbnail; it now decodes the full image (sampled only when wider than 1600 px), and grid thumbnails were raised to 700×1000.
- Recent Captures has a **Select** mode (button or long-press): tap to toggle, **Save to gallery** for app-only captures (copies to `Pictures/Screenshots`, removes the private original), and **Delete** with a confirmation. A count and Cancel are shown in the header.
- Verified on the OPPO: deleting a selected capture now reduces the count with no new capture (2 → 1); selecting an app-only capture and Save to gallery added it to the gallery (2 → 3) and cleared the selection.
- The two captures on the OPPO that looked "automatic" were the app's own Home screen; they are what the watcher saves when the user presses the screenshot buttons on the app itself, whose window is FLAG_SECURE. They are not looped. Settings → Privacy → Allow screenshots makes the system screenshot work normally and the watcher then skips its own window.
- The handwritten-looking UI in that capture is the phone's ColorOS system font, not an app font.

### 2026-12-22 (v0.1.1): Watch switch stuck off
- Symptom on the OPPO: tapping "Watch for screenshots" while off did nothing and showed "Watching stopped". `toggleWatcher` used `enabled` captured during composition; Compose treats successive `::toggleWatcher` references as equal and keeps the first, so the handler acted on a stale value. It now reads `LogcatWatcher.isEnabled()` at tap time. **Do not read composition-time values inside local functions passed as `::name`.**
- `saveSelected` / `deleteSelected` in Recent Captures had the same pattern; they now read the selection through state.
- Tested on the OPPO with the release APK installed over 0.1.0: six switch taps in a row, each changing the switch, title, message and service correctly, starting with watching left on; Save to gallery and Delete on a throwaway capture.
- Also reported: Shizuku shown as Connected while stopped. Not reproduced on 0.1.0: killing the Shizuku server with the app open or in the background showed "Not running". No change made. Starting Shizuku while Secure Snap is already in front shows "Not running" until the app is left and reopened, because the server sends its binder when the app next comes to the front.
- Not tested: a real button screenshot of a protected app, reboot, widget.

### 2026-12-22 (v0.1.1, reissued as versionCode 3): capture saved every time a protected app was opened
- Symptom on the OPPO: opening Secure Snap showed a "screenshot saved" notification. ColorOS logs `WallpaperControllerExtImpl: screenshot + id = 72` on every switch between the home screen and an app; it matched the trigger regex, came from uid 1000, and the window in front was FLAG_SECURE. Any protected app could be captured this way, not only ours.
- Helper v15: `WallpaperController` is ignored everywhere, and on OPPO/realme/OnePlus only lines recording a screenshot being taken are accepted, instead of extending the ignore list each time. Other brands keep the broad regex.
- Tested on the OPPO (release APK): 5 opens gave 0 captures; a real system screenshot (`input keyevent 120`) inside the app gave exactly 1; one on the home screen was skipped. Before the fix, 3 of 3 opens captured.
- Also tested on the OPPO inside Secure Snap: power + volume down (`input keycombination -t 300 KEYCODE_POWER KEYCODE_VOLUME_DOWN`) and an injected three-finger swipe, exactly 1 capture each.
- Not tested: a hand-pressed screenshot, another protected app, realme and OnePlus.
- At the owner's request this replaced the first v0.1.1 release (versionCode 2) on GitHub instead of becoming 0.1.2.

### 2026-12-22 (home and Settings redesign, v0.1.1 reissued as versionCode 4)
- Rebuilt both screens from mockups the owner approved. The old "Capture this screen" captured Secure Snap itself, so it is now a cancellable 5-second delay. No option was removed; Triggers moved inside How it works.
- Owner feedback applied: smaller gap above the captures, and "Not watching yet" next to a switch that is on became "Waiting for Shizuku" with the reason.
- Previews use `FilterQuality.High`; card text uses `onSurface` because the dynamic `on…Container` colours were too pale.
- Tested on the OPPO: watching on, off and waiting; Shizuku stopped and restarted; 5-second capture after switching apps, and cancelling it; setup complete and incomplete; one real screenshot gave one capture. The owner also has captures of a Brave private tab taken today.
- Dark theme checked on the OPPO (home with watching on, top of Settings).
- Not tested: Android 12-13 layout, the Needs permission state. The grid shows only the 6 newest captures although the heading counts all; the viewer pages through all of them.
- At the owner's request this replaced the v0.1.1 release (versionCode 3) on GitHub.

### 2026-12-22 (website screenshots; bug found on stock Android)
- 13 clean screenshots in `E:/Secure Snap/Website screenshots`, taken on a throwaway API 36 emulator (`-read-only`) with fictional sample captures, so no personal content.
- **Open bug, stock Android only (not OPPO):** the broad log trigger also matches lines written after a screenshot, such as `ActivityManager: freezing … com.android.systemui:screenshot` (uid 1000) about 10-20 s later. With a protected screen in front this saves extra captures nobody asked for. Seen on the API 36 Google emulator with v0.1.1. The strict `takeScreenshot|start screenshot|SCREEN_SHOT` check only covers OPPO/realme/OnePlus; stock Android logs `Screenshot: Processing screenshot data` for a real one.

### 2026-12-22 (handover: stock Android false trigger, in progress)
- Done today, details in the entries above: switch fix, OPPO unwanted-capture fix, new home and Settings screens, 0.1.1 reissued twice, 13 website screenshots.
- **Evidence, API 36 Google emulator, v0.1.1.** Lines a real screenshot writes, tag `Screenshot`, uid of SystemUI: `Processing screenshot data`, `Executing screenshot for display 0`, `Screenshot request: ScreenshotData(...)`; also `PolicyRequestProcessor: Capturing screenshot: CaptureParameters(...)`. Lines that caused or could cause false captures: `ActivityManager: freezing <pid> com.android.systemui:screenshot` (uid 1000, 10-20 s later), `CoreBackPreview: Window{... ScreenshotUI}`, `InputMonitorCompat: Input monitor (Screenshot-disp0)`, `ScreenshotActionsGoogle`, `Screenshot: Saved screenshot`.
- **Tools**, in `E:/Secure Snap/_trigger-test` (outside the repo): `mkavd.py` made the profiles s34, s35, s36, s37 in `E:/AndroidAvd-snaptest`; `emu.sh <34|35|36|37> <port>` starts one headless; `rec.sh emulator-<port> <name>` installs `demo-secure.apk` (fictional FLAG_SECURE screens, `--es p wallet|ticket|notes|video`), takes screenshots and saves `rec-<name>.log`; `ui.sh` and `lib.sh` are UI helpers. `lib.sh` still sources `$B/ui.sh`, so set `B` to that folder first.
- **Dead ends:** `rec-a34.log` and `rec-a36.log` are not valid: two fresh emulators at once were still too busy (load 18-36), no screenshot file was written, and `ScreenshotHelper` timed out. Run one emulator at a time, wait until `uptime` load is below about 4, take one throwaway screenshot, and check that a file appears in `/sdcard/Pictures/Screenshots` before recording. Extending the ignore list line by line was rejected on the OPPO for the same reason: the next stray line breaks it again.
- **Learned:** Android's full-screen hint takes focus from the demo app, so set `immersive_mode_confirmations confirmed` or `isTopWindowSecure()` is false. `sendevent` is blocked on the OPPO; `input keycombination -t 300 KEYCODE_POWER KEYCODE_VOLUME_DOWN` works. Marker text sent with `log` must not contain "screenshot".
- **On the OPPO:** check that nothing else (a NoOff alarm, for example) is in front before tapping, and restart Shizuku if a test stops it. Delete only capture files the test itself created.
- **Open question for the owner:** two Brave captures at 19:30:58 and 19:31:03; one screenshot or two? Not answered. Unverified on other brands: Samsung, Xiaomi, Pixel hardware.

### 2026-12-22 (one trigger rule for every brand, fast presses)
- **Brave question answered:** the owner took several screenshots, so there is no duplicate bug. Repeat on the OPPO (v0.1.1, helper v15, three-finger swipe in Brave): about 6 presses gave 4 captures (20:17:53, 20:18:03, 20:18:10, 20:18:15). The presses at 20:17:56 and 20:17:58 reached the log and were dropped by the helper's 3 s cooldown and/or the watcher's 4 s ignore window after a capture (`lastCaptureAt`). **The owner noticed: fast presses are ignored.** Plan: shorten both once only real screenshot lines trigger.
- One OPPO screenshot writes its lines within about 0.3 s, starting with a `preload` request about 0.2 s before the real one (`Source=ThreeFingers`). The OPPO now reports API 37, not 36.
- `rec.sh` now waits for load below 4, takes a throwaway screenshot and stops with INVALID if no file appears.
- **Recordings valid on API 34, 35, 36 and 37** (one emulator at a time, screenshot file confirmed): `Screenshot: Processing screenshot data` appears exactly once per screenshot on all four. `ActivityManager: freezing ... com.android.systemui:screenshot` follows about 17 s later and was what caused the extra captures.
- **Code changed:** one trigger pattern for every brand, in `LogcatWatcher.TRIGGER`; the OPPO-only check in `CaptureService` is gone because the pattern now does that job. Helper v17 (v16 was only on the OPPO for one test), cooldown 3 s to 1.5 s, and the watcher's 4 s ignore window after a capture removed. Samsung and other brands that log none of these lines only trigger from power + volume down.
- `test.sh <serial>` sets up Shizuku, the release APK and the demo app on an emulator and counts captures.
- **Second bug, stock Android:** a press within about 5 s of the previous one was skipped as "not secure", because the screenshot preview (`ScreenshotUI`, `ScreenshotAnimation`) holds `mCurrentFocus`. `isTopWindowSecure()` now uses `mFocusedApp` while such a window has focus.
- **Results, final build.** API 34, 35, 36, 37 emulators, each: 1 screenshot gave 1 capture, 0 more in the next 36 s, 3 opens of a protected app gave 0, 2 presses about 2.6 s apart gave 2. OPPO: 1 gave 1, 0 more in 20 s, 4 opens gave 0, 5 presses about 2.1 s apart gave 5. Test captures were deleted from the OPPO.
- **Test traps:** (1) after Shizuku restarts, bring the app to the front again or it stays on "Waiting"; `test.sh` now does this and stops with INVALID if the helper is not running. (2) On API 37 `pm grant` was not enough: tap Allow in the app, then "Allow all the time". (3) An adb drop on the PC lost one OPPO press; run press loops inside one `adb shell`.
- Not tested: hand-pressed buttons, presses closer than 2 s (under 1.5 s they are dropped on purpose), Android 12-13 with the new rule, Samsung, Xiaomi with the new rule, Pixel hardware.
- At the owner's request this replaced the v0.1.1 release (versionCode 4) on GitHub as versionCode 5; the `v0.1.1` tag moved to the new commit. Checked on the OPPO first: 1 gave 1, 0 more in 18 s, 3 opens gave 0, 3 fast presses gave 3.
- The owner deleted `E:/AndroidAvd-snaptest` (the four test emulators, 19 GB); confirmed gone. `mkavd.py` in `E:/Secure Snap/_trigger-test` recreates them; the system images in `E:/Studio` were kept.

### 2026-12-22 (website brief and Reddit post)
- Written for the owner: `E:/Secure Snap/Website brief.md` (for another agent) and `E:/Secure Snap/Reddit post.md`. Not published or posted by us. The website address is a blank for the owner to fill in.
- README corrected: the 4-second limit is gone, and Android 17 is tested on the OPPO.
- The repo has no licence file, so both texts say "source on GitHub", not "open source".

### 2026-12-23 (first Samsung report, not fixed)
- Tester report, Galaxy S26 Ultra, One UI 9.0, Android 17, app Signal: Capture in 5 seconds and the one-shot Quick Settings tile work, so capture itself works on Samsung. The normal screenshot did not trigger. Not known: buttons or palm swipe, whether the home screen said Watching is on, app build.
- Likely cause (unconfirmed): One UI writes none of the lines in `LogcatWatcher.TRIGGER`; versionCode 5 also dropped the broad pattern that included SmartCapture. If the buttons were used, the `getevent` key trigger failed there too. No Samsung log lines were found online. **Do not guess a pattern; get a log from a Samsung phone.**
- Hulu during playback: `Bitmap is not compatible with protected buffers`. We ask for protected content, so DRM video comes back in a buffer the CPU may not read. Expected limit, not to be worked around; the message could be clearer.

### 2026-12-23 (Samsung cause found and fixed, helper v18, not released)
- Used a real Galaxy S26+ (Android 17, One UI 9.0) in Samsung Remote Test Lab (free, 1 credit). **Cause: One UI prints window flags in `dumpsys window windows` as one hex number (`fl=81910100`), not names, so `isTopWindowSecure()` never found `SECURE`.** This also blocks the power + volume-down trigger, which uses the same check. The timer and tile skip the check, so they worked.
- The trigger line was never the problem: One UI also logs `Processing screenshot data`, once per screenshot. The entry above guessed wrong.
- Fixed: `hasSecureFlag()` reads names or a hex number (`FLAG_SECURE` = 0x2000). Also ignore `takeScreenshotToTargetWindow` (Samsung internal snapshots, about 90 lines a second in the lab), and treat the `SmartCapture` window like the stock screenshot preview.
- **Not confirmed on a Samsung**: the lab blocks FLAG_SECURE windows and ends the adb connection, so the fix cannot be tested there. **Do not open protected screens (including Secure Snap itself) in the lab.** The hex value of a protected window was not seen; 0x2000 is the documented constant. Needs the tester.
- Filtered recording: `E:/Secure Snap/_trigger-test/rec-s26plus-oneui9.log`. The lab connects through `rdb.exe` from Samsung (unsigned Node.js program, run once with the owner's OK).
- **The Samsung number differs per window, and that is fine** (owner asked). It is a sum of on/off flags, so the code never compares the whole number; it tests only the `FLAG_SECURE` bit (0x2000), a public Android constant that apps are compiled against. The same logic, copied to Python, read that bit correctly in 100,000 random numbers. What would still break it: a vendor printing the flags in some third format, for example decimal; the check then answers "not protected" and the normal screenshot is skipped.
- Android 17 emulator with helper v18: 1 gave 1, 0 more in 36 s, 3 opens gave 0, 2 fast gave 2.
- **More lab phones, ordinary screens only:** Galaxy S23 (Android 15, One UI 7.0) and S24 (Android 14, One UI 6.1) also print hex window flags and log `Processing screenshot data` once per screenshot. So the bug affects Samsung in general. Android 16 / One UI 8 was not checked.
- **New false trigger found and fixed:** the S24 logs `ColorFade: ColorFade start screenshot.` (uid 1000) when the screen turns off, which matched `start screenshot`. The pattern is now `start screenshot: #`, which still matches the OPPO lines. Built after the emulator test, so that change itself is only checked against recorded lines.
- **Ways of taking a screenshot:** only the software screenshot key was tested on Samsung. Injected power + volume down is refused there (`Screenshot by the key combination is not triggered, time=0`). Palm swipe and the quick panel button were not tested.
- **Lab limits:** the adb connection dropped on a command containing `wm dismiss-keyguard`, probably blocked; do not use it. Each phone costs at least 1 credit. `_trigger-test/lab.sh <name>` runs the ordinary-screen check. In Brave, `window.open` without its size argument opens the phone as a tab in the Claude group.
- Built versionCode 6 with all fixes above, signed with the release key. The owner wants the OPPO tested before the Samsung tester gets it.
- **OPPO, versionCode 6, over Wi-Fi adb (Android 17):** 1 screenshot gave 1, 0 more in 18 s, 3 opens gave 0, 3 presses about 2 s apart gave 3, a home-screen screenshot gave 0. Screen off and on from the home screen gave 0 (not tried with a protected app in front). Test images deleted. Shizuku was stopped and the switch was off when we connected; we started Shizuku with the pushed starter and turned the switch on, and left both on.
- **By hand on the OPPO (owner, a private browser tab, versionCode 6): 6 of 6 captured**, 3 with the three-finger swipe and 3 with the buttons (`Source=ThreeFingers`, `Source=KeyPress`), 4-7 s apart. First hand-pressed confirmation.
- **A streaming app, 4 presses: all skipped as not secure, which is correct.** Its window does not carry FLAG_SECURE. ColorOS log: presses 1 and 2 (menus) were saved as normal screenshots; at least the first is now in the phone trash. Presses 3 and 4 were in `PlayerActivity` and ColorOS itself was refused (`Failed to generate screen capture. Error code: -12`), most likely the DRM video. Out of scope. Note: the player window did not count as secure, so our app stays silent there.

### 2026-12-23 (message for protected video, not fully tested)
- Owner approved. `error_protected_video` ("This video is protected by the app and can't be captured.") now replaces the raw "Bitmap is not compatible with protected buffers" error, and is also shown when the phone's own screenshot is refused on a screen without FLAG_SECURE (streaming player).
- How: the watcher pattern includes Android's `Failed to generate screen capture`; the helper reports it as `SNAP_REFUSED <uid>`, never as a trigger. `LogcatWatcher` shows the notice only if that arrives within 0.6 s of a screenshot and the window is not secure. Lines from shell are ignored, because our own helper logs the same text.
- No copyright wording on purpose: the app cannot know copyright, only that the picture is protected.
- Test on the OPPO is void: the owner was using the phone, and turned the switch off by hand (tap logged 0.07 s before the service stopped). Neither notice has been seen working yet. The refusal line is only known from the OPPO; Samsung and stock are unchecked.
- Second run on the OPPO, phone free, switch on: 1 shot gave 1, 2 opens gave 0, 3 fast gave 3, home-screen shot gave 0, and no false notice. Test captures deleted.
- **Correction:** error -12 is what ColorOS gets for any refused screenshot, including ordinary FLAG_SECURE screens (seen on Secure Snap's own window). It is not a sign of DRM or of memory. The notice still fits: it means the phone refused the picture on a screen that is not marked secure.
- **Bug found by hand in a streaming player (6 presses, no notice), fixed:** `SNAP_REFUSED` was dropped because `isTrustedLogUid()` could not see `com.oplus.screenshot` (uid 10168): our `<queries>` only covers apps with a launcher icon. Refusals now skip that check; shell is still ignored. Triggers keep it, and work because uid 1000 logs one first. Same versionCode 7, helper v19 unchanged, reinstalled on the OPPO; the notice is still to be confirmed.
- **Confirmed on the OPPO by the owner's retry:** the notice was posted in a streaming player, 3 times out of 3. The Hulu-type error text has not been triggered on any phone since the change.

### 2026-12-23 (v0.1.2 published)
- Owner chose a new number instead of replacing 0.1.1 again. Settings > About gained "More apps" (sazen.net/labs), "Source code and feedback" (GitHub) and a "Use responsibly" text; the same text is in the README. Links open in the browser; still no internet permission.
- The exact release file was tested. Android 17 emulator: 1 gave 1, 0 more in 36 s, 3 opens gave 0, 2 fast gave 2, no false notice, both links open. OPPO: 1 gave 1; the full OPPO test passed on the build just before the About text and links.
- The owner's private app names were left out of this public log on purpose; keep it that way.
- After publishing: the downloaded APK matched the tested file (SHA-256 starts `3ba664f0`). `Website brief.md` updated; `_trigger-test/test.sh` and `oppo.sh` now point at the 0.1.2 APK, so change the name there for the next version.
- The 11 unpushed commits were combined into one before pushing. The originals are in the local branch `local-backup-0.1.2`; **never push it**, it holds private details. Delete it when the owner agrees.
- The Hulu-type message has still not been seen on a phone, and other brands may stay silent on refused screenshots.

### 2026-12-23 (website page live)
- https://sazen.net/labs/secure-snap/ is published from `E:/Secure Snap/Website brief.md`, updated to 0.1.2, with 8 of the 13 screenshots and the launcher icon converted from the app's vector files.
- Differs from the brief on the owner's order: the headline is "Keep a copy of your own protected screens", there is a "Use it responsibly" section, and the tested-phones answer says Samsung, Pixel and Xiaomi have not been tested yet. Added: apps that need Developer options off cannot be captured without root (this also stops Shizuku), and protected video cannot be captured.
- The brief still has the old headline and a blank address. When a version is released, update the version and size line near the end of the page.
