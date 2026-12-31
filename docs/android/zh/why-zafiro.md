# 为什么是 Zafiro：Android 开源 BYOK AI Agent 能力全景与权限边界

> Zafiro 是一款运行在 Android 8.0+（API 26）上的开源 BYOK（自备 API Key）AI Agent，采用 MIT 协议。它不是聊天套壳应用，而是一个本地优先的设备端执行运行时：能通过后台虚拟屏自动操作其他应用（提供类似豆包手机的后台代理操作体验，但不绑定特定硬件与闭源云模型），能在手机上运行 Python 3 / Shell / SSH，用 CodeMode 压低多工具调用的 Token 消耗，双向支持 MCP，并在 Root + LSPosed / LSPatch / NPatch 环境下直接编写并调试 Xposed 模块或接管系统语音助手。

## 它和普通 AI 聊天 App、豆包手机类厂商助手有什么区别

在 Android 上找 AI Agent，常见方案大致分三类：只能对话的聊天套壳客户端、绑定特定硬件或封闭云服务的厂商手机助手（如豆包手机助手、各家 ROM 内置助手），以及靠手写固定脚本的传统无障碍工具。Zafiro 的定位是第四类——**跑在你自己手机上、模型无关、代码完全开源的本地运行时**：

| 维度 | 普通 AI 聊天 App | 豆包手机 / 厂商封闭手机助手 | 传统无障碍脚本 | Zafiro |
|---|---|---|---|---|
| 模型选择 | 只做对话或绑定单一服务 | 绑定厂商自家云端模型 | 无大模型决策 | **BYOK**：OpenAI、Anthropic、Gemini、DeepSeek、OpenRouter 及任意兼容端点（支持自定义请求头） |
| 硬件与系统门槛 | 任意 Android | 往往绑定特定机型或系统版本 | 任意 Android | 任意 **Android 8.0+（API 26）** 设备均可安装使用 |
| 操作其他 App | 不支持 | 受厂商白名单或云端策略限制 | 需手写坐标与固定规则 | **语义树 + 截图双模 Phone-Use**，支持 Shizuku / Sui 后台虚拟屏不抢前台 |
| 本地代码与工具扩展 | 无 | 封闭，极少允许用户扩展 | 有限脚本 | 内置 **Python 3（Chaquopy）**、Shell、SSH、QuickJS **CodeMode**、Skills 与 **双向 MCP** |
| 系统级玩机能力 | 无 | 封闭在厂商系统内 | 无 | 可选 Root + **LSPosed / LSPatch / NPatch**：设备端编写/编译/调试动态 Hook（Xposed）、接管小布/小爱 |
| 数据与隐私边界 | 常经第三方中转 | 执行与数据多依赖云端 | 本地运行 | **本地 Room 数据库** + 发往模型前本地敏感词脱敏 + Shell 命令审批 + `.zafiro` 本地备份 |
| 开源协议 | 多为闭源 | 闭源 | 闭源或受限 | **MIT 开源**，源码透明、可自行编译 |

## 权限阶梯：免 Root 能用多少，Root 多了什么

Zafiro 不强制 Root。权限按功能分层解锁，你只需要开启自己真正会用到的那一层：

| 权限层级 | 解锁的能力 | 说明 |
|---|---|---|
| **无特殊权限** | 多模型 BYOK 对话、CodeMode、本地 Python 3 与 Py-Meta-Tool、Skills、本地记忆、敏感数据脱敏、全局划词快捷操作、应用内 Web/HTML 预览、LaTeX 渲染、双向 MCP、SSH、`.zafiro` 本地备份 | 装上直接能用；日常问答、写脚本、连远端开发机、接外部 MCP 全都不需要 Root 或 Shizuku |
| **无障碍服务** | 主屏 Phone-Use、Browser-Use | Agent 直接在你当前屏幕上操作应用，适合未配置 Shizuku 的设备 |
| **Shizuku 或 Sui（免 Root）** | **后台虚拟屏 Phone-Use**、Shizuku 身份 Shell | 在独立虚拟屏里跑应用，主屏照常刷视频回消息，互不干扰 |
| **Root + LSPosed / LSPatch / NPatch** | **动态 Hook（手机端写 Xposed 模块）**、**系统语音助手接管（小布 / 小爱）**、Root 身份 Shell | 面向玩机与逆向调试用户；不开不影响其他任何功能 |

## 客户端设计：原生界面与多语言支持

Zafiro 不是套个 WebView 跑命令行的极客玩具，主界面采用 Jetpack Compose 原生实现：

- **可切换的设计语言**：内置 **Material 3 Expressive**、**Material 3** 以及基于 `kyant0:backdrop` 的 **Apple Liquid Glass** 风格；支持对局部 UI 区域单独覆盖主题风格，并在低端设备上自动降级模糊效果以控制图形内存占用。
- **8 种界面语言与完整 RTL**：支持简体中文、繁体中文、English、日本語、Español、Русский、العربية、فارسی；阿拉伯语与波斯语已完成全套布局镜像，同时保持代码块与日志区域左到右（LTR）排版。

## 什么时候适合用 Zafiro，什么时候不适合

- **适合你**：
  - 你有自己的模型 API Key（或中转端点），希望把大模型真正接到 Android 的屏幕、文件系统、Python、Shell、SSH 和 MCP 工具链上；
  - 你想要类似豆包手机那样「让 AI 在后台帮我操作 App」的体验，但更在意开源、免绑定机型和自由换模型；
  - 你玩 Root / LSPosed / LSPatch / NPatch，想体验 Agent 自己写 Xposed Hook、编译 DEX 并在虚拟屏里自测的闭环，或者想把小布/小爱换成自选大模型；
  - 你在电脑上用 Claude Code / Cursor，需要把一台真机通过 MCP 暴露成可操作、可截图、可执行自定义工具的外设。
- **可能不适合你**：
  - 你不想配置 API Key，只想要免费免配、按月订阅的云端聊天 App；
  - 你的设备系统低于 Android 8.0（API 26）。

---

### 继续阅读

- [动态 Hook：在手机上直接写、编译并调试 Xposed / LSPosed 模块](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md)
- [CodeMode 与上下文管理：用 QuickJS 沙箱与渐进发现降低 Token 消耗](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md)
- [Phone-Use 与后台虚拟屏：开源的后台自动操作手机方案](https://github.com/niki914/zafiro/blob/main/docs/android/zh/virtual-display-phone-use.md)
- [双向 MCP：手机连外部工具，也把真机暴露给 Coding Agent](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md)
- [系统语音助手接管：把小布助手与小爱同学换成自选大模型](https://github.com/niki914/zafiro/blob/main/docs/android/zh/voice-assistant-takeover.md)
- [设备端 Python、Shell、SSH 与 Skills 扩展](https://github.com/niki914/zafiro/blob/main/docs/android/zh/python-shell-ssh-skills.md)
- [日常交互与记忆：划词快捷操作、快速提示词与对话分支](https://github.com/niki914/zafiro/blob/main/docs/android/zh/daily-workflow.md)
- [安全与隐私：发往模型前本地脱敏与 Shell 命令审批](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md)
- [本地备份与换机迁移：单一 `.zafiro` 文件](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md)
- [常见问题解答（FAQ）](https://github.com/niki914/zafiro/blob/main/docs/android/zh/faq.md)
