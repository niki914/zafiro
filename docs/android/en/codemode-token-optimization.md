# CodeMode and context management: lowering token usage with a QuickJS sandbox and progressive discovery

> CodeMode is Zafiro's tool execution architecture, on by default: it embeds a QuickJS sandbox on the device itself and collapses all MCP tools, custom Python tools, and some low-frequency built-in tools out of the request schema, so the model retrieves APIs on demand with BM25 and chains multiple tools inside a single async JavaScript execution — reducing tool schema size and multi-round-trip overhead while keeping the Prompt Cache prefix stable.

## Why traditional multi-tool agents are slow and token-hungry

For BYOK (bring your own API key) users, the moment the tool count grows, traditional Function Calling exposes three costs immediately:

1. **Tool schemas balloon every request's input tokens**: built-in tools + custom Python tools + a few external MCP servers easily means thirty to fifty tool definitions. Even when this round you only ask one simple question, every request still has to send several thousand to over ten thousand tokens of JSON schema to the model in full.
2. **Prompt Cache hit rates keep getting broken**: whenever an MCP server is added or removed or a custom tool is toggled, the `tools` array at the top of the request changes, blowing straight through the upstream model's Prompt Cache prefix.
3. **Multi-step tasks carry a high round-trip cost**: list → filter entries → call a second tool → assemble the result. In the traditional mode every step means resending the whole history to the large model for another inference pass — it slows responses down and stuffs context with intermediate noise.

## How CodeMode's three layers work

Zafiro ships CodeMode on by default (it can be switched off at the top of the tool settings, reverting to the traditional direct mode). Three parts work together:

### 1. Tool collapsing and Prompt Cache stability

The runtime (`ToolRegistrySynchronizer`) assigns each tool an exposure policy (`Direct` / `Collapsed` / `ModelOnly`):

- **High-frequency core tools** stay exposed as `Direct`;
- **All external MCP tools**, **all custom Python tools**, and dedicated low-frequency built-in tools (`notify`, `view_image`, `ssh`, `py_meta_tools`, `app_patch`) are all set to `Collapsed` — they are still registered and executable at any time, but they **never enter the `tools` schema sent to the model**;
- `codemode` itself is exposed to the model as the single execution entry point.

As a result, no matter how many MCP servers you attach or custom Python tools you create, the request prefix sent to the model stays stable, and the Prompt Cache prefix stays valid even as the toolset grows. Turn the switch off and every tool (including cached MCP tools) immediately reverts to `Direct`.

### 2. BM25 progressive API discovery

Collapsed tools do not go "blind" to the model. The sandbox mounts a **BM25**-based progressive discovery engine (`DiscoveryEngine`): when the model needs a certain kind of capability, it queries related tools and their trimmed type declarations by keyword inside the script, paying the token cost of a declaration only in the round where it is actually called.

### 3. Chained calls and data filtering inside the QuickJS sandbox

In a single `codemode` call the model submits an async JavaScript function body, executed by the on-device **QuickJS** sandbox (`quickjs-kt`):

- **Many tools chained in one round**: call multiple tools sequentially or in combination inside one script, loop and filter JSON, and return only the distilled final result to the model — noticeably fewer unnecessary inference rounds;
- **Session-level state (`store` / `load`)**: stash intermediate JSON data between multiple `codemode` calls in the same conversation, so large chunks of temporary data don't have to be hauled back and forth through the conversation history;
- **Output truncation and disk export**: sandbox output has a hard memory cap; results longer than `maxOutputTokens` are automatically truncated and exported to a local file (`tool_output`), so a single tool return can't blow up the context window;
- **Isolation and interruptibility**: QuickJS instances are configured with memory limits, call-stack limits, and an interruptible timeout, and an active sandbox is closed immediately when you stop generation or reset the session.

## The security boundary: CodeMode does not bypass permissions or approvals

When CodeMode bridges back into `ToolRegistry`, it preserves the current session's `AgentTenantContext` in full. Any controlled tool called from inside a sandbox script still goes through the normal pre-checks, Shell execution approval rules, and sensitive-data masking chain — there is no permission bypass.

Also, when you select `codemode` for external exposure in the [MCP Server](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) settings, the UI pops up an explicit risk warning — because an external caller could reach tools that were not exposed individually, indirectly, through sandbox scripts, and it only takes effect after you actively confirm.

## Companion context and bill controls

On top of CodeMode, Zafiro ships four runtime mechanisms that directly save money and hassle:

- **Context window usage display**: the UI shows the current conversation's context usage in real time and refreshes it automatically at segment boundaries;
- **Manual and threshold-based auto compaction (`/compact`)**: type `/compact` to compact the conversation history immediately, or set a threshold to trigger it automatically; the resulting summary is presented as a clearly delimited card;
- **Repetition detection**: when the runtime catches the model falling into repeated output or a futile retry loop, it intervenes promptly, so an unattended session doesn't keep burning your API balance;
- **Fast model and thinking-depth switching**: switch models and Thinking levels right from the home screen — a lightweight model for simple steps, a stronger one when a task gets hard.

---

### Related documents

- [Two-way MCP](https://github.com/niki914/zafiro/blob/main/docs/android/en/two-way-mcp.md) — how multi-MCP setups pair with CodeMode collapsing
- [On-device Python, Shell, SSH, and Skills](https://github.com/niki914/zafiro/blob/main/docs/android/en/python-shell-ssh-skills.md) — how custom Python tools enter the registry in the same round they are created
- [Security and privacy](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md) — how masking and Shell command approval protect tool execution
- [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/en/why-zafiro.md) — the overall positioning and permission ladder
