# 鸡的一日云端同步 v1

## 数据路径

各平台的界面和小组件继续使用本地数据库及偏好设置。课程数据库沿用版本 7，待办数据库沿用版本 32 的字段契约。同步只在待办库增加 `chicken_local_ids` 辅助表，原有字段、索引和本地编号保持原样。待办的系统日历事件编号与同步时间属于设备状态。`ZIP`、`WebDAV` 和待办 JSON 导入导出继续走原来的入口。

| 领域 | 同步记录 |
| --- | --- |
| 课表 | 课表、课程、排课周次、简称、配色、学期起始日期和周数 |
| 作息 | 单一作息、节次、组合作息、切换规则和课表绑定 |
| 待办 | 待办、子待办、分组、重复规则、软删除、硬删除、完成状态与时间 |
| 外观 | 课表样式 Proto、主题和颜色偏好、跳过日期、壁纸引用 |
| 壁纸 | 私有 Storage 下的内容寻址文件，对应记录保存 SHA-256 |

当前课表选择、应用启动页、通知权限、WebDAV 与识别配置留在设备。注册后可以在其他设备登录同一账号。一个本地资料库与首次登录的账号绑定，退出保留本机内容，并终止该设备的同步；重新登录原账号可以继续同步。此绑定避免将退出后留下的资料上传给另一账号。

## 协议与冲突

- 记录以 `(kind, id)` 标识。课程沿用已有 UUID，旧字符串及复合主键按固定命名空间计算 UUIDv5。待办的本地整数主键通过映射表关联 UUID；同一系列与日期的新增待办实例使用确定性 UUID。
- `chicken_sync_push` 接收 `p_device`、`p_batch`、`p_changes`。记录携带 `base_version` 和完整 `body`，`body: null` 表示删除。写入按账户加锁，整批校验版本，通过后更新记录并追加日志，`p_batch` 使传输重试幂等。每个账户有单独的连续游标。
- `chicken_sync_pull` 接收上次确认的游标和页大小，返回按游标排序的历史。Realtime 订阅该账户的游标变化，恢复联网、前台定时和 Android WorkManager 也会触发补拉。
- 首次合并保留两端不同标识的记录。对同一标识使用三方合并，不同字段的并发编辑合入同一条记录；同字段冲突保留已经提交的值作为当前值，同时把本地、云端和基准版本写入冲突历史。删除与旧编辑冲突时保留墓碑和原始编辑。独立设备创建的同名待办分组会保留为不同分组。
- 发生冲突后，登录用户可以在同步页面选择「导出冲突原始版本」，下载本账号的冲突记录 JSON。
- 同步计划和每批进度先持久化，再提交和更新本地数据库。课程与待办分别入库，进程中断后按同一计划重放。全量备份文件独立于同步日志，可以单独恢复。
- 写入分批时，先提交父记录，再提交依赖记录。删除按相反顺序提交。如果已收到排课周次等依赖记录，父记录仍在传输中，客户端会等到父记录可用再入库。只有已确认删除的父记录才会触发依赖记录清理。
- 协议 v1 保留日志、回执和墓碑。发布期间保持这些记录，便于长期离线设备安全补拉。壁纸内容按哈希上传，历史仍可读取其引用的文件；删除壁纸同步的是使用状态。

Windows 复用 `CloudTransport`、`SyncEngine`、`LocalSyncStore`、`SyncCheckpoint` 与 `CloudSessionVault`，使用 SQLite/DataStore 适配与 DPAPI 保护会话。实现其他语言客户端时，按 `SyncSchema.kt` 的字段和 SQLite 标量类型读写，日期保留本地 ISO 文本。UUIDv5 的名字是 JSON UTF-8 字符串数组 `[kind, ...parts]`，命名空间为 `543a8cb6-324d-4a6c-9f29-0b2e9b351a54`。课程偏好和样式的具体编码见 `CoursePreferencesSync`。

## 配置和分阶段验证

