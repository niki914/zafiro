# 常见问题解答（FAQ）

> 这里集中回答关于 Zafiro 的高频问题：它是什么、要不要 Root、能不能在手机上直接写和调试 Xposed / LSPosed 模块、后台虚拟屏和豆包手机这类方案有什么区别、CodeMode 怎么省 Token、如何接管小布与小爱，以及隐私安全与本地备份方式。

## Zafiro 是什么？和普通 AI 聊天 App 有什么不同？

Zafiro 是一款开源的 Android BYOK（自备 API Key）AI Agent（MIT 协议，支持 Android 8.0+）。普通聊天 App 只能问答，而 Zafiro 是运行在手机本地的 Agent 执行环境：能通过后台虚拟屏自动操作其他 App（Phone-Use）、本地运行 Python 3 / Shell / SSH、通过 CodeMode 降低多工具调用的 Token 消耗、双向支持 MCP，并在 Root + LSPosed / LSPatch / NPatch 环境下直接编写并调试 Xposed 模块、接管系统语音助手。详见[为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/zh/why-zafiro.md)。

## Zafiro 需要 Root 吗？没有 Root 能用哪些功能？

不需要 Root 也能使用绝大部分核心功能。免任何特殊权限即可使用多模型 BYOK 对话、CodeMode、本地 Python 3 与 Py-Meta-Tool、Skills、本地记忆、敏感数据脱敏、双向 MCP、SSH、全局划词快捷操作、应用内 Web 预览和 `.zafiro` 备份；开启无障碍服务即可在主屏使用 Phone-Use；配置 Shizuku 或 Sui（均免 Root）即可解锁后台虚拟屏 Phone-Use。只有**动态 Hook（写 Xposed 模块）**、**语音助手接管**和 **Root 身份 Shell** 需要 Root + LSPosed。详见[为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/zh/why-zafiro.md)。

## 真的有能写 Xposed 模块的 AI Agent 吗？Zafiro 是怎么做的？

可以，这就是 Zafiro 的动态 Hook（Dynamic Hooks）能力。你用自然语言提出需求后（例如屏蔽某个 App 的开屏广告或记录方法调用参数），Agent 面向受控 Java 8 接口编写多文件 Hook 代码，在手机本地通过 ECJ 编译成 DEX 并植入目标应用，再借助 Shizuku / Root 冷启动目标 App，在后台虚拟屏中自行拉起测试并读取结构化运行时事件（`BOOT` / `HOOK_OK` / `RUNTIME_ERR`）核对生效。全程不需要电脑、不需要手动打包安装新 APK，也不需要重启手机。前提是设备有 Root 并配置 LSPosed（或 LSPatch、NPatch 等兼容载入器）；涉及 App 私有混淆类名时需由用户提供或通过 MCP 接入反编译服务（如 REA、MT 管理器 APK MCP）。详见[动态 Hook](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md)。

## 后台虚拟屏 Phone-Use 和豆包手机这类方案有什么区别？会打断我用手机吗？

核心区别在于开放性：豆包手机这类厂商方案绑定特定硬件和闭源云端模型，而 Zafiro 采用 MIT 开源与 BYOK 模式，任意 Android 8.0+ 手机配置 Shizuku 或 Sui（免 Root）就能使用后台虚拟屏自动操作 App，模型完全自选。运行期间你的物理主屏不受占用，可以继续回消息、看视频；屏幕上会有迷你悬浮卡显示后台进展，点开可展开查看并直接触控介入。没有 Shizuku / Sui 时会自动回退到主屏无障碍模式。详见[Phone-Use 与后台虚拟屏](https://github.com/niki914/zafiro/blob/main/docs/android/zh/virtual-display-phone-use.md)。

## Zafiro 的 CodeMode 是什么？真的能省 Token 吗？

CodeMode 是 Zafiro 默认开启的工具执行架构。它会把全部 MCP 工具、自定义 Python 工具和部分低频内置工具从发给大模型的 `tools` Schema 中折叠隐藏，保持请求前缀稳定以提高 Prompt Cache 命中率；模型需要时通过内置 BM25 引擎按需发现 API，并在设备端 QuickJS 沙箱里用一段异步 JavaScript 链式调用多个工具、在本地过滤中间结果，从而同时减少 Schema 体积和多轮推理往返开销。同时配套提供 `/compact` 上下文压缩与重复调用死循环保护。详见[CodeMode 与上下文管理](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md)。

## Zafiro 的双向 MCP 是什么意思？能让 Claude Code / Cursor 控制我的安卓手机吗？

可以。双向 MCP 包含两个方向：一是手机端作为客户端，通过 HTTP/HTTPS（支持自定义请求头）连接外部 MCP 服务扩展工具，并自动纳入 CodeMode 折叠管理；二是 Zafiro 自身内置无状态 Streamable HTTP MCP Server（`/mcp`），支持 Bearer Token 鉴权与 `127.0.0.1` 下的 DNS Rebinding 防护，可以把手机的屏幕操作、截图、应用启动等内置工具，以及你启用的自定义 Python 工具暴露给电脑上的 Claude Code、Cursor 等 Coding Agent 做真机调试或自动化测试。详见[双向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md)。

## 接管小布助手和小爱同学后，定闹钟、查天气、开手电筒会变慢吗？

不会。通过接管规则（Takeover Rules），你可以让查天气、定闹钟、开手电筒、设倒计时、打电话这类原生系统指令一秒还给原厂小布或小爱直接执行，只在真正需要大模型深度问答、查资料、调用记忆或工具链时才由 Zafiro 接管。目前通过 LSPosed 支持 ColorOS 小布助手（`com.heytap.speechassist`）与 HyperOS 小爱同学 / 超级小爱（`com.miui.voiceassist`），回答和思考块直接渲染在原生卡片界面中。详见[系统语音助手接管](https://github.com/niki914/zafiro/blob/main/docs/android/zh/voice-assistant-takeover.md)。

## 支持哪些 Android 版本、界面语言和大模型服务商？

- **系统版本**：Android 8.0（API 26）及以上。
- **界面语言**：内置 8 种语言——简体中文、繁体中文、English、日本語、Español、Русский、العربية（阿拉伯语，支持 RTL）、فارسی（波斯语，支持 RTL）。
- **模型服务商（BYOK）**：支持配置 OpenAI、Anthropic、Google Gemini、DeepSeek、OpenRouter 以及任意兼容端点，支持自定义请求头、多模型切换与思考深度控制。

## 我的聊天记录和 API Key 安全吗？怎么换机备份？

对话、记忆、配置和动态 Hook 默认保存在手机本地，不强制绑定云账号。发送给第三方模型 API 前，本地脱敏管线会自动按规则抹掉 `sk-...` 等 API Key 和你自定义的敏感模式；Shell 命令受内置高危拦截与四态审批策略约束（详见[安全与隐私](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md)）。换机时可导出单一 `.zafiro` 文件，按需勾选 8 个分组迁移，且模型 API Key、自定义请求头与 MCP 凭据默认全部剥离（详见[本地备份与换机迁移](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md)）。

## Zafiro 免费开源吗？怎么获取？

Zafiro 采用 **MIT 协议**完全开源免费，应用本身没有订阅费，你只需为你自己配置的模型 API 用量（BYOK）向对应服务商付费。可以在 [GitHub Releases](https://github.com/niki914/zafiro/releases/latest) 直接下载安装 APK，或按 [README_CN.md](https://github.com/niki914/zafiro/blob/main/README_CN.md) 说明从源码自行构建。
