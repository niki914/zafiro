# Security and privacy: local masking before data reaches the model, and Shell command approval

> Zafiro uses a local-first architecture: conversations and configuration live in the device's local Room database and sandbox by default, with no cloud account required. On the two risk surfaces of data and execution, Zafiro provides "local masking of sensitive data before anything is sent to the model API" and "a configurable four-mode Shell command approval policy", so that giving the agent real tool permissions still comes with clear boundaries you control.

## 1. Local sensitive-data masking before anything reaches the model

In BYOK mode, one of the biggest privacy concerns is accidentally sending an API key, a token, a phone number, or an internal-network address to the upstream model provider when you paste in logs, run Shell commands, or read configuration files.

Before every request is serialized and sent to the model API, Zafiro runs a masking scan locally on the device over the entire history about to be sent (`MaskingHook` / `SessionMasker`):

- **Every outbound text surface is covered**: not only your user input, but also assistant history text, tool call arguments (`ToolCall`), and both successful and failed tool outputs (`ToolResult`);
- **Session-stable placeholders**: matched sensitive strings are replaced with placeholders carrying a type tag and a sequence number (the same piece of sensitive text maps to the same placeholder within one session, so the model can still follow what refers to what), while the original conversation stored on the phone is not damaged;
- **Built-in rules plus custom rules**: the built-in `API_KEY` rule (matching `sk-[a-zA-Z0-9_-]{20,}`) is enabled by default, and you can add arbitrary literal or regex rules at any time to block phone numbers, email addresses, private domains, personal token prefixes, and the like.

## 2. Shell execution policy and high-risk command interception

Because Zafiro's Shell tool supports three identities — ordinary user (user), Shizuku, and Root — the model must be kept from misjudging and executing destructive commands. Zafiro provides customizable **execution rules**, where each rule can be set to one of four execution modes:

| Mode | Behavior |
|---|---|
| `CONFIRM` | Pauses command execution and pops up a manual confirmation request; tapping reject terminates the current round at once; if you're on a host path with no confirmation UI (such as [system voice assistant takeover](https://github.com/niki914/zafiro/blob/main/docs/android/en/voice-assistant-takeover.md)), the command is refused safely instead of being silently executed |
| `ALWAYS` | Intercepts unconditionally on match, completely prohibiting the model from running this kind of command |
| `LOCKED_ONLY` | Intercepts only while the phone is locked, so unattended background tasks can't trigger commands by mistake |
| `DISABLED` | Temporarily disables the rule |

**Built-in default high-risk protection rules** (enabled in `CONFIRM` mode out of the box) cover these high-risk command patterns:

- `rm -rf` (including split spellings and `--recursive --force` long-option combinations)
- `mkfs`, `dd`
- `pm uninstall`, `cmd package uninstall`
- `su`, `setprop`, `reboot`

## 3. Explicit boundaries and authorization safeguards for privileged operations

Beyond masking and Shell rules, Zafiro also isolates a few key high-privilege entry points explicitly:

- **First-time high-privilege consent**: before first enabling [Phone-Use](https://github.com/niki914/zafiro/blob/main/docs/android/en/virtual-display-phone-use.md) and before first creating a [Dynamic Hook](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md) pack, explicit one-time user consent is required;
- **Hard exclusion of system processes**: Dynamic Hooks never load into system processes with `uid < 10000`, and includes a callback exception circuit breaker;
- **CodeMode does not bypass approval**: any tool bridged through the [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md) QuickJS sandbox still inherits the current session's permissions and command-approval context in full;
- **MCP Server network auth and protection**: with the local [MCP Server](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) on, Bearer Token verification is supported, binding to `127.0.0.1` automatically enables DNS Rebinding protection, and exposing `codemode` externally pops up an explicit risk warning first;
- **Backups strip secrets by default**: when a [`.zafiro` backup](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md) is exported, model API keys, custom request headers, and MCP credentials are all stripped by default, so a shared backup file can't leak keys.

---

### Related documents

- [Local backup and device migration](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md) — the backup secret-stripping mechanism and its 8 groups
- [Two-way MCP](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) — how the MCP Server authenticates and limits what's exposed
- [Dynamic Hooks: writing, compiling, and debugging Xposed modules on your phone](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md) — system-process exclusion and the circuit breaker
- [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/en/why-zafiro.md) — the full permission ladder
