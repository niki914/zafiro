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
        "codemode",
        "load_skill",
    ]

    private static let commandToolNames: Set<String> = [
        "shell",
        "ssh",
        "execute_python",
        "codemode",
    ]

    private static let phoneUseTools: Set<String> = [
        "screen_operation",
        "screens",
        "screen_operation_accessibility",
        "screen_operation_shell",
    ]

    private static let openTools: Set<String> = [
        "open",
        "launch_app",
        "open_uri",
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
            case .tool(let id, let name, let label, let state, let argumentsJson, let resultText, let failedReason):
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
                    alwaysShowDetailed: alwaysShowDetailed
                )
                let subtitle = extractToolSubtitle(name: name, argumentsJson: argumentsJson)

                currentSteps.append(
                    ChatActionModel(
                        key: actionKey,
                        icon: icon(forTool: name),
                        title: label.isEmpty ? name : label,
                        titleKey: nil,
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
        alwaysShowDetailed: Bool
    ) -> ChatActionBody {
        let isRunning = state == .running
        let isFailed = state == .failed
        let commandInput = extractCommandInput(name: name, argumentsJson: argumentsJson)

        if (commandToolNames.contains(name) || name == "py_meta_tools"),
           let commandInput,
           !commandInput.isEmpty {
            let preview = ChatConversationMapper.thinkingPreview(of: commandInput, maxLength: 80) ?? commandInput
            let rawOutput = (resultText ?? failedReason)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return .command(
                command: preview,
                copyText: commandInput,
                output: rawOutput,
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

        let trimmedResult = resultText?.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedReason = failedReason?.trimmingCharacters(in: .whitespacesAndNewlines)

        if isFailed {
            return .simple(
                isFailed: true,
                isRunning: false,
                reason: (trimmedReason?.isEmpty == false ? trimmedReason : trimmedResult)
            )
        }
        if let trimmedResult, !trimmedResult.isEmpty {
            return .detailed(
                text: trimmedResult,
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

    private static func extractCommandInput(name: String, argumentsJson: String?) -> String? {
        guard let argumentsJson else { return nil }
        let trimmed = argumentsJson.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        if let data = trimmed.data(using: .utf8),
           let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
            for key in ["command", "cmd", "code", "script", "source"] {
                if let value = dict[key] as? String {
                    let clean = value.trimmingCharacters(in: .whitespacesAndNewlines)
                    if !clean.isEmpty { return clean }
                }
            }
        }
        return commandToolNames.contains(name) ? trimmed : nil
    }

    private static func extractToolSubtitle(name: String, argumentsJson: String?) -> String? {
        guard let argumentsJson else { return nil }
        let trimmed = argumentsJson.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty,
              let data = trimmed.data(using: .utf8),
              let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
        else {
            return nil
        }
        let candidateKeys = ["command", "cmd", "path", "file", "skill", "name", "query", "url"]
        for key in candidateKeys {
            if let value = dict[key] as? String,
               let preview = ChatConversationMapper.thinkingPreview(of: value, maxLength: 48) {
                return preview
            }
        }
        return nil
    }

    private static func icon(forTool name: String) -> ChatActionIcon {
        if phoneUseTools.contains(name) || name == "screenshot" {
            return .system("iphone")
        }
        if openTools.contains(name) {
            return .system("arrow.up.right.square")
        }
        if name.localizedCaseInsensitiveContains("python") {
            return .asset("PythonLogo")
        }
        if name == "codemode"
            || name.localizedCaseInsensitiveContains("shell")
            || name.localizedCaseInsensitiveContains("ssh") {
            return .system("terminal")
        }
        if name == "view_image" {
            return .system("photo")
        }
        if name == "write" || name == "edit" {
            return .system("pencil")
        }
        if name.localizedCaseInsensitiveContains("skill") {
            return .system("book")
        }
        return .system("wrench.fill")
    }
}
