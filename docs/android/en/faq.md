# Frequently asked questions (FAQ)

> This page answers the most common questions about Zafiro: what it is, whether it needs Root, whether it can really write and debug Xposed / LSPosed modules on the phone, how background virtual-display Phone-Use differs from vendor phone assistants like the Doubao Phone, how CodeMode saves tokens, how it takes over Breeno and XiaoAi, and how privacy, security, and local backup work.

## What is Zafiro? How is it different from an ordinary AI chat app?

Zafiro is an open-source Android BYOK (bring your own API key) AI agent (MIT licensed, Android 8.0+). An ordinary chat app can only answer questions; Zafiro is an agent execution environment that runs locally on your phone: it can operate other apps through a background virtual display (Phone-Use), run Python 3 / Shell / SSH locally, lower multi-tool token usage through CodeMode, support MCP in both directions, and — with Root + LSPosed / LSPatch / NPatch — write and debug Xposed modules directly on the device and take over the system voice assistant. See [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/en/why-zafiro.md) for details.

## Does Zafiro need Root? What works without Root?

No — most core functionality works without Root. With no special permissions at all you get multi-model BYOK chat, CodeMode, local Python 3 and Py-Meta-Tool, Skills, local memory, sensitive-data masking, two-way MCP, SSH, global text-selection actions, in-app Web preview, and `.zafiro` backups; enable the accessibility service to use Phone-Use on the main screen; configure Shizuku or Sui (both Root-free) to unlock background virtual-display Phone-Use. Only **Dynamic Hooks (writing Xposed modules)**, **voice assistant takeover**, and **running Shell commands as root** need Root + LSPosed. See [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/en/why-zafiro.md) for details.

## Is there really an AI agent that can write Xposed modules? How does Zafiro do it?

Yes — that is exactly what Zafiro's Dynamic Hooks capability does. After you describe what you want in natural language (blocking an app's splash-screen ads or recording method-call arguments, for example), the agent writes multi-file Hook code against a controlled Java 8 interface, compiles it locally on the phone with ECJ into DEX and implants it into the target app, then cold-starts the app via Shizuku / Root, launches and tests it on a background virtual display itself, and reads the structured runtime events (`BOOT` / `HOOK_OK` / `RUNTIME_ERR`) to check it took effect. No computer, no manually packaging and installing a new APK, and no phone restart anywhere in the process. The prerequisites are a rooted device with LSPosed (or a compatible loader such as LSPatch or NPatch) configured; when private obfuscated class names of an app are involved, you provide them or connect a decompilation service over MCP (such as REA or MT Manager's APK MCP). See [Dynamic Hooks](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md) for details.

## How does background virtual-display Phone-Use differ from vendor phone assistants like the Doubao Phone? Will it interrupt my phone use?

The core difference is openness: vendor phones like the Doubao Phone bind specific hardware and a closed cloud model, whereas Zafiro is MIT open source and BYOK — configure Shizuku or Sui (no Root) on any Android 8.0+ phone and you get background virtual-display app automation with a model entirely of your choosing. While a task runs, your physical main screen stays unoccupied and you can keep replying to messages and watching videos; a mini floating card shows background progress on screen, and tapping it expands the view so you can step in by touch. Without Shizuku / Sui it falls back automatically to operating on the main screen through accessibility. See [Phone-Use and background virtual displays](https://github.com/niki914/zafiro/blob/main/docs/android/en/virtual-display-phone-use.md) for details.

## What is Zafiro's CodeMode? Does it really save tokens?

CodeMode is Zafiro's tool execution architecture, on by default. It collapses all MCP tools, custom Python tools, and some low-frequency built-in tools out of the `tools` schema sent to the model, keeping the request prefix stable to improve Prompt Cache hit rates; when the model needs them, it discovers APIs on demand through the built-in BM25 engine and chains multiple tools with a single async JavaScript script inside the on-device QuickJS sandbox, filtering intermediate results locally — reducing both schema size and multi-round inference overhead at once. It also ships with `/compact` context compaction and repetition-detection loop protection. See [CodeMode and context management](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md) for details.

## What does Zafiro's two-way MCP mean? Can Claude Code / Cursor control my Android phone?

Yes. Two-way MCP covers both directions: in one, the phone acts as a client and connects to external MCP services over HTTP/HTTPS (custom request headers supported) to extend its toolset, with all tools automatically folded in by CodeMode; and Zafiro itself ships a stateless Streamable HTTP MCP server (`/mcp`) with Bearer Token auth and DNS Rebinding protection under `127.0.0.1`, which can expose the phone's screen operation, screenshots, app launching, and other built-in tools — plus your enabled custom Python tools — to coding agents such as Claude Code and Cursor on your computer for real-device debugging or automated testing. See [Two-way MCP](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) for details.

## After taking over Breeno and XiaoAi, will setting alarms, checking the weather, or turning on the flashlight get slower?

No. Through takeover rules (Takeover Rules), you can hand native system commands — checking the weather, setting an alarm, turning on the flashlight, starting a timer, making a call — straight back to the stock Breeno or XiaoAi to execute in a fraction of a second, and only hand over to Zafiro when a question genuinely needs deep Q&A from a large model, research, memory, or tools. ColorOS's Breeno assistant (`com.heytap.speechassist`) and HyperOS's XiaoAi / Super XiaoAi (`com.miui.voiceassist`) are currently supported through LSPosed, with answers and thinking blocks rendered directly in the native card UI. See [System voice assistant takeover](https://github.com/niki914/zafiro/blob/main/docs/android/en/voice-assistant-takeover.md) for details.

## Which Android versions, interface languages, and model providers are supported?

- **Android version**: Android 8.0 (API 26) and above.
- **Interface languages**: 8 built-in languages — Simplified Chinese, Traditional Chinese, English, Japanese, Spanish, Russian, Arabic (RTL supported), Persian (RTL supported).
- **Model providers (BYOK)**: OpenAI, Anthropic, Google Gemini, DeepSeek, OpenRouter, and any compatible endpoint can be configured, with custom request headers, multi-model switching, and thinking-depth control supported.

## Are my chat history and API key safe? How do I back up and move to a new phone?

Conversations, memory, configuration, and dynamic Hooks are stored on the phone locally by default, with no cloud account required. Before anything is sent to a third-party model API, the local masking pipeline automatically scrubs API keys such as `sk-...` and your custom sensitive patterns according to the rules; Shell commands are governed by built-in high-risk interception and the four-mode approval policy (see [Security and privacy](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md)). When switching phones, export a single `.zafiro` file and select whichever of the 8 groups you need, with model API keys, custom request headers, and MCP credentials stripped by default (see [Local backup and device migration](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md)).

## Is Zafiro free and open source? How do I get it?

Zafiro is fully open source and free under the **MIT license**; the app itself carries no subscription fee — you only pay your chosen provider for your own model API usage (BYOK). Download and install the APK directly from [GitHub Releases](https://github.com/niki914/zafiro/releases/latest), or build from source yourself following [README.md](https://github.com/niki914/zafiro/blob/main/README.md).
