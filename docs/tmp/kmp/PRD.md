# Zafiro 跨端（Android / iOS / macOS）渐进式任务大纲

> **分支协作约定**：所有子任务均从集成大分支 `feat/kmp`（对应现有 `PR #483`）切出独立小分支开发，验收通过后逐个提 PR **合入 `feat/kmp`**；待里程碑整体稳定后，再由 `feat/kmp` 统一合入 `main` 发版。
>
> **上下文防漂移说明**：参照 `fast-prompts/GET-READY.md`，本文件完整保留用户原话（非摘要）、需求拆分、每个需求的大致工作量与验收标准；如遇对话压缩，须先重读本文档对齐上下文。

---

## 零、用户原话记录（原文逐条保留）

### 1
> Talk to me in Chinese. I want to know what environment do you have, your machine and setups. And I want you to clone niki914/zafiro all the way lowercase, no space in between. It is 914, not 91. And as soon as you clone the repository, read the agents.md. And let's talk. There's a support class which is about KMP. I want to research into this one. I recently just know there's a trick that you could do automation on an iPhone with Loon VPN and to simulate a macOS to do automation tests. In this way, you could provide a feature that could control the phone. Let's talk in Chinese research only.

### 2
> 我知道我知道，我理解大部分的功能，像 OKIA 里面的一些小重构，这些都是可量化的，就是你知道大概的工作量是多少。我现在想知道的是，如果我想在 iOS 上面跑起来，安装到 iOS 上面，能正常聊天，需要多少工作量？然后额外再支持操控手机，又要多少的工作量？这个 UI 的话，我在想，要不要直接用 SwiftUI 来做，还是也用 Compose 呢？

### 3
> 我打想法 渐进式 先跑通 后面慢慢同构代码和补全功能 第一版上线必须是要支持持久化和日志这种 我们可以开一个大分支一个个pr搞 搞玩再和main 其实你拆得细也没啥难度的

### 4
> 技术选型怎么选？以后考虑安卓ios mac 但不是全部端都要搞得像安卓这么geek，难以支持的能力不做就是
>
> 现在pr里面不是有一个了嘛？那个直接复用可以吗？
>
> 我都说一点点做不用抢节奏的呀 其实我最后合了main才可能发版的

### 5
> 那计划是啥？我们从哪里开始？我要你写一个完整的人物大纲 不管后面任务实际有什么技术难点我理解大纲是确定的 pr的话都是合入kmp

### 6
> fastprompts里面有个getready你不用写一个plan但我要你把我的原话补进你刚刚这个roadmap

### 7
> A lot of things should have been updated now. Talk to me in Chinese. I'm thinking about how can we update this thing?
>
> We have the chat screen in Platement totally. No tool, no markdown. And in the settings page most of the feature is not ready memories not ready, context injection not ready, run control not ready. Language, back of general setting, tools, skills, MCP, hooks, Quick prompts, actions, MCP service, takeover rules execution rules, data masking, about. All of them are not ready. Only model configuration and storage is ready. However, storage is not fully ready yet as well.
>
> And the UI is not perfectly fine. There is some slightly glitch for everything, but I think it's not very difficult to fix all of them.
>
> Let's talk. Talk to me in Chinese. I want to know where we are right now, actually.
>
> Model selector page is ready model added configuration edit page is ready. Chat history page is ready. Custom prompts page is ready.
>
> The Add button on the main chart screen is not ready, which means taking photos and adding photos is not ready. And compact version of Model Chooser is not ready Currently, only the detailed version, a bottom sheet.

### 8
> I suggest we could rewrite the part that is incorrect and upload update the future tasks based on what we have right now.
>   What do you think? Update a PRD if you want. I don't know how to do it.

### 9
> Okay, let's choose A and there's some. I'll go with once. You don't think we could have 12 and 11 go at the same time? What do you think? What is BM1? I don't know what is BM1. But for now the biggest problem I have found is there's no skill, no tools in iOS version. And for the skill there's a lot of built-in skills that iOS don't have phone use and app patch.
>
> For the tools I think we don't need to provide write and add it to ours. I don't think there's any use of it. Currently, currently. Or we could keep it rise and edit. Let's first make memory load skill view image these three things first and skill creator as the building skill.
>
> Right, just to make it clear, MCP itself would not have dialogue, but specific tools would have. So it's possible that MCP would pop out a dialogue but in this future I don't see any dialogue. The one with dialog only is screen operation and shell and code running. Recognizing this, we could start this work tree now.And also the MCP page should look a line looks the same as the Android version. And I remember in the previous pull request we have make some setting role so that you could reuse,
>
> For the tool name, align with Android, okay? For the plus button for the skills, only import no new skill.

### 10
> You know what, let's remove importing skills on OS. It's not gonna work. For the other part, no issues so far. Now fix this. And then update PRD.

### 11
> So the code mode could be reused or not.? I believe with CodeMode I don't know if they could make network requests or not. I wanna give agents more ability with this.
>
> Research only. Let's talk about this. Is there any decision I have to make? I tend to do this code mode.
>
> Just take your recommendation. Don't do network this time. For the option 3, put it in a PRD, we're gonna make up read, write, edit for ios In the future, so that the tool outputs and stuff could be seen. And the tool should look exactly the same Android, the order and the UI string should be the same. And for tool execution pre flight, my question is does Android block code mode if they we bark. If they don't, we don't. So how is it?

### 12
> 了解。PRD补上几个点：
>
> 你自己加在合适的地方：
> 1. 工具卡UI glitch
> 2. 多语种优化 -- 对齐安卓
> 3. codemode加上网络/文件读写能力 // 额外提供一个js工具来做更不安全的东西
> 4. ios-read/write/read
>
> 补完自己提PR

---

## 一、既定架构与技术选型基线

