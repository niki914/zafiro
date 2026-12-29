import Foundation
@preconcurrency import ZafiroCore
#if os(iOS)
import UIKit
#elseif os(macOS)
import AppKit
#endif

extension ChatStore {
    func selectConfig(_ configId: String) async {
        if let currentId = currentConversationId, !currentId.isEmpty {
            boundConfigId = configId
            activeAgent.bindConfig(configId: configId)
            do {
                try await runtime.conversations.updateConfigId(conversationId: currentId, configId: configId)
            } catch {
                logWarn("updateConfigId failed: \(error.localizedDescription)")
            }
        } else {
            boundConfigId = nil
            activeAgent.bindConfig(configId: "")
            do {
                _ = try await runtime.settings.setActiveLlmConfig(configId: configId)
                globalActiveConfigId = configId
                onConfigsMutated()
            } catch {
                logWarn("setActiveLlmConfig failed: \(error.localizedDescription)")
            }
        }
    }

    func selectModel(configId: String, modelId: String) async {
        let trimmedConfig = configId.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedModel = modelId.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedConfig.isEmpty, !trimmedModel.isEmpty else { return }

        savedConfigs = savedConfigs.map { option in
            guard option.id == trimmedConfig else { return option }
            return ChatConfigOption(
                id: option.id,
                name: option.name,
                provider: option.provider,
                model: trimmedModel,
                protocolId: option.protocolId,
                thinkingLevel: option.thinkingLevel,
                availableModels: option.availableModels
            )
        }
        do {
            _ = try await runtime.settings.updateConfigModel(
                configId: trimmedConfig,
                modelId: trimmedModel,
                nowMs: Int64(Date().timeIntervalSince1970 * 1000)
            )
            onConfigsMutated()
        } catch {
            logWarn("updateConfigModel failed: \(error.localizedDescription)")
        }
    }

    func updateThinkingLevel(configId: String, wireValue: String) async {
        let trimmedConfig = configId.trimmingCharacters(in: .whitespacesAndNewlines)
        let trimmedWire = wireValue.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedConfig.isEmpty else { return }

        savedConfigs = savedConfigs.map { option in
            guard option.id == trimmedConfig else { return option }
            return ChatConfigOption(
                id: option.id,
                name: option.name,
                provider: option.provider,
                model: option.model,
                protocolId: option.protocolId,
                thinkingLevel: trimmedWire,
                availableModels: option.availableModels
            )
        }
        do {
            _ = try await runtime.settings.updateThinkingLevel(
                configId: trimmedConfig,
                wireValue: trimmedWire,
                nowMs: Int64(Date().timeIntervalSince1970 * 1000)
            )
            onConfigsMutated()
        } catch {
            logWarn("updateThinkingLevel failed: \(error.localizedDescription)")
        }
    }

    func copyToPasteboard(_ text: String) {
        #if os(iOS)
        UIPasteboard.general.string = text
        #elseif os(macOS)
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        #endif
    }

    func logWarn(_ message: String) {
        runtime.logs.log(
            level: .warn,
            tag: "niki914_zafiro_ChatStore",
            message: message
        )
    }

    static func isRunning(_ state: any AgentState) -> Bool {
        switch onEnum(of: state) {
        case .idle:
            return false
        case .generating, .thinking, .toolRunning, .waitingApproval, .stopping:
            return true
        }
    }

    static func mapSteering(_ steering: SteeringMessage) -> ChatPendingSteering {
        let images = steering.images.enumerated().map { index, image in
            ChatImageAttachment(
                id: "steering:img:\(index):\(image.path)",
                path: image.path,
                mimeType: image.mimeType
            )
        }
        let files = steering.files.enumerated().map { index, file in
            ChatFileAttachment(
                id: "steering:file:\(index):\(file.path)",
                path: file.path
            )
        }
        return ChatPendingSteering(
            text: steering.text,
            images: images,
            files: files
        )
    }
}
