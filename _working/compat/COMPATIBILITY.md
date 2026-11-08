# Secure Snap compatibility matrix

Goal: find out on which Android versions and devices protected-screen capture works.
Every run uses the same deterministic target instead of a bank or streaming app.

## Method

- `_working/securetarget` is a tiny app with two screens: `SecureActivity` sets
  `FLAG_SECURE` (green), `ControlActivity` does not (blue). The screen shows a live clock,
  so a capture is provably fresh.
- The probe starts Shizuku through adb, grants Secure Snap access, opens `SecureActivity`,
  then clicks the one-shot screenshot tile (`SnapTileService`). That path calls the same
  `CaptureService.capture()` the watcher uses, without depending on a brand's log line.
- The resulting PNG is pulled back and measured: mean luma, centre pixel colour and size.
  A refused capture produces no file; a black capture would show luma near 0.
- Harness: `_working/compat/run-device.ps1 -Serial <adb-serial> [-Label <name>]`.
  Results append to `_working/compat/out/results.jsonl`.

## Results

| Android | API | Device / image | Capture | Evidence |
|---|---|---|---|---|
| 12 | 31 | not run | **Refused by design** | AOSP 12 `SurfaceFlinger.cpp` / `IWindowManager.aidl` confirm the same limits as 13 |
| 13 | 33 | AOSP `google_apis` x86_64 emulator | **Refused** | `IllegalStateException: The system refused to capture this screen…` |
| 13 | 33 | Realme RMX3491 (Realme UI) | **Refused** | secure window detected, capture refused by SurfaceFlinger; no file saved |
| 14 | 34 | AOSP `google_apis` x86_64 emulator | **Works** | 1080x2400 PNG, luma 85.3, full `SECURE TARGET` screen |
| 15 | 35 | AOSP `google_apis` x86_64 emulator | **Works** | 1080x2400 PNG, luma 85.3, full `SECURE TARGET` screen |
| 16 | 36 | OPPO CPH2825 (ColorOS) | **Works** | 1256x2760 PNG, luma 92.1, 93.4% pixel match to the target's green |
| 17 | 37 | AOSP `google_apis_playstore` x86_64 emulator | **Works** | 1080x2400 PNG, luma 85.4, 98.8% pixel match to the target's green |

Notes:

- Android 13 fails on **stock AOSP**, so the POCO result is not a MIUI quirk: SurfaceFlinger
  refuses secure layers unless the calling uid is 1000/1003 or holds
  `CAPTURE_BLACKOUT_CONTENT`. Shizuku runs the helper as uid 2000 (shell).
- Realme RMX3491 (Android 13, Realme UI) reproduced the same refusal: the watcher detected the
  protected window, triggered from the vendor screenshot service (uid 10209, a system app, so it
  passed the trigger allowlist), and the capture was refused with the documented SurfaceFlinger
  message. No `Secure_*` file was created; non-secure screens were skipped.
- Android 14, 15 and 16 all capture the protected window with its full content, which confirms
  the Android 14+ `IWindowManager.captureDisplay` path works on AOSP and on ColorOS.
- The OPPO run used the build already installed there (2026-11-03), not the freshly compiled
  APK: the phone's copy is signed with a debug key this machine no longer has. The source has
  not changed since that build.
- Android 17 replaced the API. The helper now uses the API 37 binder path
  `IWindowManager.screenCapture(ScreenCaptureParams, IScreenCaptureCallback)` and captures the
  protected window with full content (98.8% target green). The old
  `ScreenCapture$CaptureArgs$Builder` lookup no longer exists on 17 and is only used on 14-16.
- Android 12 and 13 share the same `SurfaceControl.captureDisplay` path, so 12 is expected to
  refuse in the same way (not run).

## Android 12-13: why there is no app fix

- SurfaceFlinger's `hasCaptureBlackoutContentPermission()` (AOSP 12 and 13) allows only
  `AID_GRAPHICS` (1003), `AID_SYSTEM` (1000), or a caller holding
  `android.permission.CAPTURE_BLACKOUT_CONTENT` (signature). **uid 0 is not on that list**, so
  Shizuku in root/Sui mode does not pass by itself.
- Android 12.0, 12.1, 13.0 and 13 QPR `IWindowManager.aidl` have no `captureDisplay`; there is
  no system-server proxy that would run the capture as uid 1000. `requestAssistScreenshot` and
  `snapshotTaskForRecents` both redact secure layers.
- Rootless alternatives tested earlier (POCO, 2026-11-03) all return black or an empty file:
  `screencap`, MediaProjection, `screenrecord`, virtual displays, accessibility screenshot.
- The only working routes are an OS-level module that removes `FLAG_SECURE` (LSPosed, Magisk)
  or moving to Android 14+. The app now states this in Settings and in the capture error.