| 维度 | 确定方案 | 说明 |
| :--- | :--- | :--- |
| **开发环境** | **本机 macOS + Xcode** | 直接在本地完成 Android / JVM / iOS / macOS 全平台编译、单测、SwiftUI 联调与打包上传 |
| **KMP Targets** | `android`、`jvm`、`iosArm64`、`iosSimulatorArm64`、`macosArm64` | 保留 `jvm` 用于本地极速跑 `commonTest`；iOS 与 macOS 共用 `appleMain` |
| **UI 架构** | Android 保持 **Compose + `ui-kit`**；Apple 端新建 **SwiftUI Multiplatform** 工程同时覆盖 iOS + macOS | 双端原生顶级质感（iOS 26 / macOS 26 原生 Liquid Glass），不动现有 Android `ui-kit` |
| **Kotlin ↔ Swift 桥接** | **SKIE** + `XCFramework`（聚合模块 `:shared-apple`） | 将 `Flow` / `suspend` / `sealed interface` 转为地道 Swift API |
| **网络层（`libs:okia`）** | 保留 `HttpEngine` 抽象：JVM/Android 留 `OkHttpEngine`，Apple 补 `Ktor Darwin` 或 `NSURLSession` 实现 | Android 侧零回归风险 |
| **日志（`libs:logging`）** | 保留 `Logger` + `Backend` + `TeeBackend`，Apple 补 `OSLogBackend` + 沙箱 `FileBackend` | 三端统一的“控制台 + 本地文件双写”与端内导出 |
| **配置持久化** | 抽离 `ConfigPersistence` 的“多 JSON 单元 + 原子写 + `.good` 快照自愈”为 KMP 层；Apple 敏感密钥落 Keychain | Android 宿主进程保留现有 `XIpcBridge` 不变 |
| **对话持久化** | **Room KMP（`2.7.2`+）** + `androidx.sqlite:sqlite-bundled` | 三端共用同一份 SQLite Schema、迁移脚本与对话分支树 |
| **JS 沙箱（CodeMode）** | 全端共用 `quickjs-kt`（原生 KMP 支持 `iosArm64` / `iosSimulatorArm64` / `macosArm64`） | 保留与 Android 100% 一致的死循环超时中断与 48 MiB 内存上限保护（公开 `JavaScriptCore` 缺失这两项 API） |
| **平台能力边界** | 通过 `ServiceRegistry` 按平台注册；难做或低 ROI 的能力直接不做 | Android 满血极客；macOS 发挥原生桌面/终端优势；iOS 主线轻量干净，回环操控独立插件化 |

---

## 二、阶段与 PR 依赖拓扑

```mermaid
flowchart TD
    P0["Phase 0: 分支同步与 Gradle 基线统一<br/>PR-01"]
    P1_2["PR-02: libs:logging Apple"]
    P1_3["PR-03: contracts & libterm-core Apple"]
    P1_4["PR-04: libs:okia Apple"]
    P2_5["PR-05: 配置持久化 KMP + 通用 Codec"]
    P2_6["PR-06: 对话持久化 Room KMP"]
    P3_7["PR-07: business:agent + agent-runtime-core KMP"]
    P3_8["PR-08: shared-apple + SKIE XCFramework"]
    P4_9["PR-09: appleApp 壳 + 日志导出 + 设置持久化"]
    P4_10["PR-10: SwiftUI 聊天主界面 + 对话列表"]
    M1(["🎯 里程碑 M1: Apple V1 上线闭环<br/>可聊 + 持久化 + 日志"])
    P5_11["PR-11: 通用 Built-in Tools & Skills 同构"]
    P5_12["PR-12: MCP Client 同构"]
    P5_13["PR-13: CodeMode (QuickJS) 同构"]
    P5_14["PR-14: SSH 终端 & macOS PTY"]
    P5_15["PR-15: macOS 原生控制 & 菜单栏"]
    P6_16["PR-16: iOS idevice FFI & DDI 诊断"]
    P6_17["PR-17: iOS 可插拔回环 VPN 层"]
    P6_18["PR-18: IosDisplayPort + 灵动岛急停"]

    P0 --> P1_2
    P0 --> P1_3
    P0 --> P1_4
    P1_2 --> P2_5
    P1_3 --> P2_5
    P1_2 --> P2_6
    P1_3 --> P2_6
    P1_4 --> P2_6
    P2_5 --> P3_7
    P2_6 --> P3_7
    P1_4 --> P3_7
    P3_7 --> P3_8
    P3_8 --> P4_9
    P4_9 --> P4_10
    P4_10 --> P4_19["PR-19: Markdown"]
    P4_10 --> P4_20["PR-20: 附件"]
    P4_10 --> P4_21["PR-21: 紧凑模型选择器"]
    P4_10 --> P4_22["PR-22: 存储补全"]
    P4_10 --> P4_23["PR-23: UI glitch 清单"]
    P4_19 --> M1
    P4_20 --> M1
    P4_21 --> M1
    P4_22 --> M1
    P4_23 --> M1
    M1 --> P5_11
    M1 --> P5_12
    M1 --> P5_13
    M1 --> P5_14
    P5_11 --> P5_15
    M1 --> P6_16
    P6_16 --> P6_17
    P6_17 --> P6_18
```

---

## 三、完整任务大纲（均合入 `feat/kmp`）

### Phase 0：大分支对齐与 Gradle 基线统一

- [x] **PR-01** `chore/kmp-sync-and-gradle-baseline` — **同步 `main` 与统一 KMP Gradle 约定**
  - **内容**：将 `main` 的最新提交同步至 `feat/kmp`；修齐现有 KMP 模块的配置差异（统一 `compileSdk`、`minSdk` 与 Android/JVM 的 `jvmTarget = JVM_17`）；建立 KMP 模块统一的 Gradle target 与 Apple targets 接入约定。
  - **大致工作量**：0.2～0.5 天
  - **验收标准**：
    - [x] `feat/kmp` 包含 `main` 最新提交且无冲突
    - [x] 现有 KMP 模块的 `compileSdk`、`minSdk`、`jvmTarget = JVM_17` 保持一致
    - [x] 本地运行 Android/JVM 现有单测与 `:app:assembleDebug` 全绿

