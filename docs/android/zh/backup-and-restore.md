# 本地备份与换机迁移：单一 `.zafiro` 文件

> Zafiro 不依赖任何云端账号同步。所有配置、对话、记忆、自定义工具、Skills、安全规则和动态 Hook 都可以按需打包导出为一个本地 `.zafiro` 文件，用于备份或迁移到新设备；模型 API Key、自定义请求头与 MCP 凭据默认自动剥离，避免备份文件外泄密钥。

## 8 个可自由勾选的备份分组

导出与导入均以分组为粒度（对应源码 `BackupGroup`），你可以整包迁移，也可以只导出工具和规则分享给其他设备：

| 备份分组 | 包含的具体数据 |
|---|---|
| **Tools（工具）** | 内置工具开关、外部 MCP 服务器配置、本机 MCP Server 设置、自定义 Python 工具、全局快捷文本操作（Text Actions）、快速提示词（Quick Prompts） |
| **Skills（技能）** | 已安装的自定义 Skills |
| **Conversations（对话）** | 本地对话历史与持久记忆（Memory） |
| **Config（配置）** | 模型目录配置、应用偏好设置与 UI 主题风格覆盖 |
| **Execution rules（执行规则）** | Shell 命令安全与审批规则 |
| **Takeover rules（接管规则）** | 小布 / 小爱语音助手接管策略 |
| **Masking rules（脱敏规则）** | 敏感数据脱敏规则 |
| **Hooks（动态 Hook）** | 已创建的动态 Hook 套件与源码 |

## 密钥默认剥离机制

为了防止你把 `.zafiro` 文件存进网盘、发给自己或分享规则包时顺手泄漏凭据：

- **默认模式（`Stripped`）**：自动剥离模型 API Key、自定义 LLM 请求头、外部 MCP 鉴权头以及本机 MCP Server 的 Bearer Token，其余配置结构原样保留；
- **含密钥迁移（`Included`）**：仅当你在个人换机场景下主动勾选「包含密钥」时，凭据才会写入备份包。勾选此项导出的 `.zafiro` 文件等同于明文密钥，请妥善保管、切勿公开分享。

## 导出核对与导入体验

- **导出前检查计划**：真正写文件前会先生成一份检查计划（Inspection Plan），明确展示本次将打包哪些分组和条目；
- **可视导入进度**：导入 `.zafiro` 文件时展示检查与写入进度视图；
- **纯本地无权限门槛**：备份与还原完全是本地文件读写，不需要 Root、Shizuku 或网络连接。

---

### 相关文档

- [安全与隐私](https://github.com/niki914/zafiro/blob/main/docs/android/zh/security-and-privacy.md) — 了解发往模型前的本地脱敏与 Shell 安全规则
- [日常交互与记忆](https://github.com/niki914/zafiro/blob/main/docs/android/zh/daily-workflow.md) — 了解随备份迁移的快捷动作、提示词、记忆与对话
- [动态 Hook：在手机上直接写、编译并调试 Xposed 模块](https://github.com/niki914/zafiro/blob/main/docs/android/zh/ai-xposed-dynamic-hooks.md) — 了解 Hooks 套件的导出与恢复
- [常见问题解答（FAQ）](https://github.com/niki914/zafiro/blob/main/docs/android/zh/faq.md)
