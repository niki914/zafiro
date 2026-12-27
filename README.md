<div align="right">

[中文](README_CN.md) | [Release](https://github.com/niki914/zafiro/releases/latest)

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

## What is Zafiro?

Zafiro is an intelligent [BYOK](https://www.ibm.com/think/topics/byok) Agent with elegant UI design, running on Android.

Zafiro is more than just a chatbot—it can perform tasks across apps through Phone-Use, with full support for Skills, MCP, and memory. It can also run Shell and Python 3 natively and wrap tools on its own to perform tasks such as web search and file downloads, or connect to a remote dev machine via SSH. It can even write Xposed code for your apps and have it take effect immediately.

### Demo

https://github.com/user-attachments/assets/4e8ca8cd-87db-4c41-9804-42c254d71ea7

<p align="middle">
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/1.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/2.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/3.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/4.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/5.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/6.png?raw=true" width="13%" />
  <img src="https://github.com/niki914/zafiro/blob/main/res/screenshots/7.png?raw=true" width="13%" />
</p>

## Installation

[Download here](https://github.com/niki914/zafiro/releases/latest/download/zafiro-release.apk) or [build from source](#build-from-source)

## Use your ChatGPT plan

During setup or when adding a model configuration in Settings, choose **ChatGPT** and tap **Continue with ChatGPT**. Authorize plan usage in your device browser, return to Zafiro, select an available model, and save. Choose **OpenAI** to use an API key.

Each configuration is bound to one account and workspace. Add another configuration to use a different account. You can manage usage, sign out, or reauthorize in the configuration screen. Android Keystore protects the credentials. Backups exclude them, so sign in again after restoring on another device.

This feature uses [OpenAI’s sign-in flow for open-source apps](https://developers.openai.com/siwc/token-sharing-open-source). Eligibility, model availability and usage limits depend on your account. ChatGPT plan requests use the official Responses endpoint and do not support custom endpoints, headers or output token limits.

## Core Capabilities

### Agent System

- **Out-of-the-Box** - built-in BYOK support for OpenAI, Anthropic, Google Gemini, DeepSeek, OpenRouter, etc.
- **Extend as Needed** - full support for Skills, MCP, memory and a workspace — extend it your way
- **CodeMode** - advanced progressive tool discovery on demand and chained tool calls, at lower cost
- **Safety & Privacy** - sensitive data masking and per-command safety checks
- **Agentic** - inspect context window usage, rewind, fork, "/" recommendations and more
- **Local-first** - keep your sessions local with safe backup & restore
- **Expose as MCP** - expose Zafiro as an MCP server to your coding agents

### Phone-Use

- **Screen Interaction** - open apps, pick music, order food — all done for you, in the background
- **Virtual Display ([Shizuku](https://github.com/rikkaapps/shizuku) required)** - tasks run silently in the background while your foreground stays untouched
- **Stability** - leverages a11y trees, screenshots and many other ways to get the job done

### Tooling

- **Shell & SSH** - run shell commands and connect to a machine like [Termux](https://github.com/termux/termux-app)
- **Dynamic Hooks (Root required)** - write Xposed code for your apps to easily remove ads and customize as needed
- **Python** - run Python 3 natively on your device
- **Quick text actions** - let Zafiro handle tasks for you in just one click
- **Android** - send notifications, launch apps, and open URLs smoothly
- **Extendable tool set** - web search, web page reading, and more tools built by Py-Meta-Tool

### Modern UI Design Language

- **[Material 3 Expressive](https://m3.material.io/) & Apple Liquid Glass** - your customized UI
- **Multilingual Support** - English, 中文, 日本語, Español, Русский and RTL languages
- **Background Interaction** - sleek floating bubble and notification tray UI to follow up on every task

### Voice Assistant Takeover (Root required)

Through the [LSPosed](https://github.com/lsposed/lsposed) framework, Zafiro can take over your system voice assistant — wake Breeno or XiaoAi, and Zafiro answers the questions.

Flexible settings let you decide when to invoke Zafiro and when to fall back to your default assistant.

<details>
<summary>Demos</summary>

<table align="center" width="100%">
  <tr>
    <th width="50%" align="center">Breeno</th>
    <th width="50%" align="center">XiaoAi</th>
  </tr>
  <tr>
    <td width="50%" align="center"><img src="https://github.com/niki914/zafiro/blob/main/res/takeover/breeno__termux.gif?raw=true" alt="ColorOS Breeno voice assistant takeover demo" width="80%" /></td>
    <td width="50%" align="center"><img src="https://github.com/niki914/zafiro/blob/main/res/takeover/hyper__intro.gif?raw=true" alt="HyperOS XiaoAi voice assistant takeover demo" width="80%" /></td>
  </tr>
</table>

</details>

## Documentation

| Topic | Description |
|---|---|
| [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/en/why-zafiro.md) | Capability map, how it compares to alternatives, and the permission ladder, from no-root to root |
| [Dynamic Hooks](https://github.com/niki914/zafiro/blob/main/docs/en/ai-xposed-dynamic-hooks.md) | Writing Xposed / LSPosed modules on the phone, compiling DEX, and self-testing on a virtual display |
| [CodeMode and context management](https://github.com/niki914/zafiro/blob/main/docs/en/codemode-token-optimization.md) | QuickJS sandbox, tool collapsing, and BM25 progressive discovery to lower token usage |
| [Phone-Use and background virtual displays](https://github.com/niki914/zafiro/blob/main/docs/en/virtual-display-phone-use.md) | Shizuku / Sui background virtual displays, semantic-tree first with screenshots as fallback |
| [Two-way MCP](https://github.com/niki914/zafiro/blob/main/docs/en/two-way-mcp.md) | Connect external MCP services, or expose the phone as an MCP server for coding agents |
| [System voice assistant takeover](https://github.com/niki914/zafiro/blob/main/docs/en/voice-assistant-takeover.md) | Taking over Breeno and XiaoAi via LSPosed, with everyday commands handed straight back to the native assistant |
| [Python, Shell, SSH, and Skills](https://github.com/niki914/zafiro/blob/main/docs/en/python-shell-ssh-skills.md) | On-device Python 3, Py-Meta-Tool, SSH keep-alive, and the Skills system |
| [Everyday interaction and memory](https://github.com/niki914/zafiro/blob/main/docs/en/daily-workflow.md) | Global text-selection actions, quick prompts, tree-structured conversation branches, and in-app previews |
| [Security and privacy](https://github.com/niki914/zafiro/blob/main/docs/en/security-and-privacy.md) | Local masking before data reaches the model, and the four-mode Shell command approval policy |
| [Local backup and device migration](https://github.com/niki914/zafiro/blob/main/docs/en/backup-and-restore.md) | A single `.zafiro` file with 8 backup groups and default secret stripping |
| [FAQ](https://github.com/niki914/zafiro/blob/main/docs/en/faq.md) | Frequently asked questions |

## Community

- [Telegram](https://t.me/+ZPX2xtSl6RwyZGNl) — discuss, ask questions, give feedback
- [GitHub Issues](https://github.com/niki914/zafiro/issues) — report bugs or request features

When reporting an issue, please include as much detail as possible: phone model and Android version, system voice assistant and its version, Zafiro version, steps to reproduce, and screenshots or screen recordings.

## Sponsorship

We welcome sponsorships through the following channels:

- [Afdian](https://afdian.com/a/niki914)

## Tech Stack

| Category         | Technology                                                                   |
|------------|----------------------------------------------------------------------|
| Language         | [Kotlin](https://kotlinlang.org/)                                    |
| UI Framework      | [Jetpack Compose](https://developer.android.com/jetpack/compose)     |
| Design Language       | [Material Design 3 Expressive](https://m3.material.io/)              |
| Liquid Glass       | [Android Liquid Glass](https://github.com/Kyant0/AndroidLiquidGlass) |
| Agent Runtime  | [Okia](https://github.com/niki914/okia)                              |
| Python Runtime | [Chaquopy](https://chaquo.com/chaquopy/)                             |
| System Takeover       | [LSPosed](https://github.com/lsposed/lsposed) + [Xposed API](https://api.xposed.info/reference/packages.html)           |
| Terminal / SSH   | [libterm](https://github.com/niki914/libterm)                        |
| G2 Rounded Corners | [Capsule](https://github.com/Kyant0/Capsule)                         |

## Build from Source

> [!NOTE]
>
> Requirements
> 
> - Android Studio (or Android SDK + JDK 17)
> - An Android 8+ device

1. Clone this repo: `git clone https://github.com/niki914/zafiro.git`
2. Enter the project directory: `cd zafiro`
3. Build the debug APK: `./gradlew assembleDebug` (or install to device: `./gradlew installDebug`)
<details>
<summary>Release Signing</summary>

To build a Release version yourself, use your own signing key:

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

## Project Structure

```
./
├── accessibility/       # Accessibility screen driver: node tree extraction, gesture dispatch, virtual display
├── app/                 # Main app: Compose UI, AgentRuntimeService, Xposed hooks
├── business/            # Core business layer (separation of contracts and implementations)
│   ├── api/             # Public business contract interfaces
│   ├── agent/           # Agent core logic, conversation orchestration & state flow
│   ├── files/           # File attachments, document path resolution
│   ├── notification/    # Resident notification, foreground service & channel management
│   ├── permission/      # Unified permission manager (Root / Shizuku auto-granting, tool approval)
│   ├── application/     # Application management & lifecycle
│   ├── screen/          # Screen interaction contracts & DisplayPort abstraction
│   └── remote/          # Telemetry reporting & device profile
├── agent-runtime/       # Agent runtime: LLM invocation, Tool/Skill/MCP execution, Python runtime
├── xsettings/           # Lightweight configuration module (depended on by modules as needed)
├── store/               # Store persistence, IPC bridge (XIpcBridge)
├── ui-kit/              # Shared Compose components (Zafiro* primitives), ZafiroScreen shell, navigation
├── remote-view/         # Cross-process / floating RemoteView components
├── xposed-api/          # Xposed event types, shared constants (shared by main app and host process)
├── xposed-runtime/      # Xposed runtime, hook base classes
└── libs/
    ├── codemode/        # CodeMode sandbox (QuickJS) and progressive tool discovery engine
    ├── dex-compiler/    # On-device dex compiler (Java sources compiled to dex instantly)
    ├── logging/         # Logging library
    ├── okia/            # Okia Agent runtime base library
    ├── shizuku/         # Shizuku privileged API bindings & display service encapsulation
    └── libterm/         # Terminal library (multiple backends: libsu, shizuku, ssh, etc.)
```

## Contributing

Pull requests are welcome!

### Steps

1. Fork this project
2. Create a feature branch (`git checkout -b feat/your-feature`)
3. Commit your changes (`git commit -m 'feat: add your feature'`, following [Conventional Commits](https://www.conventionalcommits.org/en/))
4. Make sure all Git hooks pass
5. Push to the branch (`git push origin feat/your-feature`)
6. Open a Pull Request

### Using Your Coding Agent

Before contributing using coding agents like Codex, make sure they have read the project's [AGENTS.md](AGENTS.md).

## License

MIT — see [LICENSE](LICENSE).

<p align="center">
  Made with ❤️‍🔥 by <a href="https://github.com/niki914">niki914</a>
</p>