---

### Phase 1：现有 KMP 底座跑通 Apple Targets

> 此阶段不改变任何业务逻辑，只把 `feat/kmp` 已有的底层模块中剩余 JVM 依赖清理干净，并在 Apple target 上编译通过、单测全绿。

- [x] **PR-02** `feat/kmp-logging-apple` — **`libs:logging` 支持 iOS / macOS**
  - **内容**：移除 `Logger.kt` 中 `CopyOnWriteArraySet`；在 `appleMain` 实现 `OSLogBackend` 与沙箱 `FileBackend`，保持三端 `TeeBackend` 行为一致。
  - **大致工作量**：0.5～1 天
  - **验收标准**：
    - [x] `libs:logging` 编译通过 `android` / `jvm` / `iosArm64` / `iosSimulatorArm64` / `macosArm64`
    - [x] `commonTest` 与 Apple 侧 `FileBackend` 落盘单测通过
    - [x] Android 端日志输出与落盘行为无回退

- [x] **PR-03** `feat/kmp-contracts-apple` — **`xsettings`、`business:screen`、`business:api`、`libs:libterm-core` 支持 Apple**
  - **内容**：清理 `business:api` 中 `CoroutinesExt.kt` 的 `Thread.currentThread().interrupt()`；补齐 `ServiceStore.apple.kt`；4 个模块全部开启 Apple targets。
  - **大致工作量**：0.5～1 天
  - **验收标准**：
    - [x] 4 个模块全量通过 `android` / `jvm` / Apple target 编译与 `commonTest`
    - [x] `ServiceRegistry` 在 Apple target 下注册、查找、清理并发安全测试通过

- [x] **PR-04** `feat/kmp-okia-apple` — **`libs:okia` 支持 Apple**
  - **内容**：将 `OkHttpEngine` 及 `okhttp3` / `java.net.*` 依赖下沉至 `jvmAndAndroidMain`；将 `RealAgentLoop.kt` 的 `System.currentTimeMillis()` 替换为 `kotlin.time`；清理 `CoroutinesExt.kt` 的 `Thread.interrupt()`；在 `appleMain` 实现 `HttpEngine`（`Ktor Darwin` 或 `NSURLSession` 流式 SSE）。
  - **大致工作量**：1.5～2.5 天
  - **验收标准**：
    - [x] `libs:okia` 编译通过所有 5 个 targets
    - [x] OpenAI Chat / Responses / Anthropic Messages / SSE 解析单测在 JVM 与 Apple target 均通过
    - [x] Android 端 `OkHttpEngine` 公共签名与既有单测零破坏

---

### Phase 2：持久化同构（V1 上线必选基石）

> 严格落实第一版即具备完整配置持久化与对话持久化，不写一次性临时存储。

- [x] **PR-05** `feat/kmp-config-store`（PR #495，Apple 实读写已于 PR-08 补齐验证） — **配置持久化 KMP 化与通用 Codec 抽离**
  - **内容**：从 `store` 抽离“多 JSON 单元 + 原子写 + `.good` 快照自愈”能力到 KMP 模块（Android 保留 `XIpcBridge` 给宿主）；Apple 侧实现原子文件存储 + Keychain 敏感凭据适配；抽离 `SettingsJsonCodecUtils`、`LlmConfigsSettingsCodec`、`AgentSettingsCodec`、`McpSettingsCodec` 等跨端通用 Codec。（注：Keychain 已决定第一版不做，与 Android 一致明文存沙盒 JSON、文件格式不变；将来只在存储层替换。）
  - **大致工作量**：2～3 天
  - **验收标准**：
    - [x] 损坏 JSON 自动回退 `.good` 快照的单测在 JVM 与 Apple target 通过（JVM 通过；Apple 实盘 `AppleFileSystem` 损坏回退测试已于 PR-08 在 `macosArm64Test` 与 `iosSimulatorArm64Test` 双端通过）
    - [x] Android 端既有 `SettingsDomainCodecsTest` 与宿主配置读写无回归（相关单测全绿；覆盖安装存量读取已验证）
    - [x] Apple target 可读写并持久化多 Provider 配置（已于 PR-08 通过 Kotlin `AppleSettingsFacadeTest` 与 Swift 6 `ZafiroCoreSwiftTests` 实盘冷重启验证）

- [x] **PR-06** `feat/kmp-conversation-db`（PR #497） — **对话持久化 Room KMP 化**
  - **内容**：基于项目现有 `Room 2.7.2` KMP 能力 + `androidx.sqlite:sqlite-bundled`，抽离 `ConversationEntities`、`ConversationDao`、`ConversationDatabase`、`ConversationMigrations`、`ConversationBranchTree`、`ConversationPersister` 到独立 KMP 模块。
  - **大致工作量**：2.5～4 天
  - **验收标准**：
    - [x] Android `app` 切换至共享模块后，`ConversationMigrationTest` 全量通过、老库数据无损兼容
    - [x] Apple target 下 SQLite 建库、CRUD、多分支树与 Fork/Regenerate/Rewind 单测通过

---

### Phase 3：Agent 内核同构与 Swift 导出层

- [x] **PR-07** `feat/kmp-agent-core` — **`business:agent` 进 KMP 与 `agent-runtime` 核心剥离**
  - **内容**：`business:agent`（6 个文件）清理 4 处并发容器迁入 KMP；`agent-runtime` 拆分为 `agent-runtime-core`（KMP：会话组装、`masking`、`compaction`、`stream`、`envcontext`、工具调度框架、配置模型，替换 `java.io.File` / `java.time` / `UUID` / `Base64`）与 `agent-runtime-android`（保留 Chaquopy、AppLauncher、ImageCodec、NotifyBuiltin、Xposed/Permission）。
  - **大致工作量**：4～6 天
  - **验收标准**：
    - [x] `business:agent` 与 `agent-runtime-core` 全量通过 Apple target 编译与 `commonTest`
    - [x] Android 端构建与 `agent-runtime` 既有单测（含 Python runtime 测试）全绿

