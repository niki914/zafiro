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
  <img src="https://img.shields.io/badge/Code-139.7k-a503fc?logo=kotlin&logoColor=white&style=for-the-badge&labelColor=6b02a3" alt="production code lines"/>
  <a href="https://app.codacy.com/gh/niki914/zafiro/dashboard?utm_source=gh&utm_medium=referral&utm_content=&utm_campaign=Badge_grade">
    <img src="https://img.shields.io/badge/Codacy-Grade%20A-50f270?style=for-the-badge&logo=codacy&logoColor=white&labelColor=07ab4e" alt="Codacy"/>
  </a>
</p>

## 什么是 Zafiro？

Zafiro 是一个跨平台开源 [BYOK](https://www.ibm.com/think/topics/byok) Agent，使用 Kotlin Multiplatform 共享核心，支持 Android 与 iOS。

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

下载 [Android APK](https://github.com/niki914/zafiro/releases/latest/download/zafiro-release.apk) / [iOS IPA](https://github.com/niki914/zafiro/releases/latest/download/zafiro-release.ipa)，或[从源码构建](#从源码构建)

## 核心能力

| 类别 | 能力 | 说明 | 平台 |
|---|---|---|---| 
| **跨平台** | Kotlin Multiplatform | 共享 Agent 核心、会话存储与工具运行时，macOS 开发中 | Android / iOS |
| **Agent 系统** | 开箱即用 BYOK | 支持 OpenAI、Anthropic、Google Gemini、DeepSeek、OpenRouter 与兼容端点 | Android / iOS |
| | 扩展生态 | 支持 Skills、MCP 客户端、本地记忆与工作区 | Android / iOS |
| | CodeMode | QuickJS 沙箱与 BM25 按需渐进式工具发现，降低 Token 消耗 | Android / iOS |
| | 安全与隐私 | 发往模型前本地敏感数据脱敏与逐条命令审批 | Android / iOS |
| | Agentic 交互 | 上下文占用查看、回退、分支、`/` 快捷推荐与本地备份恢复 | Android / iOS |
| | 暴露为 MCP | 内置 MCP Server，将手机开放给 Coding Agent | Android |
| **Phone-Use** | 屏幕交互与后台虚拟屏 | 无障碍树与截图双模操作，配合 [Shizuku](https://github.com/rikkaapps/shizuku) 后台静默运行 | Android |
| **工具** | 代码与终端 | 本地 Python 3、Py-Meta-Tool、Shell、[Termux](https://github.com/termux/termux-app) 与 SSH | Android |
| | JavaScript 沙箱 | 内置 QuickJS `execute_js` 沙箱工具 | iOS |
| | 动态 Hook | 编写 Xposed 代码并即时生效，需要 Root | Android |
| | 快捷操作 | 全局划词快捷操作、发送通知、启动应用与打开 URL | Android |
| **现代 UI** | 原生设计语言 | [Material 3 Expressive](https://m3.material.io/)、Apple Liquid Glass、SwiftUI 原生体验、多语言与悬浮气泡 | Android / iOS |
| **语音助手接管** | 接管系统助手 | 通过 [LSPosed](https://github.com/lsposed/lsposed) 接管小布助手与小爱同学，按规则回退原生助手，需要 Root | Android |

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
| [为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/zh/why-zafiro.md) | 能力全景、方案对比与免 Root 到 Root 权限阶梯 |
| [动态 Hook](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md) | 在手机上编写、编译 DEX 并通过虚拟屏自测 Xposed / LSPosed 模块 |
| [CodeMode 与上下文管理](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md) | QuickJS 沙箱、工具折叠与 BM25 渐进发现降低 Token 消耗 |
| [Phone-Use 与后台虚拟屏](https://github.com/niki914/zafiro/blob/main/docs/android/zh/virtual-display-phone-use.md) | 基于 Shizuku / Sui 的后台虚拟屏与语义树/截图双模自动操作 |
| [双向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) | 连接外部 MCP 服务，或把手机暴露为 MCP Server 给 Coding Agent |
| [系统语音助手接管](https://github.com/niki914/zafiro/blob/main/docs/android/zh/voice-assistant-takeover.md) | 通过 LSPosed 接管小布助手与小爱同学，日常指令秒回原生 |
| [Python、Shell、SSH 与 Skills](https://github.com/niki914/zafiro/blob/main/docs/android/zh/python-shell-ssh-skills.md) | 设备端 Python 3、Py-Meta-Tool、SSH 保活与技能系统 |
| [日常交互与记忆](https://github.com/niki914/zafiro/blob/main/docs/android/zh/daily-workflow.md) | 全局划词快捷操作、快速提示词、树状对话分支与内置预览 |
| [安全与隐私](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md) | 发往模型前本地脱敏与 Shell 四态命令审批策略 |
| [本地备份与换机迁移](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md) | 单一 `.zafiro` 文件的 8 个备份分组与默认密钥剥离 |
| [常见问题解答](https://github.com/niki914/zafiro/blob/main/docs/android/zh/faq.md) | 高频问题汇总（FAQ） |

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
| 跨平台       | [Kotlin](https://kotlinlang.org/) Multiplatform / SKIE               |
| UI 框架      | [Jetpack Compose](https://developer.android.com/jetpack/compose) / SwiftUI |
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
<details>
<summary>iOS 构建</summary>

需要 macOS、Xcode 与 JDK 17+：

```bash
cp appleApp/Config/Signing.local.xcconfig.example appleApp/Config/Signing.local.xcconfig
# 在 Signing.local.xcconfig 中填入你的 Apple Developer Team ID
./build-ipa.sh debug --rebuild-kmp
```

</details>

## 项目结构

```
./
├── accessibility/       # 无障碍屏幕驱动：节点树提取、手势派发、虚拟屏幕
├── app/                 # Android 主应用：Compose UI、AgentRuntimeService、Xposed 钩子
├── appleApp/            # Apple 原生客户端：SwiftUI
├── shared-apple/        # Apple 桥接层：SKIE 导出 ZafiroCore.xcframework
├── business/            # 业务核心层（契约与实现分离）
│   ├── api/             # 业务对外公共契约接口
│   ├── conversation/    # 会话与消息 Room KMP 持久化
│   ├── agent/           # Agent 核心逻辑、会话编排与状态流
│   ├── files/           # 文件附件、文档路径解析
│   ├── notification/    # 常驻通知、前台服务与通知渠道管理
│   ├── permission/      # 统一权限管理器（Root / Shizuku 自动授权、工具审批）
│   ├── application/     # 应用管理与生命周期
│   ├── screen/          # 屏幕交互契约与 DisplayPort 抽象
│   └── remote/          # 遥测上报与设备画像
├── agent-runtime-core/  # KMP 共享 Agent 运行时
├── agent-runtime/       # Android Agent 运行时：Python、MCP Server 与平台工具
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
