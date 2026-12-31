# CodeMode 与上下文管理：用 QuickJS 沙箱与渐进发现降低 Token 消耗

> CodeMode 是 Zafiro 默认开启的工具执行架构：它在设备本地嵌入 QuickJS 沙箱，将全部 MCP 工具、自定义 Python 工具和部分低频内置工具从请求 Schema 中折叠隐藏，让模型通过 BM25 按需检索 API，并在单次异步 JavaScript 执行里链式调用多个工具——在保持 Prompt Cache 前缀稳定的同时，减少工具 Schema 体积与多轮往返开销。

## 为什么传统多工具 Agent 又慢又费 Token

对 BYOK（自备 API Key）用户而言，工具一多，传统 Function Calling 会立刻暴露三个成本问题：

1. **工具 Schema 撑大每次请求的输入 Token**：内置工具 + 自定义 Python 工具 + 接上几个外部 MCP 服务，动辄三五十个工具定义。即使这一轮你只问一个简单问题，每次请求也得把几千到上万 Token 的 JSON Schema 全量发给模型。
2. **Prompt Cache 命中率被频繁打断**：只要 MCP 服务器增减、自定义工具开关变动，请求顶部的 `tools` 数组就会发生变化，直接击穿上游模型的 Prompt Cache 前缀。
3. **多步任务的往返（Round-trip）成本高**：查列表 → 过滤条目 → 调第二个工具 → 整理结果，传统模式下每一步都要把整段历史重新发给大模型做一次推理，既拖慢响应，又把大量中间噪音塞进上下文。

## CodeMode 的三层实现机制

Zafiro 将 CodeMode 设为默认开启（可在工具设置顶部随时关闭切回传统直出模式），由三部分协同工作：

### 1. 工具折叠（Tool Collapsing）与 Prompt Cache 稳定

运行时（`ToolRegistrySynchronizer`）为每个工具分配暴露策略（`Direct` / `Collapsed` / `ModelOnly`）：

- **高频核心工具**保持 `Direct` 直接暴露；
- **全部外部 MCP 工具**、**全部自定义 Python 工具**，以及专职低频内置工具（`notify`、`view_image`、`ssh`、`py_meta_tools`、`app_patch`）全部设为 `Collapsed`——它们依然注册在案、随时可执行，但**不进入发往大模型的 `tools` Schema**；
- `codemode` 本身作为统一执行入口暴露给模型。

因此，无论你挂载了多少个 MCP 服务、封装了多少个自定义 Python 工具，发给模型的请求前缀都保持稳定，Prompt Cache 不会因为工具扩展而失效。关闭开关后，所有工具（包括已缓存的 MCP 工具）会立即切回 `Direct`。

### 2. BM25 渐进式 API 发现（Progressive Discovery）

被折叠的工具并不会对模型「失明」。沙箱内挂载了基于 **BM25** 的渐进式发现引擎（`DiscoveryEngine`），模型在需要某类能力时，于脚本中按关键词查询相关工具及其精简后的类型声明，只在真正需要调用的那一轮付出对应声明的 Token。

### 3. QuickJS 沙箱内的链式调用与数据过滤

模型在一次 `codemode` 调用中提交一段异步 JavaScript 函数体，由设备端 **QuickJS** 沙箱（`quickjs-kt`）执行：

- **单轮链式调多工具**：在一段脚本里顺序或组合调用多个工具、做循环与 JSON 过滤，只把最终提炼的结果回传给模型，显著减少不必要的推理轮次；
- **会话级状态暂存（`store` / `load`）**：支持在同一次对话的多次 `codemode` 调用之间存取中间 JSON 数据，避免大块临时数据反复在对话历史中来回传输；
- **输出截断与磁盘导出**：沙箱输出设有硬性内存上限，超过 `maxOutputTokens` 的超长结果会自动截断并导出到本地文件（`tool_output`），防止单次工具返回把上下文窗口撑爆；
- **隔离与可中断**：QuickJS 实例配置了内存限制、调用栈限制和可中断超时，用户中止生成或重置会话时会立刻关闭活跃沙箱。

## 安全边界：CodeMode 不会绕过权限与审批

CodeMode 桥接回 `ToolRegistry` 时完整保留当前会话的 `AgentTenantContext`。沙箱脚本里调用的任何受控工具，依然要走正常的预检、Shell 执行审批规则与敏感数据脱敏链路，不会形成权限绕过。

另外，当你在 [MCP Server](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) 设置里勾选对外暴露 `codemode` 时，界面会弹出明确的风险警告——因为外部调用方可以通过沙箱脚本间接触达未单独暴露的其他工具，需要你主动确认才会生效。

## 配套的上下文与账单控制

除了 CodeMode，Zafiro 还配套了四项直接省钱省心的运行时机制：

- **上下文窗口占用显示**：界面实时展示当前对话的上下文占用情况，并在段边界自动刷新；
- **手动与阈值自动压缩（`/compact`）**：输入 `/compact` 可立即压缩对话历史，也可设置阈值自动触发，压缩后的摘要会以清晰分界卡片呈现；
- **重复调用死循环保护（Repetition Detection）**：运行时检测到模型陷入重复输出或无效重试循环时及时打断，防止无人值守时持续消耗 API 余额；
- **快速切换模型与思考深度**：主页可直接切换不同模型与 Thinking 等级，简单步骤用轻量模型，复杂任务再切强模型。

---

### 相关文档

- [双向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) — 了解多 MCP 接入如何配合 CodeMode 折叠
- [设备端 Python、Shell、SSH 与 Skills 扩展](https://github.com/niki914/zafiro/blob/main/docs/android/zh/python-shell-ssh-skills.md) — 了解自定义 Python 工具如何在创建当轮即进入注册表
- [安全与隐私](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md) — 查看脱敏与 Shell 命令审批如何保护工具执行
- [为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/zh/why-zafiro.md) — 查看整体定位与权限阶梯
