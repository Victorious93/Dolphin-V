// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import org.dolphinemu.dolphinemu.features.autotune.AutoTuneLaunchPolicy.Action
import org.dolphinemu.dolphinemu.features.autotune.AutoTuneLaunchPolicy.Saved
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Victorious Framework: what Auto-Tune does when a game finishes booting. */
class AutoTuneLaunchPolicyTest {
    private fun decide(
        requested: Boolean = false,
        automatic: Boolean = true,
        saved: Saved = Saved.NONE,
        attempts: Int = 0,
    ) = AutoTuneLaunchPolicy.decide(requested, automatic, saved, attempts)

    @Test
    fun requestFromPropertiesAlwaysTunes() {
        for (automatic in listOf(true, false))
            for (saved in Saved.entries)
                for (attempts in 0..AutoTuneLaunchPolicy.MAX_AUTOMATIC_ATTEMPTS + 1)
                    assertEquals(
                        Action.TUNE_REQUESTED,
                        decide(
                            requested = true,
                            automatic = automatic,
                            saved = saved,
                            attempts = attempts
                        )
                    )
    }

    @Test
    fun currentResultIsAppliedInsteadOfRetuning() {
        assertEquals(Action.APPLY_SAVED, decide(automatic = true, saved = Saved.CURRENT))
        assertEquals(Action.APPLY_SAVED, decide(automatic = false, saved = Saved.CURRENT))
    }

    @Test
    fun automaticModeTunesAGameWithNoResult() {
        assertEquals(Action.TUNE_AUTOMATIC, decide(saved = Saved.NONE, attempts = 0))
    }

    @Test
    fun automaticModeRetunesAfterASystemUpdate() {
        assertEquals(Action.TUNE_AUTOMATIC, decide(saved = Saved.STALE, attempts = 0))
    }

    @Test
    fun automaticModeStopsAfterTheAttemptLimit() {
        val max = AutoTuneLaunchPolicy.MAX_AUTOMATIC_ATTEMPTS
        assertEquals(Action.TUNE_AUTOMATIC, decide(attempts = max - 1))
        assertEquals(Action.NONE, decide(saved = Saved.NONE, attempts = max))
        assertEquals(Action.REPORT_STALE, decide(saved = Saved.STALE, attempts = max))
    }

    @Test
    fun withAutomaticModeOffNothingStartsByItself() {
        assertEquals(Action.NONE, decide(automatic = false, saved = Saved.NONE))
        assertEquals(Action.REPORT_STALE, decide(automatic = false, saved = Saved.STALE))
    }

    @Test
    fun retryMessageMatchesTheAttemptLimit() {
        val max = AutoTuneLaunchPolicy.MAX_AUTOMATIC_ATTEMPTS
        assertTrue(AutoTuneLaunchPolicy.canRetryAutomatically(max - 1))
        assertFalse(AutoTuneLaunchPolicy.canRetryAutomatically(max))
        // An interrupted run promises a retry exactly when the next launch would start one.
        for (attempts in 1..max + 1)
            assertEquals(
                AutoTuneLaunchPolicy.canRetryAutomatically(attempts),
                decide(attempts = attempts) == Action.TUNE_AUTOMATIC
            )
    }

    @Test
    fun automaticModeIsOnByDefault() {
        assertTrue(AutoTuneStore.AUTOMATIC_DEFAULT)
    }
}
