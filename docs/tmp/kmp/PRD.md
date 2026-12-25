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
| **JS 沙箱（CodeMode）** | 抽象 `JsEngine`：Android 留 `quickjs-kt`，Apple 用系统内置 `JavaScriptCore` | Apple 端零额外包体积 |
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
    P5_13["PR-13: CodeMode (JSC) 同构"]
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

- [ ] **PR-10** `feat/apple-chat-ui` — **SwiftUI 聊天主界面、对话列表与设置页对齐**（2026-12-26 状态修正：主体已落地在 `feat/apple-app-shell` 分支，提交 `c7c849b1`、`42344cfe`、`a116e64a`、`51d86810`，经 `92b93476` 合并 `fix/apple-settings-history`；尚未拆独立分支提 PR、尚未合入 `feat/kmp`。下列验收按子项逐条勾，不再整包计未完成）
  - **内容**：以 iOS 原生体验优先（macOS 共享视图保持可编译）实现与 Android 结构同构的 SwiftUI 聊天页。现状为 **Plain Text 全量渲染**（Markdown 已单独立项 `PR-19`）；底部双层展开输入栏已落地；模型快速切换已落地**详细版** Sheet（紧凑版单独立项 `PR-21`）；全屏对话列表已落地；设置/模型配置仅**模型配置全流程**对齐完成，设置页其余项仅有置灰入口（裁决见第五节），存储半成品（单独立项 `PR-22`）。工具卡片 UI 已有（`ChatTurnBlock.tool` → `ActionCardViews`），但 Apple 运行时未注册内置工具，真实对话不出工具卡（归 `PR-11`）。加号附件按钮是空回调（单独立项 `PR-20`）。接入 `PR-06` Room KMP 持久化与 `PR-07` Agent 状态流。详细视觉与例外契约见 `docs/tmp/kmp/UI_SPEC.md`。
  - **大致工作量**：3～5 天（主体已投入，剩余为子项补齐与验收复验）
  - **验收标准**：
    - [x] iOS 多轮流式聊天、Thinking 折叠、Safe Zone 顶置滚动、Plain Text 展示（代码落地：`ChatStore` 接 Agent 状态流）
    - [ ] macOS 共享目标编译通过复验（真机完整复验时一并确认）
    - [x] 新建、切换、搜索、多选、重命名、删除对话（代码落地：`ConversationsView` / `ConversationsStore`）
    - [ ] 置顶对话（未见实现）
    - [ ] 冷重启后历史记录、分支与草稿完整恢复复验
    - [ ] 中断生成、Steering 插队、错误提示、网络重试等异常路径真机复验
    - [ ] UI glitch 逐项清理（单独立项 `PR-23` 建清单，不混进本 PR 验收）

### Phase 4 补遗：聊天页与设置页缺口（2026-12-26 按代码实测新增，M1 验收前完成）

- [ ] **PR-19** `feat/apple-markdown` — **Markdown 渲染**
  - **内容**：聊天正文与文本预览从纯 `Text` 改为 Markdown 渲染（流式增量渲染需防抖、未闭合语法兜底）；代码块、链接、列表、表格按 Claude 原生样式呈现。`TextPreviewSheet` 同步。
  - **大致工作量**：1～2 天
  - **验收标准**：
    - [ ] 流式输出中 Markdown 实时成形、无整段跳闪
    - [ ] 代码块可横向滚动或换行，长链接不撑破气泡

- [ ] **PR-20** `feat/apple-attachments` — **加号附件（拍照、选图、发文件）**
  - **内容**：Composer 加号接入系统相册/相机/文件选择，附件草稿预览与删除，发送时写入会话并持久化；历史消息展示真实图片而非仅数量标签（现仅 `imageCount/fileCount` 小标签）。`HomeView.swift:251` 的空回调 `onAttachTap: {}` 需接线到 `ChatStore`。
  - **大致工作量**：2～3 天
  - **验收标准**：
    - [ ] 拍照、从相册选图、选文件三条路径都可发消息
    - [ ] 冷重启后历史附件仍可查看

