# 系统语音助手接管：用 LSPosed 把小布助手与小爱同学换成自选大模型

> 通过 LSPosed，Zafiro 可以接管 ColorOS 小布助手与 HyperOS 小爱同学（超级小爱）：你照常用电源键或语音唤醒系统助手，日常高频的系统指令一秒还给原生助手执行，真正需要智能推理、查资料或调工具的问题才由 Zafiro 和你自选的 BYOK 模型（Claude、Gemini、DeepSeek、OpenAI 等）作答，并直接渲染进原生助手的卡片与思考块界面。

## 为什么「按需分流」才是语音助手换源的正确用法

手机自带系统助手有两个天然优势：全局唤醒极顺手，而且跟底层系统集成紧——查个天气、定个闹钟、开手电筒、设倒计时、调亮度音量、打电话发短信，原厂助手零点几秒就能干完，根本没必要绕一圈发给云端大模型。

真正的痛点在于：一旦你问一个稍微复杂点的问题、想结合自己的记忆和习惯分析一件事、或者想让它调用你接好的 MCP / Python 工具，原厂助手就会立刻露怯，而且还不让你换自己想用的模型。

Zafiro 的接管方案专门围绕**「简单系统指令秒回原生，需要智能时才交给 Zafiro」**来设计：

- **秒还原生助手的场景（通过接管规则放行）**：
  - 「明天天气怎么样」「定一个明早 7 点的闹钟」「打开手电筒」「倒计时 15 分钟」「打电话给 XX」「调低屏幕亮度」「导航去公司」——命中原生规则时直接放行，完全保留原厂响应速度和系统级控制；
- **交给 Zafiro 接管的智能场景**：
  - 复杂知识/代码/技术追问（由你指定的 Claude、Gemini、DeepSeek 或 OpenAI 回答，流式展示思考过程与正文）；
  - 需要联网深挖、查网页内容或结合本地记忆做个性化判断的问题；
  - 顺手让 Agent 跑一段本地 Python 脚本、连 SSH 查一下服务器状态、或调用你配置好的外部 MCP 工具。

唤醒体验本身完全保持原样：Hook 安装阶段即预连接主进程的 Agent 运行时，减少首次唤醒时的冷启动等待，回答与思考块直接渲染在系统助手原生浮窗和多轮对话卡片里。

## 当前支持的系统助手与适配版本

Zafiro 在宿主 Hook 上采用数据驱动的版本配置与最近版本匹配（`AssistantTakeoverBootstrap`），目前内置支持两套系统语音助手：

| 系统语音助手 | 包名 | 对应系统 | 适配机制与内置配置版本 |
|---|---|---|---|
| **小布助手（Breeno）** | `com.heytap.speechassist` | ColorOS | 拦截输入与原生指令、抑制清理动作，并将思考状态与正文直接渲染进原生 `AIChatViewBean` 多轮卡片；内置配置覆盖 `12.8.3`、`12.9.6`、`12.9.9`、`13.3.2`、`13.3.5`、`13.4.3`、`13.5.2`（按最近版本匹配） |
| **小爱同学 / 超级小爱（XiaoAi）** | `com.miui.voiceassist` | HyperOS | 拦截原生文本/TTS 流与白名单外指令，直接向原生卡片注入流式文本响应；内置 `507013003` 配置 |

## 接管规则（Takeover Rules）

在 Zafiro 设置中可以按正则或关键词模式自由配置接管规则（例如设定特定触发前缀，或把天气、闹钟、手电筒等系统指令排除回退给默认助手）。接管规则独立归属 [`.zafiro` 备份](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md)的 **Takeover rules** 分组，换机可直接带走。

## 前提条件与边界说明

- **权限与作用域**：需要 **Root + LSPosed**，并在 LSPosed 管理器中启用 Zafiro 模块、勾选 `com.heytap.speechassist`（小布）或 `com.miui.voiceassist`（小爱）作为作用域。
- **跨进程隔离**：模型 API Key、对话存储与 Agent 运行时严格保留在 Zafiro 主进程内，宿主进程仅通过 Binder 传递纯语义流数据（Thinking、Tools、Content），不暴露主应用内部敏感状态。
- **高危命令安全降级**：在语音助手宿主界面中，如果 Agent 触发了设为 `CONFIRM`（需弹窗人工确认）的 Shell 命令，由于宿主路径没有确认弹窗，Zafiro 会直接拒绝该命令，不会静默放行。
- **宿主升级风险**：小布与小爱均为闭源系统应用，大版本升级可能改变内部混淆类结构导致接管临时失效；建议在确认新版本适配后再升级宿主应用。
- **主次定位**：Zafiro 的主界面与本地 Agent 运行时是核心，语音助手接管属于可选扩展能力，关闭接管不影响其他任何功能。

---

### 演示

| 小布助手（ColorOS） | 小爱同学（HyperOS） |
|---|---|
| ![ColorOS 小布助手系统语音助手接管演示](https://github.com/niki914/zafiro/blob/main/res/takeover/breeno__termux.gif?raw=true) | ![HyperOS 小爱同学系统语音助手接管演示](https://github.com/niki914/zafiro/blob/main/res/takeover/hyper__intro.gif?raw=true) |

---

### 相关文档

- [为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/zh/why-zafiro.md) — 查看完整权限阶梯与能力全景
- [动态 Hook：在手机上直接写、编译并调试 Xposed 模块](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md) — 同样基于 LSPosed 的动态补丁能力
- [安全与隐私](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md) — 查看 Shell 命令审批与脱敏机制
- [本地备份与换机迁移](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md) — 查看接管规则如何随 `.zafiro` 备份
