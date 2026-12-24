# Zafiro Settings Reference

This document explains **every adjustable setting in Zafiro** in plain language,
assuming you have never seen this app (or an AI agent app) before. Every term is
defined the first time it is used.

If you only read one paragraph: **settings are stored as plain text files in the
app's private folder**, and this document tells you what each one means, its
default, and whether changing it takes effect immediately or after a restart.

---

## 0. Words you will keep seeing

These words appear throughout the settings and the rest of this document.

- **Agent / LLM.** An *agent* is the AI assistant you talk to. It is powered by an
  **LLM** (Large Language Model) — a program, usually running on a company's
  server, that reads text and writes text back. "The model" means the same thing.
- **Tool.** Something the agent can *do* besides talk: run a shell command, take
  a screenshot, search the web, and so on. Each tool has a **name** and a
  **description** (instructions for the model on when to use it). The model
  decides which tool to call; the app then actually runs it.
- **Skill.** A plain text instruction file (named `SKILL.md`) that teaches the
  model how to do a specific job (for example, "how to control the phone" or
  "how to publish a release"). Skills are *advice*; they do not add new powers by
  themselves.
- **MCP.** "Model Context Protocol" — an agreed way for an agent to talk to an
  outside program that offers extra tools. Think of it as a standard plug shape:
  if a program speaks MCP, Zafiro can use its tools. Servers can be **HTTP**
  (reachable over a network address) or **stdio** (a small program the app starts
  and talks to directly).
- **Turn / Round.** One **turn** (or **round**) is one request from you and
  everything the agent does in response — including any tool calls — until it
  stops and answers.
- **Context / Context window.** The **context** is everything the model can
  "see" at once: the system instructions, the conversation so far, and tool
  results. The **context window** is the maximum amount of that text the model
  can hold, measured in **tokens**.
- **Token.** A token is a chunk of text — roughly ¾ of an English word, or a
  couple of characters of Chinese. Models read and write in tokens; limits and
  prices are measured in tokens. You do not type tokens; this is just the unit.
- **Cold / Hot setting.** A **hot** setting takes effect as soon as you change
  it. A **cold** setting is only read when a session starts, so it needs a
  **restart** (or a new conversation) before the change applies. Each setting
  below is labelled.
- **Sandbox.** The app's own private storage folder, which other apps cannot
  read. Zafiro keeps its settings there.
- **Root / Shizuku.** Two ways an app can obtain extra system power on Android.
  **Root** means the phone's owner has unlocked full administrator access.
  **Shizuku** is a helper app that lends another app selected privileged
  abilities *without* full root. Zafiro can use either, if present, to run
  privileged shell commands.

---

## 1. Where settings live

Zafiro stores settings as JSON files (JSON is a plain-text format for
key/value data) under its sandbox:

```
/data/data/<package>/files/settings/
```

Inside that folder, settings are grouped by area, for example:

| File (relative to `settings/`) | What it holds |
|---|---|
| `app_state.json` | General app preferences (theme, floating bubble, etc.) |
| `llm/saved_configs.json` | Saved AI models and their connection details |
| `rules/execution_rules.json` | Safety rules that block or confirm commands |
| `rules/masking_rules.json` | Patterns of secret text to hide |
| `rules/takeover_rules.json` | Voice-assistant takeover behaviour |
| `tools/mcp/servers.json` | External tool servers (MCP) |
| `tools/mcp/service.json` | Zafiro acting *as* a tool server for other apps |
| `tools/custom_py_tools.json` | Your own Python tools |
| `tools/builtin_tools.json` | On/off switches for built-in tools |
| `tools/text_actions.json` | Quick text actions |
| `agents/` | Agent profiles and their memories |
| `prompts/quick.json` | Quick-start prompt buttons |

You normally change these through the app's Settings screens. Advanced users can
edit the files directly (back them up first).

---

## 2. General app preferences (`app_state.json`)

These affect the look of the app and everyday behaviour. Most are **hot**.

### Appearance

- **`theme_mode`** — Light, dark, or follow the system. *Default: dark.* Hot.
- **`theme_style`** — The visual design language. One of:
  - `md3` — standard Google **Material 3** design.
  - `md3e` — **Material 3 Expressive**, a rounder, bolder variant.
  - `liquid` / `LiquidGlass` — a translucent "glass" style.

  *Default: `md3e`.* Hot.
- **`theme_seed_color`** — The base accent colour (a hex code like `FFFABD00`);
  the rest of the palette is generated from it. *Default: amber.* Hot.
