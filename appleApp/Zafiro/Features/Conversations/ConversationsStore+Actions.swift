import Foundation
@preconcurrency import ZafiroCore

extension ConversationsStore {
    func rename(id: String, title: String) async {
        guard let runtime else {
            state.conversations = state.conversations.map { item in
                guard item.id == id else { return item }
                return ConversationListItem(
                    id: item.id,
                    rootId: item.rootId,
                    rawTitle: title,
                    cleanTitle: title,
                    origin: item.origin,
                    lastMessagePreview: item.lastMessagePreview,
                    strippedPreview: item.strippedPreview,
                    createdAt: item.createdAt,
                    updatedAt: item.updatedAt,
                    turnCount: item.turnCount,
                    hasUnread: item.hasUnread
                )
            }
            rebuildDerivedCollections()
            ConversationsHaptics.lightImpact()
            return
        }

        do {
            try await runtime.conversations.renameConversation(id: id, title: title)
            ConversationsHaptics.lightImpact()
            if state.isSearchingActive {
                await performSearch(query: state.searchQuery)
            }
        } catch {
            logWarn("renameConversation failed id=\(id): \(error.localizedDescription)")
        }
    }

    func fork(id: String) async {
        guard let runtime else { return }
        do {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            if let newId = try await runtime.conversations.forkConversation(sourceId: id, now: nowMs) {
                ConversationsHaptics.lightImpact()
                state.pendingOpenConversationId = newId
            }
        } catch {
            logWarn("forkConversation failed id=\(id): \(error.localizedDescription)")
        }
    }

    func setPinned(id: String, pinned: Bool) async {
        let summary = resolveConversation(id)
        let rootId = summary?.rootId ?? id
        let branchId = (summary?.id != rootId) ? summary?.id : nil

        guard let runtime else {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            var next = state.pinnedConversations.filter { $0.id != rootId && $0.id != branchId }
            if pinned {
                next.append(ConversationPinnedItem(id: rootId, pinnedAt: nowMs))
            }
            state.pinnedConversations = next
            rebuildDerivedCollections()
            ConversationsHaptics.lightImpact()
            return
        }

        do {
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            _ = try await runtime.settings.setConversationPinned(
                conversationId: rootId,
                pinned: pinned,
                nowMs: nowMs
            )
            if let branchId {
                _ = try await runtime.settings.setConversationPinned(
                    conversationId: branchId,
                    pinned: false,
                    nowMs: nowMs
                )
            }
            await refreshPinned()
            ConversationsHaptics.lightImpact()
        } catch {
            logWarn("setConversationPinned failed id=\(id): \(error.localizedDescription)")
        }
    }

    func batchSetPinned(pinned: Bool) async {
        let ids = state.selectedIds
        guard !ids.isEmpty else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        guard let runtime else {
            var next = state.pinnedConversations
            for id in ids {
                let summary = resolveConversation(id)
                let rootId = summary?.rootId ?? id
                let branchId = (summary?.id != rootId) ? summary?.id : nil
                next.removeAll { $0.id == rootId || $0.id == branchId }
                if pinned {
                    next.append(ConversationPinnedItem(id: rootId, pinnedAt: nowMs))
                }
            }
            state.pinnedConversations = next
            state.isSelecting = false
            state.selectedIds = []
            rebuildDerivedCollections()
            ConversationsHaptics.lightImpact()
            return
        }

        for id in ids {
            let summary = resolveConversation(id)
            let rootId = summary?.rootId ?? id
            let branchId = (summary?.id != rootId) ? summary?.id : nil
            do {
                _ = try await runtime.settings.setConversationPinned(
                    conversationId: rootId,
                    pinned: pinned,
                    nowMs: nowMs
                )
                if let branchId {
                    _ = try await runtime.settings.setConversationPinned(
                        conversationId: branchId,
                        pinned: false,
                        nowMs: nowMs
                    )
                }
            } catch {
                logWarn("batchSetPinned failed id=\(id): \(error.localizedDescription)")
            }
        }
        state.isSelecting = false
        state.selectedIds = []
        await refreshPinned()
        ConversationsHaptics.lightImpact()
    }

