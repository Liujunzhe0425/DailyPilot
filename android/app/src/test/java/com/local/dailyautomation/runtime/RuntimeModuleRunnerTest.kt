package com.local.dailyautomation.runtime

import com.local.dailyautomation.domain.ModuleOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeModuleRunnerTest {
    @Test fun `postcondition completes in one phase and an unconfirmed tap only gets a read-only check`() = runBlocking {
        suspend fun check(readOnly: Boolean, state: String, message: String?, vararg replies: String): Pair<RuntimeModuleResult, List<ModulePhase>> {
            val states = listOf(state) + replies.toList()
            val phases = mutableListOf<ModulePhase>()
            val result = runModuleCommand(readOnly) { phase ->
                phases += phase
                ModuleResponse("xianyu-polish", phase, states[phases.lastIndex], message)
            }
            return result to phases
        }
        val done = check(false, "VERIFIED_AFTER_ACTION", "published-polished-today")
        assertEquals(ModuleOutcome.SUCCEEDED, done.first.outcome)
        assertEquals(listOf(ModulePhase.EXECUTE), done.second)
        val late = check(false, "FAILED", "free-polish-result-unconfirmed", "NOT_COMPLETED")
        assertEquals(ModuleOutcome.FAILED, late.first.outcome)
        assertEquals(listOf(ModulePhase.EXECUTE, ModulePhase.VERIFY), late.second)
        assertEquals(ModuleOutcome.SUCCEEDED, check(false, "EXECUTED", null, "COMPLETED_TODAY").first.outcome)
        val probe = check(true, "NOT_COMPLETED", null)
        assertEquals(ModuleOutcome.NOT_COMPLETED, probe.first.outcome)
        assertEquals(listOf(ModulePhase.PROBE), probe.second)
        assertEquals(ModuleOutcome.FAILED, check(true, "VERIFIED_AFTER_ACTION", null).first.outcome)
    }

    @Test fun `timeout becomes retryable module failure`() = runBlocking {
        val runner = RuntimeModuleRunner { _, _, _ ->
            withTimeout(1) {
                delay(50)
                RuntimeModuleResult(ModuleOutcome.SUCCEEDED)
            }
        }
        val result = runner.runSafely("run", "weihuda-sign", false)
        assertEquals(ModuleOutcome.FAILED, result.outcome)
        assertTrue(result.retryable)
        assertTrue(result.message.orEmpty().startsWith("TIMEOUT:"))
    }

    @Test fun `ordinary exception becomes non-retryable module failure`() = runBlocking {
        val runner = RuntimeModuleRunner { _, _, _ -> error("selector failed") }
        val result = runner.runSafely("run", "withdrawal-coupon", false)
        assertEquals(ModuleOutcome.FAILED, result.outcome)
        assertTrue(result.message.orEmpty().contains("selector failed"))
    }

    @Test fun `explicit cancellation still stops the batch`() {
        val runner = RuntimeModuleRunner { _, _, _ -> throw CancellationException("user stopped") }
        assertThrows(CancellationException::class.java) {
            runBlocking { runner.runSafely("run", "weihuda-sign", false) }
        }
    }
}
