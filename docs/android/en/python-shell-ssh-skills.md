# On-device Python, Shell, SSH, and Skills

> Zafiro builds a separate-process Python 3 runtime (Chaquopy), a Shell that can run as user, via Shizuku, or as root, a Doze-resistant SSH client, workspace file tools, Py-Meta-Tool for building custom tools, and a progressive Skills system directly into the Android phone — no remote cloud sandbox needed to run scripts, extend your own tools, and operate remote servers on-device.

## Native Python 3 and Py-Meta-Tool: the agent builds its own tools and calls them in the same round

Many mobile AI clients' "code capabilities" mean shipping your script to a cloud sandbox, where it can touch neither your local files nor grow into a lasting capability. Zafiro runs Python directly on the phone:

- **Python 3 in a separate process**: runs in an independent Python process via Chaquopy, isolated from the main app; no Root and no extra Termux setup needed to run scripts, process local files, or parse data on the phone;
- **Five seed Python tools included**: `web_search` (web search), `web_read` (webpage body extraction), `download_file` (file download), `install_apk` (APK install), and `launch_wechat` (launch WeChat) are preinstalled out of the box, and all of them can be viewed and modified directly;
- **The Py-Meta-Tool self-extension mechanism**: for a task that needs repeating (parsing bills in a specific format, calling an internal API, batch-processing local files, for example), the agent can wrap it into a new custom Python tool through `py_meta_tools`. **Once the tool is written and enabled, it registers into the runtime (`ToolRegistrySynchronizer`) within the same conversation round and is immediately callable**;
- **Connected to CodeMode and MCP**:
  - with [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md) on by default, all custom Python tools are registered in collapsed form automatically, so request schemas don't grow;
  - with the [MCP Server](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) on, enabled custom Python tools can be exposed directly to coding agents such as Claude Code and Cursor on your computer.

## Shell, SSH, and workspace file tools

| Tool capability | Core features | Permission requirements |
|---|---|---|
| **Local Shell** | Runs commands as **ordinary user (user)**, **Shizuku**, or **Root**; pairs with [execution approval rules](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md) to intercept or confirm high-risk commands | Running as user needs no permission; Shizuku / root each need their own grant |
| **SSH remote connections** | Connects to your dev machine, a VPS, or Termux on the phone itself; **Doze / Idle keep-alive optimization** for Android sleep keeps long-running commands from dropping easily; keep-alive can request a battery-optimization exemption | Network plus SSH credentials you configure yourself (no Root) |
| **Workspace file read/write** | Built-in `write` / `edit` tools for managing scripts, configs, logs, and dynamic-Hook Java source trees | The app sandbox workspace needs no special permission |
| **Runtime environment-variable injection** | Maintain custom environment variables and context injection in settings, so you don't have to repaste server addresses, paths, and other fixed values into every conversation | No special permission |

## The Skills system: loaded on demand, installable straight from GitHub

Piling every domain's long operating instructions into the global System Prompt wastes tokens and interferes with itself. Zafiro uses an on-demand **Skills** mechanism (`load_skill`): it watches local Skill files for changes automatically, and installed Skills can be invoked quickly from the input box with `/` autocomplete.

**Seven seed Skills are built in**:

| Built-in Skill | What it does |
|---|---|
| `phone-use` | Screen-operation conventions with virtual-display-first (semantic tree first, screenshots as fallback, mis-tap protection, state verification) |
| `browser-use` | Driving Chrome inside a landscape virtual display for interactive web reading and form operation |
| `app-patch` | The Dynamic Hook closed loop (create pack → write Java 8 → ECJ-compile DEX → cold-start verification on the virtual display) |
| `termux` | Working with a Termux terminal |
| `skill-creator` | Helping you write new custom Skills that follow the conventions |
| `install-skill-from-github` | Pulling and installing community Skills directly from GitHub repositories |
| `zafiro-config` | Helping you inspect and adjust Zafiro's own configuration |

---

### Related documents

- [CodeMode and context management](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md) — how custom tools chain together inside the QuickJS sandbox
- [Two-way MCP](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) — exposing the phone's custom Python tools to desktop coding agents
- [Security and privacy](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md) — the user / Shizuku / Root Shell modes and high-risk command interception rules
- [Local backup and device migration](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md) — how custom Python tools and Skills are packaged and migrated
