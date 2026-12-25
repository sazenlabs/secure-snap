# Secure Snap: project guide and history

Read this file first. It is the only handover. Do not create other handover files. Older history is in `docs/HISTORY.md` (entries up to 2026-12-24): search it by date or topic when a task needs it, do not read it whole.
**After every task, add an entry to the History log at the bottom** (date, what changed, what was tested on a real phone, what is left).

## Current state (2026-12-25)

- v0.1.2 (versionCode 7, helper v19) stays available as an older release, like v0.1.1 (versionCode 5).
- **Samsung:** normal screenshots of protected apps should now trigger (One UI prints window flags as a hex number). **A Samsung user confirmed it works (reported by the owner 2026-12-24)**; model, Android version and which trigger were not given.
- **Motorola Moto G56 5G, Android 16:** most protected apps work; one health insurance app gives a black picture with no error. Cause open, see `docs/HISTORY.md`, 2026-12-24 (first public feedback).

- **Xiaomi on Android 15: cause found, cannot be fixed by us.** HyperOS 2's window manager refuses to capture any protected window ("Secure window Can't CaptureDisplay") and never answers; the 8 s was Android's own wait for that answer. Every other system path tried on the Xiaomi 14 gave a blank image, and `mirrorDisplay` is ruled out on stock Android 15. The helper (since v20) now gives up after 3 s with an honest message, **confirmed on a real Xiaomi 14 on 2026-12-23** (refusal after exactly 3.0 s, home screen still captures). Details: last history entry.
- **v0.1.3 (versionCode 8, helper v25)** is an older release at sazenlabs/secure-snap, published 2026-12-24. It holds the faster refusal message for Xiaomi, the diagnostic report with email, and the GPL-3.0 licence. The Email button writes to `securesnap@sazen.net`.
- **0.2.0 (versionCode 10, helper v26, recorder helper v2) is the public version, published 2026-12-25 and replaced 2026-12-26 with the Stop buttons** (tag `v0.2.0` = `26e7849`, on `main`; the first file was versionCode 9). It passed on Android 14, 15 and 16 emulators and on the OPPO. Since 2026-12-25 it also works **without Shizuku** (built-in helper; user chooses in Settings), tested on Android 14, 15 and 16 emulators and on the OPPO (Android 17). Adds the screen recorder and the in-app update check. See the last history entry.

- **Next version: 0.2.1** (advice, the owner has not decided): new UI and the two display faults. See the last history entry.

## Next steps

0. **Xiaomi follow-up.** Helper v20 is tested on the OPPO (Android 17) and Android 14 and 15 emulators. The 3 s message is now seen on a real Xiaomi 14. Decide with the owner whether to list Xiaomi/HyperOS on Android 14+ as not supported (website, README, Reddit post). Ask the Poco X6 Neo user whether test A fails after about 8 s (same cause).
1. **Motorola black picture:** once 0.1.3 is out, ask the user for Settings > Feedback > Create report > The picture is black, and to follow the steps shown. How to read it is in the two 2026-12-24 entries about 0.1.3 in `docs/HISTORY.md`.
2. **Version rule from the owner: raise versionCode only after a version is published on GitHub, not for each test build.** The next build is versionCode 11. `HELPER_VERSION` is separate and goes up whenever `CaptureService.kt` changes.
3. Licence: GPL-3.0, chosen by the owner 2026-12-24 (`LICENSE`, README, Settings > About). The About link works once `LICENSE` is pushed.
4. 0.2.0 is published. New work starts from `main`; publishing again needs the owner's yes each time.
5. The owner's website page sazen.net/labs/secure-snap still says 0.1.1. `E:/Secure Snap/0 Lead/notes/Website brief.md` is updated to 0.2.0 for their website agent; use it only after 0.2.0 is released, and with new pictures.
6. The first Reddit post is up (r/HowToMen). A second one for another group is written, not posted by us: `E:/Secure Snap/0 Lead/notes/Reddit post 2.md`, pictures in `E:/Secure Snap/pictures/Reddit pictures`.
7. **Do first:** the last log entry (handover of 2026-12-26), "Exact next steps".
8. Test emulators `s34`, `s35`, `s36` (Android 14 to 16) are in `E:/Studio/avd` and **shared with the other projects** (rules in `E:/Studio/CLAUDE.md`). Start them with `emu-safe.sh`. Do not make or download others, and do not delete these.

## What the app is

Android app that screenshots screens other apps protect with FLAG_SECURE (banking, streaming, view-once chats).
It runs capture code as the shell user, through its own helper or Shizuku, using `setCaptureSecureLayers(true)`.
Owner: Zeshan. Personal tool. **Not for Google Play** (see Decisions).

## Folders

The main folder's table and rules are in `E:/Secure Snap/CLAUDE.md`. Test scripts: `E:/Secure Snap/0 Lead/tools/phone-tests`. Phone logs, old scripts and test results: `E:/Secure Snap/0 Lead/archive`. Videos only in `E:/Secure Snap/videos`, pictures in `pictures`, kept APKs in `builds`.

- Code (this folder): `E:/Secure Snap/1 Code`
- App source: `E:/Secure Snap/1 Code/app/src/main/java/com/zeshan/securesnap`
- Resources: `E:/Secure Snap/1 Code/app/src/main/res`
- Manifest: `E:/Secure Snap/1 Code/app/src/main/AndroidManifest.xml`
- AIDL: `E:/Secure Snap/1 Code/app/src/main/aidl/com/zeshan/securesnap/ICaptureService.aidl`
- Built APK: `E:/Secure Snap/1 Code/app/build/outputs/apk/debug/securesnap-<versionName>-debug.apk`
- Git repo, **public** on GitHub: https://github.com/sazenlabs/secure-snap (branch `main`; moved from Sadloif/secure-snap). Releases carry the signed release APK. Commit and push normally with `git -C "E:/Secure Snap/1 Code" ...`.

