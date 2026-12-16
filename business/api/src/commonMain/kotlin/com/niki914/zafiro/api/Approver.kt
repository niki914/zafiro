package com.niki914.zafiro.api

import com.niki914.zafiro.api.model.ApprovalDecision
import com.niki914.zafiro.api.model.ApprovalRequest

// WHY: suspends without timeout until settled; cancellation means the request is voided (stopped or settled elsewhere) so implementations must dismiss UI on cancel.
interface Approver {
    suspend fun decide(request: ApprovalRequest): ApprovalDecision
}
