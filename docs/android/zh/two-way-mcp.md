# 双向 MCP：手机连接外部 MCP 服务，也把真机暴露为 Coding Agent 的 MCP Server

> Zafiro 完整实现双向 MCP（Model Context Protocol）：一方面作为 MCP 客户端连接外部 HTTP/HTTPS MCP 服务，扩展手机端 Agent 的工具集；另一方面自身内置无状态 Streamable HTTP MCP Server（`/mcp`），可以把 Android 真机的屏幕控制、系统工具以及你启用的自定义 Python 工具直接暴露给电脑上的 Claude Code、Cursor 等 Coding Agent。

## 方向一：手机作为 MCP 客户端，连接外部服务

在 Zafiro 设置里，你可以把自建或第三方的 MCP 服务直接接入手机端对话：

- **标准 HTTP 接入与自定义鉴权**：添加服务器名称、`http://` 或 `https://` 地址，以及可选的自定义请求头 JSON（例如 `{ "Authorization": "Bearer xxx" }`）；
- **发现预热与状态反馈**：输入框激活时自动预热 MCP 工具发现，并把加载中或连接失败的状态清晰注入运行时上下文，方便排错；
- **配合 CodeMode 不涨 Token**：在默认开启的 [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md) 下，外部 MCP 暴露出的所有工具会自动折叠，不塞进每次请求的 `tools` Schema，只有真正需要时才通过 BM25 按需发现并调用。即使挂多个工具数量庞大的 MCP 服务，也不会拖垮 Prompt Cache；
- **典型组合场景**：例如在编写 [动态 Hook](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md) 时，手机端 Zafiro 可以通过 MCP 接入 [REA](https://github.com/morluto/rea) 或 MT 管理器内置的「APK MCP」查明目标 App 的准确类名和方法签名，再在手机本地完成写 Java、编 DEX 和虚拟屏验证。

## 方向二：把 Android 真机暴露为 MCP Server，交给电脑端 Coding Agent

Zafiro 内置了基于 Ktor CIO 的**无状态 Streamable HTTP MCP Server**（端点路径 `/mcp`），让手机直接成为电脑端开发环境的真机外设。

### 具体怎么用、解决什么问题

在电脑上用 Claude Code、Cursor 或其他支持 MCP 的 Coding Agent 开发 Android 应用或做真机排查时，Agent 往往只能读写本地代码、跑单元测试，一到验证真实界面和交互就得你人肉拿起手机操作、截屏再贴回对话框。

开启 Zafiro 的 MCP Server 后（通过局域网或 `adb forward` 转发端口）：

- **真机端到端 QA 闭环**：电脑上的 Coding Agent 直接连到 `http://<host>:<port>/mcp`，按需调用你暴露的屏幕点击/输入、截图、启动应用、读取应用列表、Shell 等工具，自己操作真机验证 UI 和业务流；
- **自定义 Python 工具一并暴露**：你在 Zafiro 里通过 [Py-Meta-Tool](https://github.com/niki914/zafiro/blob/main/docs/android/zh/python-shell-ssh-skills.md) 写好并启用的自定义 Python 工具，同样可以勾选暴露到 MCP Server（服务端在每次请求前动态预加载已启用的自定义 Python 工具），把手机端的专用脚本直接接进桌面 Agent 工作流。

## 安全设计与边界

将手机能力开放为网络接口时，边界必须明确。Zafiro 在服务端管线做了几道防护：

| 安全机制 | 实现说明 |
|---|---|
| **默认关闭、逐项勾选** | MCP Server 默认不启动；启用后由你手动勾选要对外暴露的内置工具与自定义 Python 工具 |
| **Bearer Token 鉴权** | 配置 Token 后，Ktor 请求管线最前置校验 `Authorization: Bearer <token>`，缺失或不匹配直接返回 `401 Unauthorized` |
| **DNS Rebinding 防护** | 绑定回环地址 `127.0.0.1`（例如配合 `adb forward` 使用）时，自动开启 `enableDnsRebindingProtection` |
| **本地权限与审批不绕过** | 通过 MCP 触发的调用依然受 Zafiro 本地的权限体系、[Shell 执行规则与敏感数据脱敏](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md)约束 |
| **暴露 `codemode` 的二次风险提示** | 尝试对外暴露 `codemode` 工具时会弹出警告弹窗，提示外部调用方可能通过沙箱脚本间接触达未单独暴露的本地工具 |
| **凭据默认不进备份** | 外部 MCP 自定义请求头与本机 MCP Server 的 Bearer Token，在导出 [`.zafiro` 备份](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md)时默认全部剥离 |

---

### 相关文档

- [CodeMode 与上下文管理](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md) — 了解多 MCP 接入如何保持低 Token 消耗
- [设备端 Python、Shell、SSH 与 Skills 扩展](https://github.com/niki914/zafiro/blob/main/docs/android/zh/python-shell-ssh-skills.md) — 了解如何编写可暴露给 MCP 的自定义 Python 工具
- [动态 Hook：在手机上直接写、编译并调试 Xposed 模块](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md) — 配合反编译 MCP 完成补丁闭环
- [安全与隐私](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md) — 查看脱敏与命令审批机制
