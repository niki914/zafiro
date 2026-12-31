import CoreGraphics
import Foundation
import Observation
@preconcurrency import ZafiroCore

@MainActor
@Observable
final class ChatStore {
    struct State: Equatable {
        var input: String = ""
        var turns: [ChatTurn] = []
        var isGenerating: Bool = false
        var isLoadingConversation: Bool = false
        var currentConversationId: String? = nil
        var currentConversationTitle: String? = nil
        var turnBranches: [Int: ChatTurnBranch] = [:]
        var userToggledKeys: [String: Bool] = [:]
        var expandedActionTurnId: Int? = nil
        var expandedActionSource: ChatActionSource? = nil
        var activeThinkingKey: String? = nil
        var lastPromotedSteeringTurnId: Int? = nil
        var alwaysShowMessageActions: Bool = true
        var alwaysShowDetailedToolOutput: Bool = false
        var savedConfigs: [ChatConfigOption] = []
        var globalActiveConfigId: String = ""
        var boundConfigId: String? = nil
        var isModelSwitchSheetPresented: Bool = false
        var contextProgress: Double? = nil
        var pendingSteering: ChatPendingSteering? = nil
        var draftImages: [ChatDraftImage] = []
        var draftFiles: [ChatFileAttachment] = []
        var previewImage: ChatImageAttachment? = nil
        var previewTarget: ChatTextPreviewTarget? = nil
        var pendingApproval: ToolExecutionApprovalPrompt? = nil
        var alertTitleKey: String? = nil
        var alertMessageKey: String? = nil

        var hasPendingDraftImages: Bool {
            draftImages.contains(where: \.isPending)
        }

        var hasSendableAttachments: Bool {
            draftImages.contains(where: { !$0.isPending }) || !draftFiles.isEmpty
        }

        var hasSendableContent: Bool {
            !input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || hasSendableAttachments
        }

        var displayConfig: ChatConfigOption? {
            if let bound = boundConfigId?.trimmingCharacters(in: .whitespacesAndNewlines),
               !bound.isEmpty,
               let match = savedConfigs.first(where: { $0.id == bound }) {
                return match
            }
            return savedConfigs.first(where: { $0.id == globalActiveConfigId }) ?? savedConfigs.first
        }

        var activeConfigId: String? {
            displayConfig?.id
        }

        var sendButtonMode: ChatComposerSendMode {
            if !isGenerating {
                return .send
            }
            if !hasSendableContent && !hasPendingDraftImages {
                return .stop
            }
            return .steer
        }
    }

    enum Intent {
        case onAppear
        case refreshConfigs
        case refreshDisplayPreferences
        case inputChanged(String)
        case attachImageData(Data, fileExtension: String)
        case removeDraftImage(String)
        case clearDraftAttachments
        case warmup
        case send
        case stopGenerating
        case undoSteering
        case dismissSteering
        case newConversation
        case loadConversation(String)
        case deleteConversation(String)
        case toggleActionKey(key: String, isExpanded: Bool)
        case toggleActionRow(turnId: Int, source: ChatActionSource)
        case regenerateAt(turnId: Int)
        case forkAt(turnId: Int)
        case rewindAt(turnId: Int)
        case switchTurnBranch(turnId: Int, delta: Int)
        case openModelSwitchSheet
        case dismissModelSwitchSheet
        case selectConfig(String)
        case selectModel(configId: String, modelId: String)
        case updateThinkingLevel(configId: String, wireValue: String)
        case copyText(String)
        case openPreview(titleKey: String, content: String)
        case dismissPreview
        case openImagePreview(ChatImageAttachment)
        case dismissImagePreview
        case dismissAlert
        case consumeViewportAnchor(Int)
    }

    var input: String = ""
    var turns: [ChatTurn] = []
    var turnSlots: [ChatTurnSlot] = []
    var isGenerating: Bool = false
    var isLoadingConversation: Bool = false
    var currentConversationId: String? = nil
    var currentConversationTitle: String? = nil
    var turnBranches: [Int: ChatTurnBranch] = [:]
    var userToggledKeys: [String: Bool] = [:]
    var expandedActionTurnId: Int? = nil
    var expandedActionSource: ChatActionSource? = nil
    var activeThinkingKey: String? = nil
    var lastPromotedSteeringTurnId: Int? = nil
    var alwaysShowMessageActions: Bool = true
    var alwaysShowDetailedToolOutput: Bool = false
    var savedConfigs: [ChatConfigOption] = []
    var globalActiveConfigId: String = ""
    var boundConfigId: String? = nil
    var isModelSwitchSheetPresented: Bool = false
    var contextProgress: Double? = nil
    var pendingSteering: ChatPendingSteering? = nil
    var draftImages: [ChatDraftImage] = []
    var draftFiles: [ChatFileAttachment] = []
    var previewImage: ChatImageAttachment? = nil
    var previewTarget: ChatTextPreviewTarget? = nil
    var pendingApproval: ToolExecutionApprovalPrompt? = nil
    var alertTitleKey: String? = nil
    var alertMessageKey: String? = nil
    var pendingViewportAnchor: ChatViewportAnchor? = nil
    var scrollToBottomToken: Int = 0

