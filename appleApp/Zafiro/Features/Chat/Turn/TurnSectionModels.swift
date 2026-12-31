import Foundation

enum ChatActionIcon: Equatable, Hashable, Sendable {
    case system(String)
    case asset(String)
}

enum ChatActionContainerTone: Equatable, Hashable, Sendable {
    case standard
    case tertiary
}

enum ChatActionBody: Equatable, Hashable, Sendable {
    case thinking(text: String, isComplete: Bool, autoScrollToEnd: Bool)
    case command(command: String, copyText: String, output: String, isError: Bool, isRunning: Bool)
    case skillContent(text: String)
    case imagePreview(paths: [String])
    case simple(isFailed: Bool, isRunning: Bool, reason: String?)
    case detailed(text: String, isError: Bool, showCopyButton: Bool)
    case errorDetail(bodyKey: String?, rawDetail: String?, isMonospace: Bool, showCopyButton: Bool)
    case retrying(attempt: Int, maxAttempts: Int, reason: String)
}

struct ChatActionModel: Identifiable, Equatable, Hashable, Sendable {
    let key: String
    let icon: ChatActionIcon
    let title: String?
    let titleKey: String?
    let subtitlePreview: String?
    let isRunning: Bool
    let isFailed: Bool
    let isExpanded: Bool
    let isUserToggled: Bool
    let isThinking: Bool
    let nonCollapsible: Bool
    let containerTone: ChatActionContainerTone
    let body: ChatActionBody

    var id: String { key }

    func withExpanded(_ expanded: Bool) -> ChatActionModel {
        ChatActionModel(
            key: key,
            icon: icon,
            title: title,
            titleKey: titleKey,
            subtitlePreview: subtitlePreview,
            isRunning: isRunning,
            isFailed: isFailed,
            isExpanded: expanded,
            isUserToggled: isUserToggled,
            isThinking: isThinking,
            nonCollapsible: nonCollapsible,
            containerTone: containerTone,
            body: body
        )
    }
}

enum ChatTurnSection: Identifiable, Equatable, Hashable, Sendable {
    case text(key: String, text: String)
    case step(key: String, action: ChatActionModel)
    case wrappedSteps(key: String, steps: [ChatActionModel], isExpanded: Bool)
    case error(key: String, action: ChatActionModel)
    case retrying(key: String, action: ChatActionModel)

    var id: String {
        switch self {
        case .text(let key, _),
             .step(let key, _),
             .wrappedSteps(let key, _, _),
             .error(let key, _),
             .retrying(let key, _):
            return key
        }
    }
}

struct ChatTurnUiModel: Equatable, Hashable, Sendable {
    let id: Int
    let userText: String
    let imageCount: Int
    let fileCount: Int
    let sections: [ChatTurnSection]
    let isCompactedDivider: Bool
    let isCompacting: Bool

    var hasUserContent: Bool {
        !userText.isEmpty || imageCount > 0 || fileCount > 0
    }
}

enum TurnSectionMapper {
    private static let autoExpandToolNames: Set<String> = [
        "shell",
        "ssh",
        "execute_python",
        "execute_js",
        "codemode",
        "load_skill",
    ]

    private static let commandToolNames: Set<String> = [
        "shell",
        "ssh",
        "execute_python",
        "execute_js",
        "codemode",
    ]

    static func map(
        turn: ChatTurn,
        alwaysShowDetailed: Bool = false,
        userToggledKeys: [String: Bool] = [:],
        activeThinkingKey: String? = nil,
        isGenerating: Bool = false
    ) -> ChatTurnUiModel {
        var sections: [ChatTurnSection] = []
        var currentSteps: [ChatActionModel] = []
        var wrappedIndex = 0
        let blocks = turn.blocks

        func hasSuccessor(after index: Int) -> Bool {
            guard index + 1 < blocks.count else { return false }
            for idx in (index + 1)..<blocks.count {
                switch blocks[idx] {
                case .tool, .thinking, .error, .retrying:
                    return true
                case .text(_, let text):
                    if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        return true
                    }
                }
            }
            return false
        }