## Build and install (Windows, offline)

Build offline when possible. Do not add dependencies. Gradle deletes cached libraries unused for about 30 days; if `--offline` reports "No cached version available", run the same build once without `--offline` to restore the pinned versions (needed on 2026-12-22).

Build tools live in `E:/Studio` (rules in `E:/Studio/CLAUDE.md`); nothing goes to drive C. Easiest: `powershell -ExecutionPolicy Bypass -File "E:/Secure Snap/0 Lead/tools/phone-tests/build.ps1"` (add `-Task assembleDebug` for a debug build). It sets everything below. The Gradle files (`E:/Studio/gradle-home`) are shared with NoOff: do not clean them. Java 17 is not in `E:/Studio` yet: do not move it.

PowerShell by hand:
```
$env:JAVA_HOME = 'C:\Program Files\Zulu\zulu-17'
$env:ANDROID_HOME = 'E:\Studio'
$env:GRADLE_USER_HOME = 'E:\Studio\gradle-home'
$env:ANDROID_USER_HOME = 'E:\Studio\android-user'
$env:TEMP = 'E:\Studio\build-temp'; $env:TMP = $env:TEMP
$env:DEBUG_KEYSTORE_PATH = "$env:USERPROFILE\.android\debug.keystore"   # keep: another debug key cannot update the app on the phones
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
2. **Trigger** (helper reports `SNAP_TRIGGER log <uid>` or `SNAP_TRIGGER keys`, 1.5 s cooldown): (a) any logcat line, any tag, matching `Processing screenshot data|takeScreenshot|start screenshot: #|SCREEN_SHOT` (stock Android and Samsung 14-17 log the first, OPPO the other three, Xiaomi `takeScreenshot`; others unverified). Each part must record a screenshot being taken, never the bare word; lines mentioning securesnap/shizuku are ignored, and log lines are only trusted when the emitter is uid <= 1003 or a system app (vendor screenshot services are system apps) — `logcat -v uid` supplies the uid; (b) fallback only: `getevent -l` sees power + volume down within 200 ms and no trusted log line follows within 1 s (never worked before helper v23, see 2026-12-24). False triggers are **not** harmless: `isTopWindowSecure()` only filters out normal screens, so one on a protected screen saves an unwanted capture.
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

- **Shizuku is optional since 0.2.0 (owner, 2026-12-25).** One app with both ways: our own helper over Wireless debugging, or Shizuku. (Two separate downloads were built first; the owner preferred one app with a choice.) Keep both working in every release.
- **Developer options must stay on** for Shizuku to run: tested on the OPPO, turning them off stops Shizuku. Only root (Sui) avoids this.
- **Option not built (owner said "not now")**: turn developer options and Wireless debugging on only while watching, using a one-time WRITE_SECURE_SETTINGS grant, and off again when watching stops.
- **Not for Google Play** (discussed 2026-11-01): it bypasses other apps' screenshot protection, which Play policy is likely to reject. The app also uses REQUEST_IGNORE_BATTERY_OPTIMIZATIONS and a special-use foreground service (both restricted on Play). Distribution ideas: GitHub Releases, IzzyOnDroid, F-Droid, direct APK.

## Known issues and not yet tested

- **Not yet tested**: the 2026-11-07 UI pass (Watcher card, failure/compatibility card, in-app viewer) has been compiled but not run on a device; also a real hardware-button screenshot on a protected app with the current build (simulated `input keyevent 120` does not write the trigger line, but does fire the new key-combo trigger via `getevent`); the home-screen widget; a real reboot (auto-resume and Shizuku start on boot); a Shizuku fork or Sui; the OPPO after the 2026-11-03 trigger changes; the physical power+volume-down combo on any device.
- **Android 13 and older cannot capture protected screens** (verified 2026-11-03 on the POCO and 2026-11-07 on a stock API 33 emulator). SurfaceFlinger refuses to put a visible secure layer into a screenshot unless the *calling* uid is 1000/1003 or holds `android.permission.CAPTURE_BLACKOUT_CONTENT` (protectionLevel `signature`, declared by `android`). The shell user that Shizuku runs as (uid 2000) and the app itself can never hold it. **Root (uid 0) is not on that allowlist either** (checked in AOSP 12/13 `SurfaceFlinger.cpp`), and Android 12-13 expose no `IWindowManager.captureDisplay` proxy (checked `IWindowManager.aidl` in 12.0, 12.1, 13.0 and 13 QPR). Android 14+ works only because the capture is routed through `WindowManagerService.captureDisplay`, which system_server (uid 1000) executes. The only ways on 12-13 are an OS-level module that removes FLAG_SECURE (LSPosed/Magisk) or Android 14+. The app now says this in Settings and in the capture error.
- `SnapTileService` (one-shot screenshot tile) is an older feature that still exists; `OverlayService` and the `SYSTEM_ALERT_WINDOW` permission were removed on 2026-11-07.
- Version: see Current state. Debug builds use the debug key; release builds use the private `_working/release.keystore` (gitignored). No README yet.
- **Android 17 (API 37) is supported** (fixed 2026-11-07). The release renamed the capture API: `CaptureService` now builds `ScreenCaptureParams` (secure/protected policies both CAPTURE, `CAPTURE_MODE_NONE`) and calls `IWindowManager.screenCapture(params, IScreenCaptureCallback)` through the `ServiceManager` binder, with a `Proxy` implementing the callback interface and a real `Binder` behind it. The result is decoded as `ScreenCaptureResult` and converted with `Bitmap.wrapHardwareBuffer`. The 14-16 `CaptureArgs`/`captureDisplay` path is unchanged. Verified on API 37 (98.8% of the capture matched the secure target) and re-verified on API 34. Helper version was 14 then; see `HELPER_VERSION` for the current one.
- The old `ic_snap` drawable is still used by the one-shot tile and the screenshot notification.

