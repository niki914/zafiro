# 动态 Hook：让 AI Agent 在手机上直接写、编译并调试 Xposed / LSPosed 模块

> Zafiro 的动态 Hook（Dynamic Hooks）让 AI Agent 直接在 Android 手机上编写多文件 Java 8 Hook 代码、通过设备端 ECJ 编译器编成 DEX、植入目标应用，并在虚拟屏里自行冷启动测试验证——兼容 LSPosed、LSPatch、NPatch 等模块载入器，全程无需电脑、无需手动打包安装 APK，也不需要重启手机。

## 用起来是什么体感

传统写一个 Xposed / LSPosed 模块的链路很重：在电脑上开 Android Studio、配 Gradle、查目标类、写 Hook、编译 APK、传到手机安装、到 LSPosed 里勾选作用域、强停目标 App、手动点开复现、翻 logcat 排错，再回电脑改代码重来。

在 Zafiro 里，整个过程收拢成一次对话里的闭环：

1. 你对 Zafiro 说需求，比如「帮我把这个 App 的开屏广告屏蔽掉」「拦截这个弹窗」或「Hook 这个方法把每次调用参数记下来」；
2. Agent 创建 Patch 套件、编写 Java 源码，在手机本地直接编译为 DEX（如果有语法或签名报错，编译器诊断会直接回传给 Agent 自己改到通过）；
3. 编译产物植入后，Agent 强停目标 App，在**后台虚拟屏**里把目标 App 拉起来，自己操作界面走一遍触发路径，同时读取结构化运行时事件日志确认 Hook 已经命中；
4. 你在一旁看着虚拟屏悬浮窗就行——**不用碰电脑、不用手工装新 APK、不用重启手机，也不用自己反复点开测**——等 Agent 核对 `BOOT` 和 `HOOK_OK` 全部通过且没有运行时异常后，补丁就正式生效了。

## 具体能用来做什么

- **去开屏广告与干扰弹窗**：拦截已知广告 SDK 初始化、跳过开屏倒计时、拦截特定推广 Dialog 或升级弹窗。
- **应用行为定制**：修改开关方法返回值、精简不需要的界面入口、微调日常高频 App 的交互行为。
- **逆向与运行时调试**：Hook 目标方法或构造函数，在回调中打印入参、返回值，或用 `api.getPath(...)` 读取深层对象字段，配合 `api.emit(...)` 输出结构化 JSON 事件定位问题。
- **轻量集中管理**：不用为每个小改需求各装一个独立 Xposed APK，所有补丁套件集中在 Zafiro 的 Hook 管理页里随时启用、停用、编辑或删除。

## 底层是怎么做到「免电脑、免打包、自验证」的

整条链路完全在手机本地完成，分五个环节：

1. **受控的动态 Hook Java 契约（Java 8，`minSdk 26`）**
   Agent 不直接引入 `de.robv.android.xposed.*`，而是面向 Zafiro 提供的 `com.niki914.xposed.api.dynamic.*` 编写多文件 Java 8 源码（实现一个带公共无参构造的 `DynamicHook`）。接口覆盖方法与构造函数 Hook（`hookBefore`、`hookAfter`、`hookMethod`、`hookAllMethods`、`hookConstructor`、`hookAllConstructors`、`hookMember`）、反射调用与字段读写（`callMethod`、`getField`、`setField`、`getPath`）、指定 ClassLoader 绑定（`withClassLoader`）以及日志和事件输出（`log`、`emit`、`dump`）。
2. **设备端 DEX 编译器（`libs/dex-compiler`）**
   源码在手机本地通过 ECJ 编译并打包成 DEX，不依赖任何云端编译服务器。编译期导入限制在常用 Java / Android 框架包及 `com.niki914.xposed.api.dynamic.*` 白名单内。
3. **动态植入与延迟加载重试**
   编译好的 DEX 套件按包名植入本地，在目标应用冷启动、`Application.attachBaseContext` 后同步调用 `onLoad(DynamicHookApi)` 完成注册。如果目标类位于后续动态加载的 DEX 中，基于类名字符串的 Hook 会在新的 `BaseDexClassLoader` 出现时自动重试（先产出带 `deferred=true` 的 `HOOK_ERR`，命中后补发 `deferred-hooked` 的 `HOOK_OK`）。
