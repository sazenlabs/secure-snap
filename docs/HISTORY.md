# Secure Snap: older history

Moved from `AGENTS.md` on 2026-12-25, whole and unchanged. Newest last. The current guide, rules and newest entries are in `AGENTS.md`.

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
- Emulator notes (place changed on 2026-12-25: new AVDs go in `E:\Studio\avd`): AVDs must live on E: (`ANDROID_AVD_HOME=E:\AndroidAvd`) because the default 12 GB data partition does not fit on C:; force curl to IPv4 when downloading images (IPv6 stalls); Shizuku 13.6 has no `start.sh`, start it with the app's `lib/<abi>/libshizuku.so` when that file exists.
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
- 13 clean screenshots in `E:/Secure Snap/pictures/Website screenshots`, taken on a throwaway API 36 emulator (`-read-only`) with fictional sample captures, so no personal content.
- **Open bug, stock Android only (not OPPO):** the broad log trigger also matches lines written after a screenshot, such as `ActivityManager: freezing … com.android.systemui:screenshot` (uid 1000) about 10-20 s later. With a protected screen in front this saves extra captures nobody asked for. Seen on the API 36 Google emulator with v0.1.1. The strict `takeScreenshot|start screenshot|SCREEN_SHOT` check only covers OPPO/realme/OnePlus; stock Android logs `Screenshot: Processing screenshot data` for a real one.

### 2026-12-22 (handover: stock Android false trigger, in progress)
- Done today, details in the entries above: switch fix, OPPO unwanted-capture fix, new home and Settings screens, 0.1.1 reissued twice, 13 website screenshots.
- **Evidence, API 36 Google emulator, v0.1.1.** Lines a real screenshot writes, tag `Screenshot`, uid of SystemUI: `Processing screenshot data`, `Executing screenshot for display 0`, `Screenshot request: ScreenshotData(...)`; also `PolicyRequestProcessor: Capturing screenshot: CaptureParameters(...)`. Lines that caused or could cause false captures: `ActivityManager: freezing <pid> com.android.systemui:screenshot` (uid 1000, 10-20 s later), `CoreBackPreview: Window{... ScreenshotUI}`, `InputMonitorCompat: Input monitor (Screenshot-disp0)`, `ScreenshotActionsGoogle`, `Screenshot: Saved screenshot`.
- **Tools**, in `E:/Secure Snap/0 Lead/tools/phone-tests` (outside the repo): `mkavd.py` made the profiles s34, s35, s36, s37 in `E:/AndroidAvd-snaptest`; `emu.sh <34|35|36|37> <port>` starts one headless; `rec.sh emulator-<port> <name>` installs `demo-secure.apk` (fictional FLAG_SECURE screens, `--es p wallet|ticket|notes|video`), takes screenshots and saves `rec-<name>.log`; `ui.sh` and `lib.sh` are UI helpers. `lib.sh` still sources `$B/ui.sh`, so set `B` to that folder first.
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
- The owner deleted `E:/AndroidAvd-snaptest` (the four test emulators, 19 GB); confirmed gone. `mkavd.py` in `E:/Secure Snap/0 Lead/tools/phone-tests` recreates them; the system images in `E:/Studio` were kept.

