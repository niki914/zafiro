# 安全与隐私：发往模型前本地脱敏与 Shell 命令审批

> Zafiro 采用本地优先架构，对话与配置默认存储在设备本地 Room 数据库与沙箱中，不强制绑定云账号。在数据和执行两个风险面上，Zafiro 分别提供了「发往大模型 API 前的本地敏感数据脱敏」与「可配置的 Shell 四态命令审批策略」，确保把真实工具权限交给 Agent 时边界清晰可控。

## 一、发往模型前的本地敏感数据脱敏

BYOK 模式下，最大的隐私顾虑之一，是在粘贴日志、运行 Shell 或读取配置文件时，不小心把 API Key、Token、手机号或内网地址发给了上游大模型服务商。

Zafiro 在每次请求序列化发往模型 API 之前（`MaskingHook` / `SessionMasker`），会在设备本地对整段待发送历史执行脱敏扫描：

- **覆盖全部出站文本面**：不仅扫描你的用户输入，还覆盖助手历史文本、工具调用参数（`ToolCall`）以及工具返回的成功与失败输出（`ToolResult`）；
- **会话级稳定占位符**：命中的敏感串会被替换成带类型标记和序号的占位符（同一段原始敏感文本在同一次会话内映射到同一个占位符，模型仍能理解前后指代关系），而手机本地存储的原始对话内容不受破坏；
- **内置规则 + 自定义规则**：默认启用内置 `API_KEY` 规则（自动匹配 `sk-[a-zA-Z0-9_-]{20,}`），你可以随时添加任意字面量或正则表达式规则来屏蔽手机号、邮箱、私密域名、个人 Token 前缀等敏感信息。

## 二、Shell 执行策略与高危命令拦截

因为 Zafiro 的 Shell 工具支持普通用户（user）、Shizuku 与 Root 三种身份，必须避免模型误判执行破坏性命令。Zafiro 提供可自定义的**执行规则（Execution Rules）**，每条规则可设为四种执行模式：

| 模式 | 行为说明 |
|---|---|
| `CONFIRM` | 暂停命令执行并弹窗请求人工确认；你点拒绝后会立即终止当前回合；如果当前处于无确认界面的宿主路径（例如[系统语音助手接管](https://github.com/niki914/zafiro/blob/main/docs/android/zh/voice-assistant-takeover.md)），会直接安全拒绝，不会静默执行 |
| `ALWAYS` | 命中即无条件拦截，彻底禁止模型运行此类命令 |
| `LOCKED_ONLY` | 仅在手机锁屏状态下拦截，专门防备无人值守后台任务误操作 |
| `DISABLED` | 临时停用该规则 |

**默认内置高危防护规则**（出厂即开启 `CONFIRM` 模式）覆盖以下高风险命令模式：

- `rm -rf`（及拆分写法、长参数 `--recursive --force` 组合）
- `mkfs`、`dd`
- `pm uninstall`、`cmd package uninstall`
- `su`、`setprop`、`reboot`

## 三、高权限能力的显式边界与授权保护

除脱敏和 Shell 规则外，Zafiro 在几处关键高权限入口也做了显式隔离：

- **首次高权限操作确认**：首次启用 [Phone-Use](https://github.com/niki914/zafiro/blob/main/docs/android/zh/virtual-display-phone-use.md) 与首次创建 [动态 Hook](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md) 套件前，均要求明确的一次性用户同意；
- **系统进程硬排除**：动态 Hook 对 `uid < 10000` 的系统进程永不加载，且内置回调异常熔断器；
- **CodeMode 不绕过审批**：通过 [CodeMode](https://github.com/niki914/zafiro/blob/main/docs/android/zh/codemode-token-optimization.md) QuickJS 沙箱桥接调用的任何工具，依然完整继承当前会话的权限与命令审批上下文；
- **MCP Server 网络鉴权与防护**：开启本机 [MCP Server](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) 时支持 Bearer Token 校验，绑定 `127.0.0.1` 自动启用 DNS Rebinding 防护，且对外暴露 `codemode` 前会弹出显式风险警告；
- **备份默认剥离密钥**：导出 [`.zafiro` 备份](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md)时，模型 API Key、自定义请求头与 MCP 凭据默认全部剥离，防止备份文件传播导致密钥泄漏。

---

### 相关文档

- [本地备份与换机迁移](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md) — 查看 `.zafiro` 备份的密钥剥离机制与 8 个分组
- [双向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) — 查看 MCP Server 的鉴权与暴露面控制
- [动态 Hook：在手机上直接写、编译并调试 Xposed 模块](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md) — 查看系统进程排除与熔断机制
- [为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/zh/why-zafiro.md) — 查看完整权限阶梯
