import SwiftUI

enum RootRoute: Hashable {
    case settings
    case modelConfigs
    case providerPicker
    case modelConfigDetail(ModelConfigDetailMode)
    case appearance
    case markdownScale
    case generalSettings
    case about
    case memory
    case runtimeControl
    case tools
    case devTools
    case skills
    case skillDetail(skillId: String, skillTitle: String)
    case mcp
    case mcpServerDetail(McpServerDetailMode)
    case executionRules
    case executionRuleDetail(ExecutionRuleDetailMode)
    case maskingRules
    case maskingRuleDetail(MaskingRuleDetailMode)
    case contextInjection
    case envContextVariableDetail(EnvContextVariableDetailMode)
    case storage
    case globalPromptEditor
    case logs
    case logDetail(fileName: String)
}

struct RootShellView: View {
    let container: AppContainer

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var containerWidth: CGFloat = 0
    @State private var drawerProgress: CGFloat = 0
    @State private var isConversationsMounted: Bool = false
    @State private var isDraggingDrawer: Bool = false

    private var drawerAnimation: Animation {
        reduceMotion ? .easeInOut(duration: 0.2) : .smooth(duration: 0.32)
    }

    var body: some View {
        let homeStore = container.homeStore
        let isConversationsPresented = homeStore.state.isConversationsDrawerPresented
        let width = max(containerWidth, 1)
        let clampedProgress = max(0, min(1, drawerProgress))

        ZStack {
            NavigationStack(
                path: Binding(
                    get: { homeStore.state.navigationPath },
                    set: { homeStore.send(.setNavigationPath($0)) }
                )
            ) {
                HomeView(
                    homeStore: homeStore,
                    chatStore: container.chatStore,
                    modelChooserStyle: container.appPreferencesStore.modelChooserStyle
                )
                    .navigationDestination(for: RootRoute.self) { route in
                        switch route {
                        case .settings:
                            SettingsView(store: container.settingsStore)
                        case .storage:
                            StorageSettingsView(
                                toolOutputDir: container.toolOutputDir,
                                imageCacheDir: container.imageCacheDir,
                                cachesDir: container.cachesDir,
                                logsDir: container.logsDir
                            )
                        case .appearance:
                            AppearanceSettingsView(store: container.appPreferencesStore)
                        case .markdownScale:
                            MarkdownScaleSettingsView(store: container.appPreferencesStore)
                        case .generalSettings:
                            GeneralSettingsView(store: container.appPreferencesStore)
                        case .about:
                            AboutSettingsView()
                        case .memory:
                            MemorySettingsView(store: container.memorySettingsStore)
                        case .runtimeControl:
                            RuntimeControlSettingsView(store: container.runtimeControlSettingsStore)
                        case .tools:
                            ToolsSettingsView(store: container.toolsSettingsStore)
                        case .devTools:
                            DevToolsSettingsView(store: container.toolsSettingsStore)
                        case .skills:
                            SkillsSettingsView(
                                store: container.skillsSettingsStore,
                                onOpenSkill: { skillId, skillTitle in
                                    homeStore.send(.navigate(.skillDetail(skillId: skillId, skillTitle: skillTitle)))
                                }
                            )
                        case .skillDetail(let skillId, let skillTitle):
                            SkillDetailView(
                                skillId: skillId,
                                skillTitle: skillTitle,
                                store: container.skillsSettingsStore,
                                onComplete: { homeStore.send(.popLast) }
                            )
                            .id(skillId)
                        case .mcp:
                            McpSettingsView(
                                store: container.mcpSettingsStore,
                                onCreateServer: {
                                    homeStore.send(.navigate(.mcpServerDetail(.create)))
                                },
                                onEditServer: { serverName in
                                    homeStore.send(.navigate(.mcpServerDetail(.edit(serverName: serverName))))
                                }
                            )
                        case .mcpServerDetail(let mode):
                            McpServerDetailView(
                                mode: mode,
                                store: container.mcpSettingsStore,
                                onComplete: { homeStore.send(.popLast) }
                            )
                            .id(mode)
                        case .executionRules:
                            ExecutionRulesSettingsView(
                                store: container.executionRulesSettingsStore,
                                onCreateRule: {
                                    homeStore.send(.navigate(.executionRuleDetail(.create)))
                                },
                                onEditRule: { ruleId in
                                    homeStore.send(.navigate(.executionRuleDetail(.edit(ruleId: ruleId))))
                                }
                            )
                        case .executionRuleDetail(let mode):
                            ExecutionRuleDetailView(
                                mode: mode,
                                store: container.executionRulesSettingsStore,
                                onComplete: { homeStore.send(.popLast) }
                            )
                            .id(mode)
                        case .maskingRules:
                            MaskingRulesSettingsView(
                                store: container.maskingRulesSettingsStore,
                                onCreateRule: {
                                    homeStore.send(.navigate(.maskingRuleDetail(.create)))
                                },
                                onEditRule: { ruleId in
                                    homeStore.send(.navigate(.maskingRuleDetail(.edit(ruleId: ruleId))))
                                }
                            )
                        case .maskingRuleDetail(let mode):
                            MaskingRuleDetailView(
                                mode: mode,
                                store: container.maskingRulesSettingsStore,
                                onComplete: { homeStore.send(.popLast) }
                            )
                            .id(mode)
                        case .contextInjection:
                            EnvContextSettingsView(
                                store: container.envContextSettingsStore,
                                onCreateVariable: {
                                    homeStore.send(.navigate(.envContextVariableDetail(.create)))
                                },
                                onEditVariable: { key in
                                    homeStore.send(.navigate(.envContextVariableDetail(.edit(key: key))))
                                }
                            )
                        case .envContextVariableDetail(let mode):
                            EnvContextVariableDetailView(
                                mode: mode,
                                store: container.envContextSettingsStore,
                                onComplete: { homeStore.send(.popLast) }
                            )
                            .id(mode)
                        case .modelConfigs:
                            ModelConfigsView(
                                store: container.modelSettingsStore,
                                onAddConfig: { homeStore.send(.navigate(.providerPicker)) },
                                onEditConfig: { configId in
                                    homeStore.send(.navigate(.modelConfigDetail(.edit(configId: configId))))
                                }
                            )
                        case .globalPromptEditor:
                            PromptEditorView.global(
                                store: container.modelSettingsStore,
                                onDone: { homeStore.send(.popLast) }
                            )
                        case .providerPicker:
                            ProviderPickerView()
                        case .modelConfigDetail(let mode):
                            ModelConfigDetailView(
                                mode: mode,
                                container: container,
                                onComplete: { action in
                                    switch action {
                                    case .saved(let createdNew):
                                        if createdNew {
                                            homeStore.send(.popToModelConfigs)
                                        } else {
                                            homeStore.send(.popLast)
                                        }
                                    case .deleted, .discarded:
                                        homeStore.send(.popLast)
                                    }
                                }
                            )
                            .id(mode)
                        case .logs:
                            LogsView(store: container.logsStore)
                        case .logDetail(let fileName):
                            LogDetailView(
                                fileName: fileName,
                                store: container.logsStore
                            )
                        }
                    }
            }
            .offset(x: reduceMotion ? 0 : width * 0.28 * clampedProgress)
            .overlay {
                if clampedProgress > 0 {
                    Color.black
                        .opacity(0.18 * clampedProgress)
                        .ignoresSafeArea()
                        .allowsHitTesting(isConversationsPresented)
                }
            }
            .allowsHitTesting(!isConversationsPresented)
            .accessibilityHidden(isConversationsPresented)

            if isConversationsMounted {
                ConversationsView(
                    store: container.conversationsStore,
                    activeConversationId: container.chatStore.currentConversationId,
                    onSelectConversation: { id in
                        homeStore.send(.dismissConversationsDrawer)
                        container.chatStore.send(.loadConversation(id))
                    },
                    onBackToChat: {
                        homeStore.send(.dismissConversationsDrawer)
                    }
                )
                .background(conversationsSurfaceBackground)
                .overlay(alignment: .trailing) {
                    if isConversationsPresented {
                        Color.clear
                            .frame(width: 18)
                            .padding(.top, 56)
                            .contentShape(Rectangle())
                            .gesture(trailingEdgeDismissGesture(width: width, homeStore: homeStore))
                    }
                }
                .offset(x: reduceMotion ? 0 : -width * (1 - clampedProgress))
                .opacity(reduceMotion ? clampedProgress : 1)
                .shadow(color: .black.opacity(0.18 * clampedProgress), radius: 12, x: 4, y: 0)
                .allowsHitTesting(isConversationsPresented)
                .zIndex(1)
            }
        }
        .coordinateSpace(name: "RootShell")
        .onGeometryChange(for: CGFloat.self) { proxy in
            proxy.size.width
        } action: { newWidth in
            containerWidth = newWidth
        }
        .onAppear {
            if isConversationsPresented {
                isConversationsMounted = true
                drawerProgress = 1
            }
        }
        .onChange(of: isConversationsPresented) { _, presented in
            if presented {
                isDraggingDrawer = false
                if !isConversationsMounted {
                    drawerProgress = 0
                    isConversationsMounted = true
                    Task { @MainActor in
                        withAnimation(drawerAnimation) {
                            drawerProgress = 1
                        }
                    }
                } else {
                    withAnimation(drawerAnimation) {
                        drawerProgress = 1
                    }
                }
            } else {
                isDraggingDrawer = false
                withAnimation(drawerAnimation) {
                    drawerProgress = 0
                } completion: {
                    if !homeStore.state.isConversationsDrawerPresented {
                        isConversationsMounted = false
                    }
                }
            }
        }
    }

