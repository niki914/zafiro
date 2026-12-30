import Foundation
@preconcurrency import ZafiroCore

extension ChatStore {
    func attachApprover(to agent: any Agent) {
        detachApprover()
        let approver = ForegroundToolApprover { [weak self] prompt, resolve in
            guard let self, !self.isShutDown else {
                resolve(.abstain)
                return
            }
            if let existingResolver = self.pendingApprovalResolver {
                self.pendingApprovalResolver = nil
                self.pendingApproval = nil
                existingResolver(.abstain)
            }
            self.pendingApproval = prompt
            self.pendingApprovalResolver = resolve
        }
        agent.addApprover(approver: approver)
        attachedApprover = approver
        attachedApproverAgent = agent
    }

    func detachApprover() {
        if let agent = attachedApproverAgent, let approver = attachedApprover {
            agent.removeApprover(approver: approver)
        }
        attachedApprover = nil
        attachedApproverAgent = nil
        clearPendingApproval(resolving: .abstain)
    }

    func allowPendingApproval() {
        clearPendingApproval(resolving: .allow)
    }

    func denyPendingApproval() {
        clearPendingApproval(resolving: .deny)
    }

    func clearPendingApproval(resolving decision: ApprovalDecision) {
        guard let resolver = pendingApprovalResolver else {
            pendingApproval = nil
            return
        }
        pendingApprovalResolver = nil
        pendingApproval = nil
        resolver(decision)
    }
}