    func delete(id: String) async {
        state.deleteErrorMessage = nil
        let summary = resolveConversation(id)
        let rootId = summary?.rootId ?? id

        guard let runtime else {
            state.conversations.removeAll { $0.id == id || $0.rootId == rootId }
            state.pinnedConversations.removeAll { $0.id == rootId || $0.id == id }
            rebuildDerivedCollections()
            ConversationsHaptics.warning()
            return
        }

        if isActiveConversationOrFamily(id, rootId: rootId) {
            runtime.agentManager.destroy(conversationId: id)
            await onDeleteActiveConversation(id)
            do {
                if try await runtime.conversations.exists(id: id).boolValue {
                    try await runtime.conversations.deleteConversation(id: id)
                }
                await afterDelete(id: id, rootId: rootId)
                ConversationsHaptics.warning()
            } catch {
                state.deleteErrorMessage = error.localizedDescription
                logWarn("delete active conversation fallback failed id=\(id): \(error.localizedDescription)")
            }
            return
        }

        do {
            let groupIds = (try? await runtime.conversations.branchGroupIds(id: id)) ?? [id]
            for branchId in groupIds {
                runtime.agentManager.destroy(conversationId: branchId)
            }
            try await runtime.conversations.deleteConversation(id: id)
            await afterDelete(id: id, rootId: rootId)
            ConversationsHaptics.warning()
        } catch {
            state.deleteErrorMessage = error.localizedDescription
            logWarn("deleteConversation failed id=\(id): \(error.localizedDescription)")
        }
    }

    func confirmBatchDelete() async {
        let targetIds = state.selectedIds
        guard !targetIds.isEmpty else {
            state.isBatchDeleteConfirmationPresented = false
            return
        }

        let targetPairs = targetIds.map { id -> (id: String, rootId: String) in
            let rootId = resolveConversation(id)?.rootId ?? id
            return (id, rootId)
        }
        let activeTarget = targetPairs.first { isActiveConversationOrFamily($0.id, rootId: $0.rootId) }
        let normalTargets = targetPairs.filter { $0.id != activeTarget?.id }

        state.isSelecting = false
        state.selectedIds = []
        state.isBatchDeleteConfirmationPresented = false
        state.deleteErrorMessage = nil

        guard let runtime else {
            let rootIdsToRemove = Set(targetPairs.map(\.rootId))
            state.conversations.removeAll { targetIds.contains($0.id) || rootIdsToRemove.contains($0.rootId) }
            state.pinnedConversations.removeAll { targetIds.contains($0.id) || rootIdsToRemove.contains($0.id) }
            rebuildDerivedCollections()
            ConversationsHaptics.warning()
            return
        }

        var firstFailure: String? = nil
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        for target in normalTargets {
            let branchId = (target.id != target.rootId) ? target.id : nil
            do {
                let groupIds = (try? await runtime.conversations.branchGroupIds(id: target.id)) ?? [target.id]
                for groupBranchId in groupIds {
                    runtime.agentManager.destroy(conversationId: groupBranchId)
                }
                try await runtime.conversations.deleteConversation(id: target.id)
                _ = try? await runtime.settings.setConversationPinned(
                    conversationId: target.rootId,
                    pinned: false,
                    nowMs: nowMs
                )
                if let branchId {
                    _ = try? await runtime.settings.setConversationPinned(
                        conversationId: branchId,
                        pinned: false,
                        nowMs: nowMs
                    )
                }
            } catch {
                if firstFailure == nil {
                    firstFailure = error.localizedDescription
                }
                logWarn("batch delete failed id=\(target.id): \(error.localizedDescription)")
            }
        }

        if let activeTarget {
            runtime.agentManager.destroy(conversationId: activeTarget.id)
            await onDeleteActiveConversation(activeTarget.id)
            do {
                if try await runtime.conversations.exists(id: activeTarget.id).boolValue {
                    try await runtime.conversations.deleteConversation(id: activeTarget.id)
                }
            } catch {
                if firstFailure == nil {
                    firstFailure = error.localizedDescription
                }
                logWarn("batch delete active fallback failed id=\(activeTarget.id): \(error.localizedDescription)")
            }
            await afterDelete(id: activeTarget.id, rootId: activeTarget.rootId)
        } else {
            await refreshPinned()
            if state.isSearchingActive {
                await performSearch(query: state.searchQuery)
            }
        }

        if let firstFailure {
            state.deleteErrorMessage = firstFailure
        }
        ConversationsHaptics.warning()
    }

    private func resolveConversation(_ id: String) -> ConversationListItem? {
        state.conversations.first { $0.id == id || $0.rootId == id }
            ?? state.searchResults.first { $0.item.id == id || $0.item.rootId == id }?.item
    }

    private func isActiveConversationOrFamily(_ id: String, rootId: String) -> Bool {
        guard let activeId = state.activeConversationId, !activeId.isEmpty else { return false }
        if activeId == id || activeId == rootId {
            return true
        }
        if let activeItem = resolveConversation(activeId), activeItem.rootId == rootId {
            return true
        }
        return false
    }

    private func afterDelete(id: String, rootId: String) async {
        guard let runtime else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let branchId = (id != rootId) ? id : nil
        _ = try? await runtime.settings.setConversationPinned(
            conversationId: rootId,
            pinned: false,
            nowMs: nowMs
        )
        if let branchId {
            _ = try? await runtime.settings.setConversationPinned(
                conversationId: branchId,
                pinned: false,
                nowMs: nowMs
            )
        }
        await refreshPinned()
        if state.isSearchingActive {
            await performSearch(query: state.searchQuery)
        }
    }
}