- [x] **PR-08** `feat/kmp-shared-apple` — **`:shared-apple` 聚合模块与 SKIE XCFramework 导出**
  - **内容**：新建 `:shared-apple` 聚合模块并集成 **SKIE**，导出包含 `iosArm64` / `iosSimulatorArm64` / `macosArm64` 的 `ZafiroCore.xcframework`，提供统一的 Apple 启动初始化 Facade。
  - **大致工作量**：1.5～2 天
  - **验收标准**：
    - [x] macOS 上可稳定产出 `ZafiroCore.xcframework`（含 iOS 真机、模拟器、macOS Arm64 slice，Debug 与 Release 均构建通过）
    - [x] Swift 侧可直接以 `async/await`、`AsyncSequence` 和 Swift `enum` 消费 `Agent` / `ConversationRepo` / `Logger`（已通过 `swift test --package-path shared-apple` 实跑验证）

---

### Phase 4：Apple 端 V1 闭环（iOS + macOS 可装机、可聊天、可持久化、有日志）

- [x] **PR-09** `feat/apple-app-shell` — **SwiftUI Multiplatform 工程骨架 + 日志 & 模型配置**（iOS 真机自签装机、冷重启持久化与日志已验证；macOS 专属桌面 UI 暂缓、保持共享工程可编译）
  - **内容**：新建 `appleApp/`（Xcode Multiplatform App 覆盖 iOS + macOS，Deployment Target iOS 18.0+ / macOS 15.0+），接入 `ZafiroCore.xcframework`；初始化 `OSLog + File` 双写日志并提供日志查看/导出；实现完整 Provider / API Key / 模型参数配置页与远端模型目录拉取并接通 `PR-05` 持久化。
  - **大致工作量**：2～3 天
  - **验收标准**：
    - [x] iOS 真机可成功安装启动，macOS 共享目标保持 `xcodebuild` 编译通过
    - [x] 配置 API Key 并冷重启 App 后配置完整保留
    - [x] 日志同时输出到 Xcode Console 且落盘至沙箱，可在 App 内查看并导出文件

- [x] **PR-10** `feat/apple-chat-ui`（已随 PR #503 合并入 `feat/kmp`） — **SwiftUI 聊天主界面、对话列表与设置页对齐**
  - **内容**：以 iOS 原生体验优先（macOS 共享视图保持可编译）实现与 Android 结构同构的 SwiftUI 聊天页、全屏对话列表（含搜索、多选、重命名、单条/批量置顶、删除）与模型配置全流程。余下缺口拆分至 Phase 4 补遗（PR-19 ~ PR-23）与高 ROI 设置页补全，并由 `feat/apple-m1-parity` 推进。
  - **大致工作量**：3～5 天（主体已合入 `feat/kmp`）
  - **验收标准**：
    - [x] iOS 多轮流式聊天、Thinking 折叠、Safe Zone 顶置滚动、Plain Text 展示（代码落地：`ChatStore` 接 Agent 状态流）
    - [x] macOS 共享目标编译通过复验（`xcodebuild -destination platform=macOS` 编译通过、0 警告）
    - [x] 新建、切换、搜索、多选、重命名、置顶、删除对话（代码落地：`ConversationsView` / `ConversationsStore` / `AppleSettingsFacade.setConversationPinned`）
    - [ ] 冷重启后历史记录、分支与草稿完整恢复复验
    - [ ] 中断生成、Steering 插队、错误提示、网络重试等异常路径真机复验
    - [x] UI glitch 逐项清理（已于 `PR-23` 随 `feat/apple-m1-parity` 完成并真机验收）

### Phase 4 补遗：聊天页与设置页缺口（M1 验收前完成）

