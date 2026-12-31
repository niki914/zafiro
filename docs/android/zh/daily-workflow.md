# 日常交互与记忆：划词快捷操作、快速提示词、对话分支与内置预览

> 在手机小屏上高频使用 AI Agent，交互摩擦决定了你愿不愿意天天打开它。Zafiro 在日常使用流上提供了全局选中文本快捷操作（Text Actions）、快速提示词与 `/` 补全、树状分支对话（Regenerate / Fork / Rewind）、本地持久记忆（Memory），以及应用内 Web/HTML 交互预览与 LaTeX 数学公式渲染。

## 全局划词快捷操作（Text Actions）

在手机上读文档、看报错、刷英文帖子时，来回「复制 → 切 App → 粘贴 → 打指令」非常割裂。

Zafiro 注册了 Android 系统级文本选择菜单动作：你在**任意 App** 里长按选中一段文字，直接从弹出的系统菜单里点选你配置好的快捷动作（例如「翻译成中文」「解释这段报错」「提炼要点」「查背景资料」），就能一键送进 Zafiro 处理。这些快捷动作可按自己的高频场景自由增删。

## 快速提示词与 `/` 命令补全

在聊天输入框键入 `/`，会弹出即时补全列表，统一收口三类高频入口：

- **内置斜杠指令**：如 `/new`（开启新对话）、`/compact`（手动压缩当前上下文）、`/vd`（虚拟屏相关操作）；
- **自定义快速提示词（Quick Prompts）**：把常用的长模板、审阅清单或固定指令存成快捷项，输入 `/` 一键填入；
- **Skills 快捷触发**：动态监听本地 Skill 目录，直接通过 `/` 唤出已安装的内置或社区 Skill。

## 树状对话分支：Regenerate、Fork 与 Rewind

和 Agent 协作跑多步任务时，经常走到一半发现换个问法或换个模型更好。Zafiro 的对话不是只能往前追加的线性列表：

- **树状重新生成（Regenerate Branches）**：重新生成不会直接覆盖抹掉上一版回答，而是折叠为分支，随时左右切换对比结果；
- **Fork 与 Rewind**：可以从历史任意节点分叉出一条新对话（Fork），或者直接回退到某个回合重走（Rewind）；如果当前会话正挂着一个[后台虚拟屏](https://github.com/niki914/zafiro/blob/main/docs/android/zh/virtual-display-phone-use.md)，Fork、重新生成或回退时虚拟屏也会跟着无缝转移。

## 本地记忆（Memory）与独立系统提示词

- **跨会话本地记忆**：把你的设备信息（比如用的是 LSPosed 还是 LSPatch/NPatch）、常用偏好，以及 Phone-Use 踩过的特定 App 界面规律保存在本机记忆中，不用每次开新对话重复交代；记忆内容完全透明可见，支持多行直接编辑和删除；
- **独立系统提示词**：支持配置自己的独立 System Prompt，精细调整 Agent 的回复风格与工作习惯。

## 富内容呈现与后台跟进

- **应用内 Web / HTML 预览**：当 Agent 给你生成了一段交互式 HTML 页面、图表小工具或返回了网页链接，可以直接在应用内置预览器中打开交互，无需跳去外部浏览器；
- **LaTeX 数学公式渲染**：技术、算法和学术问答中的数学公式原生渲染排版，不再显示一堆原始反斜杠代码；
- **结构化工具输出查看**：工具返回的 JSON 数据支持美化排版与展开查看细节，方便极客排查工具入参和返回结果；
- **后台悬浮气泡与常驻通知**：Agent 在后台跑长任务时，通过悬浮气泡和通知栏进度实时跟进状态，不占用当前前台应用。

---

### 相关文档

- [为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/zh/why-zafiro.md) — 了解 Material 3 Expressive、Apple Liquid Glass 与 8 种界面语言
- [CodeMode 与上下文管理](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md) — 了解 `/compact` 上下文压缩与思考深度切换
- [Phone-Use 与后台虚拟屏](https://github.com/niki914/zafiro/blob/main/docs/android/zh/virtual-display-phone-use.md) — 了解虚拟屏在分支操作中的转移与悬浮窗交互
- [本地备份与换机迁移](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md) — 了解如何把快捷动作、提示词、对话与记忆一并迁移到新手机
