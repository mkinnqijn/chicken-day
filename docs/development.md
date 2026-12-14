# 项目结构与开发验证

## 代码位置

| 目录 | 职责 |
| --- | --- |
| `shared/src/commonMain` | Compose 页面和导航、课表实体、Room 迁移、备份、样式与同步协议。 |
| `shared/src/androidMain`、`androidApp` | Android 平台接线、应用入口、课表小组件、通知、云同步接入。 |
| `todo`、`glasense-ui` | Cresto Android 待办、其数据库与小组件，以及玻璃效果组件。 |
| `shared/src/iosMain`、`iosApp` | iOS 日程、SQLite 与系统接线，SwiftUI 宿主、WidgetKit 扩展、Swift 及 XCTest 验收。 |
| `shared/src/desktopMain`、`desktopApp` | Windows 待办、系统集成、桌面窗口与打包入口。 |
| `supabase` | 同步后端迁移、回滚和临时实例测试。 |
| `.github/workflows`、`.github/scripts` | GitHub Actions 与运行时诊断收集。 |

## Codex Cloud 和 GitHub Actions

在 Codex Cloud 打开 `mkinnqijn/chicken-day` 后，先核对分支、基线提交及工作区状态。默认通过 GitHub Actions 编译、打包和测试。面向 `main` 的 PR，以及推送到 `main` 或 `codex/cross-platform`，都会触发 Chicken Day CI。也可在 GitHub 的 **Actions → Chicken Day CI → Run workflow** 选择要验证的分支。Android、iOS、Windows 和 Supabase 分别使用标准 GitHub 托管运行器。

```bash
gh workflow run cloud-sync-checks.yml --repo mkinnqijn/chicken-day --ref main
gh run list --workflow cloud-sync-checks.yml --branch main
gh run watch <run-id> --exit-status
gh run view <run-id> --log-failed
gh run download <run-id> --dir artifacts
```

在 GitHub 运行页面选择对应提交后，**Artifacts** 可下载包、报告和截图。失败时先检查 job 的第一条失败信息，再结合该次报告复现。iOS 可以在 Xcode 打开 `.xcresult` 查看 UI 测试步骤，并用录屏检查过渡动画。Windows 截图由现有 Compose 测试生成。Android 日志包含模拟器 Logcat。工作流的测试与截图使用干净的模拟器与临时资料库。

## 本地开发

新检出可运行 `git clone https://github.com/mkinnqijn/chicken-day.git`。已有检出可在仓库根目录运行 `git remote set-url origin https://github.com/mkinnqijn/chicken-day.git` 更新远程地址。

Gradle 模块共用 JDK 21、Android SDK 37 和 Gradle Wrapper。将 SDK 配置在 `ANDROID_HOME` 或本机的 `local.properties` 中。Android Studio 可直接打开仓库根目录。Windows 使用 `gradlew.bat`，macOS 和 Linux 使用 `./gradlew`。

### Android

```bash
./gradlew :androidApp:assembleDebug :androidApp:testDebugUnitTest :todo:testDebugUnitTest :shared:testAndroidHostTest
./gradlew :androidApp:connectedDebugAndroidTest
```

运行设备测试时先启动 Android 11+ 模拟器，或连接已启用 USB 调试的设备。使用 ABI 对应的 APK。APK 在 `androidApp/build/outputs/apk/debug/`。调试构建使用 `com.mkinnqijn.chickenday.dev`。需要保留同签名的设备内数据时，复用本机 Android 调试密钥。

<a id="android-ci-signing"></a>
#### 安卓云端测试包签名

手机性能验收使用 `:androidApp:assembleOptimized` 生成的优化包，与原调试版使用相同的 `.dev` 包名。模拟器先用 Debug 版跑完整交互测试，再安装优化包，检查四个底部页面并将帧统计保存到 `optimized-frames.txt`。iOS 真机 IPA 使用 Release 配置。

固定签名只用于默认分支 `main` 的下载包，不用于正式发布。CI 的本地调试、模拟器测试和 PR 不需要私钥。没有配置时继续产出临时签名的 `android-optimized-apks` 和 `android-debug-apks`；只配置一半或签名校验失败时停止发布，不误发临时包。