- [x] **PR-19** `feat/apple-m1-parity` — **Markdown 渲染**
  - **内容**：聊天正文与文本预览（`TextPreviewSheet`）引入 `gonzalezreal/textual`（`0.5.0`），内置 `.math` 与块级 `$$...$$` → ` ```math ` 规整（`AssistantMarkdownParser`）、70ms 流式节流与单一常驻 `StructuredText`（无流式结束塌缩闪烁）、`VStack` + 隐藏滚动条消除向上滚动跳位、LTR 横滚代码块与全边框表格、跨块文本选择及 `markdownScale` 缩放。
  - **大致工作量**：1～2 天
  - **验收标准**：
    - [x] 流式输出与向上滚动均无整段跳闪，代码块/表格/块级公式渲染正常
    - [x] 支持跨块文本选中复制与外观页实时缩放预览

- [x] **PR-20** `feat/apple-m1-parity` — **加号附件（拍照、选图；文件/文件夹占位待 PR-11）**
  - **内容**：Composer `+` 接入底部 `HomeAttachmentSheet`（相册 / iOS 拍照 / 文件占位 / 文件夹占位），`:shared-apple` 补齐 `AppleImageCodec`（ImageIO 缩放/白底拍平/JPEG q80/SHA-256 落盘）与 `AppleRuntimePlatformHooks` 并修正 `image_cache` 路径；待发送图片条悬浮于输入框上方（`60×60` / `18pt` / 内嵌黑渐变白叉），历史图片统一 `120×120` / `24pt` 圆角贴右对齐并支持全屏灯箱。
  - **大致工作量**：2～3 天
  - **验收标准**：
    - [x] 拍照与相册多选均可预览/删除并发送（含纯图发送与插队 Steering）
    - [x] 冷重启后历史附件仍可查看与灯箱预览（文件/文件夹真实导入延后至 `PR-11` 内置文件工具落地）

- [x] **PR-21** `feat/apple-m1-parity` — **紧凑版模型选择器**
  - **内容**：对齐安卓 `ModelChooserStyle.Compact`，使用 SwiftUI 原生 `Menu` 包裹标题 Chip 快速切换已保存配置；选择器样式（详细/紧凑）入外观设置持久化。
  - **大致工作量**：0.5～1 天
  - **验收标准**：
    - [x] 紧凑模式点击标题弹出快速切换菜单，选中即切
    - [x] 样式偏好持久化，冷重启保留

- [x] **PR-22** `feat/apple-m1-parity` — **存储页补全**
  - **内容**：补齐 `image_cache` 与其他缓存的真实异步大小统计与确认弹窗清理；日志目录可跳转查看/导出；工具输出与下载无对应产物时展示 `0 B`（移除 `-1` 占位）。
  - **大致工作量**：0.5～1 天
  - **验收标准**：
    - [x] 各项目录大小真实计量且无 `-1` 占位
    - [x] 缓存清理前二次确认，清理后数字实时刷新

- [x] **PR-23** `feat/apple-m1-parity` — **UI glitch 清单清理与设计组件统一**
  - **内容**：补齐 iOS/macOS 全套 AppIcon；统一设置行 Slot 体系（`ZafiroSettingsRow` / `ZafiroSettingsExpandableFieldRow` / `ZafiroMenuPickerRow` / `ZafiroBottomSheet` / `ZafiroChromeModifiers`）、导航箭头与工具栏样式；对齐 About（品牌 SVG 图标、主色文字与 UI 遥测行）、Appearance、Memory（弹窗编辑）、MaskingRules、EnvContext 及 ModelConfigs 交互（整行点击、消除上下死区、点击空白失焦收起、移除无用 `.refreshable`）；修复聊天页误触 `scrollsToTop`、小屏软键盘与输入框间距（`KeyboardInsetObserver`），以及 Thinking/步骤卡静止冷展开与折叠的顶部锚定弹簧动画。
  - **大致工作量**：1～2 天
  - **验收标准**：
    - [x] 上述聊天页、设置页、模型配置页、对话列表 UI 问题逐项修复并通过 iOS 真机 QA 验收
    - [x] iOS 与 macOS 双端 `xcodebuild` 编译通过

- [x] **PR-24（高优工程基建）** `chore/swift-githooks` — **为 Apple / Swift 代码与 `Localizable.xcstrings` 扩展 `.githooks/` 提交前检查**
  - **内容**：复用现有零外部依赖的 Python `.githooks/` 体系，为 `appleApp/` 补齐与 Kotlin 同级的提交前质量门禁：单文件 token 上限（`file-token-limit`，Swift 禁止豁免）、默认禁注释 / `// WHY:`（含禁 `// MARK:`）与 `legacy-comment` 规则、目录文件数与嵌套熵守卫、禁用 `print()` / 原始日志绕过与阻塞锁、以及 `Localizable.xcstrings` 多语言键完整性、状态与占位符阻断；同步完成 `appleApp/Zafiro/` 存量 8 个超大 Swift 文件拆分与全部非 `WHY:` 注释清理，并补充根目录 `build-ipa.sh` 打包脚本。
  - **大致工作量**：0.5～1 天
  - **验收标准**：
    - [x] `python3 .githooks/cli.py --worktree`、`--all appleApp .githooks` 与 `pre-commit` 对 `appleApp/**/*.swift` 和 `Localizable.xcstrings` 生效且全量 0 违规
    - [x] 新增对应纯函数单测并纳入 `.githooks/tests/` 套件全部通过（139/139 + 兼容测试全绿）

> [!IMPORTANT]
> **🎯 里程碑 M1（Apple V1 完整闭环）**
> 完成 `PR-01` ~ `PR-10` 及 Phase 4 补遗 `PR-19` ~ `PR-23` 后，iOS 与 macOS 均已具备“装机可用、流畅聊天、全量持久化、完整日志落盘导出”的核心体验，且 Android 主线零退化。此时可选择先验收合入 `main` 发版，或继续留在 `feat/kmp` 上按需推进 Phase 5 / Phase 6。**2026-12-28 状态：M1 全部功能与 UI 收尾已验收**——`PR-19 ~ PR-23` 及外观/通用/关于/记忆/运行控制/数据脱敏/上下文注入与 UI 统一打磨均已在 `feat/apple-m1-parity` 落地并通过真机 QA；后续优先推进高优基建 `PR-24`（Swift `.githooks/`）与 Phase 5（`PR-11` 内置工具与 Skill）。

---

### Phase 5：跨端工具与 macOS 原生能力渐进补全

> 本阶段各 PR 彼此松耦合，按兴趣与 ROI 逐个推进，难做或不适用的端直接不做。