## Ideas (none approved)

- Developer options only while watching (see Decisions).
- Triggers for other phone brands.
- README for GitHub or IzzyOnDroid.

## History log (newest last)

Entries up to 2026-12-24 are in `docs/HISTORY.md`, unchanged. Read them only when a task needs that history; search it by date or topic. When this log gets long again, move the oldest entries to the end of that file, whole and unchanged.

### 2026-12-25 (0.2.0 recorder passes on Android 14, 15 and 16 emulators; second Reddit post)
- **No app code changed.** Same APK as the entry above.
- **Passed on emulators with Android 14, 15 and 16:** record and stop at 20 fps, stop when the screen turns off, cancel in the countdown, rotation, "Secure Snap only" storage, force-stop while recording (helper ends, half-recorded video stays hidden or, in private storage, is kept complete). Landscape recordings match a real screenshot; the squashed landscape picture of the demo app comes from the demo app itself.
- **Update offer passed** on Android 14 with the build that calls itself 0.1.1: it offered 0.1.3, showed the notes and opened the browser.
- **Memory:** the recorder needs 1724 MB available. Emulators with 3.5 GB sat right at that line (refused on 14 and 16 until apps were closed or memory raised to 4608 MB). Phones with about 4 GB may often be refused. The number is still provisional.
- **OPPO crash of 2026-12-24:** followed protected policy 2 in a probe, not a memory test. The app code uses 1 only (checked). The owner wants this looked at again later, so that real users never see it.
- **Not checked:** the update screen picture and the private player picture (our own window is protected, so screencap is empty; the text was read instead).
- **Disk space:** `C:` had 0.5 GB free. With the owner's OK, deleted Office logs older than 2 hours in `%TEMP%/Diagnostics` (they grew by about 6 GB on 2026-12-25) and obsolete `robolectric-nativeruntime*` folders: 6.5 GB free now. `E:` has 14.5 GB free.
- **Test helpers in `0 Lead/tools/phone-tests`:** `emu-safe.sh <version> <port> <MB>` (temp files on E:, stops the emulator when E: is under 10 GB or C: under 250 MB), `rec-setup.sh`, `rec-more.sh`, `rec-land.sh`, `rec-private.sh` (each `<serial> <name>`). `rec-private.sh` leaves the app on "Secure Snap only": switch back to Gallery before `rec-more.sh`, or no video can be pulled.
- **Reddit:** Claude cannot open reddit.com; the owner has to paste comments. That many people say the app works is from the owner.
- **Left:** (1) OPPO: "Secure Snap only" recording, rotation, a screenshot while recording, a real DRM video, then set Gallery and 20 fps back and delete the three test videos of 2026-12-24; (2) release notes and `Website brief.md`, README line about what the recorder was tested on; (3) ask the owner before committing, pushing or publishing.

### 2026-12-25 (0.2.0 without Shizuku: built-in helper, one app with a choice)
- **Asked by the owner.** First as two versions published together, then changed by the owner to one app where the user chooses. Not committed, not published.
- **How it is built:** all Shizuku code moved out of the shared files. `HelperAccess.kt` holds the choice (prefs `settings`, `access_method`) and is the only thing the rest of the app talks to; `OwnAccess.kt` and `ShizukuAccess.kt` are the two ways. `HelperAccess.text(R.string.x)` swaps in `own_x` texts (`strings_access.xml`). `CaptureService` and `RecorderService` are unchanged, so both helper versions stay (25 and 2).
- **Which way is used when nothing was chosen:** built in if it was paired before, else Shizuku if installed, else built in. An update from the Shizuku-only build stays on Shizuku (tested).
- **Built-in helper:** `PairingService` finds the pairing port (mDNS, this phone only) and takes the code in a notification reply. `AdbClient.kt` does pairing (SPAKE2, TLS 1.3 export) and runs one shell command on 127.0.0.1. That starts `HelperMain daemon` with app_process (process `securesnap_helper`), which starts a child per service (`com.zeshan.securesnap:capture`, `:recorder`). Each hands its binder to `HelperProvider`, which accepts only uid 2000 and 0. A new app process knocks on the daemon's loopback port, and the daemon hands its binder over again. Children end with the app; the daemon restarts itself after an app update and ends when the app is removed (removal not tested).
- **Findings:** the start command needs `trap '' HUP`, or the helper dies when the connection closes. The key's name must not contain a space ("@unknown" in Paired devices; the new name was not looked at there). Compose skips a function whose `refresh` parameter is unused.
- **New dependencies** (needed, so an exception to the no-dependencies rule): `spake2-android` 2.2.1 from JitPack (repository limited to that group) and `conscrypt-android` 2.5.3. libadb-android itself is not used: it needs about 8 MB of BouncyCastle. APK 18.7 to 21.6 MB (native libraries are now compressed, no 32-bit x86).
- **Passed on the Android 16 emulator, Shizuku removed:** wrong code refused, right code pairs and starts; automatic protected screenshot; recording; app force-stopped and reopened; Wireless debugging switched off while running; phone restart then Start without pairing again; clear message when Wireless debugging is off; app update while running; switching to Shizuku (capture) and back.
- **Not tested:** any real phone; Android 14, 15, 17; the new code with Android 12-13; turning off Developer options completely; the full recorder set (screen off, rotation, private storage) through the built-in helper; recording through Shizuku in the merged build; a work profile or second user.
- **Known limit:** after a restart the user must turn on Wireless debugging and tap Start. Doing that automatically needs a WRITE_SECURE_SETTINGS grant, which is an idea for later, off by default; ask the owner.
- **Backup of the tested Shizuku-only 0.2.0:** `E:/Secure Snap/builds/old/_backup-0.2.0-shizuku` (source.tar and APK, SHA-256 `1beaedcda762`). New test APK: the usual release path, SHA-256 starts `7D69BF7C62D8`.
- **Test helpers in `0 Lead/tools/phone-tests`:** `any.sh`, `own-pair.sh`, `own-test.sh`, `own-after.sh`, `own-switch.sh` (each takes the serial; emulators only).
- **Disk:** a build next to an emulator made Windows grow `E:/pagefile.sys` to 11.6 GB. Never run both at once; build with `--no-daemon`. `emu-safe.sh` now stops below 7 GB on E:. E: has about 9 GB free.
- **Left:** the OPPO list of the entry above, plus pairing, capture, recording and a restart without Shizuku; the same on Android 14 and 15 emulators; release notes; `Website brief.md` (still says Shizuku is needed).

