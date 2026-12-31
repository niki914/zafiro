# Why Zafiro: capabilities of an open-source BYOK AI agent for Android, and its permission boundaries

> Zafiro is an open-source BYOK (bring your own API key) AI agent for Android 8.0+ (API 26), released under the MIT license. It is not a chat wrapper app, but a local-first on-device execution runtime: it can operate other apps through a background virtual display (a background agent experience similar to vendor-bundled phone assistants such as ByteDance's Doubao Phone, but without being tied to specific hardware or a closed cloud model), run Python 3 / Shell / SSH on the phone itself, keep multi-tool token usage down with CodeMode, support MCP in both directions, and — with Root + LSPosed / LSPatch / NPatch — write and debug Xposed modules directly on the device or take over the system voice assistant.

## How it differs from ordinary AI chat apps and vendor phone assistants

The common ways to get an AI agent on Android fall into roughly three categories: chat-only wrapper clients, vendor phone assistants bound to specific hardware or closed cloud services (such as the Doubao phone assistant and the assistants built into various ROMs), and traditional accessibility tools driven by hand-written fixed scripts. Zafiro is a fourth category — **a local runtime that runs on your own phone, is model-agnostic, and is fully open source**:

| Dimension | Ordinary AI chat app | Doubao Phone / vendor closed phone assistants | Traditional accessibility scripts | Zafiro |
|---|---|---|---|---|
| Model choice | Chat only, or bound to a single service | Bound to the vendor's own cloud model | No large-model decision-making | **BYOK**: OpenAI, Anthropic, Gemini, DeepSeek, OpenRouter, and any compatible endpoint (custom request headers supported) |
| Hardware and system requirements | Any Android | Often bound to specific models or Android versions | Any Android | Installs on any **Android 8.0+ (API 26)** device |
| Operating other apps | Not supported | Limited by vendor allowlists or cloud policy | Requires hand-written coordinates and fixed rules | **Dual-mode Phone-Use: semantic tree + screenshots**, with background virtual displays via Shizuku / Sui that don't hijack the foreground |
| Local code and tool extension | None | Closed; users can rarely extend it | Limited scripts | Built-in **Python 3 (Chaquopy)**, Shell, SSH, QuickJS **CodeMode**, Skills, and **two-way MCP** |
| System-level tweaking | None | Closed inside the vendor's system | None | Optional Root + **LSPosed / LSPatch / NPatch**: write, compile, and debug dynamic Hooks (Xposed) on-device, take over Breeno / XiaoAi |
| Data and privacy boundary | Often routed through a third party | Execution and data mostly depend on the cloud | Runs locally | **Local Room database** + local masking of sensitive text before it reaches the model + Shell command approval + local `.zafiro` backups |
| Open-source license | Mostly closed source | Closed source | Closed source or restricted | **MIT licensed**, transparent source, buildable by yourself |

## The permission ladder: what you get without Root, and what Root adds

Zafiro does not require Root. Permissions unlock capabilities in layers, and you only need to enable the layer you will actually use:

| Permission level | What it unlocks | Notes |
|---|---|---|
| **No special permission** | Multi-model BYOK chat, CodeMode, local Python 3 and Py-Meta-Tool, Skills, local memory, sensitive-data masking, global text-selection actions, in-app Web/HTML preview, LaTeX rendering, two-way MCP, SSH, local `.zafiro` backups | Works right after install; everyday Q&A, scripting, connecting to a remote dev machine, and connecting external MCP servers need neither Root nor Shizuku |
| **Accessibility service** | Main-screen Phone-Use, Browser-Use | The agent operates apps directly on your current screen; suited to devices without Shizuku configured |
| **Shizuku or Sui (no Root)** | **Background virtual-display Phone-Use**, a Shell running as Shizuku | Apps run on a separate virtual display while you keep using the main screen — keep watching videos and replying to messages, uninterrupted |
| **Root + LSPosed / LSPatch / NPatch** | **Dynamic Hooks (writing Xposed modules on the phone)**, **system voice assistant takeover (Breeno / XiaoAi)**, a Shell running as root | Aimed at tweakers and reverse-engineering/debugging users; leaving it off affects nothing else |

## Client design: native UI and multilingual support

Zafiro is not a toy that wraps a command line in a WebView. Its main interface is built natively with Jetpack Compose:

- **Switchable design languages**: built-in **Material 3 Expressive**, **Material 3**, and an **Apple Liquid Glass** style based on `kyant0:backdrop`; individual UI regions can be themed separately, and blur effects degrade automatically on low-end devices to keep graphics memory under control.
- **8 interface languages with full RTL**: Simplified Chinese, Traditional Chinese, English, Japanese, Spanish, Russian, Arabic, and Persian; Arabic and Persian have complete mirrored layouts while code blocks and log areas stay left-to-right (LTR).

## When Zafiro fits you, and when it doesn't

- **A good fit if**:
  - you have your own model API key (or a relay endpoint) and want to actually connect a large model to Android's screen, filesystem, Python, Shell, SSH, and MCP toolchain;
  - you want the "let the AI operate apps in the background for me" experience of vendor phone assistants, but care more about open source, no hardware lock-in, and being free to switch models;
  - you tinker with Root / LSPosed / LSPatch / NPatch and want to try the closed loop where the agent writes an Xposed Hook itself, compiles the DEX, and self-tests on a virtual display — or you want to swap Breeno / XiaoAi for a model of your choice;
  - you use Claude Code / Cursor on your computer and need a real phone exposed over MCP as a peripheral you can operate, screenshot, and run custom tools on.
- **Probably not a fit if**:
  - you don't want to configure an API key and just want a free, zero-setup cloud chat app on a subscription;
  - your device runs below Android 8.0 (API 26).

---

### Keep reading

- [Dynamic Hooks: writing, compiling, and debugging Xposed / LSPosed modules on your phone](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md)
- [CodeMode and context management: lowering token usage with a QuickJS sandbox and progressive discovery](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md)
- [Phone-Use and background virtual displays: an open-source way to automate your phone in the background](https://github.com/niki914/zafiro/blob/main/docs/android/en/virtual-display-phone-use.md)
- [Two-way MCP: connect your phone to external tools, and expose the real phone to coding agents](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md)
- [System voice assistant takeover: replacing Breeno and XiaoAi with a model of your choice](https://github.com/niki914/zafiro/blob/main/docs/android/en/voice-assistant-takeover.md)
- [On-device Python, Shell, SSH, and Skills](https://github.com/niki914/zafiro/blob/main/docs/android/en/python-shell-ssh-skills.md)
- [Everyday interaction and memory: text-selection actions, quick prompts, and conversation branches](https://github.com/niki914/zafiro/blob/main/docs/android/en/daily-workflow.md)
- [Security and privacy: local masking before data reaches the model, and Shell command approval](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md)
- [Local backup and device migration: a single `.zafiro` file](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md)
- [Frequently asked questions (FAQ)](https://github.com/niki914/zafiro/blob/main/docs/android/en/faq.md)
