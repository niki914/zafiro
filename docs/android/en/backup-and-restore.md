# Local backup and device migration: a single `.zafiro` file

> Zafiro depends on no cloud account sync. All configuration, conversations, memory, custom tools, Skills, security rules, and dynamic Hooks can be packed and exported on demand as one local `.zafiro` file, for backup or migration to a new device; model API keys, custom request headers, and MCP credentials are stripped automatically by default, so secrets can't leak out with the backup file.

## 8 freely selectable backup groups

Export and import both work at group granularity (corresponding to the `BackupGroup` type in the source): migrate everything as one pack, or export just tools and rules to share with another device:

| Backup group | What it contains |
|---|---|
| **Tools** | Built-in tool toggles, external MCP server configuration, local MCP Server settings, custom Python tools, global text-selection actions (Text Actions), quick prompts (Quick Prompts) |
| **Skills** | Installed custom Skills |
| **Conversations** | Local conversation history and persistent memory (Memory) |
| **Config** | Model catalog configuration, app preferences, and UI theme style overrides |
| **Execution rules** | Shell command safety and approval rules |
| **Takeover rules** | Breeno / XiaoAi voice assistant takeover policy |
| **Masking rules** | Sensitive-data masking rules |
| **Hooks** | Created dynamic Hook packs and their source |

## Secrets are stripped by default

So that storing a `.zafiro` file in cloud storage, sending it to yourself, or sharing a rules pack doesn't accidentally leak credentials along with it:

- **Default mode (`Stripped`)**: model API keys, custom LLM request headers, external MCP auth headers, and the local MCP Server's Bearer Token are stripped automatically, while the rest of the configuration structure is preserved as-is;
- **Migrating with secrets included (`Included`)**: credentials are only written into the backup pack when you actively select "include secrets" while switching your own phone. A `.zafiro` file exported with this option selected is equivalent to plaintext secrets — keep it safe and never share it publicly.

## Checking an export before writing it, and importing

- **Pre-export inspection plan**: before anything is actually written to a file, an inspection plan is generated first, explicitly showing which groups and entries this export will pack;
- **Visible import progress**: importing a `.zafiro` file shows an inspection and write progress view;
- **Entirely local, no special permissions needed**: backup and restore are local file reads and writes throughout, needing no Root, no Shizuku, and no network connection.

---

### Related documents

- [Security and privacy](https://github.com/niki914/zafiro/blob/main/docs/android/en/security-and-privacy.md) — local masking before data reaches the model, and Shell safety rules
- [Everyday interaction and memory](https://github.com/niki914/zafiro/blob/main/docs/android/en/daily-workflow.md) — quick actions, prompts, memory, and conversations migrating with a backup
- [Dynamic Hooks: writing, compiling, and debugging Xposed modules on your phone](https://github.com/niki914/zafiro/blob/main/docs/android/en/ai-xposed-dynamic-hooks.md) — exporting and restoring Hook packs
- [Frequently asked questions (FAQ)](https://github.com/niki914/zafiro/blob/main/docs/android/en/faq.md)
