# 鸡的一日开发指南

把 Android、iOS 和 Windows 视为同一项目。先检查各平台的现有实现、测试和仓库内文档。跨平台变更优先复用 `shared` 的领域模型、课表逻辑和同步协议，使用各平台的存储、交互与系统集成。

- 在 Codex Cloud 编辑、运行轻量检查和提交代码。需要编译、模拟器或打包时，通过分支推送、面向 `main` 的 PR，或默认分支上的手动触发运行 `.github/workflows/cloud-sync-checks.yml`。在 GitHub Actions 检查对应提交的 job、失败日志和 Artifacts。
- 当前工作流包含 Android、iOS、Windows 和 Supabase。修改某一平台的功能时，检查共享代码会影响哪些平台。同步协议改动同时跑 SQL 和端到端测试。测试数据使用合成样本与临时账号。
- 本地开发可使用 Gradle Wrapper、Android Studio、Xcode 或 PowerShell。Windows 的 `quiet-gradle.ps1` 提供低负载构建。参见 [项目结构和命令](docs/development.md)。
- 保持数据库迁移、旧备份导入和同步协议兼容。确认 `LICENSE`、`todo/LICENSE`、`todo/THIRD_PARTY_NOTICES.md` 以及源文件版权声明随代码保留。
- 客户端只接受可公开分发的 Supabase publishable key。将管理密钥、实际用户数据、签名文件和本机配置留在工作树及构建产物之外。连接测试使用临时 Supabase 实例。
