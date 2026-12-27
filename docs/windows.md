# 鸡的一日 Windows 桌面版

## 安装与卸载

在 Windows 10/11 x64 上运行 `ChickenDay-1.0.0-windows-x64-setup.exe`。安装程序随附 Java 运行环境，可安装到当前用户目录。开始菜单中的「鸡的一日」打开主窗口。Windows「设置 → 应用 → 已安装的应用」可卸载程序。卸载程序清理本版本创建的快捷方式、协议、备份文件关联，以及仍然指向该安装目录的登录启动项。个人资料保存在 `%LOCALAPPDATA%\ChickenDay`，升级或卸载后仍可使用。

便携版 `ChickenDay-1.0.0-windows-x64-portable.zip` 应完整解压后运行其中的 `ChickenDay.exe`。同一 Windows 用户默认读取同一资料目录。需要独立资料库时可在启动前设置 `CHICKENDAY_DATA_DIR`。仅使用解压版时，双击旁边的 `ChickenDay-Register.exe`，可为当前用户注册开始菜单、通知与备份文件入口。移动便携目录后重新运行该向导。可在 Windows「已安装的应用」中卸载「鸡的一日便携版系统集成」。已安装正式版时，系统入口由正式版管理。

## 桌面操作

| 页面 | 操作 |
| --- | --- |
| 日程 | 分组、置顶、旗标、当前分组内按标题搜索、排序、多选、复制、合并、子事项、重复、提醒以及最近删除。底部编辑器顶部提供文字和图片识别，并可展开高级选项。日期和时间用选择器，重复待办可选只改这次或改整个系列。 |
| 课程表 | 按周看课、切换课表、查看课程与节次。课表管理、作息、单双周、组合时间表、节假日、壁纸和自定义配色沿用共享页面。 |
| 总览 | 默认显示所选日期的一周。有待办的日期带圆点。从列表顶端向上滚动展开月历，向下滚动收起。拖动日历、使用 Shift＋滚轮或点击箭头翻月。焦点在日历内时也可使用 Page Up／Page Down。当天课程与待办按时间合并，全天排在前面。 |
| 设置 | 课程转换、课程 ZIP/WebDAV、日程 JSON 导入预览、待办识别 API、主题、通知、语言、云账号和首次同步备份。左下角「桌面选项」提供整库备份、启动行为和快捷键配置。 |

窗口内 Ctrl+1 至 Ctrl+4 对应上述页面。Ctrl+N 新建待办，Ctrl+F 搜索。托盘菜单可显示或隐藏窗口、打开今天、新增事项、控制提醒、打开小组件和退出。分组可用鼠标拖动行尾手柄，也可聚焦手柄后按 Alt＋上／下。已有分组菜单仍提供上移和下移。默认全局快捷键为 Ctrl+Alt+J 打开、Ctrl+Alt+H 显隐、Ctrl+Alt+N 新增、Ctrl+Alt+D 查看今天。可在「桌面选项 → 快捷键」修改，注册冲突会列出具体组合。开机启动默认关闭。

左下角「桌面小组件」可独立显示。右上角的视图选择器提供今日安排、下一节课、紧凑课表、课程列表、今明两天和待办列表。开启逾期待办显示后，逾期区排在今天之前。跨日事项在日期范围内归到今天，展示日期范围、时间段与地点。完成后保留三分钟供撤销。已完成行的垃圾桶只隐藏这一次完成，保留原待办和同步记录。小组件使用主库和课程派生缓存，支持调整大小、置顶、点击详情、完成及新增待办。主窗口和小组件分别保存位置，原显示器断开后移回可见屏幕。使用系统标题栏、系统缩放与 Windows 对齐布局。Windows 支持时请求 DWM 系统背景材质，页面使用 Cresto 主题色。

## 窗口布局与交互

主窗口默认 1120 × 740 个逻辑像素。左栏始终显示四个主页面，窗口窄于 800 个逻辑像素时收窄。总览的日历始终在课程与待办列表上方，窄窗口同样支持展收。编辑时可用 Tab 切换控件、Ctrl＋Enter 保存及 Esc 关闭。深浅色主题使用现有 Cresto 配色。小组件默认 360 × 450，可单独缩放、移动和置顶。

## 开发环境和构建

使用 Windows x64、JDK 21、Android SDK 37 和仓库 Gradle Wrapper。完整工程仍配置 Android 模块。如 SDK 未自动发现，在本机设置 `ANDROID_HOME` 或未跟踪的 `local.properties`。首次构建需访问 Gradle、Google Maven 和 Maven Central。Compose 打 Windows 应用镜像时会检查 WiX 3 工具，可通过 `WIX_PATH` 指向含 `candle.exe` 与 `light.exe` 的目录。EXE 安装向导使用 Inno Setup 6 编译器。项目附带与 6.7.4 对应的简体中文语言文件。