- [x] **PR-11 + PR-12（合并交付）** `feat/apple-tools-skills-mcp` — **Apple Built-in Tools、Skills 与 MCP Client 同构**
  - **内容**：
    - **Built-in Tools**：将 `MemoryBuiltin`、`LoadSkillBuiltin`、`ViewImageBuiltin`、`TextTruncation` 与 `SkillFrontmatterParser` 迁入 KMP `commonMain` 与 Android 共享；`RuntimePlatformHooks` 新增 `ingestImageFile(path)` 并接通 `AppleImageCodec` / `AppleImageTranscoder`；Apple 注册 3 个内置工具（`load_skill`、`memory`、`view_image`，暂不含 `write`/`edit`/Android 专属工具），Tools 设置页严格对齐 Android 独立工具列表。
    - **Skills**：在 `shared-apple` 实现 `AppleSkillRepository`（1~2 级目录校验、`status.json`、`.seed` SHA-256 不覆盖修改/不复活已删）；内置 1 个适配 Apple 的种子技能 `skill-creator`（不含 Android 专属技能）；SwiftUI 实现 Skills 列表与 `SKILL.md` 全文编辑/删除页。因 iOS 系统文件夹选择器限制，**iOS 端移除文件夹导入入口**（macOS 端保留 `.fileImporter` 目录导入）。
    - **MCP Client**：在 `AppleSettingsFacade` 与 SwiftUI 实现严格对齐 Android 的 MCP 设置页与 4 字段详情表单（名称、启用、URL、自定义 Headers JSON 校验），无额外审批弹窗；`Zafiro-Info.plist` 配置 `NSAllowsArbitraryLoads` 对齐 Android 明文 HTTP 能力。
    - **对话工具卡片对齐 Android**：补通 `ToolOutcome.Succeeded.images` → 96pt 圆角缩略图 + 全屏灯箱预览、本地化工具显示名、`ui_intent` 与按工具副标题提取、`formatConciseOutput`，并用 `ClampedResultTextLayout` 修复 102pt 裁切问题、逐项对齐 Android `StandaloneActionCard` / `DetailedResultBody` / `CodeToolBody` / `SkillBody` 视觉尺寸。
  - **大致工作量**：合并交付，实际 ~1 天
  - **验收标准**：
    - [x] iOS 与 macOS 可正常开关并调用 `memory`、`load_skill`、`view_image` 及远端 Streamable HTTP/HTTPS MCP 工具，对话卡片排版对齐 Android
    - [x] `skill-creator` 自动种入且支持编辑、开关、删除（重启不复活/不覆盖）；iOS 不展示不可用的文件夹导入按钮
    - [x] Android 构建与单测、KMP `macosArm64Test`、`swift test`、iOS IPA 与 macOS `xcodebuild`、`.githooks` 检查全绿

- [x] **PR-13** `feat/kmp-codemode-apple` — **`libs:codemode` 与 CodeMode 运行时同构（Apple 复用 `quickjs-kt`）**
  - **内容**：
    - **Kotlin `2.4.21` 工具链升级与 `libs:codemode` Apple targets**：全仓 Kotlin 插件与测试依赖升至 `2.4.21`（对齐 `SKIE 0.10.16`），复用 `io.github.dokar3:quickjs-kt:1.1.3` 原生 Apple 产物（`iosArm64` / `iosSimulatorArm64` / `macosArm64`）并移除 `-Xskip-metadata-version-check`；补齐 `Platform.apple.kt`（NFC 归一化、CJK 分词、单调时钟、线程安全队列）并清理 `CoroutinesExt.kt` 中的 JVM 专属 `InterruptedException`。
    - **上层桥接迁入 `agent-runtime-core`**：将 `CodeModeSessionContext`、`CodeModeToolBridge`、`CodeModeToolCatalogAdapter`、`CodeModeRuntime`、`CodeModeResultFormatter`、`CodeModeBuiltin`、`DefaultCodeModeSessionHandle` 与 `TextTruncation.truncateTail` 迁入 `agent-runtime-core`（Android 保持 `tool_output` 磁盘导出；Apple 端本次先用纯内存尾部截断；本次不新增网络工具；对齐 Android 行为，不对 `codemode` 加 `ToolExecutionPreflight` 拦截）。
    - **Apple 接入与工具页对齐**：`shared-apple` 接入 `AppleRuntimePlatformHooks.createCodeModeSession()` 并注册 `CodeModeBuiltin`；`appleApp` 的「工具」设置页严格对齐 Android 顺序与多语言文案（`codemode` 置顶并同步 Android `tool_codemode_title` / `tool_codemode_summary`，其余独立工具按名称排序紧随其后）。
  - **大致工作量**：实际 ~1 天
  - **验收标准**：
    - [x] `CodeModeSourceTest` / `DiscoveryEngineTest` / `CodeModeSandboxTest` / `CodeModeSafetyTest` 在 Apple target（macOS + iOS Simulator）与 JVM 全部通过
    - [x] Android 端构建（`:app:compileDebugKotlin`）与完整 `:agent-runtime:testDebugUnitTest`（含 Chaquopy）零回归
    - [x] Apple 端可开关并调用 `codemode` 编排内置工具与 MCP，工具设置页顺序与多语言文案与 Android 一致，iOS 真机验收通过
    - [x] `:shared-apple:macosArm64Test`、iOS Debug 构建与 `.githooks` 检查全绿

- [x] **PR-25** ~~`feat/apple-file-tools`~~（已由 `PR-26` 取代）— **原独立 `read` / `write` / `edit` 取消，`tool_output` 导出合并至 `PR-26`**
  - **裁决**：独立沙箱文件工具实用面不如独立 JS 工具；由 `execute_js`（`fs.*` + `fetch`）叠加 `tool_output/*.log` 落盘导出覆盖文件 I/O 与超长输出读取需求。

