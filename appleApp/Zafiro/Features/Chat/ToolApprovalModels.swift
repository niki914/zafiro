import Foundation
@preconcurrency import ZafiroCore

struct ToolExecutionApprovalPrompt: Identifiable, Equatable, Sendable {
    let id: UUID
    let toolName: String
    let command: String
    let ruleName: String
    let matchedPattern: String
}

@MainActor
private final class MainActorApprovalResolver {
    private var completionHandler: (@Sendable (ApprovalDecision?, (any Error)?) -> Void)?

    init(_ completionHandler: @escaping @Sendable (ApprovalDecision?, (any Error)?) -> Void) {
        self.completionHandler = completionHandler
    }

    func resolve(_ decision: ApprovalDecision) {
        guard let handler = completionHandler else { return }
        completionHandler = nil
        handler(decision, nil)
    }
}

final class ForegroundToolApprover: NSObject, Approver, @unchecked Sendable {
    private let onRequest: @MainActor @Sendable (
        ToolExecutionApprovalPrompt,
        @escaping @MainActor (ApprovalDecision) -> Void
    ) -> Void

    init(
        onRequest: @escaping @MainActor @Sendable (
            ToolExecutionApprovalPrompt,
            @escaping @MainActor (ApprovalDecision) -> Void
        ) -> Void
    ) {
        self.onRequest = onRequest
    }

    @objc(decideRequest:completionHandler:)
    func __decide(
        request: any ApprovalRequest,
        completionHandler: @escaping @Sendable (ApprovalDecision?, (any Error)?) -> Void
    ) {
        guard let toolRequest = request as? ApprovalRequestToolExecution else {
            completionHandler(.abstain, nil)
            return
        }
        let prompt = ToolExecutionApprovalPrompt(
            id: UUID(),
            toolName: toolRequest.toolName,
            command: toolRequest.command,
            ruleName: toolRequest.ruleName,
            matchedPattern: toolRequest.matchedPattern
        )
        Task { @MainActor [onRequest] in
            let resolver = MainActorApprovalResolver(completionHandler)
            onRequest(prompt) { decision in
                resolver.resolve(decision)
            }
        }
    }
}