    private var conversationsSurfaceBackground: Color {
        #if os(iOS)
        Color(uiColor: .systemGroupedBackground)
        #else
        Color(nsColor: .windowBackgroundColor)
        #endif
    }

    private func trailingEdgeDismissGesture(
        width: CGFloat,
        homeStore: HomeStore
    ) -> some Gesture {
        DragGesture(minimumDistance: 10, coordinateSpace: .named("RootShell"))
            .onChanged { value in
                if !isDraggingDrawer {
                    let isHorizontalLeftward = value.translation.width < -6
                        && abs(value.translation.width) > abs(value.translation.height) * 1.2
                    guard isHorizontalLeftward else { return }
                    isDraggingDrawer = true
                }
                let dragOffset = max(-width, min(0, value.translation.width))
                drawerProgress = max(0, min(1, 1 + dragOffset / width))
            }
            .onEnded { value in
                guard isDraggingDrawer else { return }
                let shouldDismiss = value.translation.width < -(width * 0.30)
                    || value.predictedEndTranslation.width < -(width * 0.45)
                isDraggingDrawer = false
                if shouldDismiss {
                    homeStore.send(.dismissConversationsDrawer)
                } else {
                    withAnimation(drawerAnimation) {
                        drawerProgress = 1
                    }
                }
            }
    }
}