- [ ] **PR-26** `feat/ios-execute-js` — **iOS 独立 `execute_js` 工具、执行规则与前台审批流**（代码与单测已落地，待本机 Xcode 构建与真机验收）
  - **内容**：
    - **保持 CodeMode 纯编排定位**：将 `execute_js` 加入 `CodeModeToolCatalogAdapter` 排除列表；新增独立内置工具 `execute_js`（对标 Android `execute_python`，无 `py_meta_tools`，**仅在 iOS 注册**，不注册于 macOS/Android），默认工作目录 `<AppSupport>/Zafiro/workspace`，允许访问整个 Zafiro 应用沙箱（`<AppSupport>/Zafiro` + `<Caches>/Zafiro`），提供 `env`、`fs.*` 与基于 `libs:okia` `HttpEngine` 的 `fetch(...)`（含响应体积上限、真实错误透传与自定义 `Content-Type`）。
    - **`tool_output` 导出与存储计量**：`ZafiroApplePaths` 新增 `workspaceDir` 与 `toolOutputDir`；`AppleToolOutputExporter` 同时接入 `execute_js` 与 `codemode`，并在存储设置页纳入计量与确认清理。
    - **执行规则与审批流对齐 Android**：`ExecutionPreflightEvaluator` 迁入 KMP `agent-runtime-core`；新增 Apple 专属默认执行规则（12 条基线 + `fs.rm` / `conversations.db` / `Zafiro/data` / `execution_rules.json`，不污染 Android）与 tombstone 持久化；点亮 Apple「执行规则」列表与编辑页、接入 `ForegroundToolApprover` + 对齐安卓的审批弹窗、补齐运行控制「拒绝命令后停止本回合」开关并经 `AppleXSettings` 接通 `AgentImpl`；工具页对齐 Android「开发工具」分组（iOS 展示 `JavaScript`，macOS 为空时隐藏）与对话命令卡。
  - **验收标准**：
    - [x] `libs:okia`、`agent-runtime-core`、`agent-runtime` JVM/Android 单测与 `:app:compileDebugKotlin` 全绿；Apple 5 个 Kotlin/Native 目标编译与 `.githooks` 全绿
    - [ ] 本机重建 `ZafiroCore.xcframework` 后，`:libs:okia:macosArm64Test`、`:shared-apple:macosArm64Test`、`:shared-apple:iosSimulatorArm64Test`、`swift test --package-path shared-apple` 及 iOS/macOS `xcodebuild` 全绿并完成真机验收

- [ ] **PR-27** `fix/apple-tool-card-ui` — **Apple 端工具卡 UI glitch 清理**
  - **内容**：逐项排查并修复 Apple 端对话工具卡片（含 `codemode`、MCP、内置工具）的排版、展开/折叠动画、长输出截断与视觉对齐等 UI glitch，进一步对齐 Android 观感。
  - **大致工作量**：0.5～1 天
  - **验收标准**：
    - [ ] 工具卡片在流式生成、展开/收起、多工具串联与长文本/代码块/图片结果下无视觉 glitch

- [ ] **PR-28** `chore/apple-l10n-parity` — **Apple 多语种优化（对齐 Android）**
  - **内容**：将 `appleApp/Zafiro/Resources/Localizable.xcstrings` 从当前仅支持 `en` / `zh-Hans` 扩展对齐至 Android `app/src/main/res/values-*` 全语种（`zh-Hant`、`ja`、`es`、`ru`、`ar`、`fa` 等），核对 RTL 布局、占位符格式与 `.githooks` 多语言完整性校验。
  - **大致工作量**：1～2 天
  - **验收标准**：
    - [ ] `Localizable.xcstrings` 覆盖与 Android 对齐的语种清单，无缺失键/未翻译项，`.githooks` 校验全绿
    - [ ] iOS / macOS 切换各目标语言后主界面、设置页、工具页与对话卡片展示自然无截断

- [ ] **PR-14** `feat/kmp-ssh-terminal` — **远程 SSH 终端（iOS/macOS）与本地 PTY（macOS）**
  - **内容**：基于 `libs:libterm-core`，为 Apple 补齐远程 SSH 后端；macOS 额外补齐原生本地 Shell/PTY 后端。
  - **大致工作量**：2～4 天
  - **验收标准**：
    - [ ] iOS/macOS 可通过 Agent 正常连接远端 SSH 并执行命令拿回输出
    - [ ] macOS 可直接执行本地 Shell 命令

- [ ] **PR-15** `feat/macos-native-capabilities` — **macOS 高 ROI 原生能力**
  - **内容**：macOS 菜单栏常驻、全局快捷键呼出；基于原生 `Accessibility API` + `ScreenCaptureKit` 实现 `MacDisplayPort : DisplayPort`。
  - **大致工作量**：4～6 天
  - **验收标准**：
    - [ ] macOS 授权辅助功能与录屏权限后，Agent 可通过现有 `ScreensBuiltin` 读取窗口/截图并完成基础点击输入

---

### Phase 6：iOS 实验性能力 —— 免电脑操控 iPhone（独立插件化）

> 作为独立可选模块挂在 `business:screen` 的 `DisplayPort` 契约下，不污染 Zafiro iOS 主线，且不锁死在单一 App Store 代理工具上。

- [ ] **PR-16** `feat/ios-idevice-bridge` — **Rust `idevice` 静态库集成与设备连接诊断**
  - **内容**：交叉编译 `jkcoxson/idevice` 为 `libidevice_ffi.a` 并封装 Swift FFI；实现 `pairingFile.plist` 导入校验（兼容 iOS 27+ 本机无线配对）、DDI 自动下载挂载、RSD 服务发现、退避式 Heartbeat 保活及连接诊断页。
  - **大致工作量**：3～5 天
  - **验收标准**：
    - [ ] iPhone 真机可完成配对文件校验、自动挂载 DDI 并列出 RSD 服务
    - [ ] 后台挂起 3 分钟以上不触发 `cpu_resource_fatal` 强杀

- [ ] **PR-17** `feat/ios-loopback-tunnel` — **可插拔本机回环 VPN 通路**
  - **内容**：同时支持外部 `10.7.0.1` 回环检测与引导（Loon / 自签 LocalDevVPN / StosVPN / 路由反射），以及付费开发者证书编译开关下的内置 `NEPacketTunnelProvider` 反射扩展。
  - **大致工作量**：2～3 天
  - **验收标准**：
    - [ ] 免费 Apple ID 构建可配合外部回环通道连通 `10.7.0.1`
    - [ ] 付费开发者账号构建可脱离外部 App 直接启用内置回环，且不劫持正常外网流量