- **`markdown_scale`** — How large Markdown text (formatted text — bold, lists,
  code blocks) is drawn. Range **0.6 to 1.4**; `1.0` is normal size.
  *Default: 1.0.* Hot.
- **`model_chooser_style`** — How the model picker is shown:
  - `detailed` — larger rows with more information.
  - `compact` — tighter list.

  *Default: `detailed`.* Hot.
- **`always_show_message_actions`** — Always show the per-message action buttons
  (copy, retry, etc.) instead of only on tap/long-press. *Default: on.* Hot.

### Chat behaviour

- **`always_show_detailed_tool_output`** — Show the full raw output of every tool
  call in the chat. Useful for debugging, but very large outputs can make the
  interface slow. *Default: on.* Hot.
- **`load_last_conversation_on_startup`** — Reopen the conversation you were last
  in when the app starts. *Default: on.* Hot.
- **`pinned_conversations`** — A list of conversation IDs you have pinned to the
  top. *Default: empty.* Hot.
- **`language_tag`** — Force a specific UI language (empty = follow the phone).
  *Default: empty.* Hot.

### Floating bubble (a small draggable ball over other apps)

- **`floating_ball_enabled`** — Show the bubble at all. *Default: on.* Hot.
- **`floating_ball_opacity_percent`** — How see-through the bubble is, **0–100**
  (internally clamped to at least 10% so it never fully disappears).
  *Default: 60.* Hot.
- **`floating_ball_auto_expand`** — Expand the bubble into a small panel
  automatically when something needs attention. *Default: on.* Hot.
- **`floating_ball_submerged_offset_dp`** — How far (in **dp**, a screen-size unit
  that scales with density) the bubble tucks against the screen edge when idle.
  *Default: 8.* Hot.

### Notifications & screen

- **`resident_notification_enabled`** — Keep a permanent notification while the
  agent service runs (Android requires a visible notification for background work).
  *Default: on.* Hot.
- **`turn_notification_enabled`** — Post a notification when a turn finishes or
  needs approval, so you can leave the app. *Default: on.* Hot.
- **`keep_screen_on`** — Keep the screen awake while the agent is answering or
  running tools. *Default: on.* Hot.
- **`telemetry_enabled`** — Send anonymous crash/diagnostic data to help improve
  stability. **Off means nothing is sent.** *Default: off.* Hot.

### Voice assistant

- **`voice_assistant_isolated_session`** — When the system voice assistant
  (e.g. Breeno/XiaoAi) is taken over by Zafiro, give it its own separate
  conversation instead of mixing into your main chat. *Default: on.* Hot.
- **`phone_use_consent_granted`** — Records that you agreed to let the agent
  control the screen (phone-use). *Default: whatever you chose at first run.* Hot.
- **`onboarding_completed`** — Whether the first-run walkthrough is done. Hot.
- **`last_notified_update_version`** — Last app version you were notified about.
  Hot.

> **Agent-side runtime knobs that also live in `app_state.json`** — these are
> covered in detail in section 3 because they affect the model, not just the UI:
> `repetition_sensitivity`, `llm_retry_max_attempts`, `llm_idle_timeout_seconds`,
> `context_compaction_threshold_percent`, `stop_round_on_command_deny`.

---

## 3. Agent runtime settings (model behaviour)

These control how the model "thinks" and how the app guards against problems.
They live in `app_state.json` (and some are mirrored into a saved model config).

- **`llm_idle_timeout_seconds`** — How long the app waits for the model to send
  *any* data before giving up and stopping the turn. If the model is thinking
  silently for longer than this, the turn is aborted. `0` = wait indefinitely
  (not recommended). *Default: 60.* **Cold** (applied per session start).
- **`llm_retry_max_attempts`** — How many times the app retries a failed request
  to the model (network hiccup, server error) before reporting failure.
  *Default: 3.* **Cold.**
- **`stop_round_on_command_deny`** — If a command is **denied** (by you at an
  approval prompt, or by a safety rule), stop the whole turn immediately instead
  of letting the model try something else. *Default: on.* **Cold.**
- **`context_compaction_threshold_percent`** — When the conversation fills this
  percentage of the model's **context window**, older history is automatically
  summarised ("compacted") to free space. Lower = summarise sooner (cheaper, but
  forgets more); higher = keep more detail (costlier, risk of hitting the limit).
  Range 0–100. *Default: 70.* **Hot.**