        func flushSteps(hasSuccessorText: Bool) {
            guard !currentSteps.isEmpty else { return }
            let isSealed = hasSuccessorText || !isGenerating

            if !isSealed {
                for step in currentSteps {
                    sections.append(.step(key: step.key, action: step))
                }
            } else if currentSteps.count == 1, let singleStep = currentSteps.first {
                sections.append(.step(key: singleStep.key, action: singleStep))
            } else {
                let wrapKey = "\(turn.id)_wrapped_\(wrappedIndex)"
                let isWrapExpanded = userToggledKeys[wrapKey] ?? false
                let wrappedSubSteps = currentSteps.map { action in
                    let isSubExpanded = userToggledKeys[action.key] ?? false
                    return action.withExpanded(isSubExpanded)
                }
                sections.append(
                    .wrappedSteps(
                        key: wrapKey,
                        steps: wrappedSubSteps,
                        isExpanded: isWrapExpanded
                    )
                )
                wrappedIndex += 1
            }
            currentSteps.removeAll(keepingCapacity: true)
        }

        for (blockIndex, block) in blocks.enumerated() {
            switch block {
            case .tool(let id, let name, let label, let state, let argumentsJson, let resultText, let failedReason, let images):
                let stableId = id.isEmpty ? "\(blockIndex)" : id
                let actionKey = "\(turn.id)_tool_\(stableId)"
                let isRunning = state == .running
                let isFailed = state == .failed
                let isUserToggled = userToggledKeys[actionKey] != nil
                let isAutoExpandable = autoExpandToolNames.contains(name)
                let defaultExpanded = isAutoExpandable && !hasSuccessor(after: blockIndex)
                let isExpanded = userToggledKeys[actionKey] ?? defaultExpanded
                let body = mapToolBody(
                    name: name,
                    state: state,
                    argumentsJson: argumentsJson,
                    resultText: resultText,
                    failedReason: failedReason,
                    images: images,
                    alwaysShowDetailed: alwaysShowDetailed
                )
                let subtitle = TurnToolPresentation.subtitle(forTool: name, argumentsJson: argumentsJson)
                let displayTitleKey = TurnToolPresentation.displayNameKey(forTool: name)
                let fallbackTitle = label.isEmpty ? name : label

                currentSteps.append(
                    ChatActionModel(
                        key: actionKey,
                        icon: TurnToolPresentation.icon(forTool: name),
                        title: displayTitleKey == nil ? fallbackTitle : nil,
                        titleKey: displayTitleKey,
                        subtitlePreview: subtitle,
                        isRunning: isRunning,
                        isFailed: isFailed,
                        isExpanded: isExpanded,
                        isUserToggled: isUserToggled,
                        isThinking: false,
                        nonCollapsible: false,
                        containerTone: .standard,
                        body: body
                    )
                )

            case .thinking(_, let text, let isComplete):
                let vmKey = "\(turn.id)_\(blockIndex)"
                let actionKey = "\(turn.id)_thinking_\(blockIndex)"
                let isRunning = !isComplete
                let isUserToggled = userToggledKeys[actionKey] != nil
                let defaultExpanded = !hasSuccessor(after: blockIndex)
                let isExpanded = userToggledKeys[actionKey] ?? defaultExpanded

                currentSteps.append(
                    ChatActionModel(
                        key: actionKey,
                        icon: .asset("ThinkingIcon"),
                        title: nil,
                        titleKey: "chat.thinking.title",
                        subtitlePreview: ChatConversationMapper.thinkingPreview(of: text),
                        isRunning: isRunning,
                        isFailed: false,
                        isExpanded: isExpanded,
                        isUserToggled: isUserToggled,
                        isThinking: true,
                        nonCollapsible: false,
                        containerTone: .standard,
                        body: .thinking(
                            text: text,
                            isComplete: isComplete,
                            autoScrollToEnd: isExpanded && vmKey == activeThinkingKey
                        )
                    )
                )

            case .text(_, let text):
                if !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    flushSteps(hasSuccessorText: true)
                    sections.append(
                        .text(
                            key: "\(turn.id)_txt_\(blockIndex)",
                            text: text
                        )
                    )
                }

            case .error(_, let display):
                flushSteps(hasSuccessorText: false)
                let actionKey = "\(turn.id)_error_\(blockIndex)"
                let formattedDetail = ChatConversationMapper.prettyPrintIfJson(display.rawDetail)
                let hasCopyableDetail = !(formattedDetail?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
                sections.append(
                    .error(
                        key: actionKey,
                        action: ChatActionModel(
                            key: actionKey,
                            icon: .system("exclamationmark.circle"),
                            title: nil,
                            titleKey: display.titleKey,
                            subtitlePreview: nil,
                            isRunning: false,
                            isFailed: true,
                            isExpanded: true,
                            isUserToggled: false,
                            isThinking: false,
                            nonCollapsible: true,
                            containerTone: .tertiary,
                            body: .errorDetail(
                                bodyKey: display.bodyKey,
                                rawDetail: formattedDetail,
                                isMonospace: display.isMonospace,
                                showCopyButton: hasCopyableDetail
                            )
                        )
                    )
                )

            case .retrying(_, let attempt, let maxAttempts, let reason):
                flushSteps(hasSuccessorText: false)
                let actionKey = "\(turn.id)_retrying_\(blockIndex)"
                sections.append(
                    .retrying(
                        key: actionKey,
                        action: ChatActionModel(
                            key: actionKey,
                            icon: .system("arrow.clockwise"),
                            title: nil,
                            titleKey: "chat.retrying.title",
                            subtitlePreview: nil,
                            isRunning: true,
                            isFailed: false,
                            isExpanded: true,
                            isUserToggled: false,
                            isThinking: false,
                            nonCollapsible: true,
                            containerTone: .tertiary,
                            body: .retrying(
                                attempt: attempt,
                                maxAttempts: maxAttempts,
                                reason: reason
                            )
                        )
                    )
                )
            }
        }