- [ ] **PR-18** `feat/ios-display-port` — **`IosDisplayPort` 实现与后台交互收尾**
  - **内容**：实现 `IosDisplayPort : DisplayPort` 注册至 `ScreenDirectory.phone`（优先 CoreDevice `DisplayService` HEVC 解码截图 + 软件 `HID` 触控与剪贴板中文粘贴；后续按需扩展 XCTest 节点树）；补齐后台保活、**WidgetKit 灵动岛 Live Activity（实时步骤 + 一键急停）**与快捷指令/Siri 入口。
  - **大致工作量**：1.5～2.5 周
  - **验收标准**：
    - [ ] 在无电脑连接下，通过 Zafiro 对话可完成至少 10 步跨 App 真机操作（如打开系统设置并切换选项）
    - [ ] 灵动岛实时显示当前步骤，点击急停按钮可在 1 秒内终止操作并释放媒体/输入会话
    - [ ] 关闭或移除该实验模块时，Zafiro iOS 主线聊天、持久化与日志零影响

---

## 四、当前起点（2026-12-30 更新）

`PR-01 ~ PR-13`、`PR-19 ~ PR-24` 已合入 `feat/kmp`（PR #514 已合并）。当前分支 `feat/ios-execute-js` 已完成 **PR-26（iOS 独立 `execute_js` 工具、执行规则与前台审批流）** 代码实现与两轮独立代码审查修复（原 `PR-25` 独立 `read`/`write`/`edit` 已由 `execute_js` + `tool_output` 取代）：
- **KMP 运行时与安全边界**：`libs:okia` 补齐 `maxResponseBytes` / `errorMessage` / 自定义 `Content-Type`；`ExecutionPreflightEvaluator` 迁入 `agent-runtime-core`；新增 `ExecuteJsBuiltin`（`env`、`fs.*`、`fetch`、48 MiB 堆上限、双超时中断与符号链接防逃逸），并在 `shared-apple` 通过 `iosMain`/`macosMain` 实现**仅 iOS 注册 `execute_js`**；`AppleToolOutputExporter` 同时接入 `execute_js` 与 `codemode`。
- **Apple 规则治理与 UI 对齐 Android**：新增 Apple 专属默认执行规则与 tombstone 持久化；点亮「执行规则」列表与编辑页、接通前台审批弹窗与 `AppleXSettings`（`stopRoundOnCommandDeny`）、工具页新增「开发工具」分组（iOS 含 `JavaScript`，macOS 为空隐藏）、补齐对话命令卡与 `tool_output` 存储计量/清理。
- **设置主页策略**：保留未实现项的置灰占位，不隐藏行，完成一项点亮一项。
- **下一步优先级**：完成 `feat/ios-execute-js` 本机 Xcode 构建与真机验收后，Phase 5 按需推进 `PR-27`（工具卡 UI glitch）、`PR-28`（Apple 多语种对齐 Android）、`PR-14`（SSH/macOS PTY）、`PR-15`（macOS 原生控制），或 Phase 6（iOS 回环操控实验模块）。

## 五、设置页 19 项状态表（2026-12-30）

> 实测依据：`SettingsSpec.swift` 中已有 **13 项点亮可用**，其余 **6 项保留置灰占位**（不隐藏行，按后续 PR 逐项点亮）。

| 分组 | 项 | 当前状态 | 归属 / 裁决 |
| :--- | :--- | :--- | :--- |
| 模型 | 模型配置 | 已落地 | PR-09/10 完成 |
| 模型 | 记忆 | 已落地 | `feat/apple-m1-parity` 完成（接 `MemorySettingsCodec` & `PromptComposer`） |
| 模型 | 上下文注入 | 已落地 | `feat/apple-m1-parity` 完成（含 `AppleDeviceStateProvider`，略去 Android 虚拟屏项） |
| 模型 | 运行控制 | 已落地 | `feat/apple-m1-parity` + `feat/ios-execute-js` 完成（含防熄屏与「拒绝命令后停止本回合」） |
| 通用 | 外观 | 已落地 | `feat/apple-m1-parity` 完成（主题模式、模型选择器样式、Markdown 缩放、iOS 系统语言跳转） |
| 通用 | 备份 | 置灰 | 延后（Android 侧备份引擎尚未 KMP 化） |
| 通用 | 通用设置 | 已落地 | `feat/apple-m1-parity` 完成（启动加载上次对话、常显消息操作栏、常显详细工具输出） |
| 能力 | 工具 | 已落地 | `feat/apple-tools-skills-mcp` + `feat/kmp-codemode-apple` + `feat/ios-execute-js` 完成（`codemode` 置顶 + iOS「开发工具」分组 `JavaScript` + `load_skill`、`memory`、`view_image`） |
| 能力 | 技能 | 已落地 | `feat/apple-tools-skills-mcp` 完成（`skill-creator` 种子、开关/编辑/删除；iOS 不提供文件夹导入，macOS 保留） |
| 能力 | MCP | 已落地 | `feat/apple-tools-skills-mcp` 完成（Streamable HTTP/HTTPS Client，4 字段表单对齐 Android） |
| 能力 | Hooks | 置灰 | 待裁决 |
| 扩展 | 快捷提示词 | 置灰 | 延后（待 Composer `/` 补全交互与存储齐备） |
| 扩展 | 动作 | 置灰 | 待裁决 |
| 扩展 | MCP 服务 | 置灰 | 待裁决（确认 Apple 端是否需要服务端能力） |
| 规则 | 接管规则 | 置灰 | 待裁决（偏向 Android 语音助手宿主，Apple 侧待定） |
| 规则 | 执行规则 | 已落地 | `feat/ios-execute-js` 完成（Apple 专属默认规则 + tombstone 持久化 + 列表/编辑页 + 前台审批弹窗） |
| 规则 | 数据脱敏 | 已落地 | `feat/apple-m1-parity` 完成（含内置 `API_KEY` 默认规则与 `MaskingHook` 联动） |
| 应用 | 存储 | 已落地 | PR-22 + `feat/ios-execute-js` 完成（日志、图片缓存、`tool_output`、其他缓存真实计量与确认清理） |
| 应用 | 关于 | 已落地 | `feat/apple-m1-parity` 完成（版本信息、外链、Apple 反馈模板） |
