package org.babelserver.intellijnostos.lsp

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NostosLspRestartPolicyTest {

    private val policy = NostosLspRestartPolicy(delaysMs = listOf(1_000, 5_000, 15_000), windowMs = 180_000)

    @Test
    fun waitsLongerAfterEachCrash() {
        assertEquals(1_000L, policy.nextDelayMs(nowMs = 0))
        assertEquals(5_000L, policy.nextDelayMs(nowMs = 2_000))
        assertEquals(15_000L, policy.nextDelayMs(nowMs = 8_000))
    }

    @Test
    fun givesUpWhenAllRestartsAreUsedWithinTheWindow() {
        repeat(3) { policy.nextDelayMs(nowMs = it * 1_000L) }
        assertNull(policy.nextDelayMs(nowMs = 30_000))
    }

    @Test
    fun forgetsCrashesOlderThanTheWindow() {
        repeat(3) { policy.nextDelayMs(nowMs = it * 1_000L) }
        assertEquals(1_000L, policy.nextDelayMs(nowMs = 200_000))
    }

    @Test
    fun countsOnlyTheCrashesStillInsideTheWindow() {
        policy.nextDelayMs(nowMs = 0)
        policy.nextDelayMs(nowMs = 100_000)
        assertEquals(5_000L, policy.nextDelayMs(nowMs = 190_000))
    }

    @Test
    fun resetRestoresAllRestarts() {
        repeat(4) { policy.nextDelayMs(nowMs = it * 1_000L) }
        policy.reset()
        assertEquals(1_000L, policy.nextDelayMs(nowMs = 5_000))
    }
}