### 2026-12-25 (0.2.0 on the OPPO: both ways tested, stress tests, four bugs fixed)
- **Asked by the owner:** all tests on the OPPO including video, stress tests, and Brave private mode. Nothing committed or published. Current APK SHA-256 starts `be801598eba5`.
- **Passed on the OPPO (Android 17), with Shizuku and with the built-in helper:** automatic screenshots (normal screens skipped), Capture in 5 seconds, record and stop, screen off, cancel, rotation, Gallery and "Secure Snap only" for pictures and videos. SELinux does not block the private file. Pairing works with a VPN on. The built-in helper keeps working with Wireless debugging off and restarts itself after an app update.
- **Brave private tab:** protected screenshot and a 27 s recording with scrolling, both fine.
- **Stress, passed:** 2 minutes at 20 and at 30 fps (3586 frames) with scrolling and screenshots during it, lowest 1644 MB, system_server never restarted; 40 quick taps on Record; five videos of 0 to 4 s; 15 screenshots 3 s apart (all saved; 10 at 0.5 s gave 4, as designed); helper killed while watching, recorder killed while recording, app force-stopped while recording, daemon killed: each recovers or says what is wrong. No crash.
- **Bugs found and fixed:**
  1. **Watcher stuck on "Starting" for good after one slow helper answer (over 8 s). Also in the public 0.1.3.** `TimeoutCancellationException` is a `CancellationException`, so the watch job ended silently. Same trap in `SnapClient.snap`: a timeout showed no message. Proven by freezing the helper (`stress-slow.sh`): old build stuck, new build recovers.
  2. Old helper processes stayed after the app ended: the death notice was lost when its binder was garbage collected. The token is now kept in a field (`HelperMain.app`). Proven with `gc-test.sh`.
  3. Closing the pairing window left "Enter the pairing code" showing. Each window has its own code and port; the notification now follows the window, and a wrong code asks for a new one where the phone closes the window.
  4. Switching to Shizuku ended the built-in helper, so going back needed Wireless debugging again. It now stays running. Fast switching no longer leaves the watcher waiting.
