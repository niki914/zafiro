package com.niki914.zafiro.app.ui.chat.helper

import com.niki914.zafiro.app.ui.chat.composable.bubble.UserBubblePosition
import com.niki914.zafiro.app.ui.model.home.HomeChatTurn

// WHY: group boundaries depend on whether a turn has empty blocks so streaming content only changes the downward boundary.
internal fun userBubblePosition(turns: List<HomeChatTurn>, index: Int): UserBubblePosition {
    val current = turns.getOrNull(index)
    if (current == null || current.isCompactedDivider) return UserBubblePosition.Single
    val stickyUp = index > 0 && turns[index - 1].blocks.isEmpty() && !turns[index - 1].isCompactedDivider
    val stickyDown = index < turns.lastIndex && turns[index].blocks.isEmpty() && !turns[index + 1].isCompactedDivider
    return when {
        stickyUp && stickyDown -> UserBubblePosition.GroupMid
        stickyUp -> UserBubblePosition.GroupLast
        stickyDown -> UserBubblePosition.GroupFirst
        else -> UserBubblePosition.Single
    }
}

internal fun userGroupTailIndex(turns: List<HomeChatTurn>, index: Int): Int {
    var tail = index
    while (tail < turns.lastIndex && turns[tail].blocks.isEmpty() && !turns[tail].isCompactedDivider && !turns[tail + 1].isCompactedDivider) tail++
    return tail
}

internal fun userGroupText(turns: List<HomeChatTurn>, index: Int): String {
    var head = index
    while (head > 0 && turns[head - 1].blocks.isEmpty() && !turns[head - 1].isCompactedDivider) head--
    val tail = userGroupTailIndex(turns, index)
    return turns.subList(head, tail + 1)
        .filterNot { it.isCompactedDivider }
        .map { it.userText }
        .filter { it.isNotBlank() }
        .joinToString("\n\n")
}
