# 诊断与使用情况

[English](TELEMETRY.md) | 中文

Zafiro 收集匿名诊断与使用数据，用于改进稳定性与产品体验。数据通过沙箱内随机生成的匿名 `install_id` 关联（卸载或清除数据即重置，不绑定设备或个人身份）。

## 数据收集范围

所有收集项均在开源白名单契约 [`telemetry-contract/contract.yaml`](../telemetry-contract/contract.yaml) 中静态定义，完整字段请直接查阅该文件：

* **环境与设备**：系统版本、架构、设备档位与语言区域
* **应用使用**：启动、前台活跃与页面访问统计
* **AI 与可用率**：模型调用结果、错误大类与内置工具使用统计
* **配置概况**：功能开关状态与已配置项的数量计数

## 隐私边界

* 不收集个人身份、硬件标识（IMEI、Android ID 等）或 IP 地址
* 不收集对话内容、Prompt、记忆文本或模型输出
* 不收集自定义配置的名称、URL、规则或代码正文
* 不收集 API Key、Token、凭据或已安装应用列表

## 源码实现

* 契约定义：[`telemetry-contract/contract.yaml`](../telemetry-contract/contract.yaml)
* 客户端实现：[`business/remote/`](../business/remote/src/main/kotlin/com/niki914/zafiro/business/remote/)
