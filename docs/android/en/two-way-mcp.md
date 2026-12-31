# Two-way MCP: connect your phone to external MCP services, and expose the real phone itself as an MCP server for coding agents

> Zafiro implements MCP (Model Context Protocol) in both directions: as an MCP client it connects to external HTTP/HTTPS MCP services to extend the on-phone agent's toolset, and as a built-in stateless Streamable HTTP MCP server (`/mcp`) it exposes the Android phone's screen control, system tools, and your enabled custom Python tools directly to coding agents such as Claude Code and Cursor on your computer.

## Direction one: the phone as an MCP client, connecting external services

In Zafiro's settings you can plug self-hosted or third-party MCP services straight into conversations on the phone:

- **Standard HTTP connection with custom auth**: add a server name, an `http://` or `https://` address, and optional custom request header JSON (for example `{ "Authorization": "Bearer xxx" }`);
- **Discovery warm-up and status feedback**: when the input box becomes active, MCP tool discovery is warmed up automatically, and loading or connection-failure states are injected clearly into the runtime context to make troubleshooting easier;
- **No token growth under CodeMode**: with [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md) on by default, every tool an external MCP server exposes is collapsed automatically, instead of being stuffed into every request's `tools` schema — nothing is discovered via BM25 and called until it's actually needed. Even with several tool-heavy MCP services attached, the Prompt Cache isn't disrupted;
- **A typical combination**: when writing [Dynamic Hooks](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md), for example, Zafiro on the phone can connect over MCP to [REA](https://github.com/morluto/rea) or MT Manager's built-in "APK MCP" to pin down the target app's exact class names and method signatures, then finish writing the Java, compiling the DEX, and verifying on the virtual display locally on the phone.

## Direction two: exposing the Android phone as an MCP server for desktop coding agents

Zafiro ships a Ktor CIO-based **stateless Streamable HTTP MCP server** (endpoint path `/mcp`), turning the phone into a real-device peripheral for your desktop development environment.

### How it's used, and what problem it solves

When you develop Android apps or debug on a real device with Claude Code, Cursor, or another MCP-capable coding agent on your computer, the agent can usually only read and write local code and run unit tests — the moment it needs to verify a real UI and real interactions, you have to pick up the phone yourself, operate it, screenshot it, and paste the result back into the chat.

With Zafiro's MCP server turned on (reached over the LAN or a port forwarded with `adb forward`):

- **A real-device end-to-end QA loop**: the coding agent on your computer connects straight to `http://<host>:<port>/mcp` and calls whichever of your exposed tools it needs — screen taps and input, screenshots, launching apps, reading the app list, Shell — operating the real phone itself to verify UI and business flows;
- **Custom Python tools exposed along with it**: custom Python tools you wrote and enabled in Zafiro through [Py-Meta-Tool](https://github.com/niki914/zafiro/blob/main/docs/android/en/python-shell-ssh-skills.md) can likewise be selected for exposure on the MCP server (the server preloads enabled custom Python tools before each request), plugging phone-specific scripts straight into your desktop agent workflow.

## Security design and boundaries

Opening up phone capabilities as a network interface demands explicit boundaries. Zafiro's server pipeline has several guards:

| Security mechanism | How it works |
|---|---|
| **Off by default, opt-in per tool** | The MCP server doesn't start by default; once enabled, you choose by hand which built-in tools and custom Python tools to expose |
| **Bearer Token auth** | With a token configured, the Ktor request pipeline checks `Authorization: Bearer <token>` at the very front; missing or mismatched tokens get a direct `401 Unauthorized` |
| **DNS Rebinding protection** | When bound to the loopback address `127.0.0.1` (for example alongside `adb forward`), `enableDnsRebindingProtection` is enabled automatically |
| **Local permissions and approvals are not bypassed** | Calls triggered over MCP are still governed by Zafiro's local permission system and its [Shell execution rules and sensitive-data masking](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md) |
| **An extra warning before exposing `codemode`** | Trying to expose the `codemode` tool externally pops up a warning dialog, noting that an external caller may indirectly reach local tools that were not exposed individually, through sandbox scripts |
| **Credentials stay out of backups by default** | External MCP custom request headers and the on-phone MCP server's Bearer token are stripped by default when a [`.zafiro` backup](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md) is exported |

---

### Related documents

- [CodeMode and context management](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md) — how multiple MCP connections keep token usage low
- [On-device Python, Shell, SSH, and Skills](https://github.com/niki914/zafiro/blob/main/docs/android/en/python-shell-ssh-skills.md) — how to write custom Python tools you can expose over MCP
- [Dynamic Hooks: writing, compiling, and debugging Xposed modules on your phone](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md) — how a decompilation MCP fits into completing the patch loop
- [Security and privacy](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md) — the masking and command-approval mechanisms
