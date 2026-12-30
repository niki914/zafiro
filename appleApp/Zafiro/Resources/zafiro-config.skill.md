---
name: zafiro-config
description: Read or change Zafiro's own iOS settings by editing the JSON files in its sandbox via `execute_js`. Use whenever the user asks to inspect, explain, change, add, or remove Zafiro configuration on iOS — LLM configs, execution rules, data masking rules, MCP servers, built-in tools, agent profiles, memories, skills enablement, or app preferences such as theme, markdown scale, timeouts, and keep-screen-on — or when a setting seems wrong, missing, or stuck.
---

# Zafiro Config (iOS)

Zafiro stores its settings as plain JSON files inside its app sandbox. On iOS, inspect and edit them with `execute_js` using the dynamically injected `env` paths.

## Discover paths dynamically (do not hardcode UUIDs)

Never hardcode `/var/mobile/Containers/Data/Application/<UUID>/...` or LiveContainer container paths. Paths vary across installs, updates, and LiveContainer. Always start from `env`:

| `env` key | Typical location | Holds |
| --- | --- | --- |
| `env.DATA` | `<AppSupport>/Zafiro/data` | `ConfigStore` root (`settings/...`) |
| `env.SKILLS` | `<AppSupport>/Zafiro/skills` | Skills directory and `status.json` |
| `env.SANDBOX` | `<AppSupport>/Zafiro` | App sandbox root (`conversations.db`, etc.) |
| `env.WORKSPACE` | `<AppSupport>/Zafiro/workspace` | Default working directory for `execute_js` |
| `env.LOGS` | `<AppSupport>/Zafiro/logs` | Debug log files |
| `env.CACHE` | `<Caches>/Zafiro` | Cache root (`image_cache/`, `tool_output/`) |
| `env.TOOL_OUTPUT` | `<Caches>/Zafiro/tool_output` | Exported long tool outputs |

Discover existing config files before editing:

```js
return {
  dataDir: env.DATA,
  skillsDir: env.SKILLS,
  files: fs.glob("**/*.json", env.DATA),
};
```

Files ending in `.good` are automatic snapshots maintained by Zafiro — do not edit them directly. If a `.json` file below does not exist yet, Zafiro falls back to built-in defaults; creating it for the first time is expected.

## Verified Apple config files

All `ConfigStore` files live under `${env.DATA}/<relativePath>`:

| Path | Holds | Shape |
| --- | --- | --- |
| `${env.DATA}/settings/app_state.json` | Active iOS preferences | Flat JSON object (see active keys below) |
| `${env.DATA}/settings/llm/saved_configs.json` | Saved LLM configs, active selection, global prompt, env context | `{"active_id":"...","prompt":"...","env_context":{"enabled":true,"keys":[],"variables":{}},"configs":[{id,name,provider,endpoint,api_key,model,available_models:[{id,source}],protocol,supports_images,prompt,proxy,thinking_level,max_tokens,context_window_tokens,headers,created_at,updated_at}]}` |
| `${env.DATA}/settings/tools/builtin_tools.json` | Built-in tool toggles | `{"version":2,"enabled":{"<tool_name>":true}}` |
| `${env.DATA}/settings/tools/mcp/servers.json` | MCP servers | `{"servers":[{id,name,url,headers,enabled_for_agents:["main"]}]}` |
| `${env.DATA}/settings/rules/execution_rules.json` | Command safety rules | `{"rules":[{id,name,enabled_mode,patterns}]}` (`ALWAYS` \| `LOCKED_ONLY` \| `DISABLED` \| `CONFIRM`) |
| `${env.DATA}/settings/rules/masking_rules.json` | Outbound data masking rules | `{"rules":[{id,name,enabled,kind,patterns}]}` |
| `${env.DATA}/settings/agents/registry.json` | Agent profiles | `{"agents":[{id,name,alias,enabled,order,memory_mode,created_at,updated_at}]}` (`memory_mode`: `shared_main` \| `disabled`) |
| `${env.DATA}/settings/agents/main/memory.json` | Main agent saved memories | `{"memories":[{id,content,created_at,updated_at}]}` |
| `${env.SKILLS}/status.json` | Skill enable/disable flags (sibling of `env.DATA`) | `{"enabled":{"<skill-id>":true}}` |

### Active `app_state.json` keys on iOS

Only these keys are currently wired in the iOS app:

