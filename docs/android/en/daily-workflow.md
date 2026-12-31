# Everyday interaction and memory: text-selection actions, quick prompts, conversation branches, and in-app previews

> On a phone's small screen, interaction friction decides whether you'll actually open an AI agent every day. In its everyday flow Zafiro provides global text-selection actions (Text Actions), quick prompts with `/` autocomplete, tree-structured conversation branches (Regenerate / Fork / Rewind), persistent local memory (Memory), and in-app Web/HTML interactive previews with LaTeX math rendering.

## Global text-selection actions (Text Actions)

Reading documents, digging through error messages, or browsing English-language posts on your phone, the back-and-forth of "copy → switch app → paste → type instructions" is painfully fragmented.

Zafiro registers actions in Android's system text-selection menu: in **any app**, long-press to select a passage and pick one of your configured quick actions right from the system menu that pops up (such as "translate into English", "explain this error", "summarize the key points", "look up background material"), and it goes into Zafiro for processing in one tap. These quick actions can be added or removed freely around your own high-frequency scenarios.

## Quick prompts and `/` command autocomplete

Type `/` in the chat input box and an instant autocomplete list pops up, gathering three high-frequency entry points in one place:

- **Built-in slash commands**: such as `/new` (start a new conversation), `/compact` (compact the current context manually), and `/vd` (virtual-display operations);
- **Custom quick prompts (Quick Prompts)**: save commonly used long templates, review checklists, or fixed instructions as shortcuts, and type `/` to fill one in with a tap;
- **Skill shortcuts**: watch the local Skill directory for changes and bring up installed built-in or community Skills directly with `/`.

## Tree-structured conversation branches: Regenerate, Fork, and Rewind

When collaborating with an agent on multi-step tasks, you often find halfway through that a different phrasing or a different model would work better. Zafiro conversations are not a linear list you can only append to:

- **Tree-structured regeneration (Regenerate Branches)**: regenerating doesn't overwrite and erase the previous answer outright; it folds into a branch you can flip left and right to compare results at any time;
- **Fork and Rewind**: branch a new conversation off any node in the history (Fork), or go back to an earlier turn and run it again (Rewind); if the current session has a [background virtual display](https://github.com/niki914/zafiro/blob/main/docs/android/en/virtual-display-phone-use.md) attached, the virtual display transfers seamlessly along on Fork, Regenerate, or Rewind.

## Local memory (Memory) and an independent system prompt

- **Cross-session local memory**: facts about your setup (for example, whether you use LSPosed or LSPatch/NPatch), everyday preferences, and the interface patterns of specific apps that Phone-Use has learned the hard way are kept in memory on this device, so you don't have to re-explain them in every new conversation; memory content is fully transparent, and supports direct multi-line editing and deletion;
- **Independent system prompt**: configure your own standalone System Prompt to fine-tune the agent's reply style and working habits.

## Rich content presentation and background follow-up

- **In-app Web / HTML preview**: when the agent generates an interactive HTML page, a chart widget, or returns a web link for you, open and interact with it right in the built-in preview — no need to jump to an external browser;
- **LaTeX math rendering**: math in technical, algorithm, and academic Q&A renders natively instead of showing you a pile of raw backslash code;
- **Structured tool-output viewing**: JSON returned by tools can be pretty-printed and expanded to see the details, which helps when debugging tool arguments and return values;
- **Background floating bubble and persistent notification**: while the agent runs a long task in the background, follow its status in real time through a floating bubble and progress in the notification shade, without getting in the way of the app you're currently using.

---

### Related documents

- [Why Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/en/why-zafiro.md) — Material 3 Expressive, Apple Liquid Glass, and the 8 interface languages
- [CodeMode and context management](https://github.com/niki914/zafiro/blob/main/docs/android/en/codemode-token-optimization.md) — `/compact` context compaction and thinking-depth switching
- [Phone-Use and background virtual displays](https://github.com/niki914/zafiro/blob/main/docs/android/en/virtual-display-phone-use.md) — how the virtual display transfers across branch operations, and floating-window interaction
- [Local backup and device migration](https://github.com/niki914/zafiro/blob/main/docs/android/en/backup-and-restore.md) — migrating quick actions, prompts, conversations, and memory to a new phone together