1. 在自己控制的电脑上生成一份专用测试密钥，使用强密码和别名 `androiddebugkey`。不要复用上架密钥或将密钥提交进任何仓库。保留一份加密备份；换密钥后，已有安装无法直接覆盖更新。
   ```sh
   keytool -genkeypair -storetype PKCS12 -keystore chicken-day-ci.p12 -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Chicken Day CI Test"
   ```
2. 在 GitHub 仓库 **Settings → Secrets and variables → Actions** 下添加两个 Repository secrets：`CHICKEN_ANDROID_TEST_KEYSTORE_B64`（上一步文件的 Base64 内容）和 `CHICKEN_ANDROID_TEST_KEYSTORE_PASSWORD`（密钥库密码，私钥密码与之相同）。使用已登录并有权限的 GitHub CLI 时，可在电脑上直接运行：
   ```sh
   base64 < chicken-day-ci.p12 | tr -d '\r\n' | gh secret set CHICKEN_ANDROID_TEST_KEYSTORE_B64 --repo mkinnqijn/chicken-day
   gh secret set CHICKEN_ANDROID_TEST_KEYSTORE_PASSWORD --repo mkinnqijn/chicken-day
   ```
   PowerShell 中，第一条可改用 `[Convert]::ToBase64String([IO.File]::ReadAllBytes((Resolve-Path chicken-day-ci.p12).Path)) | gh secret set CHICKEN_ANDROID_TEST_KEYSTORE_B64 --repo mkinnqijn/chicken-day`。不要把密钥或密码发到聊天里。
3. 在 GitHub Actions 的 **Chicken Day CI** 对 `main` 运行构建。从 `android-upgradeable-apks` 取设备对应 APK；每个包都会验证签名，运行摘要会显示公开的证书 SHA-256。前后两次摘要指纹应一致，真机验收可先建一条测试待办，再覆盖安装第二个包，检查该待办仍在。

### iOS

在 Apple Silicon Mac 上使用 Xcode 26、JDK 21 和 Android SDK 37，打开 `iosApp/iosApp.xcodeproj` 并选择 `iosApp` scheme。选择 iPhone 模拟器即可运行或从 Xcode 执行 UI 测试。

```bash
./gradlew :shared:iosSimulatorArm64Test --no-parallel --max-workers=1
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -destination 'platform=iOS Simulator,id=<simulator-udid>' CODE_SIGNING_ALLOWED=NO test
swiftc iosApp/ShiguangWidgets/WidgetData.swift iosApp/Tests/WidgetSnapshotTests.swift \
  -o /tmp/chicken-day-widget-tests
/tmp/chicken-day-widget-tests
```

用 `xcrun simctl list devices available` 查询模拟器 UDID。iOS 设备和扩展在签名配置中使用同一个 App Group。验证真机小组件的刷新、跳转和系统权限时，使用已获授权的签名设备。

### Windows

```powershell
.\gradlew.bat :desktopApp:run
.\desktopApp\packaging\quiet-gradle.ps1 :shared:desktopTest :desktopApp:createDistributable
.\desktopApp\packaging\package.ps1 -UseBuiltImage -Iscc 'C:\Tools\Inno Setup 6\ISCC.exe'
```

使用 Windows x64、PowerShell 7 和 [Windows 打包依赖](windows.md#开发环境和构建)。安装包和 ZIP 生成于 `dist/windows/`。

## Supabase

默认构建可以离线使用。已配置自有项目的 Android APK 和 iOS IPA 可以使用仓库变量 `CHICKEN_SUPABASE_URL` 和 `CHICKEN_SUPABASE_PUBLISHABLE_KEY`。变量应提供 HTTPS 项目地址和 `sb_publishable_` 公钥，这两项会写入客户端产物。Windows 通过桌面选项或进程环境变量配置。需要本地联调时使用独立 Supabase 测试实例。迁移、RLS、测试用例和回滚见 [云端同步说明](cloud-sync.md)。
