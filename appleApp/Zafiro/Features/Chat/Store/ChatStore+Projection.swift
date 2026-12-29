import CoreGraphics
import Foundation
@preconcurrency import ZafiroCore

extension ChatStore {
    func applyConversation(_ conversation: Conversation, isRestoring: Bool) async {
        let convId = runtime.chat.conversationId(conversation: conversation)
        if let loadingId = conversationBeingLoaded, convId != loadingId {
            return
        }
        let isLoadedMatch = conversationBeingLoaded != nil && convId == conversationBeingLoaded
        if isLoadedMatch {
            conversationBeingLoaded = nil
        }

        let mappedTurns = ChatConversationMapper.mapTurns(from: conversation, chatHelper: runtime.chat)
        let title: String?
        if convId == nil {
            title = nil
        } else if isLoadedMatch {
            title = currentConversationTitle
        } else if convId != currentConversationId {
            if let firstUser = conversation.turns.first?.userText {
                let candidate = ConversationFormatter.shared.titleFromFirstInput(firstUserInput: firstUser)
                title = candidate.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : candidate
            } else {
                title = nil
            }
        } else {
            title = currentConversationTitle
        }

        let isFirstAssignment = currentConversationId == nil && convId != nil
        let didChangeConversation = convId != currentConversationId
        let shouldRecomputeBranches = isRestoring ||
            isLoadedMatch ||
            didChangeConversation ||
            conversation.turns.count != turns.count
        let boundAgentIdBeforeAwait = currentBoundAgentId
        var nextBranches: [Int: ChatTurnBranch] = shouldRecomputeBranches ? [:] : turnBranches
        if shouldRecomputeBranches, let convId, !convId.isEmpty, !conversation.turns.isEmpty {
            do {
                let list = try await runtime.chat.computeTurnBranches(
                    conversationId: convId,
                    turns: conversation.turns
                )
                if !isRestoring {
                    guard !Task.isCancelled,
                          !isLoadingConversation,
                          currentBoundAgentId == boundAgentIdBeforeAwait
                    else {
                        return
                    }
                }
                for item in list {
                    nextBranches[Int(item.turnIndex)] = ChatTurnBranch(
                        current: Int(item.current),
                        total: Int(item.total),
                        variantConversationIds: item.variantConversationIds
                    )
                }
            } catch {
                logWarn("computeTurnBranches failed: \(error.localizedDescription)")
            }
        }

        let loaded = isRestoring || isLoadedMatch
        let isSteeringPromotion = hadLiveSteering &&
            !loaded &&
            mappedTurns.count > turns.count &&
            activeAgent.steering.value == nil
        if isSteeringPromotion {
            hadLiveSteering = false
        }

        let nextPromotedTurnId: Int?
        if didChangeConversation {
            nextPromotedTurnId = nil
        } else if isSteeringPromotion {
            nextPromotedTurnId = mappedTurns.last?.id
        } else {
            nextPromotedTurnId = lastPromotedSteeringTurnId
        }

        if didChangeConversation {
            userToggledKeys = [:]
        }
        turns = mappedTurns
        currentConversationId = convId
        currentConversationTitle = title
        if turnBranches != nextBranches {
            turnBranches = nextBranches
        }
        if lastPromotedSteeringTurnId != nextPromotedTurnId {
            lastPromotedSteeringTurnId = nextPromotedTurnId
        }
        refreshActiveThinkingKey()
        syncTurnSlots(reset: didChangeConversation || isRestoring)

        if isFirstAssignment,
           let convId,
           let boundConfig = boundConfigId,
           !boundConfig.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            do {
                try await runtime.conversations.updateConfigId(conversationId: convId, configId: boundConfig)
            } catch {
                logWarn("updateConfigId on first assignment failed: \(error.localizedDescription)")
            }
        }
    }

    func refreshActiveThinkingKey() {
        var latestKey: String? = nil
        for turn in turns {
            for (blockIndex, block) in turn.blocks.enumerated() {
                if case .thinking(_, _, let isComplete) = block, !isComplete {
                    latestKey = "\(turn.id)_\(blockIndex)"
                }
            }
        }
        if activeThinkingKey != latestKey {
            activeThinkingKey = latestKey
        }
    }

    func syncTurnSlots(reset: Bool) {
        let count = turns.count
        if count == 0 {
            if !turnSlots.isEmpty {
                turnSlots = []
            }
            return
        }

        let canUpdateInPlace = !reset &&
            turnSlots.count <= count &&
            zip(turnSlots, turns).allSatisfy { $0.id == $1.id }

        if canUpdateInPlace {
            for index in 0..<turnSlots.count {
                let props = makeSlotProps(at: index)
                turnSlots[index].update(
                    turn: props.turn,
                    bubblePosition: props.bubblePosition,
                    isLastTurn: props.isLastTurn,
                    isUserGroupTail: props.isUserGroupTail,
                    userGroupTailTurnId: props.userGroupTailTurnId,
                    userGroupTappable: props.userGroupTappable,
                    userGroupText: props.userGroupText,
                    branch: props.branch,
                    isPromotedSteering: props.isPromotedSteering,
                    pendingSteering: props.pendingSteering,
                    isGeneratingThisTurn: props.isGeneratingThisTurn,
                    isGeneratingAny: props.isGeneratingAny,
                    alwaysShowActions: props.alwaysShowActions,
                    alwaysShowDetailed: props.alwaysShowDetailed,
                    showUserActionRow: props.showUserActionRow,
                    showAgentActionRow: props.showAgentActionRow,
                    activeThinkingKey: props.activeThinkingKey,
                    turnUserToggledKeys: props.turnUserToggledKeys,
                    shouldMeasureContentHeight: props.shouldMeasureContentHeight,
                    topGap: props.topGap
                )
            }
            if turnSlots.count < count {
                var appended = turnSlots
                for index in turnSlots.count..<count {
                    appended.append(makeSlot(at: index))
                }
                turnSlots = appended
            }
        } else {
            turnSlots = (0..<count).map { makeSlot(at: $0) }
        }
    }

    private struct SlotProps {
        let turn: ChatTurn
        let bubblePosition: ChatUserBubblePosition
        let isLastTurn: Bool
        let isUserGroupTail: Bool
        let userGroupTailTurnId: Int
        let userGroupTappable: Bool
        let userGroupText: String
        let branch: ChatTurnBranch?
        let isPromotedSteering: Bool
        let pendingSteering: ChatPendingSteering?
        let isGeneratingThisTurn: Bool
        let isGeneratingAny: Bool
        let alwaysShowActions: Bool
        let alwaysShowDetailed: Bool
        let showUserActionRow: Bool
        let showAgentActionRow: Bool
        let activeThinkingKey: String?
        let turnUserToggledKeys: [String: Bool]
        let shouldMeasureContentHeight: Bool
        let topGap: CGFloat
    }

    private func makeSlotProps(at index: Int) -> SlotProps {
        let turn = turns[index]
        let position = ChatTurnGrouping.bubblePosition(in: turns, at: index)
        let tailIndex = ChatTurnGrouping.userGroupTailIndex(in: turns, at: index)
        let tailTurn = turns[tailIndex]
        let isLast = index == turns.count - 1
        let prefix = "\(turn.id)_"
        let scopedKeys = userToggledKeys.filter { $0.key.hasPrefix(prefix) }
        let scopedThinkingKey = activeThinkingKey?.hasPrefix(prefix) == true ? activeThinkingKey : nil
        let topGap: CGFloat = {
            if index == 0 || turn.isCompactedDivider { return 0 }
            if position == .groupMid || position == .groupLast { return TurnSpacing.continuousUserBubble }
            return TurnSpacing.turnSeparator
        }()

        return SlotProps(
            turn: turn,
            bubblePosition: position,
            isLastTurn: isLast,
            isUserGroupTail: turn.id == tailTurn.id,
            userGroupTailTurnId: tailTurn.id,
            userGroupTappable: !tailTurn.blocks.isEmpty || tailIndex == turns.count - 1,
            userGroupText: ChatTurnGrouping.userGroupText(in: turns, at: index),
            branch: turnBranches[turn.id],
            isPromotedSteering: isLast && turn.id == lastPromotedSteeringTurnId,
            pendingSteering: isLast ? pendingSteering : nil,
            isGeneratingThisTurn: isGenerating && isLast,
            isGeneratingAny: isGenerating,
            alwaysShowActions: alwaysShowMessageActions,
            alwaysShowDetailed: alwaysShowDetailedToolOutput,
            showUserActionRow: expandedActionTurnId == turn.id && expandedActionSource == .user,
            showAgentActionRow: expandedActionTurnId == turn.id && expandedActionSource == .agent,
            activeThinkingKey: scopedThinkingKey,
            turnUserToggledKeys: scopedKeys,
            shouldMeasureContentHeight: index >= turns.count - 2,
            topGap: topGap
        )
    }

    func makeSlot(at index: Int) -> ChatTurnSlot {
        let props = makeSlotProps(at: index)
        return ChatTurnSlot(
            turn: props.turn,
            bubblePosition: props.bubblePosition,
            isLastTurn: props.isLastTurn,
            isUserGroupTail: props.isUserGroupTail,
            userGroupTailTurnId: props.userGroupTailTurnId,
            userGroupTappable: props.userGroupTappable,
            userGroupText: props.userGroupText,
            branch: props.branch,
            isPromotedSteering: props.isPromotedSteering,
            pendingSteering: props.pendingSteering,
            isGeneratingThisTurn: props.isGeneratingThisTurn,
            isGeneratingAny: props.isGeneratingAny,
            alwaysShowActions: props.alwaysShowActions,
            alwaysShowDetailed: props.alwaysShowDetailed,
            showUserActionRow: props.showUserActionRow,
            showAgentActionRow: props.showAgentActionRow,
            activeThinkingKey: props.activeThinkingKey,
            turnUserToggledKeys: props.turnUserToggledKeys,
            shouldMeasureContentHeight: props.shouldMeasureContentHeight,
            topGap: props.topGap
        )
    }

    func makeViewportAnchor(turnId: Int, followOnGeneration: Bool) -> ChatViewportAnchor {
        anchorTokenCounter += 1
        return ChatViewportAnchor(
            token: anchorTokenCounter,
            turnId: turnId,
            followOnGeneration: followOnGeneration
        )
    }
}
