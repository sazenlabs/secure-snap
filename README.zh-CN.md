# Secure Snap（安全截图）

[English](README.md)

Secure Snap 是一款安卓应用，可以截取那些通常禁止截图的画面（`FLAG_SECURE`）。它通过内置助手或 [Shizuku](https://shizuku.rikka.app/) 获得所需权限，无需 Root。打开监听后，用平常的方式按截图键，就能保存安卓原本拒绝截取的受保护画面。

你截下的内容只留在你的手机上：没有账号，没有数据统计。联网仅用于检查应用更新。

## 功能

- **自动截取受保护画面** —— 打开监听后，在受保护的应用里用平常的方式截图。Secure Snap 会检测到这次截图，并保存受保护的画面。
- **手动截取** —— **5 秒后截取**会给你时间切换到想截的应用。
- **受保护标记** —— 截下的画面会被标记为受保护内容，并以双列画廊的形式显示。
- **相册或私有存储** —— 可以保存到 `Pictures/Screenshots`，也可以保存在应用私有存储中，相册类应用无法读取。
- **多选** —— 可以同时选择多张截图，把仅保存在应用内的文件保存到相册，或一起删除。
- **录屏** —— 在安卓 14 及以上版本录制屏幕，并在应用内播放录像。见[录屏](#录屏)。
- **检查更新** —— 查看是否有新版本，并阅读更新内容。见[更新](#更新)。
- **全分辨率查看器** —— 支持翻页、双击缩放和平移、分享，以及带确认提示的删除操作。
- **诊断报告** —— 「设置 → 反馈」里有针对各类问题的处理步骤，会显示确切的报告文本，并可通过邮件发送、分享或复制。日志在你主动开启前不会记录，你可以随时停止并删除日志。报告不包含图片，除非你主动打开，否则应用名称也会被隐藏。
- **Material 3 主题** —— 浅色、深色和壁纸取色（Material You）。
- **默认保护隐私** —— 应用自身窗口带有 `FLAG_SECURE`；可在「设置 → 隐私」中调整。通知中绝不包含截图图片。

## 系统要求

- 安卓 12 或更高版本（`minSdk 31`）。
- **截取受保护画面需要安卓 14 或更高版本。**安卓 12–13 无法截取 `FLAG_SECURE` 画面，即使有 Root 也不行；见[兼容性](#兼容性)。
- 开发者选项中的无线调试，以及启动助手时可用的 Wi-Fi。
- 无需其他应用。如果你已经在用 [Shizuku](https://shizuku.rikka.app/)，也可以改用它。

## 安装

1. 从 [Releases](https://github.com/sazenlabs/secure-snap/releases) 下载 `securesnap-<version>-release.apk`。
2. 允许你的浏览器或文件管理器安装未知应用，然后打开这个 APK。
3. 安装并打开 **Secure Snap**。

## 首次运行

1. 在主屏幕点按**启动助手**，打开**无线调试**，再点按**配对**。打开**使用配对码配对设备**，把配对码输入 Secure Snap 的通知中。配对只需要做一次。
2. 每次重启手机后，打开无线调试，再点按**启动**。助手运行起来后，就可以关掉无线调试。
3. 打开主屏幕上的监听开关。
4. 打开任意受保护的应用，用平常的截图方式截图（电源键＋音量减键、三指下滑等）。
5. 截下的画面会出现在**最近截取**中。

应用内的**使用方法**里也有同样的流程说明。

**改用 Shizuku：**选择「设置 → Secure Snap 如何获得权限 → Shizuku」，启动 Shizuku，然后在 Secure Snap 中点按**允许**。如果手机上已经装有 Shizuku，应用会自动选择它。同一位置还有**停止助手**和**停止 Shizuku**；停止 Shizuku 也会让其他应用无法继续使用它。

## 截图与存储

「设置 → 截取内容」决定新截取的内容保存在哪里：

- **相册** —— 图片保存在 `Pictures/Screenshots`，视频保存在 `Movies/Secure Snap`，相册和其他应用都能看到。
- **仅 Secure Snap** —— 保存在应用私有存储中，只有 Secure Snap 能读取。

对于已有的、仅保存在应用内的截图，在「最近截取」中点按**选择**（或长按缩略图），选中截图后选择**保存到相册**或**删除**。删除时会要求确认。

## 录屏

在主屏幕点按**录制屏幕**。你有 3 秒时间切换应用，随后开始录制，直到你点按停止，或录满 2 分钟。在「设置 → 录屏」中可以选择每秒 15、20 或 30 帧。

限制：

- 需要安卓 14 或更高版本。
- 没有声音。
- 每个视频最长 2 分钟。
- 受保护的流媒体视频（DRM）无法录制。
- 录制运行时会占用较多内存。
- 已在安卓 17 的 OPPO 手机，以及安卓 14 至 16 的模拟器上测试。

## 更新

「设置 → 更新 → 检查更新」会向 GitHub 查询最新版本并显示更新说明。**自动检查**默认关闭，打开后最多在你打开应用时每天检查一次。应用绝不会自行下载或安装任何内容；按钮只会在浏览器中打开版本发布页面。

关于你或你的截图的任何信息都不会被发送。GitHub 能看到你的 IP 地址，就像你打开任何网站时一样。

## 隐私与安全

- 联网权限仅用于检查更新。不会上传任何内容。诊断报告只有在你自己发送时才会离开手机。
- 截取的内容是本地文件；应用不会创建账号，也不会创建云端副本。
- 结果通知使用 `VISIBILITY_SECRET`，绝不包含图片本身。
- 应用自身窗口默认带有 `FLAG_SECURE`，因此无法截取应用本身的画面。如果你需要截取应用画面，可在「设置 → 隐私 → 允许截取 Secure Snap 的画面」中关闭这一项。
- 内置助手只与这部手机自身的无线调试（127.0.0.1）通信，并只把连接交给 Secure Snap。它的密钥保存在应用私有存储中。如需移除这一权限，在「无线调试 → 已配对设备」中删除 Secure Snap。
- 助手（或 Shizuku）以 shell 用户身份运行截取代码。应用本身不要求 Root。

## 兼容性

| 安卓版本 | API | 截取受保护画面 |
|---|---|---|
| 12 | 31 | **不支持** |
| 12L | 32 | **不支持** |
| 13 | 33 | **不支持** |
| 14 | 34 | 可以 |
| 15 | 35 | 可以 |
| 16 | 36 | 可以（已在 OPPO CPH2825 / ColorOS 上测试） |
| 17 | 37 | 可以（已在 OPPO / ColorOS 和模拟器上测试） |

安卓 12–13 会拒绝所有非系统 uid 读取受保护图层，包括 Root。`CAPTURE_BLACKOUT_CONTENT` 是签名权限；Shizuku 以 shell 用户（uid 2000）身份运行。在安卓 12–13 上，唯一的办法是升级到安卓 14 或更高版本，或使用能移除 `FLAG_SECURE` 的 LSPosed/Magisk 模块。

## 从源码构建

要求：JDK 17、Android SDK 36（`compileSdk 36`）。

```bash
./gradlew assembleDebug
./gradlew assembleRelease
```

在 Windows 上使用 `gradlew.bat`。Release APK 会生成到 `app/build/outputs/apk/release/`。

Release 签名会读取 `_working/release-keystore.properties`（如果该文件存在）；这个文件和密钥库有意**不**提交到仓库。没有它们时，Release 构建会回退到 debug 密钥。维护者必须备份好私有的 Release 密钥：丢失它将无法再覆盖更新已安装的 Release 版本。

## 项目结构

```
app/                         安卓应用（Compose，minSdk 31，targetSdk 36）
  src/main/java/.../
    MainActivity.kt          主页、设置、截图列表、多选、查看器
    CaptureService.kt        Shell 助手：logcat/按键触发、屏幕截取
    HelperAccess.kt          所选的 shell 权限获取方式；其余部分只通过它访问
    OwnAccess.kt             内置助手：与 shell 进程的连接
    ShizukuAccess.kt         通过 Shizuku 实现同样的功能
    HelperMain.kt            内置助手 shell 进程的入口
    HelperProvider.kt        这些进程交出连接的地方
    AdbClient.kt             通过无线调试配对并执行一条 shell 命令
    Connector.kt             查找无线调试并启动助手
    PairingService.kt        配对码通知
    ConnectActivity.kt       助手设置界面
    LogcatWatcher.kt         前台监听服务与触发验证
    SnapClient.kt            应用端的助手连接与截取入口
    CaptureStore.kt          图片和视频的相册/私有存储、缩略图
    Recorder.kt              录屏状态与设置
    UpdateChecker.kt         版本检查与更新说明文本
    UpdateScreen.kt          更新设置与主页更新卡片
    Diagnostics.kt           本地事件日志与报告文本
    ReportScreen.kt          报告步骤、预览，以及邮件、分享和复制
    CaptureStatus.kt         上次截取结果，用于失败恢复
    SnapNotifier.kt          结果与失败通知
    WatcherTileService.kt    快捷设置磁贴
    WatcherWidget.kt         主屏幕小组件
    Theme.kt                 Material 3 浅色 / 深色 / Material You
_working/                    兼容性测试框架、原型图、测试目标应用
AGENTS.md                    详细的工程交接说明与历史记录
```

## 工作原理

- 应用启动一个前台监听服务，并让内置助手或 Shizuku 以 shell 用户身份运行 `CaptureService`。
- 助手监听 logcat 中的截图操作和电源键＋音量减键组合，检查当前焦点窗口是否受保护，然后截取它。
- 截取的画面通过管道传回，并写入 MediaStore 或私有存储。
- 在安卓 14 及以上版本，助手调用 `WindowManagerService.captureDisplay`；在安卓 17（API 37）上，它使用带 `ScreenCaptureParams` 的 `IWindowManager.screenCapture`。
- log 触发只接受来自受信任系统 uid/系统应用的记录，已知的误报日志（输入法截图、媒体扫描、厂商传感器日志、通知）会被过滤。

## 已知限制

- 安卓 12–13 无法截取受保护画面；应用会如实说明这一点，而不是暗示 Root 能解决。
- 助手或 Shizuku 必须处于运行状态，手机每次重启后都要重新启动；开发者选项和无线调试必须保持可用。
- 如果你的手机上普通截图检测不起作用，请使用电源键＋音量减键。
- 两次截图之间请间隔 2 秒，否则它们可能被保存为一张。
- 应用保护的视频（Netflix、Hulu 等）无法截取。有些手机会报错，有些会保存一张黑图。
- 三星（One UI 6.1 至 9）：自动截取已在 0.1.2 中修复，并已由一位 Galaxy S26 Ultra（安卓 17，One UI 9）用户确认可用。在 Galaxy Z Flip 5（安卓 17，One UI 9）上同样可用。
- 安卓 15 的小米 HyperOS：无法截取受保护画面。系统本身会拒绝，应用无法绕过。已在小米 14（HyperOS 2）上确认。一位 Poco X6 Neo（HyperOS 3）用户也报告无法使用。
- 本应用不在 Google Play 上架。

## 请负责任地使用

Secure Snap 用于保存你自己的信息，例如你自己的账号、票据和记录。应用禁止截图自有其原因，因此请尊重他人的隐私、你所用应用的条款，以及你所在地的法律。你需要对自己截取的内容负责。本应用不提供任何担保。

## 许可证

版权所有 (C) 2026 Sazen Labs。Secure Snap 是 [GNU 通用公共许可证 v3.0](LICENSE) 下的自由软件：你可以使用、研究、分享和修改它，你分发的任何版本都必须保持同一许可证，并提供其源代码。

## 致谢

- RikkaApps 的 [Shizuku](https://github.com/RikkaApps/Shizuku)，用于 shell 级别的截取，也是内置助手的参照模型。
- [libadb-android](https://github.com/MuntashirAkon/libadb-android)（GPL-3.0-or-later 或 Apache-2.0），配对码部分的参照；以及 [spake2-java](https://github.com/MuntashirAkon/spake2-java)（LGPL-3.0）。
- [Conscrypt](https://github.com/google/conscrypt)（Apache-2.0）。
- 使用 Jetpack Compose 和 Material 3 构建。
