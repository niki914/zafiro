package com.niki914.okia.loop

import com.niki914.okia.error.RetryPolicy

data class LoopOptions(
    val segmentFailurePolicy: SegmentFailurePolicy = SegmentFailurePolicy.Discard,
    val turnRetryPolicy: RetryPolicy? = null
)

enum class SegmentFailurePolicy {
    Discard,
    Commit
}