## Android 17 work

API 37 replaced the whole capture API. The helper detects it and uses the new binder path:

1. Builds `ScreenCaptureParams`. The constructor order on the image is
   `(displayId, secureContentPolicy, pixelFormat, captureMode, protectedContentPolicy,
   useDisplayInstallationOrientation, preserveDisplayColors, includeSystemOverlays)`, with
   `SECURE_CONTENT_POLICY_CAPTURE` and `PROTECTED_CONTENT_POLICY_CAPTURE` both `1` and
   `CAPTURE_MODE_NONE = 0`.
2. Calls `IWindowManager.screenCapture(params, callback)`. The service is obtained from
   `ServiceManager.getService("window")`; `WindowManagerGlobal.getWindowManagerService()` throws
   `ApplicationSharedMemory not initialized` inside a Shizuku helper.
3. The callback must be a real `Binder` that also satisfies the AIDL parameter type. A
   `java.lang.reflect.Proxy` implements `IScreenCaptureCallback` and returns the Binder from
   `asBinder()`. Transaction `1` is `onSuccess(ScreenCaptureResult)` (after
   `enforceInterface`), `2` is `onFailure(int)`.
4. `ScreenCaptureResult.getHardwareBuffer()` is turned into a Bitmap with
   `Bitmap.wrapHardwareBuffer`.

The 14-16 path is unchanged (`ScreenCapture$CaptureArgs$Builder` +
`IWindowManager.captureDisplay`), with hidden-API exemptions and builder/listener discovery kept
as fallbacks for future releases.

Verified 2026-11-07: API 37 captures the protected window (98.8% target green) and API 34 still
captures it after the change (91.4%).

## Harness notes

- The tile is only bound after the shade has been opened once, so the probe runs
  `cmd statusbar expand-settings` before `click-tile`.
- `sys.boot_completed` can be 1 while PackageManager/StorageManager are still starting; the
  probe waits until `pm list packages` returns more than 100 entries and retries installs for
  up to two minutes ("device is still booting").
- The probe reads captures from both `Pictures/Screenshots` and app-private `files/captures`
  (through `run-as`), so it works with either storage mode. Existing captures are never deleted;
  it compares before/after listings instead.
- On phones the app may already be installed with a different signing key. The probe keeps
  that install instead of uninstalling (and losing the watcher state); use `-SkipInstall` to
  avoid the attempt entirely.
- Shizuku 13.6 on the OPPO has `extractNativeLibs=false`, so `<pm path>/lib/<abi>/libshizuku.so`
  does not exist and the starter must be unpacked from the APK:
  ```
  adb pull <base.apk> shizuku.apk
  tar -xf shizuku.apk lib/arm64-v8a/libshizuku.so
  adb push lib/arm64-v8a/libshizuku.so /data/local/tmp/shizuku_starter
  adb shell chmod 755 /data/local/tmp/shizuku_starter
  adb shell /data/local/tmp/shizuku_starter
  ```

## Running on another phone

1. Connect the phone, enable USB debugging, authorize the computer.
   `adb devices -l` must list it.
2. Build the current app offline (see `AGENTS.md`), then run:
   ```
   powershell -ExecutionPolicy Bypass -File "E:\Secure Snap\1 Code\_working\compat\run-device.ps1" -Serial <serial> -Label <phone-name>
   ```
3. The script installs Shizuku 13.6, the app and the target, starts Shizuku via adb, taps
   through the Shizuku consent dialog, captures the secure screen and prints one JSON line.
4. Android 12-13 will fail; that is a platform limit, not a setup problem (root does not help
   either, see above). A pass there would mean the phone runs a module that removes
   `FLAG_SECURE` or a vendor backport of the API 34 capture path.

## Recreating the emulators

```
powershell -ExecutionPolicy Bypass -File "_working\compat\download-images.ps1" -Versions android-34,android-35,android-36
```

Images are kept off the C: drive: `ANDROID_AVD_HOME=E:\AndroidAvd` (the default AVD data
partition needs 12 GB and C: is small). Create an AVD with `avdmanager` and boot headless:

```
$env:ANDROID_AVD_HOME='E:\AndroidAvd'
$env:JAVA_HOME='C:\Program Files\Zulu\zulu-17'
echo no | E:\Studio\cmdline-tools\latest\bin\avdmanager.bat create avd -n api34 -k "system-images;android-34;google_apis;x86_64" -d pixel_6
E:\Studio\emulator\emulator.exe -avd api34 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -no-snapshot -port 5558
```

Shizuku 13.6 does not ship `start.sh`; the starter is the app's native library:

```
adb shell <pm path base.apk with /base.apk replaced by /lib/<abi>/libshizuku.so>
```