- **`repetition_sensitivity`** — Guards against the model getting stuck repeating
  itself ("loop"). Higher sensitivity catches loops sooner but can also cut off
  normal text that happens to repeat. The levels map to *"how long must the
  repeated chunk be"* (`min unit`) and *"how many times must it repeat"*
  (`max repeats`):

  | Level | Catches a chunk repeated… | Notes |
  |---|---|---|
  | `off` | never | detection disabled |
  | `relaxed` | ≥24 times, chunk ≥8 chars | least sensitive |
  | `loose` | ≥16 times, chunk ≥6 chars | **default** |
  | `standard` | ≥14 times, chunk ≥5 chars | |
  | `strict` | ≥10 times, chunk ≥4 chars | |
  | `stricter` | ≥7 times, chunk ≥4 chars | |
  | `strictest` | ≥6 times, chunk ≥3 chars | most sensitive, most false positives |

  **Hot** (applied each turn).

### Per-model settings (in `llm/saved_configs.json`)

Each saved model entry has its own fields:

- **`provider`, `endpoint`, `apiKey`, `model`** — Where and how to reach the
  model: the provider name, the web address (URL) of the API, your secret key,
  and the model's identifier. *The key is sensitive — keep it private.*
- **`protocol`** — The "dialect" the API speaks (OpenAI-style chat completions,
  Anthropic messages, Responses API, etc.). Pick the one your provider documents.
- **`supportsImages`** — Whether this model can understand pictures (needed for
  `view_image` and phone screenshots). *Default: off.*
- **`prompt`** — A free-text instruction prepended to every conversation with
  this model (its "system prompt"). Leave empty to use the built-in behaviour.
- **`memoryPrompt`** — Extra instruction specifically about how to use the
  memory tool.
- **`maxTokens`** — The most tokens the model may write in a single reply.
  *Default: 128,000.* Higher allows longer answers/code; may cost more.
- **`contextWindowTokens`** — The model's total context size in tokens, used as
  the denominator for compaction. If left at 0 it falls back to a default.
- **`thinkingLevel`** — How much "internal reasoning" to request from models that
  support it (`low`/`medium`/`high`; empty = let the provider decide). More
  thinking can improve hard tasks but costs tokens/time.
- **`proxy`** — An optional network proxy URL.
- **`idleTimeoutSeconds`, `retryMaxAttempts`, `repetitionSensitivity`,
  `compactionThresholdPercent`** — Same meaning as in section 3; a saved model can
  override the global defaults.

---

## 4. Safety: execution rules (`rules/execution_rules.json`)

**Execution rules** are a guard list. Before the agent runs a shell command (or
certain privileged actions), the app compares the command against these rules.
Each rule has a **name**, an **enabled mode**, and a list of **patterns**.

- **Pattern** — a regular expression (a text-matching formula) or keyword that
  the command is checked against. If it matches, the rule fires.
- **Enabled mode** — what happens when a rule fires:
  - `DISABLED` — rule ignored.
  - `ALWAYS` — always active.
  - `LOCKED_ONLY` — only active while the phone is locked.
  - `CONFIRM` — pause and ask *you* to Allow or Deny before running.

Zafiro ships one default rule, **`builtin-dangerous`** (mode `CONFIRM`), which
prompts before clearly destructive or privileged commands such as:

- `rm -rf` (recursive force delete),
- `mkfs` (format a filesystem),
- `pm uninstall` / `cmd package uninstall` (remove an app),
- `su` (gain root), `setprop` (change system properties),
- `dd` (raw disk write), `reboot`.

Notes:
- A **root session** is treated as if it used `su`, so the `\bsu\b` pattern also
  gates root commands.
- **If no approval prompt can be shown** (for example a background or
  remote/MCP-driven turn), a `CONFIRM` match is **denied**, not silently run.

**How to think about this:** deleting a rule is the same as removing that safety
check. Add your own rules with patterns that match commands you want gated.

---

## 5. Safety: masking rules (`rules/masking_rules.json`)

**Masking** hides secrets (API keys, passwords, tokens) from being written into
logs or shown. Each rule has a **kind** (a label such as `API_KEY`) and
**patterns** that recognise the secret's shape. When text matches, it is replaced
with a placeholder before it leaves the app.

- **`kind`** — A non-empty label without template markers (`{{ }}`) or newlines.
- **`patterns`** — The regular expressions that detect the secret.

---

## 6. Voice assistant takeover (`rules/takeover_rules.json`)

"Takeover" makes the phone's built-in assistant (e.g. Breeno, XiaoAi) answer via
Zafiro instead. Requires the LSPosed module and, for many targets, root.

- **`defaultTarget`** — Who answers by default: `NATIVE_ASSISTANT` (let the built-in
  assistant answer) or `ZAFIRO` (Zafiro answers). *Default: ZAFIRO.*
