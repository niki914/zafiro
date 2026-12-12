// WHY: 保护：连续抛错熔断的阈值与成功清零——计数或清零写坏会让必抛的热回调永不停机（目标 App 持续缴异常成本），或让偶发失败的正常 Hook 被永久误熔断。
package com.niki914.xposed.runtime.dynamic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallbackBreakerTest {

    @Test
    fun tripsExactlyOnHundredthConsecutiveError() {
        val breaker = CallbackBreaker()
        repeat(99) {
            assertFalse(breaker.onError())
        }
        assertFalse(breaker.isDisabled)

        assertTrue(breaker.onError())
        assertTrue(breaker.isDisabled)
        assertFalse(breaker.onError())
    }

    @Test
    fun successResetsConsecutiveErrorCount() {
        val breaker = CallbackBreaker()
        repeat(50) { breaker.onError() }
        breaker.onSuccess()
        repeat(99) {
            assertFalse(breaker.onError())
        }
        assertFalse(breaker.isDisabled)

        assertTrue(breaker.onError())
    }
}
