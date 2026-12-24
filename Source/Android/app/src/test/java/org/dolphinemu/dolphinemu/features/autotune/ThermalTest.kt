// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import org.dolphinemu.dolphinemu.features.autotune.AutoTuner.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Victorious Framework: thermal pause and window restart. */
class ThermalTest {
    private val ladder = TuneLadder.LEVELS
    private val config = AutoTuner.Config()

    @Test
    fun gatePausesOnlyAtSevereAndAbove() {
        assertFalse(ThermalGate.shouldPause(ThermalGate.STATUS_UNKNOWN))
        assertFalse(ThermalGate.shouldPause(ThermalGate.STATUS_NONE))
        assertFalse(ThermalGate.shouldPause(ThermalGate.STATUS_LIGHT))
        assertFalse(ThermalGate.shouldPause(ThermalGate.STATUS_MODERATE))
        assertTrue(ThermalGate.shouldPause(ThermalGate.STATUS_SEVERE))
        assertTrue(ThermalGate.shouldPause(ThermalGate.STATUS_CRITICAL))
        assertTrue(ThermalGate.shouldPause(ThermalGate.STATUS_EMERGENCY))
        assertTrue(ThermalGate.shouldPause(ThermalGate.STATUS_SHUTDOWN))
    }

    @Test
    fun constantsMatchAndroidPowerManager() {
        // Values of android.os.PowerManager.THERMAL_STATUS_* (API 29).
        assertEquals(0, ThermalGate.STATUS_NONE)
        assertEquals(1, ThermalGate.STATUS_LIGHT)
        assertEquals(2, ThermalGate.STATUS_MODERATE)
        assertEquals(3, ThermalGate.STATUS_SEVERE)
        assertEquals(4, ThermalGate.STATUS_CRITICAL)
        assertEquals(5, ThermalGate.STATUS_EMERGENCY)
        assertEquals(6, ThermalGate.STATUS_SHUTDOWN)
    }

    /**
     * Feeds slow samples (as if throttled) for half a window, restarts the window, then feeds
     * full speed. Without the restart the slow samples would fail the rung.
     */
    @Test
    fun restartDiscardsSamplesFromBeforeThePause() {
        val start = 0
        val tuner = AutoTuner(ladder, start)
        var t = 0L
        // Get past warm-up.
        while (t < config.initialWarmupMs) {
            assertEquals(Step.Continue, tuner.onSample(1.0, t))
            t += 1000
        }
        // Half a window of throttled samples.
        repeat(7) {
            assertEquals(Step.Continue, tuner.onSample(0.4, t))
            t += 1000
        }
        tuner.restartWindow(t)

        var step: Step = Step.Continue
        val deadline = t + config.settleMs + config.windowMs + 5_000
        while (step == Step.Continue && t < deadline) {
            step = tuner.onSample(1.0, t)
            t += 1000
        }
        assertTrue("expected the rung to pass and the tuner to move up, got $step", step is Step.Apply)
        step as Step.Apply
        assertEquals(start + 1, step.index)
        assertTrue(step.report!!.stats.passed)
        assertTrue(step.report!!.stats.low >= config.passSpeed)
    }

    @Test
    fun restartWaitsForTheSettlePeriod() {
        val tuner = AutoTuner(ladder, 0)
        var t = 0L
        while (t < config.initialWarmupMs + config.windowMs - 2_000) {
            tuner.onSample(1.0, t)
            t += 1000
        }
        tuner.restartWindow(t)
        // No window can finish within settle + window time of the restart.
        val earliestEnd = t + config.settleMs + config.windowMs
        while (t < earliestEnd) {
            assertEquals(Step.Continue, tuner.onSample(1.0, t))
            t += 1000
        }
    }

    @Test
    fun restartBeforeTheFirstSampleIsHarmless() {
        val tuner = AutoTuner(ladder, 0)
        tuner.restartWindow(0)
        var t = 0L
        var step: Step = Step.Continue
        while (step == Step.Continue && t < 10 * 60_000L) {
            step = tuner.onSample(1.0, t)
            t += 1000
        }
        assertTrue(step is Step.Apply)
    }
}
