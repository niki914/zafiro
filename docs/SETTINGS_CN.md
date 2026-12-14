# Zafiro 设置参考

本文用**尽量通俗的语言**解释 Zafiro 的**每一项可调设置**，假设你从没见过这个应用（也没见过任何 AI 智能体应用）。每个术语第一次出现时都会给出定义。

如果你只想记住一句话：**所有设置都以纯文本文件的形式保存在应用的私有目录里**。本文会告诉你每项设置的含义、默认值，以及修改后是立刻生效还是需要重启。

---

## 0. 你会反复看到的词

- **智能体 / LLM（大语言模型）。** *智能体*就是和你对话的 AI 助手。它由一个 **LLM**（大语言模型）驱动——通常运行在厂商服务器上，读入文本、输出文本。文中「模型」与「LLM」是同一个意思。
- **工具（Tool）。** 智能体除了聊天之外**能做的事**：运行 shell 命令、截屏、搜索网页等。每个工具有**名字**和**描述**（告诉模型何时使用它）。模型决定调用哪个工具，应用负责真正执行。
- **技能（Skill）。** 一个纯文本说明文件（名为 `SKILL.md`），教模型如何完成某类任务（例如「如何控制手机」「如何发布版本」）。技能只是**建议**，本身不会新增能力。
- **MCP（模型上下文协议，Model Context Protocol）。** 一种让智能体与外部程序对话的约定。把外部程序想象成一个标准插座：只要它支持 MCP，Zafiro 就能使用它的工具。服务器分两种：**HTTP**（通过网络地址访问）和 **stdio**（由应用直接启动并与之通信的小程序）。
- **回合（Turn / Round）。** 一次**回合**指你发出一次请求，以及智能体为回应它所做的所有事（包括所有工具调用），直到它停下来给出答复。
- **上下文 / 上下文窗口。** **上下文**是模型此刻能「看到」的全部内容：系统指令、此前的对话、工具结果。**上下文窗口**是它最多能容纳的文本量，用 **token** 计量。
- **Token（词元）。** 一小段文本——大致相当于 ¾ 个英文单词，或一两个汉字。模型按 token 读写，限额与费用也按 token 计算。你不用手动输入 token，它只是计量单位。
- **冷设置 / 热设置。** **热**设置改完立即生效。**冷**设置只在「会话」开始时读取，改动后需要**重启**（或开新对话）才生效。下文每项都会标注。
- **沙箱（Sandbox）。** 应用自己的私有存储目录，其他应用无法读取。Zafiro 的设置保存在这里。
- **Root / Shizuku。** Android 上应用获取更高系统权限的两种方式。**Root** 指机主解锁了完整的超级管理员权限。**Shizuku** 是一个辅助应用，可以在**不 root** 的前提下把部分特权借给别的应用。Zafiro 在有其一的情况下，可以用它执行特权 shell 命令。

---

## 1. 设置存放在哪里

Zafiro 把设置存为 **JSON** 文件（JSON 是一种纯文本的「键值」数据格式），位于其沙箱：

```
/data/data/<包名>/files/settings/
```

这个目录下按用途分组，例如：

| 文件（相对 `settings/`） | 存放内容 |
|---|---|
| `app_state.json` | 通用外观与行为偏好（主题、悬浮球等） |
| `llm/saved_configs.json` | 已保存的模型及其连接信息 |
| `rules/execution_rules.json` | 拦截或确认命令的安全规则 |
| `rules/masking_rules.json` | 需要隐藏的敏感文本模式 |
| `rules/takeover_rules.json` | 语音助手接管行为 |
| `tools/mcp/servers.json` | 外部工具服务器（MCP） |
| `tools/mcp/service.json` | 让 Zafiro **作为**工具服务器供他方使用 |
| `tools/custom_py_tools.json` | 你自己写的 Python 工具 |
| `tools/builtin_tools.json` | 内置工具的开关 |
| `tools/text_actions.json` | 快捷文本操作 |
| `agents/` | 智能体档案及其记忆 |
| `prompts/quick.json` | 快捷开始的提示按钮 |

通常你在应用的「设置」界面里修改；有经验的用户可以直接编辑文件（请先备份）。

---

## 2. 通用应用偏好（`app_state.json`）

影响外观与日常行为，多数为**热**设置。

### 外观

- **`theme_mode`** — 浅色、深色，或跟随系统。*默认：深色。* 热。
- **`theme_style`** — 视觉设计风格，取值：
  - `md3` — 标准 Google **Material 3** 设计。
  - `md3e` — **Material 3 Expressive**，更圆更活泼的变体。
  - `liquid` / `LiquidGlass` — 半透明「玻璃」风格。

  *默认：`md3e`。* 热。
