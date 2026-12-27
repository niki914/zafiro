<div align="right">

[English](README.md) | [发行版](https://github.com/niki914/zafiro/releases/latest)

</div>

<p align="center">
  <img src="https://github.com/niki914/zafiro/blob/main/res/brand/zafiro_social_preview_with_g2.png?raw=true" alt="zafiro"/>
</p>

<p align="center">
  <a href="https://github.com/niki914/zafiro/releases/latest">
    <img src="https://img.shields.io/github/v/release/niki914/zafiro?color=a1168e&include_prereleases&logo=github&style=for-the-badge&labelColor=700f63" alt="release"/>
  </a>
  <a href="https://github.com/niki914/zafiro/releases">
    <img src="https://img.shields.io/github/downloads/niki914/zafiro/total?color=ff9500&style=for-the-badge&logo=github&labelColor=a6660d" alt="downloads"/>
  </a>
  <a href="https://github.com/niki914/zafiro/stargazers">
    <img src="https://img.shields.io/github/stars/niki914/zafiro?color=ffff00&style=for-the-badge&labelColor=a1a116&logo=github" alt="stars"/>
  </a>
  <a href="https://deepwiki.com/niki914/zafiro">
    <img src="https://img.shields.io/badge/Ask-DeepWiki-2563EB?style=for-the-badge&logo=data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciIHZpZXdCb3g9IjAgMCAyNCAyNCIgZmlsbD0id2hpdGUiPjxwYXRoIGQ9Ik0xMiAyQzYuNDggMiAyIDYuNDggMiAxMnM0LjQ4IDEwIDEwIDEwIDEwLTQuNDggMTAtMTBTMTcuNTIgMiAxMiAyem0xIDE3aC0ydi0yaDJ2MnptMi4wNy03Ljc1bC0uOS45MkMxMy40NSAxMi45IDEzIDEzLjUgMTMgMTV2MWgtMnYtMWMwLTEuMS40NS0yLjEgMS4wNy0yLjczbDEuMi0xLjJjLjM3LS4zNi41OS0uODYuNTktMS40MSA0IDAtMS43OS0xLjc5LTQuMTRzLTMuOTUgMS41MS00LjA4IDMuNTloLTEuOTRDNS4yIDcgOC4yNCA1IDEyIDVzNi45OCAyLjggNyA2YzAgMS4xMy0uNDUgMi4xNi0xLjkzIDMuMjV6Ii8+PC9zdmc+&labelColor=1d4ed8" alt="Ask DeepWiki"/>
  </a>
  <br/>
  <img src="https://img.shields.io/badge/Kotlin-115.3k-a503fc?logo=kotlin&logoColor=white&style=for-the-badge&labelColor=6b02a3" alt="kotlin lines"/>
  <a href="https://app.codacy.com/gh/niki914/zafiro/dashboard?utm_source=gh&utm_medium=referral&utm_content=&utm_campaign=Badge_grade">
    <img src="https://img.shields.io/badge/Codacy-Grade%20A-50f270?style=for-the-badge&logo=codacy&logoColor=white&labelColor=07ab4e" alt="Codacy"/>
  </a>
</p>

## 什么是 Zafiro？

Zafiro 是一个运行在 Android 上的智能 [BYOK](https://www.ibm.com/think/topics/byok) Agent，拥有优雅的 UI 设计。

Zafiro 不仅仅是一个聊天机器人——它可以通过 Phone-Use 跨应用执行任务，并完整支持 Skills、MCP 和记忆。它还可以原生运行 Shell 与 Python 3，并自行封装工具来执行网络搜索和文件下载等任务，或通过 SSH 连接到远程开发机。它甚至能为你的 App 编写 Xposed 代码并立即生效。

### Demo

https://github.com/user-attachments/assets/88f0217d-9543-417b-9641-4e5e78a05a30

<p align="middle">
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/1.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/2.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/3.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/4.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/5.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/6.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/7.png?raw=true" width="13%" />
</p>

## 安装

[在此下载](https://github.com/niki914/zafiro/releases/latest/download/zafiro-release.apk) 或 [从源码构建](#从源码构建)

## 使用 ChatGPT 订阅

首次配置或在设置中添加模型配置时，选择 **ChatGPT**，点击 **使用 ChatGPT 继续**。在本机系统浏览器里登录并授权使用套餐，看到提示后返回 Zafiro。选择账号可用的模型并保存。已有 API 密钥的用户仍可选择 **OpenAI**。

每个配置绑定一个账号和工作区。切换账号请新建配置。可在配置页管理用量、退出登录或重新授权。凭据由 Android Keystore 保护，不随配置备份迁移。恢复到另一台设备后需要重新登录。

此功能使用 [OpenAI 的开源应用订阅授权流程](https://developers.openai.com/siwc/token-sharing-open-source)。可用模型和用量取决于账号权限。订阅模式仅访问官方 Responses 接口，不支持自定义中转地址、请求头或输出长度上限。

## 核心能力

### Agent 系统

- **开箱即用** - 对 OpenAI、Anthropic、Google Gemini、DeepSeek、OpenRouter 等提供 BYOK 支持
- **随心扩展** - 完整支持 Skills、MCP、记忆与工作区
- **CodeMode** - 先进的工具按需渐进式发现和链式工具调用，花销更低
- **安全与隐私** - 敏感数据脱敏与逐条命令安全检查
- **Agentic** - 查看上下文窗口占用、回退、分支、"/" 推荐等
- **本地优先** - 会话保留在本地，提供安全的备份与恢复
- **暴露为 MCP** - 将 Zafiro 作为 MCP 服务器开放给你的 Coding Agent

### Phone-Use

- **屏幕交互** - 打开应用、挑选音乐、点外卖——在后台为你完成一切
- **虚拟屏幕（需要 [Shizuku](https://github.com/rikkaapps/shizuku)）** - 在后台静默执行任务，前台一切如常
- **稳定性** - 利用无障碍树和截图等一切手段完成任务

### 工具

- **Shell 与 SSH** - 运行 Shell 命令或连上你的 [Termux](https://github.com/termux/termux-app)
- **动态 Hook（需要 Root）** - 为你的 App 编写 Xposed 代码，轻松实现去广告、定制需要
- **Python** - 在设备上原生运行 Python 3
- **快捷文本操作** - 一键让 Zafiro 为你处理任务
- **Android** - 流畅地发送通知、启动应用和打开 URL
- **可扩展工具集** - 网络搜索、网页读取，以及更多由 Py-Meta-Tool 构建的工具

### 现代 UI 设计语言

- **[Material 3 Expressive](https://m3.material.io/) 与 Apple Liquid Glass** - 你的专属 UI
- **多语言支持** - English、中文、日本語、Español、Русский 以及 RTL 语言
- **后台交互** - 流畅的悬浮气泡与通知栏 UI，便于跟进每个进展

### 语音助手接管（需要 Root）

通过 [LSPosed](https://github.com/lsposed/lsposed) 框架，Zafiro 可以接管系统语音助手——唤醒 Breeno 或 XiaoAi，由 Zafiro 回答你的问题。

提供灵活的设置让你决定何时调用 Zafiro，何时回退到默认助手。

<details>
<summary>演示</summary>

<table align="center" width="100%">
  <tr>
    <th width="50%" align="center">小布助手</th>
    <th width="50%" align="center">小爱同学</th>
  </tr>
  <tr>
    <td width="50%" align="center"><img src="https://github.com/niki914/zafiro/blob/main/res/takeover/breeno__termux.gif?raw=true" alt="ColorOS 小布助手系统语音助手接管演示" width="80%" /></td>
    <td width="50%" align="center"><img src="https://github.com/niki914/zafiro/blob/main/res/takeover/hyper__intro.gif?raw=true" alt="HyperOS 小爱同学系统语音助手接管演示" width="80%" /></td>
  </tr>
</table>

</details>

## 文档

| 主题 | 说明 |
|---|---|
| [为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/zh/why-zafiro.md) | 能力全景、方案对比与免 Root 到 Root 权限阶梯 |
| [动态 Hook](https://github.com/niki914/zafiro/blob/main/docs/zh/ai-xposed-dynamic-hooks.md) | 在手机上编写、编译 DEX 并通过虚拟屏自测 Xposed / LSPosed 模块 |
| [CodeMode 与上下文管理](https://github.com/niki914/zafiro/blob/main/docs/zh/codemode-token-optimization.md) | QuickJS 沙箱、工具折叠与 BM25 渐进发现降低 Token 消耗 |
| [Phone-Use 与后台虚拟屏](https://github.com/niki914/zafiro/blob/main/docs/zh/virtual-display-phone-use.md) | 基于 Shizuku / Sui 的后台虚拟屏与语义树/截图双模自动操作 |
| [双向 MCP](https://github.com/niki914/zafiro/blob/main/docs/zh/two-way-mcp.md) | 连接外部 MCP 服务，或把手机暴露为 MCP Server 给 Coding Agent |
| [系统语音助手接管](https://github.com/niki914/zafiro/blob/main/docs/zh/voice-assistant-takeover.md) | 通过 LSPosed 接管小布助手与小爱同学，日常指令秒回原生 |
| [Python、Shell、SSH 与 Skills](https://github.com/niki914/zafiro/blob/main/docs/zh/python-shell-ssh-skills.md) | 设备端 Python 3、Py-Meta-Tool、SSH 保活与技能系统 |
| [日常交互与记忆](https://github.com/niki914/zafiro/blob/main/docs/zh/daily-workflow.md) | 全局划词快捷操作、快速提示词、树状对话分支与内置预览 |
| [安全与隐私](https://github.com/niki914/zafiro/blob/main/docs/zh/security-and-privacy.md) | 发往模型前本地脱敏与 Shell 四态命令审批策略 |
| [本地备份与换机迁移](https://github.com/niki914/zafiro/blob/main/docs/zh/backup-and-restore.md) | 单一 `.zafiro` 文件的 8 个备份分组与默认密钥剥离 |
| [常见问题解答](https://github.com/niki914/zafiro/blob/main/docs/zh/faq.md) | 高频问题汇总（FAQ） |

## 社区

- [Telegram](https://t.me/+ZPX2xtSl6RwyZGNl) — 讨论、提问、反馈
- [GitHub Issues](https://github.com/niki914/zafiro/issues) — 报告 Bug 或提出功能需求

报告问题时，请尽可能提供详细信息：手机型号与 Android 版本、系统语音助手及其版本、Zafiro 版本、复现步骤，以及截图或录屏。

## 赞助

我们欢迎通过以下渠道的赞助：

- [爱发电](https://afdian.com/a/niki914)

## 技术栈

| 类别         | 技术                                                                   |
|------------|----------------------------------------------------------------------|
| 语言         | [Kotlin](https://kotlinlang.org/)                                    |
| UI 框架      | [Jetpack Compose](https://developer.android.com/jetpack/compose)     |
| 设计语言       | [Material Design 3 Expressive](https://m3.material.io/)              |
| 液态玻璃       | [Android Liquid Glass](https://github.com/Kyant0/AndroidLiquidGlass) |
| Agent 运行时  | [Okia](https://github.com/niki914/okia)                              |
| Python 运行时 | [Chaquopy](https://chaquo.com/chaquopy/)                             |
| 系统接管       | [LSPosed](https://github.com/lsposed/lsposed) + [Xposed API](https://api.xposed.info/reference/packages.html)           |
| 终端 / SSH   | [libterm](https://github.com/niki914/libterm)                        |
| G2 圆角 | [Capsule](https://github.com/Kyant0/Capsule)                         |

## 从源码构建

> [!NOTE]
>
> 环境要求
> 
> - Android Studio（或 Android SDK + JDK 17）
> - 一台 Android 8+ 设备

1. 克隆此仓库：`git clone https://github.com/niki914/zafiro.git`
2. 进入项目目录：`cd zafiro`
3. 构建 Debug APK：`./gradlew assembleDebug`（或安装到设备：`./gradlew installDebug`）
<details>
<summary>Release 签名</summary>

若要自行构建 Release 版本，使用你自己的签名密钥：

```bash
keytool -genkeypair -v -keystore my-release.jks \
  -keyalg RSA -keysize 2048 -validity 10000 -alias my_key

./gradlew assembleRelease \
  -PRELEASE_STORE_FILE=/absolute/path/to/my-release.jks \
  -PRELEASE_STORE_PASSWORD=yourStorePassword \
  -PRELEASE_KEY_ALIAS=my_key \
  -PRELEASE_KEY_PASSWORD=yourKeyPassword
```

</details>

## 项目结构

```
./
├── accessibility/       # 无障碍屏幕驱动：节点树提取、手势派发、虚拟屏幕
├── app/                 # 主应用：Compose UI、AgentRuntimeService、Xposed 钩子
├── business/            # 业务核心层（契约与实现分离）
│   ├── api/             # 业务对外公共契约接口
│   ├── agent/           # Agent 核心逻辑、会话编排与状态流
│   ├── files/           # 文件附件、文档路径解析
│   ├── notification/    # 常驻通知、前台服务与通知渠道管理
│   ├── permission/      # 统一权限管理器（Root / Shizuku 自动授权、工具审批）
│   ├── application/     # 应用管理与生命周期
│   ├── screen/          # 屏幕交互契约与 DisplayPort 抽象
│   └── remote/          # 遥测上报与设备画像
├── agent-runtime/       # Agent 运行时：LLM 调用、Tool/Skill/MCP 执行、Python 运行时
├── xsettings/           # 轻量配置模块（业务按需依赖）
├── store/               # Store 持久化、IPC 桥（XIpcBridge）
├── ui-kit/              # 共享 Compose 组件（Zafiro* 元器件）、ZafiroScreen 壳、导航
├── remote-view/         # 跨进程 / 悬浮 RemoteView 组件
├── xposed-api/          # Xposed 事件类型、共享常量（主应用与宿主进程共享）
├── xposed-runtime/      # Xposed 运行时、Hook 基类
└── libs/
    ├── codemode/        # CodeMode 沙箱（QuickJS）与工具渐进式发现引擎
    ├── dex-compiler/    # 设备上 Dex 编译器（Java 源码即时编译为 dex）
    ├── logging/         # 日志库
    ├── okia/            # Okia Agent 运行时基础库
    ├── shizuku/         # Shizuku 特权 API 绑定与显示服务封装
    └── libterm/         # 终端库（含多个后端：libsu, shizuku, ssh 等）
```

## 贡献

欢迎提交 Pull Request！

### 步骤

1. Fork 本项目
2. 创建特性分支（`git checkout -b feat/your-feature`）
3. 提交你的更改（`git commit -m 'feat: add your feature'`，遵循 [Conventional Commits](https://www.conventionalcommits.org/zh-hans/)）
4. 确保所有 Git hook 均已通过
5. 推送到分支（`git push origin feat/your-feature`）
6. 提交 Pull Request

### 使用你的 Coding Agent

在使用类似 Codex 的 Coding Agent 参与贡献之前，确保它们已阅读本项目的 [AGENTS.md](AGENTS.md)。

## 许可证

MIT — 详见 [LICENSE](LICENSE)。

<p align="center">
  Made with ❤️‍🔥 by <a href="https://github.com/niki914">niki914</a>
</p>