- [ ] **PR-21** `feat/apple-compact-model-chooser` — **紧凑版模型选择器**
  - **内容**：对齐安卓 `ModelChooserStyle.Compact` 与 `HomeConfigPopover`：标题 Chip 点击弹锚点小弹层快速切配置；选择器样式（详细/紧凑）入设置持久化。现 Apple 只有详细版 `ModelSwitchSheet`，标题 `HomeTitleConfigChip` 点击直开详细 Sheet。
  - **大致工作量**：0.5～1 天
  - **验收标准**：
    - [ ] 紧凑模式点击标题弹出快速切换弹层，选中即关
    - [ ] 样式偏好持久化，冷重启保留

- [ ] **PR-22** `feat/apple-storage-complete` — **存储页补全**
  - **内容**：现仅日志目录真实计量；工具输出、图片缓存、下载、其他缓存四行写死 `-1`，无清理动作，`dataDir` 未被使用。补真实大小统计与逐项清理（清理前确认弹窗）。
  - **大致工作量**：0.5～1 天
  - **验收标准**：
    - [ ] 五类目录大小均真实计量
    - [ ] 可逐项清理，清理后数字刷新

- [ ] **PR-23** `fix/apple-ui-glitch-list` — **UI glitch 清单清理**
  - **内容**：聊天页、设置页、模型配置页、对话列表的小毛病逐项登记（复现步骤、截图、所在页面），修一条勾一条。用户判断每项都不难修，难点在无清单导致反复发现。
  - **大致工作量**：1～2 天（滚动）
  - **验收标准**：
    - [ ] 清单建立且每条有复现与归属页面
    - [ ] 清单项逐条关闭，不留「顺手再看看」式条目

> [!IMPORTANT]
> **🎯 里程碑 M1（Apple V1 完整闭环）**
> 完成 `PR-01` ~ `PR-10` 及 Phase 4 补遗 `PR-19` ~ `PR-23` 后，iOS 与 macOS 均已具备“装机可用、流畅聊天、全量持久化、完整日志落盘导出”的核心体验，且 Android 主线零退化。此时可选择先验收合入 `main` 发版，或继续留在 `feat/kmp` 上按需推进 Phase 5 / Phase 6。**2026-12-26 状态：M1 未达成**——PR-10 尚有置顶、冷重启恢复、异常路径复验、macOS 编译复验四项未勾，PR-19 ~ PR-23 尚未完工，PR-10 代码尚未按约定拆分支合入 `feat/kmp`。

---

### Phase 5：跨端工具与 macOS 原生能力渐进补全

> 本阶段各 PR 彼此松耦合，按兴趣与 ROI 逐个推进，难做或不适用的端直接不做。

- [ ] **PR-11** `feat/kmp-builtin-tools` — **通用 Built-in Tools 与 Skill 体系同构**
  - **内容**：同构沙箱文件读写、Web Search / Web Read、记忆、规则与快捷提示词，以及 `SkillFrontmatterParser` / `SkillFileRepository`。入口条件（2026-12-26 修正）：工具卡片 UI 已在聊天页落地（tool block → `ActionCardViews`，含 Demo 流式样例），真实缺口是 Apple 运行时注册内置工具——现 `AppleRuntimeSettingsGateway` 的 `listBuiltinToolSettings()` 返回空列表并报「Builtin tools are not registered yet on Apple」；先注册工具让真实对话产生 tool block，再补审批弹窗。
  - **大致工作量**：3～5 天
  - **验收标准**：
    - [ ] iOS 与 macOS 可正常调用通用 Built-in Tools 并展示执行状态与结果
    - [ ] 本地导入 Skill 后可被正确解析并注入会话

- [ ] **PR-12** `feat/kmp-mcp-client` — **MCP Client 同构与工具发现**
  - **内容**：同构 Streamable HTTP / SSE MCP 客户端（macOS 可选追加本地 stdio MCP）。
  - **大致工作量**：2～3 天
  - **验收标准**：
    - [ ] iOS 与 macOS 可添加远端 MCP 服务、拉取工具列表并在对话中成功调用