- **`theme_seed_color`** — 基础强调色（十六进制色值，如 `FFFABD00`），其余配色由它生成。*默认：琥珀色。* 热。
- **`markdown_scale`** — Markdown 富文本（加粗、列表、代码块等）的显示大小。范围 **0.6–1.4**，`1.0` 为正常。*默认：1.0。* 热。
- **`model_chooser_style`** — 模型选择器的展示方式：
  - `detailed` — 行更大、信息更多。
  - `compact` — 更紧凑的列表。

  *默认：`detailed`。* 热。
- **`always_show_message_actions`** — 始终显示每条消息的操作按钮（复制、重试等），而不是只在点按/长按时出现。*默认：开。* 热。

### 对话行为

- **`always_show_detailed_tool_output`** — 在对话里显示每次工具调用的完整原始输出。便于排查问题，但输出过大可能让界面卡顿。*默认：开。* 热。
- **`load_last_conversation_on_startup`** — 启动时回到上次所在的对话。*默认：开。* 热。
- **`pinned_conversations`** — 你置顶到列表顶部的对话 ID 列表。*默认：空。* 热。
- **`language_tag`** — 强制指定界面语言（空 = 跟随手机）。*默认：空。* 热。

### 悬浮球（浮在其他应用上方的小圆球）

- **`floating_ball_enabled`** — 是否显示悬浮球。*默认：开。* 热。
- **`floating_ball_opacity_percent`** — 悬浮球的透明程度，**0–100**（内部最低钳制为 10%，防止完全消失）。*默认：60。* 热。
- **`floating_ball_auto_expand`** — 有需要关注的事情时，自动把小球展开成小面板。*默认：开。* 热。
- **`floating_ball_submerged_offset_dp`** — 空闲时小球贴边藏入屏幕边缘的深度（单位 **dp**，随屏幕密度缩放的长度单位）。*默认：8。* 热。

### 通知与屏幕

- **`resident_notification_enabled`** — 智能体服务运行时保留一条常驻通知（Android 要求后台工作必须有可见通知）。*默认：开。* 热。
- **`turn_notification_enabled`** — 回合结束或需要审批时发通知，方便你离开应用。*默认：开。* 热。
- **`keep_screen_on`** — 智能体回答或运行工具期间保持屏幕常亮。*默认：开。* 热。
- **`telemetry_enabled`** — 发送匿名的崩溃/诊断数据以帮助改进稳定性。**关闭即不发送任何数据。** *默认：关。* 热。

### 语音助手

- **`voice_assistant_isolated_session`** — 当系统语音助手（如 Breeno/小爱）被 Zafiro 接管时，给它一个**独立**的对话，而不是混进主对话。*默认：开。* 热。
- **`phone_use_consent_granted`** — 记录你已同意让智能体控制屏幕（phone-use）。*默认：首次运行时的选择。* 热。
- **`onboarding_completed`** — 首次引导是否已完成。热。
- **`last_notified_update_version`** — 上次通知你的应用版本号。热。

> **同时位于 `app_state.json` 的「智能体侧」运行参数**——它们影响模型而非仅界面，详见第 3 节：`repetition_sensitivity`、`llm_retry_max_attempts`、`llm_idle_timeout_seconds`、`context_compaction_threshold_percent`、`stop_round_on_command_deny`。

---

## 3. 智能体运行时设置（模型行为）

控制模型如何「思考」，以及应用如何防范问题。

- **`llm_idle_timeout_seconds`** — 在放弃并结束本回合前，等待模型发来**任何**数据的时长。若模型静默思考超过此时长，回合会被中止。`0` = 无限等待（不推荐）。*默认：60。* **冷**（每次会话开始应用）。
- **`llm_retry_max_attempts`** — 请求模型失败（网络抖动、服务器错误）时，重试多少次后才报告失败。*默认：3。* **冷**。
- **`stop_round_on_command_deny`** — 当某条命令被**拒绝**（你在审批弹窗点了拒绝，或被安全规则拦截）时，立即结束整个回合，而不是让模型换个方式继续尝试。*默认：开。* **冷**。
- **`context_compaction_threshold_percent`** — 当对话占用模型**上下文窗口**的比例达到此值时，较早的历史会被自动摘要（「压缩」）以腾出空间。越低 = 越早压缩（更省，但忘得多）；越高 = 保留更多细节（更贵，且有触顶风险）。范围 0–100。*默认：70。* **热**。
- **`repetition_sensitivity`** — 防止模型陷入「复读」（循环输出）。灵敏度越高越早发现循环，但也可能误截正常重复的文本。各档对应**「重复片段至少多长」**（min unit）与**「重复多少次」**（max repeats）：

  | 档位 | 识别「片段≥X 字符、重复≥N 次」 | 说明 |
  |---|---|---|
  | `off` | 从不 | 关闭检测 |
  | `relaxed` | ≥24 次，片段≥8 | 最不灵敏 |
  | `loose` | ≥16 次，片段≥6 | **默认** |
  | `standard` | ≥14 次，片段≥5 | |
  | `strict` | ≥10 次，片段≥4 | |
  | `stricter` | ≥7 次，片段≥4 | |
  | `strictest` | ≥6 次，片段≥3 | 最灵敏，误判最多 |

  **热**（每回合应用）。