```powershell
# 开发运行
.\gradlew.bat :desktopApp:run

# 单逻辑核、单 Gradle worker、串行、低于正常优先级
.\desktopApp\packaging\quiet-gradle.ps1 :shared:desktopTest :desktopApp:createDistributable
.\desktopApp\packaging\quiet-gradle.ps1 :androidApp:assembleDebug :androidApp:testDebugUnitTest :todo:testDebugUnitTest

# PowerShell 7+，在已有镜像上打安装包和便携包
.\desktopApp\packaging\package.ps1 -UseBuiltImage -Iscc 'C:\Tools\Inno Setup 6\ISCC.exe'
```

可执行镜像在 `desktopApp/build/compose/binaries/main/app/ChickenDay/`。安装包与 ZIP 在 `dist/windows/`。发布构建需要另行提供签名证书才能签名。

## 模块与数据

`desktopApp` 是 JVM 入口和打包模块。`shared` 新增 `desktop` JVM target，复用公共 Room 课程实体、DAO、迁移、课程设置 ViewModel、备份、课程网格、颜色、Wire 样式、Koin 与 Ktor。桌面平台源集 `shared/src/desktopMain` 提供 AppData、DPAPI、日历文件、文件选择器、图片裁剪、WinRT OCR 和通知、Win32 热键、数据仓库及桌面布局。AI 提取器和识别结果类型直接编译自现有 Android 模块中的平台无关源码。独立桌面入口无需修改 iOS 工程文件。

| Android / iOS | Windows 对应实现 |
| --- | --- |
| 课程 Room v7、DataStore、Wire 样式 | 相同实体、迁移、样式和课表转换仓库，SQLite 使用 bundled driver。 |
| Android Room 待办 v32、iOS SQLite 待办 | 本地 SQLite，按相同列契约保存重复、日期、完成、软删除、分组、子事项和稳定同步 ID。 |
| 总览与周历 | 桌面侧栏、可展收的顶部月历、日期待办标记及按时序混排的课程与待办列表。 |
| Android Tiny、Compact、Vertical、DoubleDays 与今日待办，iOS WidgetKit | 独立可调大小的小组件，下一节、剩余课程、今明预览、逾期与未来待办。 |
| Android 通知和 iOS 本地通知 | 使用 Windows 通知计划队列，计划提交后由系统在应用关闭时投递。原生操作支持打开、延后十分钟、完成待办。持续提醒使用 Windows 提醒通知，强提醒使用系统提醒声音。系统权限、免打扰及睡眠会影响实际呈现。 |
| 系统日历写入 | 课程和待办生成或更新 ICS。若有默认日历客户端，会打开文件供确认。也可在 Outlook 等客户端手动选择 ICS 和目标日历后导入。自动导出只更新本机的日程 ICS 文件。 |
| 图片和文本识别 | 在日程设置配置 API 后，可在编辑器向文本模型发送文字，或把原图片文件发送给图像模型。核对并保存草稿后才写入待办。本机 OCR 作为高级选项单独提供。 |
| 账号、云合并和冲突历史 | 复用 v1 RPC、游标、幂等批次、三方合并、壁纸哈希、离线恢复及冲突导出。 |

`databases/main_app_database` 保存课程，`databases/todo_database` 保存待办。两者为事实来源。小组件课程缓存可以从主库重建。`files/` 保存 DataStore、样式、壁纸和云端检查点，`desktop.properties` 保存窗口与偏好。登录令牌和识别密钥通过当前 Windows 用户的 DPAPI 保护。不同 Windows 用户无法直接复用加密会话。

`*.chickenday` 完整备份包含同步记录、稳定 ID、课表壁纸、页面与桌面偏好。导入会更新备份内对应的记录，保留本地独有记录。旧的课表 ZIP、个性化课表 JSON 和 Cresto 待办 JSON 仍可导入。导入前把当前逻辑资料库写到 `backups/before-import-*.chickenday`，中断的整库导入会在下次启动时回滚。Windows 开机启动、账号会话、云服务绑定和识别密钥属于当前设备。课程数据库沿用 Room v7 的迁移。待办数据库按 Android 的原顺序执行 v25 至 v32 的迁移，包括旧月重复规则的字段转换。数据库升级前生成一致的 SQLite 快照，迁移后进行完整性和外键校验。整库导入上限为 128 MiB，既检查压缩包也检查解包总量。

在「桌面选项 → 服务」设置 Supabase 项目 HTTPS 地址及 publishable key，重启后在设置页登录同一账号。也支持在进程环境中设置 `CHICKEN_SUPABASE_URL` 和 `CHICKEN_SUPABASE_PUBLISHABLE_KEY`。无服务配置时可以离线使用。会话绑定本地资料库，首次合并前导出一致性备份。桌面程序留在托盘时持续监听和补拉，完全退出后在下次启动补拉。协议和后端部署细节见[云端同步说明](cloud-sync.md)。
