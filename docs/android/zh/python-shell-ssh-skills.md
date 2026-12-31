# 设备端 Python、Shell、SSH 与 Skills 扩展

> Zafiro 在 Android 手机本地内置了独立进程的 Python 3 运行时（Chaquopy）、三态身份 Shell、抗 Doze 保活的 SSH 客户端、工作区文件读写工具、Py-Meta-Tool 自定义工具封装以及渐进式 Skills 技能系统——不依赖远程云沙箱，就能在设备上完成脚本执行、工具自扩展与远端服务器操作。

## 原生 Python 3 与 Py-Meta-Tool：Agent 自己造工具、当轮即可调用

很多移动端 AI 客户端的「代码能力」需要把脚本传到云端沙箱跑，既碰不到本地文件，也无法沉淀成长期可用的能力。Zafiro 直接在手机本地执行 Python：

- **独立进程运行 Python 3**：基于 Chaquopy 运行在独立 Python 进程中，与主应用隔离；无需 Root、也无需额外配置 Termux，就能在手机上跑脚本、处理本地文件或解析数据；
- **自带 5 个 Seed Python 工具**：开箱预置 `web_search`（网页搜索）、`web_read`（网页正文提取）、`download_file`（文件下载）、`install_apk`（APK 安装）和 `launch_wechat`（拉起微信），均可直接查看与修改；
- **Py-Meta-Tool 自扩展机制**：遇到需要反复复用的任务（例如解析特定格式账单、调用内部 API、批量处理本地文件），Agent 可以通过 `py_meta_tools` 把它封装成一个新的自定义 Python 工具。**工具写入并启用后，在同一轮对话内即刻注册进运行时（`ToolRegistrySynchronizer`）可供直接调用**；
- **与 CodeMode 和 MCP 打通**：
  - 在默认开启的 [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md) 下，所有自定义 Python 工具自动折叠注册，不增加请求 Schema 体积；
  - 开启 [MCP Server](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) 后，启用的自定义 Python 工具可以直接暴露给电脑上的 Claude Code、Cursor 等 Coding Agent 调用。

## Shell、SSH 与工作区文件工具

| 工具能力 | 核心特性 | 权限要求 |
|---|---|---|
| **本地 Shell** | 支持以 **普通用户（user）**、**Shizuku**、**Root** 三种身份执行命令；配合[执行审批规则](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md)做高危命令拦截或确认 | 普通身份免权限；Shizuku / Root 需对应授权 |
| **SSH 远端连接** | 连接你的开发机、VPS 或手机本地的 Termux；针对 Android 休眠做了 **Doze / Idle 保活优化**，长耗时命令不易断连；开启保活时支持请求电池优化豁免 | 网络与你自行配置的 SSH 凭据（免 Root） |
| **工作区文件读写** | 内置 `write` / `edit` 工具，用于管理脚本、配置、日志以及动态 Hook 的 Java 源码树 | 应用沙箱工作区免特殊权限 |
| **运行时环境变量注入** | 可在设置中维护自定义环境变量与上下文注入，不必每次对话重复粘贴服务器地址、路径等固定信息 | 无特殊权限 |

## Skills 技能系统：按需加载，支持从 GitHub 直接安装

把所有领域的长篇操作说明都堆进全局 System Prompt 既浪费 Token 又互相干扰。Zafiro 采用按需加载的 **Skills** 机制（`load_skill`），支持动态监听本地 Skill 文件变更，并在输入框通过 `/` 快速补全调用。

内置 **7 个 Seed Skills**：

| 内置 Skill | 负责的工作流 |
|---|---|
| `phone-use` | 虚拟屏优先的屏幕操作规范（语义树优先、截图兜底、防误触与状态核验） |
| `browser-use` | 在横屏虚拟屏中驱动 Chrome 进行交互式网页阅读与表单操作 |
| `app-patch` | 动态 Hook 闭环流程（建套件 → 写 Java 8 → ECJ 编 DEX → 虚拟屏冷启动验证） |
| `termux` | 协同操作 Termux 终端环境 |
| `skill-creator` | 协助编写符合规范的新自定义 Skill |
| `install-skill-from-github` | 直接从 GitHub 仓库拉取并安装社区 Skill |
| `zafiro-config` | 协助查看与调整 Zafiro 自身配置 |

---

### 相关文档

- [CodeMode 与上下文管理](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md) — 了解自定义工具如何在 QuickJS 沙箱中链式组合执行
- [双向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) — 把手机上的自定义 Python 工具暴露给电脑端 Coding Agent
- [安全与隐私](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md) — 查看 Shell 三态身份与高危命令拦截规则
- [本地备份与换机迁移](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md) — 查看自定义 Python 工具与 Skills 如何打包迁移