### 每个模型的设置（`llm/saved_configs.json`）

每个保存的模型条目有独立字段：

- **`provider`、`endpoint`、`apiKey`、`model`** — 如何连接模型：提供方名称、API 网址、你的密钥、模型标识。*密钥属敏感信息，请务必保密。*
- **`protocol`** — API 的「方言」（OpenAI 风格的 chat completions、Anthropic messages、Responses API 等）。选你提供方文档注明的那种。
- **`supportsImages`** — 该模型是否能理解图片（`view_image` 与手机截屏需要）。*默认：关。*
- **`prompt`** — 追加到该模型每次对话开头的自由文本指令（「系统提示」）。留空则用内置行为。
- **`memoryPrompt`** — 专门指导如何使用记忆工具的附加指令。
- **`maxTokens`** — 模型单次回复最多可写的 token 数。*默认：128,000。* 越大回答/代码越长，可能更贵。
- **`contextWindowTokens`** — 模型的总上下文大小（token），作为压缩计算的分母。留 0 则回退到默认值。
- **`thinkingLevel`** — 对支持「内部推理」的模型请求多少思考量（`low`/`medium`/`high`；空 = 由提供方决定）。多想有助于难题，但更耗 token 与时间。
- **`proxy`** — 可选的网络代理地址。
- **`idleTimeoutSeconds`、`retryMaxAttempts`、`repetitionSensitivity`、`compactionThresholdPercent`** — 含义同第 3 节；单个模型可覆盖全局默认。

---

## 4. 安全：执行规则（`rules/execution_rules.json`）

**执行规则**是一份防护清单。在智能体运行 shell 命令（或某些特权操作）前，应用会把命令与这些规则比对。每条规则有**名称**、**启用模式**和一组**模式（patterns）**。

- **模式（pattern）** — 用于匹配命令的正则表达式（一种文本匹配公式）或关键字。命中即触发规则。
- **启用模式** — 触发后的行为：
  - `DISABLED` — 忽略该规则。
  - `ALWAYS` — 始终生效。
  - `LOCKED_ONLY` — 仅在手机锁屏时生效。
  - `CONFIRM` — 暂停并询问你「允许/拒绝」后再运行。

Zafiro 默认带一条规则 **`builtin-dangerous`**（模式 `CONFIRM`），对明显危险或特权的命令弹窗确认，例如：

- `rm -rf`（递归强制删除）、
- `mkfs`（格式化文件系统）、
- `pm uninstall` / `cmd package uninstall`（卸载应用）、
- `su`（获取 root）、`setprop`（修改系统属性）、
- `dd`（裸盘写入）、`reboot`（重启）。

注意：
- **root 会话**会被视作使用了 `su`，因此 `\bsu\b` 模式也会拦截 root 命令。
- **若无法显示审批弹窗**（例如后台回合，或远程/MCP 驱动的回合），`CONFIRM` 命中会被**拒绝**，而不是静默执行。

**怎么理解：** 删掉一条规则等于移除那道安全检查。你可以新增规则，用匹配你想管控的命令的模式。

---

## 5. 安全：脱敏规则（`rules/masking_rules.json`）

**脱敏（masking）**在写日志或展示前隐藏密钥（API key、密码、令牌）。每条规则有 **kind**（标签，如 `API_KEY`）和识别密钥形态的**模式（patterns）**。命中后，文本在离开应用前会被替换为占位符。

- **`kind`** — 非空标签，且不得包含模板标记（`{{ }}`）或换行。
- **`patterns`** — 探测密钥的正则表达式。

---

## 6. 语音助手接管（`rules/takeover_rules.json`）

「接管」让手机自带助手（如 Breeno、小爱）改由 Zafiro 回答。需要 LSPosed 模块，且对许多目标需要 root。

- **`defaultTarget`** — 默认由谁回答：`NATIVE_ASSISTANT`（交给自带助手）或 `ZAFIRO`（由 Zafiro 回答）。*默认：ZAFIRO。*
- **`rules`** — 按情况覆盖，每条含**名称**、**target**（`ZAFIRO`/`NATIVE_ASSISTANT`）、**enabled**，以及**模式（patterns）**（若用户请求包含这些关键词则选用本条）。