- Also: Done button on the Helper screen; the notification text says to unfold it (other notifications can push it down).
- **Final build:** repeated with Shizuku: screenshots, record and stop, screen off. The rest stopped because the phone locked after the screen-off test (needs the owner's unlock); those lines are not app failures.
- **Netflix not tested in this round:** it needed the owner; see 19:05 and 19:25 below, and `private-notes.md`.
- **Left on the OPPO (about 10 minutes, owner present):** unlock; Netflix video: does the recording stop with the "protected" message and does a screenshot explain itself; cancel, rotation and a Built in round on the final build; restart the phone, then Start without pairing. **Then restore:** Gallery (already set), 20 fps (now 30), watching off, choice of access as the owner wants, close the private Brave tab with the Wikipedia page, delete the test videos in `Movies/Secure Snap` and the `Secure_20261225_*` files in `Pictures/Screenshots` and in the app (all from tests; there were none before).
- **Left on emulators:** Built in on Android 14 and 15. Not started: disk E: ran low.
- **Disk:** E: fell to 2.8 GB because `E:/pagefile.sys` grew to 16.4 GB while Java programs of other work used about 7 GB. Check `df` and `tasklist` first, start no emulator under 12 GB free. A PC restart should shrink the file. The four emulators take 24 GB; `s37` (6.6 GB) is the least useful, since the OPPO has Android 17: ask the owner.
- **Release notes must mention** the watcher fix (bug 1) and that 0.1.3 users get no update message: the update check is new in 0.2.0.
- **Test helpers added in `0 Lead/tools/phone-tests`:** `build.ps1`, `real-snap.sh`, `stress-long.sh`, `stress-fast.sh`, `stress-rec.sh`, `stress-kill.sh`, `stress-switch.sh`, `stress-slow.sh`, `gc-test.sh`, `own-start.sh`, `own-emu.sh`.
- **Added 19:05, final build on the OPPO with Built in, all passed:** automatic and delayed screenshots, record and stop, cancel, rotation (30 fps), no crash.
- **Netflix (played by the owner):** while it plays, also in its small floating window, every screenshot fails with "This video is protected by the app and can't be captured", as designed. After Netflix is closed everything works again. The hint to close the floating window could be added to that text. **Still open:** a recording that is running when Netflix starts (expected: stops and keeps the video up to that point). The owner was asked to do it; then restore the phone as listed above. E: is back at 10.6 GB free.
- **Added 19:25, OPPO finished:** Netflix opened by the owner during a recording: it stopped with "a protected video came on the screen" and kept the 14 s before it (419 frames). All OPPO points under "Left" are done except **a restart of the phone** with Built in (passed on the Android 16 emulator only). Phone restored: test files deleted in Gallery and app, 20 fps, watching off, Gallery, Wireless debugging off, private Brave tab closed. Left as it is: access is on **Built in** (it was Shizuku) and paired, both helpers still run until the next restart, 0.2.0 installed.
- **Next:** (1) Built in on Android 14 and 15 emulators with `own-emu.sh`, `own-test.sh`, `rec-nolock.sh` (needs 12 GB free on E:, no other builds running); (2) text hint about the floating video window (optional); (3) release notes and `Website brief.md`; (4) ask the owner to commit and publish 0.2.0.

### 2026-12-25 (folders tidied, build tools linked to E:/Studio)
- **Asked by the owner.** No app code changed, nothing deleted, committed or pushed. Folder table and rules: `E:/Secure Snap/CLAUDE.md`.
- 208 files moved (339.7 MB with `CLAUDE.md`), compared before and after by name, size and SHA-256: identical. One more thing moved out of the build output: the APK that passed the OPPO tests (`be801598eba5`) is now `E:/Secure Snap/builds/test/securesnap-0.2.0-release_tested-2026-12-25.apk`, so a new build cannot overwrite it.
- `rec-app.sh` now sets `VID` (videos/tests) and `PIC` (pictures/tests); the other scripts use them. Old scripts and `MirrorProbe.java` are in `0 Lead/archive/old-test-scripts`. Paths in this file, the notes, `_working/compat/COMPATIBILITY.md` and `E:/Sazen/CLAUDE.md` were corrected.
- `build.ps1` sets every place from `E:/Studio/CLAUDE.md` and keeps the debug key through `DEBUG_KEYSTORE_PATH`. `mkavd.py <version>` makes new emulators in `E:/Studio/avd` and never overwrites one. `emu.sh` finds both places. The changed phone and emulator scripts passed a syntax check only; none was run after the move.
- **Not changed:** `adb` and the emulator still keep small settings and the USB debugging key in `C:/Users/Zeshan/.android`; moving that key makes phones ask again.
- **Proof:** one release build with `build.ps1` (33 s) is byte-identical to the tested APK (`be801598eba5`), same release key, nothing written to drive C. `any.sh` and `rec-app.sh` load from the new place. The empty folder `_trigger-test` is held open by a running program; remove it later.

### 2026-12-25 (approved clean-up, history split, 0.2.0 committed locally)
- **With the owner's yes, deleted:** `s37` emulator (6.6 GB), two outdated builds in `app/build/outputs/apk` (`shizuku`, `standalone`), the reference copy of the pairing library. E: has about 17 GB free, enough for the Android 14 and 15 emulator tests. The empty folder `_trigger-test` is still held open by a running program.
- **History split:** 51 entries moved unchanged to `docs/HISTORY.md`; checked, no line lost. This file went from 113 to 30 KB.
- **Commit:** all of 0.2.0 on branch `release-0.2.0`, not pushed. `main` is still 0.1.3, as on GitHub. This repository is public: keep private details in `E:/Secure Snap/0 Lead/notes/private-notes.md`.
- **Kept:** `s34` to `s36`, the test clips, and `E:/Android Studio` (3.8 GB, only for Google's lab phones; the owner decides).

### 2026-12-25 (0.2.0 code uploaded as a branch; Gradle files moved to E:/Studio)
- **Pushed with the owner's yes:** branch `release-0.2.0` (commit `f2af53c`). `main` and the public download are still 0.1.3.
- **Gradle files** moved by the owner's wish from `E:/NoOff/2 Gradle cache/gradle-home` to `E:/Studio/gradle-home` (24,051 files, compared, identical). The link that was left at the old place is gone too (deleted the same day, see `E:/Studio/CLAUDE.md`); use only `E:/Studio/gradle-home`. Paths corrected here, in NoOff's guides (three files in `E:/NoOff/1 Code` are changed but not committed) and in `E:/Studio/CLAUDE.md`.
- **Proof:** release build from the new place; the APK differs from the tested one only in `META-INF/version-control-info.textproto` (the commit number), so its SHA-256 now changes with every commit. NoOff finds all 1117 libraries offline through the new path and through the link; NoOff was not built.
- **Stopped by the owner before a result:** Built in on Android 15 (`own-emu.sh`). Emulator closed.
- **Pending before publishing 0.2.0:** Built in on Android 15 and 14; release notes; `Website brief.md` (still says Shizuku is needed); merge into `main`.

### 2026-12-25 (emulators moved to E:/Studio/avd, shared by all projects)
- By the owner's wish `s34`, `s35`, `s36` moved from `E:/AndroidAvd-snaptest` (now gone) to `E:/Studio/avd`; same files and sizes. Rule in `E:/Studio/CLAUDE.md` and the owner's global `CLAUDE.md`: use these three, make or download no others. NoOff's two OPPO emulators and Vocab's `vocab-ocr-34` were deleted by the owner.

### 2026-12-25, 22:15 (HANDOVER to a new chat)
- **Done in this chat:** 0.2.0 finished (recorder, built-in helper, update check, four bug fixes) and tested on the OPPO; folders tidied; Gradle files and emulators moved to `E:/Studio`; `AGENTS.md` split; code pushed as a branch. Details in the entries above.
- **Files changed since the commit, not committed:** this file only (log entries). In `E:/NoOff/1 Code`, three guide files are changed and wait for NoOff's own chat to commit them.
- **Running when this was written:** emulators `emulator-5570` (`s34`, Android 14) and `emulator-5580` (`s35`, Android 15), started by this chat, and two helpers testing Built in on them with `own-emu.sh`, `own-test.sh`, `rec-more.sh`, `rec-private.sh`. **No result was known yet.** The old chat adds the results below this entry when they arrive. If nothing is below, count the test as not done and run it again.
- **Decisions by the owner:** one app with both ways (Built in or Shizuku); use only the three shared emulators, for Android 17 use the OPPO; nothing on drive C; ask before deleting; the PC restart is the owner's to do, later.
- **Dead ends, do not retry:** protected policy 2 (THROW_EXCEPTION) crashed the OPPO's system; Android 12-13 and Xiaomi HyperOS cannot capture protected screens; Claude cannot open reddit.com; removing the empty `E:/Secure Snap/_trigger-test` fails while a program holds it (try after a restart); the Netflix profiles need the owner.
- **Open:** Built in never run on a real phone other than the OPPO, nor after a restart of the OPPO; the app size grew to 21.6 MB; 0.1.3 users get no update message.
- **Exact next steps:**
  1. The PC clean-up the owner approved: list, exact words and cautions in `E:/Secure Snap/0 Lead/notes/private-notes.md`, section "PC clean-up approved on 2026-12-25". Nothing of it is done yet.
  2. Results of Built in on Android 14 and 15 (below, or run the tests again). Then close both emulators.
  3. Write the 0.2.0 release notes (mention the "Starting" bug, that Built in is new, and that 0.1.3 has no update check) and update `0 Lead/notes/Website brief.md` (still says Shizuku is needed).
  4. Ask the owner before each of: commit, merge into `main`, push, publish the release.

### 2026-12-25 (PC clean-up started, new chat)
- **Checked against the log:** branch, commit, tested APK (`be801598eba5`) and paths match. One mismatch corrected: the old Gradle folder link in `E:/NoOff` no longer exists; everything uses `E:/Studio/gradle-home`.
- **Deleted with the owner's yes:** the Android 17 emulator image (2.7 GB; no emulator used it) and an old backup copy (3.9 GB; compared with the main copy again first). E: went from 28 to 35 GB free. `E:/Studio/CLAUDE.md` and `mkavd.py` no longer list version 37.
- **Not done here, by the owner's decision:** Office log files (another agent does it); Office logging stays on.
- **Clean-up otherwise finished** (details in `private-notes.md`). **Waiting:** only the saved states of the three emulators, after the Android 14 and 15 tests.
- **Android 14 and 15 tests:** still running in the old chat's helpers. The owner will pass on their report: do not start, stop or repeat them before that.

### 2026-12-25 (old chat: Built in on Android 14 passed)
- **Passed on `s34` (`emulator-5570`), Shizuku removed:** pairing, three protected screenshots (also after a force-stop and with Wireless debugging off), record, screen off, cancel, rotation, force-stop while recording, "Secure Snap only"; no crash. Run by a helper; files, processes and crash log checked afterwards.
- **Needed help, test script side:** `own-pair.sh` sets only `development_settings_enabled`, so Android 14 opened the page for switched-off Developer options until Build number was tapped; it also does not scroll to Wireless debugging. Fix the script before the next run.
- **App point to look at, not a failure:** on Android 14, Pair opened Developer options at the top instead of at Wireless debugging.
- The recorder first refused for low memory (3.5 GB emulator) and worked after apps were closed.
- **Android 15 (`emulator-5580`): still running**, its result follows. `emulator-5570` is no longer needed and was closed by the old chat.

### 2026-12-25 (old chat: Android 15 has no result, handed to another agent)
- **Built in on Android 15 is NOT tested.** The first run got no further than pairing: the script did not scroll to Wireless debugging, then `emulator-5580` froze (`offline`). A second run was stopped by the owner before a result; another agent does this test.
- `own-pair.sh` now scrolls to Wireless debugging (syntax checked, not proven in a full run). The old chat has stopped its test commands and closed its emulators. It does nothing more here.

### 2026-12-25, 22:55 (Android 15 test: cause of the "frozen" emulator found, test paused)
- **Owner's yes:** this chat runs Built in on Android 15. **No app result yet.** Pairing was never completed; no code reached the app.
- **`emulator-5580` was never frozen.** In Android 15 the "Use developer options" bar floats over the list. The script tapped "Wireless debugging" while that row was under the bar, which switched Developer options and USB debugging off, so adb said `offline`, also after every restart. Repaired without a wipe: Build number seven times, then USB debugging on, using the emulator console (`adb emu event mouse`, `adb emu screenrecord screenshot`), which works without adb shell.
- **Scripts changed:** `any.sh` has `tapclear` (taps only a row clear of the bar); `own-pair.sh` uses it with slower scrolling; `own-emu.sh` turns off the keyboard's stylus introduction (it covered the code field) and gives pairing 110 s instead of 75. Not yet proven in a full run. `demo-secure.apk` was installed again on `s35`.
- **One crash of Android itself, not of the app:** `system_server` aborted in `AdbDebuggingManager` (`native_pairing_wait`, "destroyed mutex") while the pairing window was used under heavy load; `/data/tombstones/tombstone_02` on `s35`. If it comes back on a quiet PC, look again.
- **Paused** because Vocab and NoOff were building at the same time (processor 100%, 2 GB left to allocate). The emulator is closed. Next: `emu-safe.sh 35 5570 4608`, `own-emu.sh`, `own-test.sh`, `rec-more.sh`, `rec-private.sh`, only when no build runs.

### 2026-12-25, 23:40 (Built in passed on Android 15; clean-up finished)
- **Passed on `s35` (4.5 GB memory), Shizuku removed, build `deb6daed9da3` (same code as the tested APK):** pairing with the repaired script from start to end; three protected screenshots (also after a force-stop and with Wireless debugging off; picture looked at); record and stop (241 frames), screen off, cancel, rotation, "Secure Snap only". Frames looked at. No crash of the app, and Android did not crash again.
- **Force-stop while recording:** as known on every version, the video stays hidden (`.pending-...`) in Movies. The file is complete and playable (100 frames), so the app could offer it at the next start: an idea, not approved.
- **Small thing seen:** Android's list of paired devices shows the app as "@unknown". A name such as "Secure Snap" would be clearer; idea, not approved.
- **Scripts:** the changes of the 22:55 entry are now proven. `own-pair.sh` also waits for the app's first screen and stops if the Helper screen does not open.
- **Emulators' saved states deleted with the owner's yes** (three `ram.img`, 11 GB); `s35` was started afterwards and works. The emulator makes this file again at every start, so `emu-safe.sh` now deletes it when the emulator ends (this last change: syntax check only). No emulator is running.
- **Next:** 0.2.0 release notes and `Website brief.md`. Nothing committed.

### 2026-12-25 (0.2.0 release notes and website brief written)
- **Written, not published:** `0 Lead/notes/Release notes 0.2.0.md`, in the style of the 0.1.3 notes, and `Website brief.md` for 0.2.0. Facts compared with the code, the README and this log. The owner has not read them yet.
- **Corrected in the brief:** Shizuku optional, internet permission (update check only), GPL-3.0, Samsung confirmed by one user, Xiaomi HyperOS 2 not supported, 22 MB.
- **Left:** website pictures are from 0.1.2 ("Shizuku" row, no Record button) and must be taken again; the list is in the brief.
- No app code changed, nothing committed.

### 2026-12-25 (0.2.0 published)
- **With the owner's yes:** `main` moved forward to `f2af53c`, tag `v0.2.0`, release at https://github.com/sazenlabs/secure-snap/releases/tag/v0.2.0 with the notes from `0 Lead/notes/Release notes 0.2.0.md`.
- **APK:** SHA-256 `deb6daed9da3`, built from `f2af53c`, release key checked; this is the file tested on Android 15. Downloaded again without signing in: identical. Copy in `builds/release`.
- **Not tested:** updating a phone from the public 0.1.3 with this exact file, and the update message inside the app (0.1.3 has no update check).
- **Left:** website pictures, website page, Reddit post 2 (both by the owner).

### 2026-12-26, 00:25 (HANDOVER to a new chat)
- **Done since the 0.2.0 release:**
  - **Update test on the OPPO passed:** public 0.1.3 with Shizuku to public 0.2.0 kept the capture, the settings, Shizuku and watching. Built in was then paired there with the public file.
  - **Website live:** `sazen.net/labs/secure-snap` rewritten for 0.2.0 (commit `62194c5` in `E:/Sazen`, deployed, checked). Its main picture is a frame of the Android 15 recording.
  - **Post written, not posted:** `0 Lead/notes/Reddit post 3.md`, pictures in `pictures/Reddit pictures/0.2.0`.
- **New in the app (asked by the owner), branch `stop-option`, NOT committed:** Settings > How Secure Snap gets access has "Stop the helper" / "Stop Shizuku" for each one that runs, with a question first, and a Start / Open button when the chosen one is not running. `IHelperDaemon.stop()`; `ICaptureService.stopShizuku()` ends `shizuku_server` from inside, as Shizuku lets only its own app stop it. `HELPER_VERSION` 26.
  - **Owner's decision: the version name stays 0.2.0**, not 0.2.1. versionCode is 10, as when 0.1.1 was reissued. People who have the published 0.2.0 get no update message, because the name is the same.
  - **Passed on the OPPO:** stop the helper; stop Shizuku while in use; stop Shizuku while Built in is chosen; start the helper again from the new button without pairing; no crash. Not tested: other Android versions, stopping during a recording.
  - Test build: `builds/test/securesnap-0.2.0-code10-stop-button_2026-12-26.apk`.
  - Not a bug: Shizuku reports to an app only when the user comes back to it, so an open Settings screen does not notice a start made from the PC.
- **Two display faults found, not fixed, ask the owner:** (1) in the full-screen viewer, Share and Delete sit under the three navigation buttons (`Dialog` with `decorFitsSystemWindows = true` in `MainActivity.kt`; `ReportScreen.kt` shows `navigationBarsPadding`). (2) The newest capture in "Secure Snap only" can show a half-drawn thumbnail; cause not proven, likely loaded on `CREATE` before the file was complete (`MainActivity.kt`, `FileObserver`).
- **Pictures:** 11 new ones in `pictures/Website screenshots/0.2.0`. The owner chose to keep the phone's decorative font and said they are enough. `01`, `04`, `05`, `06` show the half-drawn thumbnail, `02` a pop-up inside a thumbnail, `03` is fine. Not on the website yet.
- **Film "the gallery where every picture is black"** (40 s, 1080 x 1920, drawn in NoOff's style): source `videos/source-black-gallery` (`timing.js`, `film.js`, `sound.js`, `render.js`; `node render.js look <folder> 1.5,4` for single pictures, `node render.js <out.mp4>` for all). First full version: `videos/4-drafts/black-gallery-v1.mp4`, small copy in `2-small-copies`. **Only single pictures were looked at, not the whole film, and the sound was not listened to.** The owner has not seen it.
- **Dead ends:** do not start an emulator (owner, 25 Dec) unless the owner says so; do not change the phone's font; do not use the phone while another app is in front.
- **Phone, still to put back (ask when it is free):** storage to Gallery, "Allow screenshots of Secure Snap" off, watching off, delete the 11 sample captures inside the app. The owner wants the Claude app in front when the phone is free again. Pop-ups and status bar are already restored.
- **Running:** nothing from this chat. The helper runs on the phone, as wanted.
- **Exact next steps:**
  1. Watch `videos/4-drafts/black-gallery-v1.mp4` (pictures every second, sound level), fix what is wrong, show it to the owner, then move it to `videos/1-final`.
  2. Ask the owner whether to fix the two display faults before the new build is published; then build, test on the OPPO, commit.
  3. With the owner's yes: merge `stop-option` into `main`, and decide with the owner how to publish it as 0.2.0 again (replace the file of release `v0.2.0`; correct the notes).
  4. Website pictures from `Website screenshots/0.2.0`, after the thumbnail fault is fixed and `01`, `04`, `05`, `06` are taken again.

### 2026-12-26 (promo film version 2)
- **Checked against the log:** files, branch and versions matched. Corrected: the old "Version is 0.1.2" line under Known issues.
- **Film `videos/4-drafts/black-gallery-v2.mp4`** (small copy in `2-small-copies`; version 1 kept). Fixed in `film.js`: upper frames popped in at 9.75 s; visitors had no legs in the wide view; recording time covered the page titles; status bar remains above the ticket; the phone jumped past the top edge; signs were cut off and crossed by light rays; speech covered lines of the pictures. End card now says "Setup uses Wireless debugging." ("Set up once" was wrong: Built in needs it again after a phone restart).
- **Sound (`sound.js`):** a little louder (-16.2 LUFS, was -17.3; true peak -2.3 dBFS), two soft closing notes in the silent end.
- **Checked:** one picture per second of the whole film, 16 pictures of the camera move at 9.2 s, sound level. The sound was measured, not listened to: the owner has to judge it.
- To change only the sound, run `node sound.js` and join it to the film with ffmpeg (`-c:v copy`); no new render is needed.
- **No app code changed, nothing committed.** Next: the owner's opinion of the film (then move it to `videos/1-final`), and the owner's answer about the two display faults (entry above, step 2).

### 2026-12-26 (gallery film finished, introduction video, UI question)
- **Gallery film approved by the owner**, with one addition they asked for: "Use the built-in helper or Shizuku." on the end card. Final: `videos/1-final/black-gallery-v3.mp4`, small copy in `2-small-copies`. Versions 1 and 2 stay in `4-drafts`.
- **New introduction video (asked by the owner, not a story):** `videos/4-drafts/introduction-v1.mp4`, 34.5 s, 1080 x 1920, small copy in `2-small-copies`; source `videos/source-intro` (`node sound.js`, `node render.js <out.mp4>`). Order: screenshot comes out black, the real one, usual buttons, recording, helper or Shizuku, where captures go, what stays black, end card. It shows sample screens only, not the app's own screens, so a new app design does not make it old.
- **Checked:** one picture per second, the choice scene at 5 per second, sound -17.0 LUFS, true peak -1.1 dBFS. Not listened to. The owner has not judged it yet.
- **UI update wanted by the owner** (all screens, buttons, flow). Advice given: 0.2.1, not 0.2.0 again. Waiting for the owner's decision, also about the two display faults.
- No app code changed, nothing committed.

### 2026-12-26 (0.2.0 replaced on GitHub: Stop buttons)
- **With the owner's yes:** `main` moved to `26e7849`, the APK in release `v0.2.0` replaced, tag `v0.2.0` moved to the same commit, release notes got the Stop buttons and a line to download again (no update message, same version name). The first file had 4 downloads; it is kept as `builds/old/securesnap-0.2.0-release_code9_2026-12-25.apk`.
- **New APK:** versionCode 10, SHA-256 `6abad73c8651`, release key checked. It differs from the build tested on the OPPO only in the commit number. Downloaded again without signing in: identical.
- **Not tested:** installing this file over the first public 0.2.0; Stop buttons on other phones or Android versions, or during a recording (the code refuses it).
- **Still in this version:** the two display faults (Share and Delete under the navigation buttons, half-drawn newest thumbnail).
- `0 Lead/notes/Reddit post 3.md` mentions the Stop buttons. The owner posts it.
- **Next:** the owner's decision on 0.2.1 (new UI, display faults; design pictures first) and on the introduction video.

### 2026-12-26 (comments on the first Reddit post read)
- Source: the page saved by the owner on 2026-12-25, 16 of the 17 counted comments were in it.
- **Samsung now has models:** Galaxy S26 Ultra (Android 17, One UI 9.0) failed with normal screenshots before 0.1.2 and works with 0.1.2, except Hulu ("Bitmap is not compatible with protected buffers"). Galaxy Z Flip 5 (Android 17, One UI 9): a banking app works with power + volume down. One UI 8.0 on Android 16 works, model not given.
- **Still open:** Poco X6 Neo is on HyperOS 3, Android 15, with no answer to the two tests visible. Motorola Moto G56: no report visible.
- One user asked for screen recording before 0.2.0 was out; one offered to test. The group allows promotion of an app only once a month (first post: 2026-12-22).
- README: the two Galaxy models added as user reports, for screenshots only (nobody has reported on recording on a Samsung). No app code changed. Xiaomi with HyperOS on Android 15 is now listed under Known limitations (approved by the owner). Next: the owner answers the comments.