    var hasPendingDraftImages: Bool {
        draftImages.contains(where: \.isPending)
    }

    var hasSendableAttachments: Bool {
        draftImages.contains(where: { !$0.isPending }) || !draftFiles.isEmpty
    }

    var hasSendableContent: Bool {
        !input.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || hasSendableAttachments
    }

    var displayConfig: ChatConfigOption? {
        if let bound = boundConfigId?.trimmingCharacters(in: .whitespacesAndNewlines),
           !bound.isEmpty,
           let match = savedConfigs.first(where: { $0.id == bound }) {
            return match
        }
        return savedConfigs.first(where: { $0.id == globalActiveConfigId }) ?? savedConfigs.first
    }

    var activeConfigId: String? {
        displayConfig?.id
    }

    var sendButtonMode: ChatComposerSendMode {
        if !isGenerating {
            return .send
        }
        if !hasSendableContent && !hasPendingDraftImages {
            return .stop
        }
        return .steer
    }

    var state: State {
        State(
            input: input,
            turns: turns,
            isGenerating: isGenerating,
            isLoadingConversation: isLoadingConversation,
            currentConversationId: currentConversationId,
            currentConversationTitle: currentConversationTitle,
            turnBranches: turnBranches,
            userToggledKeys: userToggledKeys,
            expandedActionTurnId: expandedActionTurnId,
            expandedActionSource: expandedActionSource,
            activeThinkingKey: activeThinkingKey,
            lastPromotedSteeringTurnId: lastPromotedSteeringTurnId,
            alwaysShowMessageActions: alwaysShowMessageActions,
            alwaysShowDetailedToolOutput: alwaysShowDetailedToolOutput,
            savedConfigs: savedConfigs,
            globalActiveConfigId: globalActiveConfigId,
            boundConfigId: boundConfigId,
            isModelSwitchSheetPresented: isModelSwitchSheetPresented,
            contextProgress: contextProgress,
            pendingSteering: pendingSteering,
            draftImages: draftImages,
            draftFiles: draftFiles,
            previewImage: previewImage,
            previewTarget: previewTarget,
            pendingApproval: pendingApproval,
            alertTitleKey: alertTitleKey,
            alertMessageKey: alertMessageKey
        )
    }

    @ObservationIgnored let runtime: ZafiroAppleRuntime
    @ObservationIgnored let onConfigsMutated: () -> Void
    @ObservationIgnored var hasStartedObserving = false
    @ObservationIgnored var startupRestoreAttempted = false
    @ObservationIgnored var isShutDown = false
    @ObservationIgnored var mainFlowTask: Task<Void, Never>?
    @ObservationIgnored var agentObserveTasks: [Task<Void, Never>] = []
    @ObservationIgnored var draftSaveTask: Task<Void, Never>?
    @ObservationIgnored var currentBoundAgent: (any Agent)?
    @ObservationIgnored var currentBoundAgentId: ObjectIdentifier?
    @ObservationIgnored var attachedApprover: ForegroundToolApprover?
    @ObservationIgnored var attachedApproverAgent: (any Agent)?
    @ObservationIgnored var pendingApprovalResolver: ((ApprovalDecision) -> Void)?
    @ObservationIgnored var conversationBeingLoaded: String?
    @ObservationIgnored var hadLiveSteering: Bool = false
    @ObservationIgnored var anchorTokenCounter: Int = 0
    struct StagedTempFile {
        let url: URL
        let agentId: ObjectIdentifier
    }

    static let maxAttachmentBytes = 12 * 1024 * 1024

    enum StagingResult: Sendable {
        case staged(URL)
        case tooLarge
        case invalidImage
        case writeFailed
    }

    @ObservationIgnored var stagedTempFiles: [String: StagedTempFile] = [:]
    @ObservationIgnored var observedPendingURIs: [ObjectIdentifier: Set<String>] = [:]
    #if DEBUG
    @ObservationIgnored var isDemoMode: Bool = false
    @ObservationIgnored var demoStreamTask: Task<Void, Never>?
    @ObservationIgnored var demoBranchVariant: Int = 1
    #endif