---

## 7. 工具

### 内置工具（`tools/builtin_tools.json`）

Zafiro 自带工具的简单开关（shell、截屏、phone-use、文件访问、记忆等）。文件缺失时使用默认值（多数为开）。把某个工具**关掉**即可阻止模型使用它。

### 自定义 Python 工具（`tools/custom_py_tools.json`）

你用 Python 编写（或由智能体生成）的工具。每条含**名称**、**代码**、**描述**、**schema**（给模型看的输入 JSON 描述）、**enabled** 标志，以及毫秒级 **timeout**。

> **为什么有些 Python 包在这里装不上：** Zafiro 用内嵌解释器 **Chaquopy** 在应用内运行 Python。它支持标准库与纯 Python 包，但**无法编译原生扩展**（带机器码的包，如 `pydantic-core`）。这类包装了会构建失败，因此**无法在应用内使用**。

### MCP 服务器（`tools/mcp/servers.json`）

外部工具服务器。每条含**名称**、**url**、可选 **headers**（额外 HTTP 头，如鉴权）、以及 **enabled_for_agents**（哪些智能体档案可用）。

- **`py:`** 开头的 `url` 表示该服务器是**运行在应用自身 Python 内**的小程序（无网络、无需额外安装）。例如：`py:my_server_module`。
- 其他 `url` 按 **HTTP** 处理，必须能从手机访问到。

### 让 Zafiro 作为工具服务器（`tools/mcp/service.json`）

反过来：让**其他程序**（如你电脑上的编码工具）通过本机端口使用 Zafiro 的工具。

- **`enabled`** — 是否开启服务器。*默认：关。*
- **`port`** — 监听端口。*默认：8791。* 范围 1024–65535。
- **`host`** — 绑定地址。*默认：127.0.0.1*（仅本机）。
- **`bearerToken`** — 调用方必须出示的口令式令牌。**若要对外暴露，请务必设置。**
- **`exposedTools`** — 对外开放哪些工具。默认含屏幕控制、打开、截屏、应用列表、技能、通知、看图、记忆、shell、ssh。**在无令牌时暴露 `shell`/`ssh` 会让本机任何应用都能执行命令——请收紧。**
- **`keepScreenOn`** — 服务器运行期间保持屏幕常亮。*���认：开。*

---

## 8. 智能体档案（`agents/`）

**智能体档案**是 Zafiro 的一个具名变体（如「main」或某个专用档案），有自己的名称、别名、排序与记忆行为。

- **`memoryMode`** — `SharedMain`（共享主记忆）或 `Disabled`（禁用）。
- **`enabled`** — 该档案是否启用。
- **`order`** — 列表中的排序位置。

每个档案可有自己的**记忆**（每回合注入的持久事实）与自己的提示。

---

## 9. 技能、提示与文本操作

- **技能** — 说明文件（开发时为 `.agents/skills/*/SKILL.md`，或安装在应用的技能目录下）。每个含**名称**与**描述**，告诉模型何时加载它。
- **快捷提示**（`prompts/quick.json`）— 开始对话时显示的预设按钮。
- **文本操作**（`tools/text_actions.json`）— 对选中文本的一键操作（摘要、翻译等）。

---

## 10. 速查：冷 vs 热

| 设置 | 生效方式 |
|---|---|
| `theme_*`、`markdown_scale`、悬浮球相关、通知相关 | 热 |
| `context_compaction_threshold_percent`、`repetition_sensitivity` | 热（每回合） |
| `llm_idle_timeout_seconds`、`llm_retry_max_attempts`、`stop_round_on_command_deny` | **冷** — 需重启/新会话 |
| 每模型的 `maxTokens`、`contextWindowTokens`、`thinkingLevel`、`prompt` | 会话开始时读取 — **新对话** |

---

## 11. 排查思路

- **「改了设置没生效。」** 看上面的冷/热表；不少运行时设置只对新开的会话生效。
- **「智能体老是弹确认。」** 那是模式为 `CONFIRM` 的执行规则；信任的话就调整或删除对应模式。
- **「某个 Python 工具装不上/跑不了。」** 原生扩展包在应用内无法编译（Chaquopy 限制）；改用纯 Python 库，或经 SSH/MCP 把活放到远端机器。
- **「模型复读或截断。」** 调节 `repetition_sensitivity`、`maxTokens`、`context_compaction_threshold_percent`。

---

*本文反映撰写时的设置实现。若应用有变，请以实际「设置」界面与上述文件名核对。*