- **`rules`** — Per-case overrides, each with a **name**, **target**
  (`ZAFIRO`/`NATIVE_ASSISTANT`), **enabled**, and **patterns** (keywords that, if
  the user's request contains them, pick this rule).

---

## 7. Tools

### Built-in tools (`tools/builtin_tools.json`)

Simple on/off switches for the tools Zafiro ships with (shell, screenshots,
phone-use, file access, memory, etc.). If the file is missing, defaults apply
(most are on). Turn a tool **off** to stop the model from using it.

### Custom Python tools (`tools/custom_py_tools.json`)

Tools you (or the agent) wrote in Python. Each entry has a **name**, the **code**,
a **description**, a **schema** (the JSON description of its inputs, shown to the
model), an **enabled** flag, and a **timeout** in milliseconds.

> **Why some Python packages won't work here:** Zafiro runs Python inside the app
> with an embedded interpreter called **Chaquopy**. It supports the Python
> standard library and pure-Python packages, but **cannot compile native
> extensions** (packages that ship machine-code, like `pydantic-core`). Install a
> package and it fails to build → that package is not usable in-app.

### MCP servers (`tools/mcp/servers.json`)

External tool servers. Each entry has a **name**, a **url**, optional **headers**
(extra HTTP headers, e.g. auth), and **enabled_for_agents** (which agent profiles
may use it).

- A `url` beginning with **`py:`** means the server is a small Python program that
  runs **inside the app's own Python** (no network, no extra install). Example:
  `py:my_server_module`.
- Any other `url` is treated as **HTTP** and must be reachable from the phone.

### Zafiro as a tool server (`tools/mcp/service.json`)

This is the reverse: it lets *other* programs (your desktop coding tools, etc.)
use Zafiro's tools over a local network port.

- **`enabled`** — Turn the server on. *Default: off.*
- **`port`** — The network port it listens on. *Default: 8791.* Range 1024–65535.
- **`host`** — The address it binds to. *Default: 127.0.0.1* (this phone only).
- **`bearerToken`** — A password-like token callers must present. **Set this** if
  you expose more than the phone itself.
- **`exposedTools`** — Which tools are offered. Defaults include screen control,
  open, screenshots, app listing, skills, notifications, image view, memory,
  shell, and ssh. **Leaving `shell`/`ssh` exposed with no token lets any local
  app run commands — restrict these.**
- **`keepScreenOn`** — Keep the screen awake while the server runs. *Default: on.*

---

## 8. Agents (`agents/`)

An **agent profile** is a named variant of Zafiro (e.g. "main", or a specialised
one) with its own name, alias, order, and memory behaviour.

- **`memoryMode`** — `SharedMain` (shares the main memory) or `Disabled`.
- **`enabled`** — Whether the profile is active.
- **`order`** — Sort position in lists.

Each profile can have its own **memory** (durable facts injected into every turn)
and its own prompt.

---

## 9. Skills, prompts, and text actions

- **Skills** — Instruction files (`.agents/skills/*/SKILL.md` in development, or
  installed under the app's skills folder). Each has a **name** and a
  **description** that tells the model when to load it.
- **Quick prompts** (`prompts/quick.json`) — The preset buttons shown to start a
  conversation.
- **Text actions** (`tools/text_actions.json`) — One-tap actions on selected text
  (summarise, translate, etc.).

---

## 10. Quick reference: cold vs hot

| Setting | Effect |
|---|---|
| `theme_*`, `markdown_scale`, floating-ball keys, notification keys | Hot |
| `context_compaction_threshold_percent`, `repetition_sensitivity` | Hot (per turn) |
| `llm_idle_timeout_seconds`, `llm_retry_max_attempts`, `stop_round_on_command_deny` | **Cold** — restart / new session |
| Per-model `maxTokens`, `contextWindowTokens`, `thinkingLevel`, `prompt` | Read at session start — **new conversation** |

---

## 11. Troubleshooting mindset

- **"A setting won't take effect."** Check the cold/hot column above; many runtime
  settings only apply to a newly started session.
- **"The agent keeps hitting a confirmation prompt."** That is an execution rule
  with mode `CONFIRM`; adjust or remove the matching pattern if you trust it.
- **"A Python tool won't install/run."** Native-extension packages can't be built
  in-app (Chaquopy limitation); use pure-Python libraries or move the work to a
  remote machine over SSH/MCP.
- **"The model loops or truncates."** Tune `repetition_sensitivity`,
  `maxTokens`, and `context_compaction_threshold_percent`.

---

*This document reflects the settings as implemented at the time of writing. If the
app changes, verify against the actual Settings screens and the file names above.*