4. **虚拟屏自测与结构化事件校验**
   Agent 通过 Shizuku 或 Root 执行 `am force-stop <packageName>` 冷启动目标应用，在虚拟屏上拉起并触发对应页面，随后读取 `dynamic_hooks/events/<packageName>.jsonl`，按最新 `pid` 核对 `BOOT`、全部预期 `HOOK_OK`、零 `RUNTIME_ERR` 以及触发后的 `LOG` / `EMIT` 记录。如果类路径或参数签名写错，`HOOK_ERR` 会带回候选方法签名或 ClassLoader 链，让 Agent 基于真实运行时信息修正，而不是盲猜。
5. **异常熔断与备份迁移**
   宿主运行时内置回调熔断器（出现异常风暴时自动 `tripped` 保护宿主）；补丁套件也支持随 [`.zafiro` 备份](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md)的 **Hooks** 分组完整导出迁移。

## 最小源码示例

```java
package com.example.patch;

import com.niki914.xposed.api.dynamic.DynamicHook;
import com.niki914.xposed.api.dynamic.DynamicHookApi;

public class MainHook implements DynamicHook {
    @Override
    public void onLoad(DynamicHookApi api) {
        api.hookBefore(
            "com.example.app.FeatureGate",
            "isEnabled",
            new Object[] { "java.lang.String", "int" },
            ctx -> {
                String key = (String) ctx.args()[0];
                if ("splash_ad".equals(key)) {
                    ctx.setResult(Boolean.FALSE);
                    api.emit("ad_blocked", "{\"key\":\"" + key + "\"}");
                }
            }
        );
    }
}
```

## 前提条件与边界说明

| 项目 | 实际情况 |
|---|---|
| **模块载入器与权限** | 植入套件需要 **Root**，目标应用需在 **LSPosed**（或 **LSPatch**、**NPatch** 等兼容载入器）的作用域中；冷启动目标应用需要 Shizuku 或 Root |
| **是否内置反编译工具** | **不内置**。只涉及 Android 标准框架 API（如 Toast、Dialog、Activity 生命周期）时 Agent 可直接编写；涉及目标 App 的混淆类名或业务方法时，Agent **不会盲猜类名**，需要你直接提供，或通过 [MCP](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) 接入反编译服务（如 [REA](https://github.com/morluto/rea) 或 MT 管理器内置的「APK MCP」） |
| **是否需要重启手机** | **不需要重启手机**；但新编译的 DEX 需要目标应用**冷启动**（强停重开）才会载入 |
| **系统进程保护** | `uid < 10000` 的系统进程**永不加载**动态 Hook，防止误动系统框架引发异常或重启循环 |
| **首次创建确认** | 首次创建 App Patch 套件前会要求用户一次性明确同意 |
| **涉及账号与隐私页面的验证** | 需要个人登录态或复杂人工操作的触发路径，Agent 会让你自己在界面操作一下，再回来读取运行时事件核对结果 |

---

### 相关文档

- [Phone-Use 与后台虚拟屏](https://github.com/niki914/zafiro/blob/main/docs/android/zh/virtual-display-phone-use.md) — 了解 Agent 如何在虚拟屏里自动打开并测试目标应用
- [双向 MCP](https://github.com/niki914/zafiro/blob/main/docs/android/zh/two-way-mcp.md) — 接入 REA 或 MT 管理器 APK MCP，打通「反编译分析 → 写 Hook → 虚拟屏验证」链路
- [本地备份与换机迁移](https://github.com/niki914/zafiro/blob/main/docs/android/zh/backup-and-restore.md) — 了解如何随 `.zafiro` 备份迁移 Hooks 套件
- [为什么是 Zafiro](https://github.com/niki914/zafiro/blob/main/docs/android/zh/why-zafiro.md) — 查看完整权限阶梯与能力全景
