package com.hayeco.flipspaces.core.shell

/**
 * Unreleased (a tester, Galaxy S23 Ultra on Android 17 with 1.9.2, 25 Dec 2026): Pocket XR's own helper started again by
 * itself after it stopped. In his log the helper's process ended within seconds of the phone locking, unlocking or the
 * glasses going, and each time Wireless debugging was still on but had a new port: Android had started its debugging
 * service again, and the helper had gone with it. One tap on Start helper always worked, so nothing more is needed than
 * to do that for the user. Until then the Space stayed up with empty windows, or didn't open.
 *
 * With the phone locked or its screen off and no Space running it waits for the unlock: he locks the phone to let
 * everything sleep, and the unlock may stop the helper once more. A running Space gets its helper back at once, locked
 * or not, as Pocket XR is meant to be usable with the phone locked.
 */
object HelperRestart {
    data class Facts(
        /** The built-in helper is the backend, paired with this phone. */
        val paired: Boolean,
        val status: HelperStatus,
        /** Stop was pressed on the helper's screen: it stays stopped until it is started by hand. */
        val stoppedByUser: Boolean,
        /** Exit Pocket XR: nothing starts until Pocket XR is opened again. */
        val exited: Boolean,
        /** Wireless debugging's switch, or null where the phone hides it. */
        val wirelessDebugging: Boolean?,
        val screenOn: Boolean,
        val phoneLocked: Boolean,
        /** The Space draws now (not merely open). */
        val spaceRuns: Boolean,
    )

    enum class Step {
        /** The helper runs, is being started, or is not to be started. */
        NOTHING,

        /** The phone is asleep or locked: again when it is unlocked. */
        WAIT_FOR_UNLOCK,

        START,

        /** It can't be started without the user: say so. */
        ASK,
    }

    /** Starts that failed in a row before the user is asked. */
    const val MAX_FAILURES = 3

    /** A helper that ran for less than this counts as a failed start, so one that keeps dying is not started for ever. */
    const val SHORT_LIFE_MS = 20_000L

    fun decide(f: Facts, failures: Int): Step = when {
        !f.paired || f.exited || f.stoppedByUser -> Step.NOTHING
        f.status == HelperStatus.RUNNING || f.status == HelperStatus.STARTING -> Step.NOTHING
        !f.spaceRuns && (!f.screenOn || f.phoneLocked) -> Step.WAIT_FOR_UNLOCK
        f.wirelessDebugging == false || failures >= MAX_FAILURES -> Step.ASK
        else -> Step.START
    }

    /** How long to wait before the next try: Android's debugging service needs a moment to come back. */
    fun delayMs(failures: Int): Long = when (failures) {
        0 -> 2_000L
        1 -> 5_000L
        2 -> 15_000L
        else -> 0L // given up: the user is asked at once
    }

    /** The failures in a row once a helper that ran for [ranMs] is lost. */
    fun failuresAfterLoss(failures: Int, ranMs: Long): Int = if (ranMs < SHORT_LIFE_MS) failures + 1 else 0
}