- **Conversation / UI**: `last_opened_conversation_id`, `draft_text`, `pinned_conversations` (`[{id,pinned_at}]`), `load_last_conversation_on_startup`, `always_show_message_actions`, `always_show_detailed_tool_output`
- **Appearance**: `theme_mode` (`"system"` \| `"light"` \| `"dark"`), `markdown_scale` (`0.6`–`1.4`), `model_chooser_style` (`"detailed"` \| `"compact"`)
- **Runtime control**: `llm_idle_timeout_seconds` (`0`–`120`), `llm_retry_max_attempts` (`0`–`5`), `repetition_sensitivity` (`"off"` \| `"relaxed"` \| `"loose"` \| `"standard"` \| `"strict"` \| `"stricter"` \| `"strictest"`), `context_compaction_threshold_percent` (`0` or `30`–`95`), `keep_screen_on`, `stop_round_on_command_deny`

Other fields present in the shared schema (such as `floating_ball_*`, `theme_style`, `theme_seed_color`, `resident_notification_enabled`, `turn_notification_enabled`, `voice_assistant_isolated_session`) are Android-oriented and inactive on iOS.

## Rules you must follow

### 1. Protect secrets

`${env.DATA}/settings/llm/saved_configs.json` stores `api_key` and `headers` in plain text. `${env.DATA}/settings/tools/mcp/servers.json` can hold tokens in `headers`. Anything printed enters this conversation.

- Filter or mask secrets inside JS before calling `console.log` or `return`.
- Mask format: keep first 4 and last 4 characters, replace the middle with `****` (e.g., `sk-ab12****9f0c`).
- Never write a masked value back into a file, and never ask the user to paste a secret into chat. If a key or token needs to change, ask the user to update it in **Settings**.
- If you accidentally print or see a raw secret, state plainly which file and field were exposed and suggest rotating it — without repeating the value.

### 2. Expect approval prompts for protected paths

Apple's default `CONFIRM` execution rule matches `Zafiro/data`, `execution_rules.json`, `conversations.db`, and `\bfs\.rm\b`. When `execute_js` code touches these paths, Zafiro prompts the user to approve the call — this is expected behavior. Let the approval flow run normally.

### 3. Read first, validate JSON, and watch `.good` snapshots

Always read the existing file before changing it; never invent fields.

- For small, non-secret text changes, `fs.edit(path, oldText, newText)` works using verbatim `oldText`.
- For structured updates, mutate the parsed object in JS and validate before writing:

```js
const path = `${env.DATA}/settings/tools/builtin_tools.json`;
const data = fs.exists(path) ? JSON.parse(fs.read(path)) : { version: 2, enabled: {} };
data.enabled.execute_js = true;
const next = JSON.stringify(data, null, 2);
JSON.parse(next);
fs.write(path, next);
return JSON.parse(fs.read(path));
```

Why validation matters: `fs.write` writes directly without updating Zafiro's `<file>.good` snapshot. If you write malformed JSON, Zafiro silently restores the previous `.good` snapshot on the next read, discarding your edit.

### 4. Rule tombstone semantics

For both `execution_rules.json` and `masking_rules.json`:

- A missing file or exact raw `{"rules":[]}` falls back to built-in defaults.
- To intentionally leave the rule list empty, write `{"rules":[],"_explicit":true}`.

### 5. Field quirks

- In `llm/saved_configs.json`, `max_tokens` and `context_window_tokens` are **strings** (`""` or `"0"` means unset). Keep them as strings.
- In `tools/mcp/servers.json`, enablement is an array `enabled_for_agents` (e.g., `["main"]`), not a boolean `enabled` field.
- Keep rule `id` and `name` consistent when editing existing rules.

## When changes take effect

| Changed file | Effect |
| --- | --- |
| `execution_rules.json`, `masking_rules.json`, `mcp/servers.json`, `builtin_tools.json`, `llm/saved_configs.json`, `agents/registry.json`, `agents/main/memory.json`, `${env.SKILLS}/*` | **Hot** — re-read on the next conversation turn and when opening the corresponding Settings screen |
| `app_state.json` | Persisted immediately on disk, but in-memory state (such as `theme_mode`, `markdown_scale`, `keep_screen_on`, `stop_round_on_command_deny`) updates when the Settings screen refreshes or after app restart |

Tell the user when a restart or reopening Settings may be needed. Do not attempt to kill or restart Zafiro yourself.

## If `execute_js` is unavailable

If `execute_js` is disabled in **Settings -> Tools**, guide the user to enable it or make the change manually in the corresponding **Settings** screen instead of guessing paths.