    var activeAgent: any Agent {
        currentBoundAgent ?? runtime.agentManager.main
    }

    var tempAttachmentsDir: URL {
        URL(fileURLWithPath: runtime.paths.cachesDir, isDirectory: true)
            .appendingPathComponent("tmp-attachments", isDirectory: true)
    }

    init(
        runtime: ZafiroAppleRuntime,
        onConfigsMutated: @escaping () -> Void
    ) {
        self.runtime = runtime
        self.onConfigsMutated = onConfigsMutated
    }

    func shutdown() {
        isShutDown = true
        #if DEBUG
        demoStreamTask?.cancel()
        demoStreamTask = nil
        isDemoMode = false
        #endif
        mainFlowTask?.cancel()
        mainFlowTask = nil
        cancelAgentObservations()
        detachApprover()
        draftSaveTask?.cancel()
        draftSaveTask = nil
        cleanupAllStagedTempFiles()
        currentBoundAgent = nil
        currentBoundAgentId = nil
    }

    func send(_ intent: Intent) {
        switch intent {
        case .onAppear:
            startIfNeeded()
        case .refreshConfigs:
            Task { [weak self] in
                await self?.refreshSavedConfigs()
            }
        case .refreshDisplayPreferences:
            Task { [weak self] in
                await self?.refreshDisplayPreferences()
            }
        case .inputChanged(let value):
            onInputChanged(value)
        case .attachImageData(let data, let fileExtension):
            Task { [weak self] in
                await self?.attachImageData(data, fileExtension: fileExtension)
            }
        case .removeDraftImage(let key):
            removeDraftImage(key)
        case .clearDraftAttachments:
            clearDraftAttachments()
        case .warmup:
            activeAgent.warmup()
        case .send:
            Task { [weak self] in
                await self?.sendCurrentInput()
            }
        case .stopGenerating:
            Task { [weak self] in
                await self?.stopGenerating()
            }
        case .undoSteering:
            undoSteering()
        case .dismissSteering:
            dismissSteering()
        case .newConversation:
            Task { [weak self] in
                await self?.startNewConversation()
            }
        case .loadConversation(let id):
            Task { [weak self] in
                await self?.loadConversation(id: id, preferLatestBranch: true, preserveAnchor: false)
            }
        case .deleteConversation(let id):
            Task { [weak self] in
                await self?.deleteConversation(id)
            }
        case .toggleActionKey(let key, let isExpanded):
            userToggledKeys[key] = isExpanded
            syncTurnSlots(reset: false)
        case .toggleActionRow(let turnId, let source):
            if expandedActionTurnId == turnId && expandedActionSource == source {
                expandedActionTurnId = nil
                expandedActionSource = nil
            } else {
                expandedActionTurnId = turnId
                expandedActionSource = source
            }
            syncTurnSlots(reset: false)
        case .regenerateAt(let turnId):
            Task { [weak self] in
                await self?.regenerateAt(turnId: turnId)
            }
        case .forkAt(let turnId):
            Task { [weak self] in
                await self?.forkAt(turnId: turnId)
            }
        case .rewindAt(let turnId):
            Task { [weak self] in
                await self?.rewindAt(turnId: turnId)
            }
        case .switchTurnBranch(let turnId, let delta):
            Task { [weak self] in
                await self?.switchTurnBranch(turnId: turnId, delta: delta)
            }
        case .openModelSwitchSheet:
            Task { [weak self] in
                await self?.refreshSavedConfigs()
                self?.isModelSwitchSheetPresented = true
            }
        case .dismissModelSwitchSheet:
            isModelSwitchSheetPresented = false
        case .selectConfig(let configId):
            Task { [weak self] in
                await self?.selectConfig(configId)
            }
        case .selectModel(let configId, let modelId):
            Task { [weak self] in
                await self?.selectModel(configId: configId, modelId: modelId)
            }
        case .updateThinkingLevel(let configId, let wireValue):
            Task { [weak self] in
                await self?.updateThinkingLevel(configId: configId, wireValue: wireValue)
            }
        case .copyText(let text):
            guard !text.isEmpty else { return }
            copyToPasteboard(text)
        case .openPreview(let titleKey, let content):
            guard !content.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
            previewTarget = ChatTextPreviewTarget(titleKey: titleKey, content: content)
        case .dismissPreview:
            previewTarget = nil
        case .openImagePreview(let image):
            previewImage = image
        case .dismissImagePreview:
            previewImage = nil
        case .dismissAlert:
            alertTitleKey = nil
            alertMessageKey = nil
        case .consumeViewportAnchor(let token):
            if pendingViewportAnchor?.token == token {
                pendingViewportAnchor = nil
            }
        }
    }
}
