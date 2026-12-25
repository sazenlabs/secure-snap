# Secure Snap

Secure Snap is an Android app that captures screens which normally block screenshots (`FLAG_SECURE`). It gets the access it needs from a built-in helper or from [Shizuku](https://shizuku.rikka.app/), without root, so a normal screenshot button press can save a protected screen that Android would otherwise refuse.

Your captures stay on your phone: no accounts, no analytics. The internet is used only to check for app updates.

## Features

- **Automatic protected capture** — turn on watching, then take a screenshot the normal way in a protected app. Secure Snap detects the screenshot and saves the protected screen.
- **Manual capture** — **Capture in 5 seconds** gives you time to switch to the app you want to capture.
- **Protected provenance** — captures are marked as protected and shown in a two-column gallery.
- **Gallery or private storage** — save captures to `Pictures/Screenshots`, or keep them in app-private storage that gallery apps cannot read.
- **Multi-select** — select several captures to save app-only files to the gallery, or delete them together.
- **Screen recording** — record the screen on Android 14+ and play the videos inside the app. See [Screen recording](#screen-recording).
- **Update check** — see whether a newer version is out and read what changed. See [Updates](#updates).
- **Full-resolution viewer** — paging, double-tap zoom/pan, share, and one delete action with confirmation.
- **Diagnostic report** — Settings → Feedback has steps for each kind of problem, shows you the exact text, and lets you email, share or copy it. Logging is off until you start it, and you can stop it and delete the log at any time. It holds no pictures, and app names are hidden unless you turn them on.
- **Material 3 themes** — Light, Dark, and wallpaper colours (Material You).
- **Privacy by default** — the app's own window is `FLAG_SECURE`; optional in Settings → Privacy. Notifications never contain the screenshot image.

## Requirements

- Android 12 or newer (`minSdk 31`).
- **Android 14+ for protected-screen capture.** Android 12–13 cannot capture `FLAG_SECURE` screens, including with root; see [Compatibility](#compatibility).
- Developer options with Wireless debugging, and Wi-Fi while starting the helper.
- No other app. If you already use [Shizuku](https://shizuku.rikka.app/), you can use that instead.

## Install

1. Download `securesnap-<version>-release.apk` from [Releases](https://github.com/sazenlabs/secure-snap/releases).
2. Allow installing unknown apps for your browser or file manager, then open the APK.
3. Install and open **Secure Snap**.

## First run

1. On the home screen, tap **Start the helper**, turn on **Wireless debugging** and tap **Pair**. Open **Pair device with pairing code** and type the code into the Secure Snap notification. Pairing is needed once.
2. After each restart of the phone, turn Wireless debugging on and tap **Start** again. It can be turned off once the helper runs.
3. Turn on the watching switch on the home screen.
4. Open any protected app and use your normal screenshot buttons (power + volume down, three-finger swipe, etc.).
5. The capture appears in **Recent Captures**.

The app explains the same flow in **How it works**.

**With Shizuku instead:** choose **Settings → How Secure Snap gets access → Shizuku**, start Shizuku, then tap **Allow** in Secure Snap. The app picks Shizuku by itself when it is already installed. The same place has **Stop the helper** and **Stop Shizuku**; stopping Shizuku also stops it for other apps.

## Captures and storage

Settings → Captures chooses where new captures go:

- **Gallery** — pictures in `Pictures/Screenshots`, videos in `Movies/Secure Snap`, visible to gallery and other apps.
- **Secure Snap only** — private app storage, readable only by Secure Snap.

For existing app-only captures, use **Select** in Recent Captures (or long-press a thumbnail), choose the captures, then **Save to gallery** or **Delete**. Delete asks for confirmation.

## Screen recording

Tap **Record screen** on the home screen. You get 3 seconds to switch apps, then it records until you tap stop or 2 minutes pass. Pick 15, 20 or 30 frames a second in **Settings → Screen recording**.

Limits:

- Android 14 or newer.
- No sound.
- Up to 2 minutes per video.
- Protected streaming video (DRM) can't be recorded.
- Recording uses a lot of memory while it runs.
- So far recording has been tested on one phone, an OPPO with Android 17, and on Android 14 to 16 emulators.

## Updates

**Settings → Updates → Check for updates** asks GitHub for the latest release and shows its notes. **Check automatically** is off unless you turn it on, and then checks at most once a day when you open the app. The app never downloads or installs anything by itself; the button opens the release page in your browser.

Nothing about you or your captures is sent. GitHub sees your internet address, like any website you open.

## Privacy and security

- The internet permission is used only for the update check. Nothing is uploaded. Diagnostic reports leave the phone only when you send one yourself.
- Captures are local files; the app does not create an account or a cloud copy.
- Result notifications use `VISIBILITY_SECRET` and never contain the bitmap.
- The app's own window is `FLAG_SECURE` by default, so screenshots of the app are blocked. Turn this off in **Settings → Privacy → Allow screenshots of Secure Snap** if you need to screenshot the app.
- The built-in helper talks only to this phone's own Wireless debugging (127.0.0.1) and hands its connection only to Secure Snap. Its key stays in the app's private storage. To remove the access, delete Secure Snap under Wireless debugging → Paired devices.
- The helper (or Shizuku) runs capture code as the shell user. The app itself does not request root.

## Compatibility

| Android | API | Protected capture |
|---|---|---|
| 12 | 31 | **Not supported** |
| 12L | 32 | **Not supported** |
| 13 | 33 | **Not supported** |
| 14 | 34 | Works |
| 15 | 35 | Works |
| 16 | 36 | Works (tested on OPPO CPH2825 / ColorOS) |
| 17 | 37 | Works (tested on OPPO / ColorOS and the emulator) |

Android 12–13 refuse secure layers to every non-system uid, including root. `CAPTURE_BLACKOUT_CONTENT` is a signature permission; Shizuku runs as the shell user (uid 2000). The only options on 12–13 are Android 14+ or an LSPosed/Magisk module that removes `FLAG_SECURE`.

## Build from source

Requirements: JDK 17, Android SDK 36 (`compileSdk 36`).

```bash
./gradlew assembleDebug
./gradlew assembleRelease
```

On Windows use `gradlew.bat`. Release APKs are written to `app/build/outputs/apk/release/`.

Release signing reads `_working/release-keystore.properties` when present; that file and the keystore are intentionally **not** committed. Without them, the release build falls back to the debug key. Maintainers must keep the private release key backed up: losing it prevents future updates over an installed release.

## Project layout

```
app/                         Android app (Compose, minSdk 31, targetSdk 36)
  src/main/java/.../
    MainActivity.kt          Home, settings, capture list, multi-select, viewer
    CaptureService.kt        Shell helper: logcat/key triggers, screen capture
    HelperAccess.kt          The chosen way to get shell access; everything else uses only this
    OwnAccess.kt             Built-in helper: connection to the shell processes
    ShizukuAccess.kt         The same through Shizuku
    HelperMain.kt            Entry point of the built-in helper's shell processes
    HelperProvider.kt        Where those processes hand over their connection
    AdbClient.kt             Pairing and one shell command over Wireless debugging
    Connector.kt             Finds Wireless debugging and starts the helper
    PairingService.kt        Pairing code notification
    ConnectActivity.kt       Helper setup screen
    LogcatWatcher.kt         Foreground watcher service and trigger validation
    SnapClient.kt            App-side helper connection and capture entry point
    CaptureStore.kt          Gallery / private storage for pictures and videos, thumbnails
    Recorder.kt              Screen recording state and settings
    UpdateChecker.kt         Release check and release note text
    UpdateScreen.kt          Updates settings and the Home update card
    Diagnostics.kt           Local event log and the report text
    ReportScreen.kt          Report steps, preview with email, share and copy
    CaptureStatus.kt         Last capture result for failure recovery
    SnapNotifier.kt          Result and failure notifications
    WatcherTileService.kt    Quick Settings tile
    WatcherWidget.kt         Home-screen widget
    Theme.kt                 Material 3 Light / Dark / Material You
_working/                    Compatibility harness, mockup, test target app
AGENTS.md                    Detailed engineering handover and history
```

## How it works

- The app starts a foreground watcher and asks the built-in helper or Shizuku to run `CaptureService` as the shell user.
- The helper watches logcat for screenshot actions and the power/volume-down key combo, checks that the focused window is secure, then captures it.
- The capture is streamed back over a pipe and written either to MediaStore or private storage.
- On Android 14+ the helper reaches `WindowManagerService.captureDisplay`; on Android 17 (API 37) it uses `IWindowManager.screenCapture` with `ScreenCaptureParams`.
- Log triggers are accepted only from trusted system uids/system apps, and known false-positive logs (IME screenshot, media scanner, vendor sensor logs, notifications) are filtered.

## Known limitations

- Android 12–13 cannot capture protected screens; the app states this instead of implying root will fix it.
- The helper or Shizuku must be running, and started again after each restart of the phone; developer options and Wireless debugging must stay available.
- OEM screenshot implementations and log formats vary. The power + volume-down key fallback covers devices whose logs are not usable.
- Screenshots taken less than about 1.5 seconds apart may be saved as one capture.
- Video that an app protects (Netflix, Hulu and similar) can't be captured. The app says so instead of failing silently where the phone reports the refusal.
- Samsung (One UI 6.1 to 9): automatic capture was fixed in 0.1.2 and confirmed by a user on a Galaxy S26 Ultra (Android 17, One UI 9). Another user reports that screenshots work on a Galaxy Z Flip 5 (Android 17, One UI 9).
- Xiaomi with HyperOS on Android 15: protected screens can't be captured. The system itself refuses, and the app can't get around it. Confirmed on a Xiaomi 14 (HyperOS 2). A user with a Poco X6 Neo (HyperOS 3) reports that it does not work there either.
- The app is not distributed on Google Play.

## Use responsibly

Secure Snap is for saving your own information, such as your own accounts, tickets and records. Apps block screenshots for a reason, so respect other people's privacy, the terms of the apps you use, and the law where you live. You are responsible for what you capture. The app comes with no warranty.

## Licence

Copyright (C) 2026 Sazen Labs. Secure Snap is free software under the [GNU General Public License v3.0](LICENSE): you may use, study, share and change it, and any version you distribute must stay under the same licence with its source available.

## Credits

- [Shizuku](https://github.com/RikkaApps/Shizuku) by RikkaApps, used for shell-level capture, and the model for the built-in helper.
- [libadb-android](https://github.com/MuntashirAkon/libadb-android) (GPL-3.0-or-later or Apache-2.0), the reference for the pairing code, and [spake2-java](https://github.com/MuntashirAkon/spake2-java) (LGPL-3.0).
- [Conscrypt](https://github.com/google/conscrypt) (Apache-2.0).
- Built with Jetpack Compose and Material 3.
