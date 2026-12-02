# 鸡的一日

Android 日程应用。底部四页依次是日程首页、课程表页、一日安排页和设置页。课程和待办使用各自的原有数据库及小组件，首页读取两边的数据。

## 构建

使用 JDK 21 和 Android SDK 37。应用支持 Android 11 及以上。

```powershell
.\gradlew.bat :androidApp:assembleDebug :androidApp:testDebugUnitTest :todo:testDebugUnitTest
```

APK 生成于 `androidApp/build/outputs/apk/debug/`。当前工程使用独立应用 ID `com.mkinnqijn.chickenday`，调试构建使用 `.dev` 后缀。

## 迁移已有数据

- 在原课程表应用导出课表文件或完整备份，在鸡的一日的设置中进入课表转换，导入文件或恢复备份。
- 在原 Cresto 导出待办备份，在鸡的一日的设置中选择「待办备份与恢复」。文字和图片识别的 API 设置可在同一设置页重新配置。
- 切换应用后，在 Android 桌面的小组件选择器中添加鸡的一日的课表和待办小组件。

云端同步的构建配置、协议、迁移及回滚步骤见[云端同步文档](docs/cloud-sync.md)。

## Windows 桌面版

Windows 10/11 x64 可使用带运行环境的 EXE 安装包或便携 ZIP。桌面版提供左侧四页导航、独立小组件、托盘、系统通知和全局快捷键。数据保存在当前用户的 AppData 中。

使用 JDK 21 与 Android SDK 37，运行 `.\gradlew.bat :desktopApp:run`。通过 `desktopApp/packaging/package.ps1` 可生成 `dist/windows/` 下的安装包和便携包。开发环境、低负载构建命令、功能对照、同步及备份说明见 [Windows 桌面版文档](docs/windows.md)。

## 来源与许可

- 课程表采用 [shiguangschedule personal-android](https://github.com/mkinnqijn/shiguangschedule/tree/personal-android)，基线提交为 `20b44dc970ec1e913c277b94d7fd4bc71b80c5b0`。[项目原作者及贡献者](https://github.com/XingHeYuZhuan/shiguangschedule/graphs/contributors)
- 待办沿用 [Cresto personal](https://github.com/mkinnqijn/Cresto/tree/personal) 的个人改动和 [Cresto feature/widget](https://github.com/mkinnqijn/Cresto/tree/feature/widget) 的小组件及配套数据能力，基线分别为 `a768bbf679c2dbaefa62d98f6af0bff7db2c1017` 和 `2a629489d7e4c5c2420bf2cf369b4e4ee098f24d`。[Cresto 原项目](https://github.com/nevodev/cresto)
- 应用图标使用 zzrooster Desktop 的 `assets/zzrooster.png` 初始整鸡素材。
- 课程表和待办的许可证分别保存在 [LICENSE](LICENSE) 和 [todo/LICENSE](todo/LICENSE)。待办及 Glasense 的第三方声明见 [todo/THIRD_PARTY_NOTICES.md](todo/THIRD_PARTY_NOTICES.md)。
