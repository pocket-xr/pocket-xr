package com.hayeco.flipspaces.core.shell

import com.hayeco.flipspaces.core.shell.HelperRestart.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HelperRestartTest {
    private val lost = HelperRestart.Facts(
        paired = true, status = HelperStatus.STOPPED, stoppedByUser = false, exited = false,
        wirelessDebugging = true, screenOn = true, phoneLocked = false, spaceRuns = false,
    )

    private fun step(f: HelperRestart.Facts, failures: Int = 0) = HelperRestart.decide(f, failures)

    @Test
    fun aLostHelperStartsAgain() {
        assertEquals(Step.START, step(lost))
        assertEquals("a phone that hides the switch is tried too", Step.START, step(lost.copy(wirelessDebugging = null)))
    }

    /** A tester's 21:53 and 22:01: the lock closed the Space and stopped the helper. */
    @Test
    fun asleepItWaitsForTheUnlock() {
        assertEquals(Step.WAIT_FOR_UNLOCK, step(lost.copy(screenOn = false, phoneLocked = true)))
        assertEquals(Step.WAIT_FOR_UNLOCK, step(lost.copy(phoneLocked = true)))
        assertEquals("no lock set, screen off", Step.WAIT_FOR_UNLOCK, step(lost.copy(screenOn = false)))
        assertEquals("nobody is asked while it sleeps", Step.WAIT_FOR_UNLOCK, step(lost.copy(screenOn = false, wirelessDebugging = false), failures = 9))
    }

    @Test
    fun aRunningSpaceGetsItBackEvenWhenLocked() {
        assertEquals(Step.START, step(lost.copy(screenOn = false, phoneLocked = true, spaceRuns = true)))
    }

    @Test
    fun itAsksWhenItCannotStartByItself() {
        assertEquals(Step.ASK, step(lost.copy(wirelessDebugging = false)))
        assertEquals(Step.START, step(lost, failures = HelperRestart.MAX_FAILURES - 1))
        assertEquals(Step.ASK, step(lost, failures = HelperRestart.MAX_FAILURES))
    }

    @Test
    fun itLeavesAloneWhatTheUserStopped() {
        assertEquals(Step.NOTHING, step(lost.copy(stoppedByUser = true)))
        assertEquals(Step.NOTHING, step(lost.copy(exited = true)))
        assertEquals(Step.NOTHING, step(lost.copy(paired = false)))
        assertEquals(Step.NOTHING, step(lost.copy(status = HelperStatus.RUNNING)))
        assertEquals(Step.NOTHING, step(lost.copy(status = HelperStatus.STARTING)))
    }

    @Test
    fun aHelperThatKeepsDyingIsNotStartedForEver() {
        var failures = 0
        repeat(HelperRestart.MAX_FAILURES) { failures = HelperRestart.failuresAfterLoss(failures, ranMs = 1_000) }
        assertEquals(Step.ASK, step(lost, failures))
        assertEquals("one that ran for minutes starts afresh", 0, HelperRestart.failuresAfterLoss(failures, ranMs = 300_000))
        assertTrue(HelperRestart.delayMs(0) < HelperRestart.delayMs(1) && HelperRestart.delayMs(1) < HelperRestart.delayMs(2))
    }
}