1. 使用独立 Supabase 测试项目先跑本目录的迁移。面向已有项目时，先确认数据库备份或 PITR 可恢复，并单独保存 Storage 对象。记录备份时点和恢复入口。
2. 应用 [`202611300001_chicken_day_sync.sql`](../supabase/migrations/202611300001_chicken_day_sync.sql)，用管理连接在隔离环境执行 [`sync_protocol.sql`](../supabase/tests/sync_protocol.sql)。验证 Auth 的邮箱登录和邮箱确认已启用，配置能向真实地址投递的 SMTP，注册与密码恢复模板正文都展示 `{{ .Token }}`，密码最低长度与客户端的 8 字符一致。验证码有效期与发送频率在 Auth 中配置。
3. 将 `CHICKEN_SUPABASE_URL` 与 `CHICKEN_SUPABASE_PUBLISHABLE_KEY` 作为 Android 构建环境变量或 Gradle 属性注入。未配置时，应用继续使用本地库。客户端构建只接受 `sb_publishable_` 公钥。管理 SQL、数据库密码和服务密钥留在部署端。
4. Android 验收以两套隔离的本地数据和两个邮箱账号进行。先通过注册、邮件验证码、登录、重设密码和单设备退出，再验证两台设备使用同一账号执行首次合并、飞行模式编辑与删除、恢复联网、待办完成、壁纸切换及两个小组件更新。用另一个账号校验数据和文件隔离。最后导出首次同步前的备份并在新设备验证恢复。
5. iOS 和 Windows 也可连接同一个测试项目。iOS 在模拟器验证界面与快照逻辑，在有 App Group 授权的设备上验证 WidgetKit。Windows 验证 AppData 隔离、离线恢复和桌面小组件刷新。

iOS 工程在 `iosApp/iosApp.xcodeproj`。构建时在 Xcode Build Settings 或 `xcodebuild` 命令行设置 `CHICKEN_SUPABASE_URL` 和 `CHICKEN_SUPABASE_PUBLISHABLE_KEY`。App 和 WidgetKit 扩展需要同一 App Group `group.com.mkinnqijn.chickenday`。iOS 在前台、从后台恢复以及收到 Realtime 通知时补拉。系统挂起后由下次进入前台补拉。

iOS 日程使用独立界面和 SQLite 数据库，沿用 Android v32 数据契约。支持分组、搜索、排序、多选、重复规则、子待办、软删除与恢复。完成触发的每日重复只显示下一条未完成实例，已有先前和未来实例仍参与增量同步。总览按选中日期合并课程和待办，课程卡可进入课程编辑。日程的系统日历与通知使用 iOS 权限。图片由 Apple Vision 在本机提取文字，用户确认日期、时间及标题后再保存。

待办小组件读取 App Group 的快照，显示今天与后续到期事项，可选择显示逾期事项。点击待办进入主应用对应条目。小组件的刷新频率由 WidgetKit 调度。

## 备份与故障回滚

1. Android 和 iOS 在首次写入云端资料或应用云端合并前生成本地 ZIP，备份失败会停止首次同步。设置里的「云端同步 → 导出首次同步前备份」可以导出。ZIP 包含原课程备份 `courses.zip`、待办备份 `todos.json`，以及 `exact/` 下的两个 SQLite 一致性快照、课表偏好、样式和壁纸文件。SQLite 快照在导出前执行完整性检查。备份文件含用户资料，应放在受控位置。
2. 触发服务故障时，先在管理连接执行 [`pause_sync.sql`](../supabase/rollback/pause_sync.sql) 暂停同步 RPC 与 Realtime。云端记录、日志、墓碑和 Storage 文件仍可用于排查及恢复。若部署前还未使用过本迁移，事务会在 SQL 迁移出错时自动回滚。
3. 用户端可以退出同步并继续离线使用，或安装关闭云端配置的同签名构建。恢复时先另存当前 ZIP 和待办 JSON。对于新增设备，提取首次同步前备份的 `courses.zip` 和 `todos.json`，分别用原入口导入。在原设备需要精确回退时，由维护者停止进程后在隔离副本验证 `exact/` 数据和版本，再恢复数据库、偏好和壁纸，并移开同步检查点及会话，随后先离线启动核对。保留恢复前的设备副本，恢复期间避免旧云端历史重新应用。
4. 后端修复后，用隔离项目重跑 SQL 与双设备联调，再按暂停脚本中的说明恢复。需要从某个服务备份时点恢复时，应先保留现有数据库及 Storage，确认客户端游标的重新初始化方案，再恢复写入。

参考 [Supabase 邮箱密码认证](https://supabase.com/docs/guides/auth/passwords)、[RLS](https://supabase.com/docs/guides/database/postgres/row-level-security)、[Realtime 协议](https://supabase.com/docs/guides/realtime/protocol) 与 [Storage 访问控制](https://supabase.com/docs/guides/storage/security/access-control)。