        flushSteps(hasSuccessorText: false)

        return ChatTurnUiModel(
            id: turn.id,
            userText: turn.userText,
            imageCount: turn.imageCount,
            fileCount: turn.fileCount,
            sections: sections,
            isCompactedDivider: turn.isCompactedDivider,
            isCompacting: turn.isCompacting
        )
    }

    private static func mapToolBody(
        name: String,
        state: ChatToolState,
        argumentsJson: String?,
        resultText: String?,
        failedReason: String?,
        images: [ChatImageAttachment],
        alwaysShowDetailed: Bool
    ) -> ChatActionBody {
        if !images.isEmpty {
            return .imagePreview(paths: images.map(\.path))
        }

        let isRunning = state == .running
        let isFailed = state == .failed
        let commandInput = TurnToolPresentation.commandInput(forTool: name, argumentsJson: argumentsJson)
        let isCustomPy = name == "py_meta_tools" && !(commandInput?.isEmpty ?? true)

        if (commandToolNames.contains(name) || isCustomPy),
           let commandInput,
           !commandInput.isEmpty {
            let preview = TurnToolPresentation.preview(of: commandInput) ?? ""
            let rawText: String?
            if alwaysShowDetailed {
                rawText = resultText ?? failedReason
            } else {
                rawText = TurnToolPresentation.formatConciseOutput(name: name, rawResult: resultText)
                    ?? failedReason
            }
            let output = rawText?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return .command(
                command: preview,
                copyText: commandInput,
                output: output,
                isError: isFailed,
                isRunning: isRunning
            )
        }

        if name == "load_skill" {
            let content = (resultText ?? failedReason)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return .skillContent(text: content)
        }

        if alwaysShowDetailed {
            let raw = (resultText ?? failedReason)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return .detailed(
                text: raw,
                isError: isFailed,
                showCopyButton: !raw.isEmpty
            )
        }

        let conciseText = TurnToolPresentation.formatConciseOutput(name: name, rawResult: resultText)
            ?? failedReason
        let conciseTrimmed = conciseText?.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedReason = failedReason?.trimmingCharacters(in: .whitespacesAndNewlines)

        if isFailed {
            return .simple(
                isFailed: true,
                isRunning: false,
                reason: (trimmedReason?.isEmpty == false ? trimmedReason : conciseTrimmed)
            )
        }
        if let conciseTrimmed, !conciseTrimmed.isEmpty {
            return .detailed(
                text: conciseTrimmed,
                isError: false,
                showCopyButton: false
            )
        }
        return .simple(
            isFailed: false,
            isRunning: isRunning,
            reason: nil
        )
    }
}
