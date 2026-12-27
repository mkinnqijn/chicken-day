# 鸡的一日

把课表、待办和当天日程放在一起。Android、iOS 和 Windows 均可离线使用，也可连接自有 Supabase 项目，在同一账号的设备间同步。

| 平台 | 应用与系统入口 |
| --- | --- |
| Android 11+ | 日程、课程表、总览、设置。支持桌面课表与待办小组件、系统日历和提醒。 |
| iOS 16+ | 日程编辑、课程表、总览、设置。支持 WidgetKit、系统日历、提醒和图片 AI 识别。 |
| Windows 10/11 x64 | 同一套课表与日程数据契约。支持托盘、全局快捷键、系统通知和独立桌面小组件。 |

## 下载和验收

在 GitHub Actions 选择对应提交的运行记录，登录后从 **Artifacts** 下载。产物有保留期限，运行日志在对应 job 中可浏览和下载。[Chicken Day CI](https://github.com/mkinnqijn/chicken-day/actions/workflows/cloud-sync-checks.yml)

| Artifact | 内容 |
| --- | --- |
| `android-upgradeable-apks` | `main` 配置固定测试签名后提供，使用 R8 优化并保留原测试版包名。一般手机选 arm64-v8a，x64 模拟器选 x86_64。 |
| `android-optimized-apks` | 未配置固定签名时提供的临时签名优化包，可用于独立测试设备。 |
| `android-debug-apks` | 临时签名调试 APK，用于 PR、分支和未配置固定签名时的构建。 |
| `android-reports` | 单元测试、模拟器 UI 测试报告，四个主页面及待办编辑器截图，构建日志与 Logcat。 |
| `ios-simulator-app` | Apple Silicon iOS 模拟器应用 ZIP。 |
| `ios-unsigned-ipa` | 含 WidgetKit 扩展的 Release 版未签名 IPA。真机使用前需要以有效签名和 App Group 授权对应用及扩展签名。 |
| `ios-reports` | Kotlin 测试报告、Swift 小组件测试、XCTest 结果包、交互截图、动画录屏及编译日志。 |
| `windows-x64-packages` | 内置 Java 运行环境的 EXE 安装包、便携 ZIP 及 SHA-256 校验和。 |
| `windows-reports` | 桌面测试报告、Compose 页面截图、构建和打包日志。 |
| `supabase-test-logs` | 临时 Supabase 实例的迁移、RLS、邮件认证、Storage 和 Realtime 验证日志。 |

反复更新测试版时请始终选同一签名的 `android-upgradeable-apks`。从不同签名的同包名旧版迁移时，先导出备份，再卸载旧版、安装新版并恢复备份；以后可覆盖安装。同包名、签名和版本号仍须满足 Android 的更新条件。见[安卓测试签名配置](docs/development.md#android-ci-signing)。

## 开发

默认在 Codex Cloud 编辑和提交，在 GitHub Actions 编译、打包和运行测试。本地也可用 Android Studio、Xcode 或 Windows 开发和验证。环境、命令、模块及 CI 入口见下列文档。

- [项目结构与开发验证](docs/development.md)
- [Windows 开发、安装和桌面集成](docs/windows.md)
- [Supabase 配置、迁移和回滚](docs/cloud-sync.md)
- [Codex 和其他代码代理的仓库指南](AGENTS.md)

## 迁移已有数据

- 从原课程表应用导出课表文件或完整备份，再通过鸡的一日「课表转换」导入文件，或通过「备份与恢复」恢复备份。
- 从 Cresto 导出待办备份，再通过「待办备份与恢复」导入。识别服务的 API 设置可在新设备上重新配置。
- 切换应用后，从系统小组件选择器重新添加对应的课表和待办小组件。Windows 桌面版也支持整库备份。

## 来源与许可

- 课程表采用 [shiguangschedule personal-android](https://github.com/mkinnqijn/shiguangschedule/tree/personal-android)，基线提交为 `20b44dc970ec1e913c277b94d7fd4bc71b80c5b0`。[项目原作者及贡献者](https://github.com/XingHeYuZhuan/shiguangschedule/graphs/contributors)
- 待办沿用 [Cresto personal](https://github.com/mkinnqijn/Cresto/tree/personal) 的个人改动和 [Cresto feature/widget](https://github.com/mkinnqijn/Cresto/tree/feature/widget) 的小组件及配套数据能力，基线分别为 `a768bbf679c2dbaefa62d98f6af0bff7db2c1017` 和 `2a629489d7e4c5c2420bf2cf369b4e4ee098f24d`。[Cresto 原项目](https://github.com/nevodev/cresto)
- 应用图标使用 zzrooster Desktop 的 `assets/zzrooster.png` 初始整鸡素材。
- 课程表和待办的许可证分别保存在 [LICENSE](LICENSE) 和 [todo/LICENSE](todo/LICENSE)。待办及 Glasense 的第三方声明见 [todo/THIRD_PARTY_NOTICES.md](todo/THIRD_PARTY_NOTICES.md)。