### 2026-12-22 (website brief and Reddit post)
- Written for the owner: `E:/Secure Snap/0 Lead/notes/Website brief.md` (for another agent) and `E:/Secure Snap/0 Lead/notes/Reddit post.md`. Not published or posted by us. The website address is a blank for the owner to fill in.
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
- Filtered recording: `E:/Secure Snap/0 Lead/archive/phone-logs/rec-s26plus-oneui9.log`. The lab connects through `rdb.exe` from Samsung (unsigned Node.js program, run once with the owner's OK).
- **The Samsung number differs per window, and that is fine** (owner asked). It is a sum of on/off flags, so the code never compares the whole number; it tests only the `FLAG_SECURE` bit (0x2000), a public Android constant that apps are compiled against. The same logic, copied to Python, read that bit correctly in 100,000 random numbers. What would still break it: a vendor printing the flags in some third format, for example decimal; the check then answers "not protected" and the normal screenshot is skipped.
- Android 17 emulator with helper v18: 1 gave 1, 0 more in 36 s, 3 opens gave 0, 2 fast gave 2.
- **More lab phones, ordinary screens only:** Galaxy S23 (Android 15, One UI 7.0) and S24 (Android 14, One UI 6.1) also print hex window flags and log `Processing screenshot data` once per screenshot. So the bug affects Samsung in general. Android 16 / One UI 8 was not checked.
- **New false trigger found and fixed:** the S24 logs `ColorFade: ColorFade start screenshot.` (uid 1000) when the screen turns off, which matched `start screenshot`. The pattern is now `start screenshot: #`, which still matches the OPPO lines. Built after the emulator test, so that change itself is only checked against recorded lines.
- **Ways of taking a screenshot:** only the software screenshot key was tested on Samsung. Injected power + volume down is refused there (`Screenshot by the key combination is not triggered, time=0`). Palm swipe and the quick panel button were not tested.
- **Lab limits:** the adb connection dropped on a command containing `wm dismiss-keyguard`, probably blocked; do not use it. Each phone costs at least 1 credit. `0 Lead/tools/phone-tests/lab.sh <name>` runs the ordinary-screen check. In Brave, `window.open` without its size argument opens the phone as a tab in the Claude group.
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
- After publishing: the downloaded APK matched the tested file (SHA-256 starts `3ba664f0`). `Website brief.md` updated; `0 Lead/archive/old-test-scripts/test.sh` and `oppo.sh` now point at the 0.1.2 APK, so change the name there for the next version.
- The 11 unpushed commits were combined into one before pushing. The originals are in the local branch `local-backup-0.1.2`; **never push it**, it holds private details. Delete it when the owner agrees.
- The Hulu-type message has still not been seen on a phone, and other brands may stay silent on refused screenshots.

### 2026-12-23 (website page live)
- https://sazen.net/labs/secure-snap/ is published from `E:/Secure Snap/0 Lead/notes/Website brief.md`, updated to 0.1.2, with 8 of the 13 screenshots and the launcher icon converted from the app's vector files.
- Differs from the brief on the owner's order: the headline is "Keep a copy of your own protected screens", there is a "Use it responsibly" section, and the tested-phones answer says Samsung, Pixel and Xiaomi have not been tested yet. Added: apps that need Developer options off cannot be captured without root (this also stops Shizuku), and protected video cannot be captured.
- The brief still has the old headline and a blank address. When a version is released, update the version and size line near the end of the page.

### 2026-12-23 (Poco X6 Neo report, open)
- Report relayed by the owner: Poco X6 Neo, HyperOS 3, Android 15, "could not make it work". No symptom, app version or log yet; phone not connected. No code change.
- Android 15 capture works on an emulator, so ask which step fails. HyperOS 3 log lines have never been recorded. The `GlobalScreenshot: takeScreenshot` line in `_working/repro-2013.log` is our own test text, so do not treat the Xiaomi trigger as verified from that file.
- Second look the same day, code reading only, still no code change. Two suspects if **Capture in 5 seconds** works but normal screenshots do not: (1) `watchLogcat` drops every line containing `.screenshot`, which would include any line naming `com.miui.screenshot`; (2) `isTrustedLogUid()` cannot see system apps without a launcher icon (same cause as the `com.oplus.screenshot` bug), so a trigger logged only by such an app is ignored. Neither is confirmed on HyperOS. The key-combo trigger avoids both.
- If the 5-second capture fails too, suspect Shizuku setup first: its guide says MIUI needs "USB debugging (Security settings)". A reply was drafted for the owner to send, asking for the 5-second result, the button result and the app version.
- The user says they did every setup step. Next message asks for the A/B results plus three read-only adb outputs: phone/HyperOS version, window flags with a protected screen open (`dumpsys window`), and the screenshot and SecureSnap log lines (`logcat -d -v uid`). The commands ran correctly on the OPPO from PowerShell. In the reply check: `fl=` format and whether it has SECURE, the uid and text of the screenshot lines, and `Trigger received` / `Top window is not secure` / `snap failed`. If the user has no computer, an in-app report would be needed; not built, not approved.
- Owner connected their POCO X3 Pro (`69ef2e21`, Android 13, MIUI 14, Shizuku installed but stopped, Secure Snap not installed). It cannot capture protected screens (Android 13), but can show Xiaomi log lines. Found so far: `com.miui.screenshot` is a system app, uid 10214, with **no launcher icon**, so `isTrustedLogUid()` should not see it; a trigger logged only by that uid would be ignored. Recording a real screenshot is still to do (phone was locked).
- **Recorded on the POCO X3 Pro (MIUI 14, Android 13)**, software screenshot key, one protected demo screen and one home screen: `E:/Secure Snap/0 Lead/archive/phone-logs/rec-poco-x3pro-miui14.log`. **Corrects the suspects above:** the real line is `GlobalScreenshot: takeScreenshot: isNeedAnim=true ...` from uid 10214, so the Xiaomi trigger is now verified from a real line. It matches the pattern and survives the helper skip list (the `.screenshot` filter does not drop it). It is written on protected screens too, where MIUI then fails with `mScreenBitmap == null`. `com.miui.screenshot` is in the `forceQueryable` list of `dumpsys package queries`, so our uid check should accept it despite no launcher icon. Window flags are printed as names, with SECURE.
- So nothing in detection explains the X6 Neo report, unless HyperOS 3 differs. Secure Snap itself was not run on the POCO; this is the recording checked against the code. Still needed: the A/B results and the three adb outputs. Test app and test screenshot removed from the phone.
- **Online Xiaomi phones (web research only, nothing tried):** Google's Android Device Streaming in Android Studio has a Xiaomi partner lab, uses adb over SSL, gives 30 free minutes per project per month, and wipes the phone after use. Its public pages name no Xiaomi models; the list shows only after signing in. pCloudy advertises Xiaomi phones on HyperOS 3, but adb from our own PC is not stated. No service found lists the Poco X6 Neo, or any phone with HyperOS 3 on Android 15. Labs may block protected screens, as Samsung's did.
- Android Studio 2026.2.3 Patch 1 (ZIP version, checksum and Google signature checked) is unpacked at `E:/Android Studio/android-studio`; start `bin/studio64.exe`. It was fetched only to reach Google's Xiaomi device lab. The SDK stays in `E:/Studio`. Waiting for the owner to sign in; choose the phone before starting it, since only 30 minutes a month are free. Record version, window flags and screenshot log lines first, then try Shizuku and a capture. No payment card without asking.
- `0 Lead/tools/phone-tests/mi.sh <serial> <name> setup|record|test` is ready for the lab phone (syntax checked only, never run).

### 2026-12-23 (Xiaomi 14, Android 15: capture failure reproduced, handover)
- Phone: Xiaomi 14 (`23127PN0CG`), Android 15, HyperOS `OS2.0.109.4.VNCEUXM`, from Google's lab through Android Studio. **It is HyperOS 2, not the HyperOS 3 of the report.** Secure Snap 0.1.2, Shizuku 13.6 and the demo app were installed with `0 Lead/tools/phone-tests/mi.sh`.
- **Detection works.** `GlobalScreenshot: takeScreenshot: isNeedAnim=true` comes from uid 10213, passes the uid check, and gives `Trigger received (log uid=10213)`. The secure window check passed too, since the capture started. So trigger patterns are not the problem.
- **The capture fails, both ways**: the direct capture (tile, no screenshot involved) and the one started by the screenshot. Times are the phone's clock:
  - 00:51:21.970 `capture args via android.window.ScreenCapture$CaptureArgs$Builder`, then nothing until 00:51:29.972 `WMS capture failed: The system returned no screenshot`. The second run took the same 8.0 s (00:51:30.652 to 00:51:38.654).
  - Right after, the fallback fails at once: `direct capture failed: IllegalArgumentException: ScreenCapture.captureDisplay argument 1 has type DisplayCaptureArgs, got ...CaptureArgs`. So **the fallback cannot work with these arguments**: it is handed the wrong type. This is a separate bug from the 8-second wait.
  - The user then sees "The system returned no screenshot (the screen may be off or locked)", which is misleading here.
- The phone's own screenshot of the protected demo screen also failed, about 4 s after it started, before Secure Snap was involved (`mScreenBitmap == null`, 00:49:46 to 00:49:50).
- The owner reports that the phone freezes for those 8 seconds. The cause is **not known**; do not treat any explanation as established. Not checked: whether an ordinary, unprotected screen captures on this phone, whether HyperOS 3 behaves the same, and the physical buttons (only the software screenshot key was used).
- The failed first capture ended 0.3 s before the second trigger, and the phone's own failure line caused a second `Trigger received` while a capture was running (ignored by the `capturing` flag).
- Logs, all in `E:/Secure Snap/0 Lead/archive/phone-logs/`: `rec-xiaomi14-a15-record.log` (phone alone), `rec-xiaomi14-a15-test.log` (stops before the second failure), `rec-xiaomi14-a15-live.log` (same run, longer, has both failures). Not in the git repo.
- **Lab:** at 13:57 PC time the phone was still connected as `localhost:64544`. Free time is 30 minutes a month and it was in use from about 13:49, so **stop it in Device Manager when finished**. The port changes each session, and Google wipes the phone afterwards. Other choices: MIX Flip (Android 15) and Redmi Note 13 Pro 5G (Android 14), both need the Xiaomi lab turned on.
- **Poco X6 Neo user:** the owner has a message asking for test A (Capture in 5 seconds), test B (buttons) and the adb details. No answer yet. If they see the same error after about 8 seconds in test A, it is the same failure.

### 2026-12-23 (Xiaomi cause found, helper v20, not published)
- The owner did not share findings; asked to fix and diagnose quickly while the lab phone was still connected.
- **Cause, from the earlier live log and confirmed again:** at the moment of our capture, system_server on HyperOS 2.0 (Xiaomi 14, Android 15) logs `WindowManagerService: Secure window Can't CaptureDisplay return ! Window{... securetarget/.Demo}` and returns without calling the listener. `SynchronousScreenCaptureListener.getBuffer()` then waits its built-in 8 s and returns null. So the 8 s was us waiting, not system_server being stuck. Whether the whole phone froze was not checked.
- **Other paths tried on the same phone with a probe dex (app_process as shell), protected demo open:** `screencap` gives a fully black image (home screen works); `IWindowManager.snapshotTaskForRecents`, `IActivityTaskManager.takeTaskSnapshot` and `screenshotTask` (both flags) return `mIsRealSnapshot=false` blank images; Xiaomi's `IWindowManager.captureSpecialLayers(pkg)` is black too. Not tried: `mirrorDisplay`. Conclusion: with shell rights we found no way to capture protected windows on HyperOS 2 / Android 15. HyperOS 3 not tested.
- **Helper v20 (`CaptureService.kt`):** on Android 14-16 the WMS capture now waits at most 3 s on a side thread, then fails with "This phone's system refused to capture the protected screen. Some phone makers (for example Xiaomi with HyperOS) block this...". The direct `ScreenCapture.captureDisplay` fallback is no longer used after such a refusal (from shell it only returns black), only when WMS has no `captureDisplay`; it now builds the `DisplayCaptureArgs` it needs (the earlier type bug).
- Tested: release build installed on the Xiaomi lab phone; the WMS refusal line appeared, but the lab session ended (free minutes) before the result could be read, so **the 3 s message is not seen on a real phone**. On the OPPO (Android 17, a different code path) "Capture in 5 seconds" over the demo wallet screen saved a correct picture with helper v20. Shizuku's server had stopped on the OPPO and was restarted over adb with `libshizuku.so`. The demo app (`demo-secure.apk`) is now installed on the OPPO and one test capture (`Secure_20261223_140732_156.png`) is in its gallery.
- Not tested: Android 14/15 emulator with v20. versionCode not raised (still 7, per the owner's rule). Nothing committed.

### 2026-12-23 (mirrorDisplay ruled out, Android 15 emulator)
- Probe `E:/Secure Snap/0 Lead/archive/old-test-scripts/MirrorProbe.java` (class `M`; compile with javac `--release 8` against `platforms/android-36/android.jar`, d8, push, run `CLASSPATH=/data/local/tmp/m.dex app_process / M <tag> <w> <h>` as shell). Recreated the `s35` emulator profile with `mkavd.py` (only s35 and s37 exist now).
- **Route A:** `IWindowManager.mirrorDisplay(0, sc)` succeeds, but `ScreenCapture.captureLayers` on the mirror (secure layers requested) returns null on both home and protected screens; SurfaceFlinger logs `Attempting to capture secure layers without CAPTURE_BLACKOUT_CONTENT`. Same uid rule as `screencap`.
- **Route B:** hidden `DisplayManager.createVirtualDisplay(name, w, h, 0, surface)` (the scrcpy mirror) into an ImageReader: home screen captured (luma 78), protected demo screen fully black (luma 0). The virtual display is not secure, and shell cannot create a secure one.
- Both fail on **stock** Android 15, so they cannot work on HyperOS either; no lab session needed for this. Conclusion stands: with Shizuku/shell rights, `WMS.captureDisplay` is the only route on Android 14-16, and Xiaomi blocks it.
- **Helper v20 on Android 15 (emulator `s35`, stock Google APIs image):** debug build, `_working/compat/run-device.ps1 -Serial emulator-5560 -Label a15-v20`: protected target saved, not black, luma 86.7, 98.1% green, 720x1280. So the 3 s limit and the fallback change do not break normal capture on Android 15. Android 14 not tested (no s34 profile). The 3 s refusal message is still not seen on a real Xiaomi.
- **Helper v20 on Android 14 (emulator `s34`, recreated with `mkavd.py`):** the first `run-device.ps1` run saved nothing because the freshly booted emulator was too slow (no capture attempt was logged); the rerun with `-SkipInstall` saved the protected target: luma 85, 91% green, 720x1280. The WMS capture answered about 0.3 s after the request (`capture args` 14:29:29.451, pipe 14:29:29.734), well inside the 3 s limit. Both emulators were stopped afterwards; profiles s34, s35 and s37 remain in `E:/AndroidAvd-snaptest`.

### 2026-12-23 (second lab attempt, blocked)
- Account and lab setup notes are kept outside this public file, in `E:/Secure Snap/0 Lead/notes/private-notes.md`.
- Also connected at the time: the OPPO and an emulator `emulator-5580` (`vocab-ocr-34`, not ours; left alone).

### 2026-12-23 (helper v20 confirmed on a real Xiaomi 14)
- Used a Xiaomi 14 from Google's device lab (HyperOS `OS2.0.109.4.VNCEUXM`, Android 15).
- `mi.sh ... setup` installed Shizuku, the demo and the **v0.1.2 release build with helper v20** (built 14:03, after the 14:01 v20 change). Shizuku started and showed Connected in the app.
- `mi.sh ... test` captured nothing: the watcher stayed off and `cmd statusbar click-tile` did not reach our tiles on HyperOS (tiles were added, never clicked). So the test used **Capture in 5 seconds** instead, tapped with `input tap`, then the demo wallet screen opened.
- **Protected screen:** `capture args` 02:56:58.457 (phone clock), WMS logs `Secure window Can't CaptureDisplay`, then `no capture answer within 3000 ms, system refused` at 02:57:01.462: **exactly 3.0 s instead of 8 s**. The app's home shows "Last capture failed / Screenshot failed: This phone's system refused to capture the protected screen. Some phone makers (for example Xiaomi with HyperOS) block this, and Secure Snap cannot get around it." with How to fix / Dismiss. Picture: `pictures/tests/xiaomi14-v20-message.png`.
- **Control, home screen:** same button, then HOME: pipe after 0.17 s, saved `Secure_20261223_025810_967.png` (3.5 MB). So ordinary screens capture fine on this phone.
- Not tested: the screenshot buttons as trigger with v20 (watcher off), whether the phone freezes, HyperOS 3.
- Logs in `0 Lead/archive/phone-logs/`: `rec-xiaomi14-v20-test.log` (failed tile run), `rec-xiaomi14-v20-capture5s.log` (protected), `rec-xiaomi14-v20-home.log` (control). Phone stopped in Device Manager at about 15:58 and "Return and erase device" clicked; adb no longer lists it.

### 2026-12-24 (first public feedback: Samsung works, Motorola black picture open)
- Samsung confirmed working by a user. Reddit post published. Owner agreed to a licence.
- Report: Moto G56 5G, Android 16. Most apps work, one health insurance app gives "no error, only black screen". Code read only; nothing changed, nothing reproduced.
- The general capture path works on that phone (other protected apps are fine), so the cause is specific to that app. Possible causes, none confirmed:
  1. **The black file is the phone's own (`Screenshot_...`) and we skipped it.** `isTopWindowSecure()` takes the package from the focused window's title. A window with another title (for example `PopupWindow:<id>`) matches no package, so the screen counts as not secure. The same happens if only a `SurfaceView` is secure (`setSecure`) and the window has no FLAG_SECURE. No message is shown unless the phone logs a refusal.
  2. **The black file is ours (`Secure_...`) and the app blanked itself.** Some apps cover their content when they lose focus. We capture at least 0.3 s after the trigger, when the screenshot preview may already have focus.
- To ask: does the black file's name start with `Secure_` or `Screenshot_`, and is it still black with **Capture in 5 seconds** (no screenshot preview, no secure check)? Clear picture there = detection or timing, fixable. Still black = the app or system hides the content, probably not fixable.
- Candidate fix for the title gap in cause 1: find the focused window's block by its window id and use that block's `package=`.

### 2026-12-24 (0.1.3: diagnostic report, email, GPL-3.0; not published)
- `Diagnostics.kt`: event log in app-private `files/diagnostics.log` (trigger source and tag, screen check, capture path/time/size/black %, refusals, errors) and the report text. `ReportDialog.kt`: what went wrong, optional note, exact preview, then Email (`mailto:`), Share or Copy. Opened from Settings > Feedback and from the "Last capture failed" card.
- Privacy rules, keep them: nothing is sent by the app; no pictures, window titles or log messages of other apps; app names are always written `app=<package>` and shown as app1, app2 unless the user turns names on.
- New helper calls (AIDL 6-8): `inspectScreen` (now also behind `isTopWindowSecure`, same decision as before), `lastCaptureInfo`, `deviceDetails` (build, ROM version, counts of screenshot log tags and refusal lines).
- **Reading a black-picture report:** `capture done ... black=100%` = our own picture is black. `screen secure=false focus=other-title ownerSecure=true` = the popup/title gap, we skipped a protected screen; fix by using the owner package for the decision. `secure=false focus=app` = the window has no FLAG_SECURE (secure SurfaceView or the app draws black itself). No trigger line = the screenshot was not noticed. The title gap itself is not fixed yet.
- logcat on Android 13 and 15 aborts on a `(?i)` pattern; spell out the cases.
- **Address:** `securesnap@sazen.net` (`feedback_email` in `strings.xml`), following `nooff@sazen.net`. Cloudflare Email Routing rule created with `wrangler email routing rules create` from `E:/Sazen/site`, same destination inbox as the other three addresses. No test email has been sent through it yet.
- **Tested, release build 0.1.3:** POCO X3 Pro (Android 13): trigger, screen check and the refusal are all in the report ("FB is protected" counted); Email opens Gmail with recipient, subject and body filled (draft discarded, not sent). Android 15 emulator: protected +1, home screen +0, delayed +1.
- Some system tags contain an app's package name (MIUI `SmartPower.com.example.bank/10214`); they are written as `(names-an-app)`.
- Not tested: the OPPO, a phone without an email app, Share and Copy, Include app names, Clear log. The emulator first held a debug-signed 0.1.2; `install -r` fails on it, so check the installed version before trusting a result.
- Logging became opt-in the same day, see the next entry.

### 2026-12-24 (0.1.3: opt-in logging, button trigger fixed, watcher resumes on open; not published)
- **Owner decision: logging is off by default, no video.** Off means nothing is written. Start logging clears the old log; Stop and delete log removes it (checked on the emulator: the file is gone and later screenshots write nothing). `ReportDialog.kt` is now `ReportScreen.kt`, a normal page: as a Dialog its bottom buttons were cut off on Android 15.
- The page shows steps under the chosen problem and has its own Capture in 5 seconds button. The chosen problem is kept while logging.
- The report now covers the manual questions and adb commands we used to send: Shizuku app version, build number, notification state, visible windows with type and secure flag, button presses, results of both tests, full error text, `secureContent` (Android says the picture held protected content, also for a secure view in a normal window), and the phone's own screenshot log since logging started. That log is masked: only words in `SAFE_WORDS` survive, the rest is `_`. Never add a word that could name an app or person.
- **Bug fixed: the power + volume-down trigger never worked on any phone.** `getevent -l` pads lines with spaces and the code tested `endsWith(" DOWN")`. It is now a fallback that fires only if no log line came within 1 s, with a 200 ms window (Android uses 150 ms) so "volume down, then screen off" saves nothing.
- **Bug fixed:** after the app was force-stopped, opening it showed the switch on while nothing was watching. `MainActivity.onResume` now resumes the watcher if the user left it on.
- Tested on the Android 15 emulator with real button events (`sendevent` as root): 1 press +1, 2 presses +2, volume then power 0.5 s later 0, home screen 0. The fallback fired 1.0 s after a press the phone itself ignored, but the assistant had opened by then, so a fallback picture being saved is **not** proven yet. POCO (Android 13): refusal recorded for both tests, Share sheet opens, Email has the recipient and subject, app names toggle, Back returns to Settings.
- Correction: earlier emulator captures on this day were of Secure Snap's own protected window, because an old test target without the `Demo` activity was installed. The tests above used the real demo app.
- Not tested: the OPPO, a real Samsung or Motorola, Copy, a phone without an email app, an email arriving at securesnap@sazen.net, Android 17 (`secureContent` stays "unknown" there).

### 2026-12-24 (0.1.3 tested on the OPPO, Stop logging separated from Delete log)
- **OPPO, Android 17, over wireless debugging, updated from 0.1.2:** one screenshot +1, 3 opens 0, 3 fast shots +3, timed capture +1, home screen 0, resumes after force-stop. A real power + volume-down press by the owner was recorded and saved once, so `getevent` works there. (`sendevent` is refused on real phones, so buttons need a person.)
- **A streaming player:** window not secure, and the phone refused its own screenshot (`phone refused its own screenshot`). This is protected video and stays unsupported.
- The owner found no clear way to stop logging. Now **Stop logging** (also in Settings > Feedback) ends recording but keeps the log for sending; **Delete log** removes it; **Start again** replaces it. Checked on the OPPO: a capture after stopping is not in the log.
- ColorOS keeps only 256 KB of log, so the phone's screenshot lines were gone when the report was opened. `Diagnostics.keepPhoneLog` now saves them 3 s after each screenshot (`files/diagnostics-phone.log`).
- Left on the OPPO: Shizuku running, watching on (it was off before), no log (deleted in the last test). Test pictures removed, except the one the owner took.
- The log buttons now sit side by side (`FlowRow`, wraps on narrow screens), and the "Logging is off" text says that Capture in 5 seconds appears once logging is on.
- Build of 01:11, OPPO and Android 15 emulator: Start again, Stop logging and Delete log all work. On the emulator both log files are gone after Delete, and a later screenshot creates none; on the OPPO the report then says "No log recorded". The "video is protected" message was seen in a streaming player. The POCO still has a build from before helper v24.

### 2026-12-24 (v0.1.3 published)
- Final build (helper v25): system tags with any dotted name, also two-part ones such as `com.example`, are now hidden in the report. Tested on the POCO (both tests refused and recorded, Copy, rotation, no crash) and on the Android 15 emulator (real button press +1, timed capture +1, home screen 0, no crash). The OPPO passed on the build just before this tag change.
- APK SHA-256 starts `ae194296`. Installs over 0.1.2 (checked on the OPPO) and keeps captures and settings.
- Still open: an email arriving at securesnap@sazen.net, the button fallback saving a picture on a phone with an unknown log, and the Motorola report.

### 2026-12-24 (can we record video? frame-rate probe, OPPO still to measure)
- Owner asked whether the capture logic works for video. Idea: repeat the window-manager capture and feed the frames to an encoder. No app code changed. DRM video stays out of scope.
- Probe: `E:/Secure Snap/0 Lead/tools/phone-tests/FpsProbe.java`, run with `bash fps.sh <serial> [seconds]` (about 1 minute at the default 10 s). It opens the demo wallet screen, runs as shell without Shizuku, times captures alone and then capture + H.264 MP4, each with 1 and 3 requests open at a time. Results and MP4s go to `videos/tests` (videos) and `0 Lead/archive/test-results` (results).
- **Android 17 emulator (software graphics, 720x1280, 5 s runs):** captures alone 38 fps (1 at a time) and 75 fps (3 at a time); recorded to MP4 6.7 fps both ways. The MP4 shows the protected demo screen, not black. So the route works, but **these speeds say nothing about a real phone**: drawing and encoding run on the PC processor there.
- **Left:** run `fps.sh` on the OPPO (it was not connected). About 15 fps or more in the MP4 test: a recorder is worth proposing. Around 5: a burst of screenshots at most. The Android 14-16 branch of the probe has not been run. Sound not looked at.

### 2026-12-24 (frame-rate probe on the OPPO: overloaded the phone, MP4 rate still unknown)
- **The unlimited-speed probe harmed the running phone.** Within seconds of the start Android began killing background apps for lack of memory; later the system logged a watchdog warning ("blocked for 15 s"), front apps died and the home screen restarted. No reboot. It settled by itself; some background apps were not running again 4 minutes later. **Never run captures at unlimited speed, or several at a time, on a phone.**
- Numbers, full size 1256x2760: captures alone, one at a time, 387 in 10.2 s = **38 fps** (median 18 ms, already under memory pressure). Everything after that is **not valid**: 3 at a time 8.5 fps, MP4 at 1072x2352 4.2 and 0.5 fps, last picture 99% black. Do not quote 4.2 fps as the recorder speed.
- Likely cause, **not proven**: each picture is about 14 MB and system_server keeps its copy until its own garbage collection, so 38 a second is about 500 MB/s. The emulator could not confirm it (no root, and free memory stayed flat at 100 captures a second, 720x1280).
- `FpsProbe` now does one capture at a time, 10 fps by default, and stops itself if a frame takes over 0.7 s or free memory falls by a quarter. `fps.sh <serial> [seconds] [fps] [capture|record]`, defaults 5 s, 10 fps, record. Paced capture checked on the emulator (50 frames in 5.0 s); the safety stop has not been seen firing, and paced record has not been run.
- **Left, needs the owner's OK first:** a paced 5 s run at 10 fps on the OPPO, watching memory, then 15. If memory still climbs at 10-15 fps, a recorder is not safe to ship.

### 2026-12-24 (gentle probe on the OPPO: recording works, memory rules out a continuous recorder)
- Owner approved one run: 5 s at 10 fps, full screen, saved as MP4. **50 frames in 5.0 s = 10.0 fps**, 95% within 118 ms, worst 187 ms, 1072x2352, 397 KB, the protected demo screen is clear. No apps killed, no low-memory events.
- **Cause of the overload confirmed on the phone (it was only suspected in the entry above).** Free memory fell in a straight line, 5385 to 4645 MB, about 15 MB per picture (one full-size buffer), and stayed down after the probe had exited. It returned at 15:58:47 (4520 to 5329 MB), right after system_server's garbage collection at 15:58:45, 105 s after the recording ended. So system_server holds every picture until its own collection; closing our copy does not help.
- system_server collected about every 2 minutes here. At 10 fps that would be about 17 GB between collections, on a phone with 11 GB. We know no way for the shell user to force that collection; not researched further.
- **Conclusion:** no continuous recorder on this route. A short burst fits: 50 pictures cost about 750 MB. Any burst needs a hard frame limit, a memory check and a wait between bursts. 15 fps was not run, since memory is the limit and not speed.
- Only Android 17 on the OPPO was measured. Android 14-16 uses another call and may behave differently.
- `0 Lead/tools/phone-tests/gentle.sh` is the on-phone wrapper with an independent memory stop. Neither safety stop has fired yet.

### 2026-12-24 (memory trick works: window reports make Android free the pictures)
- **Corrects the "no continuous recorder" conclusion above.** Owner asked whether a second process could free the memory. It cannot free system_server's copies, but it can make system_server collect sooner: `dumpsys window windows` creates garbage inside system_server, which collects after about 90 MB of it.
- Step 1, no recording: with these reports back to back, a collection every 2-5 s instead of about every 2 minutes.
- Step 2, same recording as before (5 s, 10 fps, full screen, MP4) plus reports: 50 frames at 10.0 fps, 95% within 119 ms. Memory went 5257 MB, lowest 4806, back to 5146 by the end, and 5326 MB 7 s later. Without reports it had fallen 740 MB and stayed down for 105 s. No apps killed, 29.4 C at the end.
- Mistake in step 1: the phone's shell has 32-bit numbers, so a millisecond timer never ended and reports ran for about 80 s until stopped. No harm seen. Use whole seconds in on-phone scripts.
- `gentle.sh` now runs the reports too. **Not tested:** 15 fps, longer than 5 s, heat and battery, moving content, other phones, Android 14-16, and whether a gentler report rate is enough. Collection timing is Android's choice, so a recorder still needs a memory check that stops it.

### 2026-12-24 (15 fps for 5 s and 30 s on the OPPO: both safe)
- Owner approved both. Window reports ran alongside, as in the entry above. Script: `0 Lead/tools/phone-tests/gated.sh <serial> <fps> <seconds> <move 0|1>`; it exits 1 if a safety stop fires, apps are killed or memory does not recover. Move switches between the demo pages every 2 s.
- **5 s:** 75 frames, 14.9 fps, worst gap 123 ms. Memory 4588 MB, lowest 3946, end 4603.
- **30 s, pages changing:** 450 frames, 15.0 fps, 95% within 78 ms, worst 127 ms, 1072x2352, 9.7 MB file, no black parts. Memory 4630 MB, lowest 3812, end 4498. Lowest per 10 s: 3895, 3905, 3882, then 3812 just after 30 s, so no clear build-up. 14 collections, no kills or warnings, battery 29.4 C.
- The stop limit was 3472 MB, so the lowest point was only about 340 MB above it. On a phone with less free memory the same recording could stop early.
- **Not tested:** 2 minutes, real scrolling by hand (the pages mostly stood still between changes), battery use, other phones, Android 14-16, sound, running inside the Shizuku helper instead of `app_process`. Nothing is built in the app.

### 2026-12-24 (video recording: method, for repeating the tests or building it)
- **Capture:** `IWindowManager.screenCapture(ScreenCaptureParams, IScreenCaptureCallback)` as shell, the same call and parameters as `CaptureService.captureWithCallback` on Android 17. One request at a time, never several open.
- **Encode:** the returned `HardwareBuffer` is wrapped as a hardware `Bitmap`, drawn with `Surface.lockHardwareCanvas()` onto the input surface of a `MediaCodec` H.264 encoder (8 Mbit/s, key frame every second, width 1072, sizes rounded down to a multiple of 16) and written with `MediaMuxer`. No PNG and no copy into normal memory. Buffer and bitmap are closed after every frame.
- **Pacing:** each frame has a fixed due time from the start; the loop sleeps until then.
- **Freeing memory:** `dumpsys window windows` to /dev/null, back to back, in a second process for the whole recording and a few seconds after it. It makes system_server collect garbage every 2-5 s, which is what releases its copies (about 15 MB each).
- **Safety stops:** in the probe, a frame over 0.7 s or available memory below 3/4 of the start; outside it, the same memory limit checked every 0.5 s plus a time limit.
- **Pass rule (`gated.sh`):** no safety stop, no app killed, no low-memory or not-responding event during the run, memory back to at least 90% of the start.
- **Files in `E:/Secure Snap/0 Lead/tools/phone-tests`:** `FpsProbe.java` (capture and encode), `fps.sh` (build; without a serial it only builds), `gentle.sh` (runs on the phone), `gated.sh` (runs on the PC). Raw output: `0 Lead/archive/test-results/result-oppo-<fps>-fps-<seconds>-s.txt`, videos `videos/tests/oppo-<fps>-<seconds>.mp4`.
- For runs near 2 minutes, send `input keyevent KEYCODE_WAKEUP` every 30 s: the OPPO's screen switches off after 2 minutes.

### 2026-12-24 (15 fps for 2 minutes on the OPPO: complete video, one warning)
- Owner approved. **1800 frames in 120.0 s = 15.0 fps**, 95% within 79 ms, worst 131 ms, 1072x2352, 39 MB, no black parts, pages changing every 2 s.
- Memory: 4563 MB at the start, lowest 3608 (stop limit 3422, so 186 MB to spare), end 4368. Lowest per 20 s: 3732, 3802, 3809, 3751, 3800, 3670, 3608. Steady for 100 s, lower in the last 20 s; whether that would continue is unknown. Battery 30.0 C before and after.
- **`gated.sh` marked it as failed:** 17 processes ended at 17:03:27-31, 14 of them idle cached apps closed by ColorOS (`Cached(nirvana)`) and 3 leftover helper processes. No low-memory kill, no low-memory or not-responding event. The same housekeeping happened at 16:18 (3) and 16:27 (4) with no test running, so it is partly normal, but the recording may have caused more of it.
- The "clean-ups" count from `gated.sh` is wrong for long runs: the phone keeps only a short log, so old lines are gone by the end.

### 2026-12-24 (20 fps on the OPPO: speed is fine, memory is not)
- Owner asked for 20 fps too. Run in stages: 5 s, 30 s, 2 minutes, each only if the one before was safe.
- **5 s: passed.** 100 frames, 19.9 fps, 95% within 60 ms, worst 82 ms. Memory 4376 MB, lowest 3629, end 4431.
- **30 s with changing pages: stopped by the safety stops at frame 250, about 12.5 s.** Memory fell to 3047 MB; the limit was 3314. No apps killed, no warnings, and memory was back to 4353 MB at the end of the run. **2 minutes was not run.**
- One 30 s attempt only. Why memory fell further this time is not established; the likely reason is a gap between collections, since each second at 20 fps adds about 300 MB.
- **First time both stops were seen working** (the probe's own and the one outside it).
- **For the app:** the stopped recording's MP4 cannot be opened (`moov atom not found`), because the probe quits without finishing the file. A real recorder must finish the file on every stop, or the user loses the recording. It should also slow down or pause captures when memory falls, instead of only stopping.
- **Choice so far: 15 fps.** 10 fps leaves more room for phones with less memory, but was only run for 5 s.

### 2026-12-24 (20 fps for 2 minutes without memory stops: passed; why the results varied)
- **Corrects "20 fps is not safe" in the entry above.** Owner asked to run it without stopping. Memory and slow-frame stops off (`gated.sh ... 1 nostop`), only a time limit left.
- **Result: 2400 frames in 120.0 s = 20.0 fps**, 95% within 61 ms, worst 87 ms, every 10 s about 200 frames, no missing or slow frames, 47 MB file, no black parts. No app killed, no warnings, no restart. Battery 30.5 C before and after.
- Memory: 4078 MB at the start, lowest 2927 (at 9 s), end 4082. Lowest per 10 s: 2927, 3082, 3043, 2959, 2952, 3284, 3232, 3218, 3285, 3119, 3143, 3245. No build-up.
- **Why it varies:** memory is a saw-tooth. At 20 fps each second adds about 300 MB; one system_server collection gives it all back. Collections came 1.9-3.5 s apart (one logged gap of 6.6 s, but memory also jumped back in the middle of it, so a log line was probably missed). 38 of 39 rebounds of 300 MB or more had a collection within 1.5 s. The depth of a dip is the time since the last collection times the frame rate, plus whatever other apps do.
- **The earlier 20 fps stop was too strict:** it fired at the bottom of one dip and memory was back about 1 s later. The same limit (3/4 of the start) would have stopped this successful run too: 8 of 208 samples were below it.
- **For the app:** use a fixed reserve of free memory instead of a share of the start value, and react only if memory stays low after the next collection. The right reserve is not measured.
- One run, on one phone with 11 GB, starting with 4 GB available and mostly still pages. Phones with less memory are the open risk.

### 2026-12-24 (30 fps on the OPPO: 10 s and 2 minutes passed)
- Owner asked for 30 fps. Same method, memory and slow-frame stops off (`gated.sh ... 1 nostop`), pages changing every 2 s.
- **10 s:** 300 frames, 30.0 fps, worst gap 60 ms. Memory 4101 MB, lowest 2980, end 4177.
- **2 minutes: 3600 frames in 120.0 s = 30.0 fps**, 95% within 42 ms, worst 61 ms, 300 frames in every 10 s, 1072x2352, 66 MB file, no black parts. No app killed, no warnings, no restart. Battery 31.0 C before, 31.1 C after.
- Memory: 4130 MB at the start, lowest 2800, end 4100. Lowest per 10 s stayed between 2800 and 3041 while recording, no build-up. Collections mostly 2.3-3.0 s apart, two logged gaps of about 5 s.
- The lowest point is only about 130 MB below the 20 fps run although 30 fps adds 1.5 times as much per second; collections also came a little sooner (about 2.7 s against 3.1 s).
- **Ceiling:** captures alone reached 38 fps on this phone, so 30 is the highest sensible setting; 60 is not possible with this method.
- One 2-minute run. Same open risks as before: phones with less memory, continuous scrolling, sound, Android 14-16, running inside the Shizuku helper, battery use while unplugged (the phone was on USB).

### 2026-12-24 (recorder plan: proposed, NOT approved; nothing built)
- **Helper:** a second Shizuku user service `RecorderService` (own AIDL, process suffix `recorder`, own version number), so a recorder crash or memory problem does not stop the watcher. The app opens the output file and passes a read-write file descriptor; the helper captures, encodes and finishes the MP4. `destroy()` must finish the file too.
- **Only FLAG_SECURE content, never DRM video:** ask for secure layers but not for protected content, and check on a phone what a DRM window then gives.
- **App:** foreground service `RecordService` with a Stop notification; Home button and a Quick Settings tile, 3 s countdown. No sound, no floating button in the first version. Independent of the watcher switch.
- **Settings:** 15, 20 (default) or 30 fps. Limit 2 minutes.
- **Stops, always with a finished file:** user, 2 minutes, screen off, storage low, memory low, Shizuku gone (best effort), repeated capture failures.
- **Memory:** fixed reserve, checked before start and while recording; act only if still low after the next system collection: first drop to 15, then 10 fps, then stop. The reserve value must be measured. Window reports run only while recording and a few seconds after.
- **Storage and list:** same Gallery / Secure Snap only choice; `CaptureStore`, thumbnails, viewer, share and delete are PNG-only today and need video support. Private videos play inside the app.
- **Order:** (1) helper plus a hidden test start, on the OPPO; (2) service, notification, tile, Home button, stops; (3) list, playback, settings; (4) tests on the OPPO and Android 14, 15, 16 emulators. Hidden on Android 12-13; other versions only after a passed test.

### 2026-12-24 (0.2.0: recorder and update check built, testing half done, HANDOVER)
- **Owner approved the recorder plan** ("start and keep going till complete", Sonnet 5.6 subagents) and asked for an in-app update check with update notes. No approval yet to commit, push or publish.
- **Built:** `RecorderService.kt` + `IRecorderService.aidl` (Shizuku helper, process suffix `recorder`), `RecordService.kt` (foreground service, notifications 5 and 6), `Recorder.kt` (state, fps), `RecordTileService.kt`, `RecordActivity.kt`, `UpdateChecker.kt`, `UpdateScreen.kt`, `strings_recorder.xml`, `strings_updates.xml`, `ic_record.xml`. Changed: `CaptureStore.kt` (videos), `MainActivity.kt` (button, player, settings, updates), manifest (INTERNET, only for the update check), `strings.xml`, `README.md`, `build.gradle.kts`.
- **Behaviour:** 3 s countdown, 2 minutes at most, 15/20/30 fps (default 20), no sound. Gallery videos go to `Movies/Secure Snap`. Low memory: slows to 15, then 10 fps, then stops; will not start under 1724 MB available (provisional numbers). Update check asks GitHub releases, opens only our GitHub pages, automatic check off by default.
- **DRM on Android 17:** protected policy REDACT (0) fails every capture (error -2147483648), so the recorder uses CAPTURE (1) and stops with "protected" when a picture has the protected-buffer flag. **Not yet seen with a real DRM video.**
- **DEAD END, DANGEROUS: never use protected policy 2 (THROW_EXCEPTION).** My probe with it was followed by a system_server crash and a soft restart of the OPPO at 18:09. Shizuku then stays "Not running" until restarted with its `libshizuku.so`.
- **Tested on the OPPO, through the app:** 15 s at 20 fps, start and stop button; 2 minutes at 30 fps (3593 frames, stopped at the limit, lowest 2905 MB, no kills); tile start and stop with the app closed; playback; player window is SECURE; update check says up to date against live GitHub.
- **Tested on the POCO (Android 13):** record button hidden. The offer of a newer version was NOT seen: GitHub answered with its limit (60 requests an hour per internet address, really used up, confirmed from the PC), and the app showed "GitHub is busy". The app was uninstalled again.
- **Emulators:** Android 14 with 2.5 GB: start correctly refused for low memory. No recording has run on Android 14, 15 or 16 yet.
- **Dead ends on the PC:** a 6 GB emulator next to other work used up virtual memory (fork errors, adb died). Use 3584 MB, one emulator at a time, nothing else running. `E:` was full (249 MB) and then had 19 GB free again; check `df -h /e` first.
- **State of the OPPO:** adb lost at about 18:22; USB shows it without debugging. The app may be left on "Secure Snap only" and at 20 or 30 fps: set back to Gallery and 20. Three test videos from today (18:13, 18:16, 18:20) are in `Movies/Secure Snap`, ours to delete. Shizuku may need a start. The owner was told about the crash.
- **Files:** APK `app/build/outputs/apk/release/securesnap-0.2.0-release.apk` (SHA-256 starts `1beaedcda762`). Test helpers in `E:/Secure Snap/0 Lead/tools/phone-tests`: `rec-app.sh` (UI helpers), `rec-emu.sh <serial> <name>`, `emu.sh <version> <port> <memory MB>`. A throwaway build that calls itself 0.1.1, for testing the update offer: `C:/Users/Zeshan/AppData/Local/Temp/claude/s/404954528647/scratchpad/old-0.1.1.apk` (never publish; it may vanish).
- **Exact next steps:**
  1. Android 14: `bash emu.sh 34 5570 3584`, then `bash rec-emu.sh emulator-5570 34` (record, screen off, cancel). Same for 35 and 36.
  2. On an emulator: private storage, rotation, force-stop during a recording, and the update offer with the 0.1.1 build.
  3. OPPO, once reconnected: **"Secure Snap only" recording (SELinux may block the shell helper from writing the app's private file)**, rotation, screenshot while recording, a DRM video, then restore the settings and delete the test videos.
  4. Fix what fails (raise the recorder's `HELPER_VERSION` when `RecorderService.kt` changes), then write the 0.2.0 release notes and update `Website brief.md`.
  5. Ask the owner before committing, pushing or publishing.