- [ ] **PR-13** `feat/kmp-codemode-apple` — **`libs:codemode` 适配 Apple（`JavaScriptCore`）**
  - **内容**：抽象 `libs:codemode` 的 JS 执行引擎：Android 维持 `quickjs-kt`，Apple 侧接入系统内置 `JavaScriptCore.framework`。
  - **大致工作量**：2～3 天
  - **验收标准**：
    - [ ] `CodeModeSandboxTest` / `CodeModeSafetyTest` / `DiscoveryEngineTest` 在 Apple target 全部通过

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

## 四、当前起点（2026-12-26 修正，取代原「起点建议」）

PR-01 ~ PR-09 已完成，PR-10 主体已落地在 `feat/apple-app-shell` 上。当前起点是 Phase 4 补遗（PR-19 ~ PR-23）与 Phase 5 入口裁决，全程在本机 macOS + Xcode 环境下开发与验证，编译及单测本地同步执行，不用后台任务。

动工前三个待确认决策（未定前不要替它们预设答案）：
1. **置灰设置行去留**：未做前隐藏行（页面不假装完整）还是保留置灰占位对齐安卓全量菜单。
2. **PR-10 收尾方式**：拆独立分支 `feat/apple-chat-ui` 提 PR 合入 `feat/kmp`（符合本文约定），还是继续叠在 `feat/apple-app-shell` 一次合入。
3. **下一步顺序**：先补聊天页缺口（PR-19/20/21 + PR-23 清理），还是先做 Phase 5 PR-11 注册工具，或先裁决设置页去留。

## 五、设置页 19 项裁决表

> 实测依据：`SettingsSpec.swift` 中仅模型配置、存储两行 `isEnabled: true` 并有目标页；其余 17 行在 `SettingsView` 中渲染为禁用态（透明度 0.45、无点击）。每项裁决为「做（挂哪个 PR）／延后／Apple 不做（隐藏行）」，下表未标建议的均为**待确认**。

| 分组 | 项 | 当前状态 | 归属 / 裁决 |
| :--- | :--- | :--- | :--- |
| 模型 | 模型配置 | 已落地 | PR-09/10 完成 |
| 模型 | 记忆 | 置灰 | 待裁决（候选挂 PR-11「记忆」同构） |
| 模型 | 上下文注入 | 置灰 | 待裁决 |
| 模型 | 运行控制 | 置灰 | 待裁决 |
| 通用 | 外观 | 置灰 | 待裁决；Apple 现无独立「语言」行，语言归外观还是通用设置待定 |
| 通用 | 备份 | 置灰 | 待裁决 |
| 通用 | 通用设置 | 置灰 | 待裁决 |
| 能力 | 工具 | 置灰 | 待裁决（候选挂 PR-11，运行时工具注册） |
| 能力 | 技能 | 置灰 | 待裁决（候选挂 PR-11，Skill 同构） |
| 能力 | MCP | 置灰 | 待裁决（候选挂 PR-12，MCP Client 同构） |
| 能力 | Hooks | 置灰 | 待裁决 |
| 扩展 | 快捷提示词 | 置灰 | 待裁决；注意与已落地的「自定义提示词（系统提示词编辑，`PromptEditorView`）」不是一回事 |
| 扩展 | 动作 | 置灰 | 待裁决 |
| 扩展 | MCP 服务 | 置灰 | 待裁决；先确认其在 Apple 端的定位（客户端调用之外的服务端能力） |
| 规则 | 接管规则 | 置灰 | 待裁决；先确认与 Apple 能力的关系，PRD 此前未定义 |
| 规则 | 执行规则 | 置灰 | 待裁决 |
| 规则 | 数据脱敏 | 置灰 | 待裁决；内核 `masking` 已在 PR-07 同构范围内，缺的是设置入口 |
| 应用 | 存储 | 可进、半成品 | PR-22 补全 |
| 应用 | 关于 | 置灰 | 待裁决 |
