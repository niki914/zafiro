# System voice assistant takeover: replacing Breeno and XiaoAi with a model of your choice via LSPosed

> Through LSPosed, Zafiro can take over ColorOS's Breeno assistant and HyperOS's XiaoAi (Super XiaoAi): you keep waking the system assistant with the power button or your voice exactly as before, everyday high-frequency system commands are handed straight back to the native assistant to execute, and only questions that genuinely need intelligent reasoning, research, or tool calls are answered by Zafiro and your choice of BYOK model (Claude, Gemini, DeepSeek, OpenAI, and so on) — rendered directly into the native assistant's cards and thinking blocks.

## Why "route on demand" is the right way to put a different model behind your voice assistant

A phone's built-in system assistant has two natural advantages: global wake-up is extremely convenient, and it's tightly integrated with the low-level system — check the weather, set an alarm, turn on the flashlight, start a timer, adjust brightness or volume, make a call or send a text, and the stock assistant is done in a fraction of a second, with no need to round-trip through a cloud large model.

The real pain point is what happens next: the moment you ask something slightly more complex, want the assistant to analyze something against your own memory and habits, or want it to call an MCP / Python tool you've connected, the stock assistant immediately shows its limits — and it won't let you swap in the model you actually want to use.

Zafiro's takeover is designed specifically around **"simple system commands go straight back to the native assistant; only questions that need real reasoning go to Zafiro"**:

- **Scenarios handed straight back to the native assistant (allowed through by takeover rules)**:
  - "What's the weather tomorrow", "set an alarm for 7 a.m. tomorrow", "turn on the flashlight", "timer for 15 minutes", "call XX", "turn down the screen brightness", "navigate me to work" — when a native rule matches, the command passes straight through, keeping the stock response speed and system-level controls intact;
- **Intelligent scenarios handed to Zafiro**:
  - complex knowledge, code, or technical follow-ups (answered by the Claude, Gemini, DeepSeek, or OpenAI model you specified, with the thinking process and body text streamed);
  - questions that need digging online, reading web content, or making a judgment that draws on your local memory;
  - having the agent run a local Python script, check a server over SSH, or call an external MCP tool you've configured along the way.

The wake-up experience itself stays exactly the same: during Hook installation the main-process agent runtime is pre-connected, cutting the cold-start wait on first wake, and answers and thinking blocks render directly inside the system assistant's native floating window and multi-turn conversation cards.

## Currently supported system assistants and adapted versions

Zafiro's host Hook uses data-driven version configurations with nearest-version matching (`AssistantTakeoverBootstrap`), and currently ships support for two system voice assistants:

| System voice assistant | Package name | Corresponding system | Adaptation mechanism and built-in configuration versions |
|---|---|---|---|
| **Breeno (ColorOS)** | `com.heytap.speechassist` | ColorOS | Intercepts input and native commands and suppresses cleanup actions, rendering the thinking state and body text directly into the native `AIChatViewBean` multi-turn cards; built-in configurations cover `12.8.3`, `12.9.6`, `12.9.9`, `13.3.2`, `13.3.5`, `13.4.3`, and `13.5.2` (matched by nearest version) |
| **XiaoAi / Super XiaoAi (HyperOS)** | `com.miui.voiceassist` | HyperOS | Intercepts the native text/TTS stream and commands outside the allowlist, injecting streamed text responses directly into the native cards; built-in `507013003` configuration |

## Takeover rules

In Zafiro's settings you can freely configure takeover rules by regex or keyword pattern (for example, setting a specific trigger prefix, or pushing system commands like weather, alarms, and the flashlight back to the default assistant). Takeover rules are stored in their own **Takeover rules** group in a [`.zafiro` backup](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md), so they move with you to a new phone.

## Prerequisites and boundaries

- **Permissions and scope**: requires **Root + LSPosed**; enable the Zafiro module in the LSPosed manager and select `com.heytap.speechassist` (Breeno) or `com.miui.voiceassist` (XiaoAi) as the scope.
- **Cross-process isolation**: model API keys, conversation storage, and the agent runtime stay strictly inside Zafiro's main process; the host process only receives pure semantic stream data (Thinking, Tools, Content) over Binder, with no exposure of the main app's internal sensitive state.
- **Safe degradation for high-risk commands**: in the voice assistant host UI, if the agent triggers a Shell command set to `CONFIRM` (requiring a manual confirmation popup), then because the host path has no confirmation UI, Zafiro refuses that command outright rather than letting it through silently.
- **Host upgrade risk**: Breeno and XiaoAi are both closed-source system apps, and a major-version upgrade can change their internal obfuscated class structure and temporarily break the takeover; confirm adaptation for the new version before upgrading the host app.
- **Core vs. optional**: Zafiro's main interface and local agent runtime are the core; voice assistant takeover is an optional extension, and turning takeover off affects no other functionality.

---

### Demos

| Breeno (ColorOS) | XiaoAi (HyperOS) |
|---|---|
| ![ColorOS Breeno voice assistant takeover demo](https://github.com/niki914/zafiro/blob/main/res/takeover/breeno__termux.gif?raw=true) | ![HyperOS XiaoAi voice assistant takeover demo](https://github.com/niki914/zafiro/blob/main/res/takeover/hyper__intro.gif?raw=true) |

---

### Related documents

- [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/en/why-zafiro.md) — the full permission ladder and capability map
- [Dynamic Hooks: writing, compiling, and debugging Xposed modules on your phone](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md) — the same LSPosed-based dynamic patching capability
- [Security and privacy](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md) — Shell command approval and the masking mechanism
- [Local backup and device migration](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md) — how takeover rules travel with a `.zafiro` backup
