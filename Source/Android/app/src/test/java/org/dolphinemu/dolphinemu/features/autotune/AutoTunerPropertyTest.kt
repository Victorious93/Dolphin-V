// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import org.dolphinemu.dolphinemu.features.autotune.AutoTuner.Outcome
import org.dolphinemu.dolphinemu.features.autotune.AutoTuner.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Victorious Framework: randomized checks of the tuner's invariants.
 *
 * Each case builds a random device (non-monotonic per-rung speeds, noise, dropped zero samples,
 * random config) and checks properties that must hold for any device. The seed is fixed so a
 * failure reproduces; the failure message names the seed and case.
 */
class AutoTunerPropertyTest {
    private val ladder = TuneLadder.LEVELS

    private class Run(
        val result: AutoTuner.Result,
        val doneReport: AutoTuner.WindowReport,
        val endedAtMs: Long,
        val visited: List<Int>,
        val reports: List<AutoTuner.WindowReport>,
    )

    private fun randomConfig(random: Random) = AutoTuner.Config(
        initialWarmupMs = 1_000L * random.nextInt(30),
        settleMs = 1_000L * random.nextInt(10),
        windowMs = 5_000L + 1_000L * random.nextInt(25),
        minSamplesPerWindow = 1 + random.nextInt(12),
        passSpeed = 0.80 + random.nextDouble() * 0.19,
        plateauGain = random.nextDouble() * 0.10,
    )

    private fun simulate(seed: Long): Pair<AutoTuner.Config, Run> {
        val random = Random(seed)
        val config = randomConfig(random)
        val start = random.nextInt(ladder.size)

        // Any shape at all: not monotonic, sometimes far above 1.0.
        val base = DoubleArray(ladder.size) { 0.2 + random.nextDouble() * 1.3 }
        val noise = random.nextDouble() * 0.25
        val dropRate = random.nextDouble() * 0.3

        val tuner = AutoTuner(ladder, start, config)
        var current = tuner.initialStep().index
        val visited = mutableListOf(current)
        val reports = mutableListOf<AutoTuner.WindowReport>()

        var t = 0L
        while (t < 6 * 60 * 60_000L) {
            val speed = if (random.nextDouble() < dropRate)
                0.0
            else
                maxOf(0.0, base[current] + (random.nextDouble() - 0.5) * 2 * noise)

            when (val step = tuner.onSample(speed, t)) {
                Step.Continue -> {}
                is Step.Apply -> {
                    step.report?.let { reports += it }
                    current = step.index
                    visited += current
                }
                is Step.Done -> {
                    reports += step.report
                    return config to Run(step.result, step.report, t, visited, reports)
                }
            }
            t += 1000
        }
        throw AssertionError("seed $seed: tuner did not finish within 6 hours of samples")
    }

    @Test
    fun invariantsHoldForRandomDevices() {
        for (seed in 1L..3000L) {
            val (config, run) = simulate(seed)
            val tag = "seed=$seed"

            // Every rung is visited at most once, and each move is exactly one rung.
            assertEquals("$tag visited=${run.visited}", run.visited.size, run.visited.toSet().size)
            run.visited.zipWithNext().forEach { (a, b) ->
                assertEquals("$tag move $a->$b", 1, Math.abs(a - b))
            }
            assertTrue("$tag visited too many rungs", run.visited.size <= ladder.size)

            // The result is a valid rung that was actually measured.
            assertTrue("$tag index out of range", run.result.index in ladder.indices)
            assertEquals(ladder[run.result.index], run.result.level)
            val measured = run.reports.associateBy { it.index }
            assertTrue("$tag result rung was never measured", run.result.index in measured)

            // One finished window per visited rung except possibly the last-entered one, and the
            // final report is for the last rung visited.
            assertEquals("$tag", run.visited.last(), run.doneReport.index)

            val passing = measured.filterValues { it.stats.passed }.keys
            when (run.result.outcome) {
                Outcome.FITTED -> {
                    assertTrue("$tag FITTED with nothing passing", passing.isNotEmpty())
                    assertEquals("$tag must pick the highest passing rung", passing.max(), run.result.index)
                }
                Outcome.NOT_ACHIEVABLE ->
                    assertTrue("$tag NOT_ACHIEVABLE although $passing passed", passing.isEmpty())
            }

            // Windows report real numbers.
            for (report in run.reports) {
                assertTrue("$tag window needs samples", report.stats.samples >= config.minSamplesPerWindow)
                assertTrue("$tag low > median", report.stats.low <= report.stats.median)
                assertEquals("$tag passed flag", report.stats.low >= config.passSpeed, report.stats.passed)
            }

            // Time is bounded: warmup, then at most one settle and one window per rung, plus the
            // samples dropped as zeros stretching a window a little.
            val worstCase = config.initialWarmupMs +
                ladder.size * (config.settleMs + config.windowMs) +
                ladder.size * 60_000L
            assertTrue("$tag took ${run.endedAtMs} ms, bound $worstCase", run.endedAtMs <= worstCase)
        }
    }

    @Test
    fun aDeviceThatAlwaysPassesEndsOnTheTopRung() {
        for (start in ladder.indices) {
            val tuner = AutoTuner(ladder, start)
            var t = 0L
            var result: AutoTuner.Result? = null
            while (result == null) {
                val step = tuner.onSample(1.0, t)
                if (step is Step.Done)
                    result = step.result
                t += 1000
            }
            assertEquals(Outcome.FITTED, result.outcome)
            assertEquals(ladder.lastIndex, result.index)
        }
    }

    @Test
    fun aTunerThatNeverGetsSamplesNeverFinishes() {
        // Documents why the controller needs its own overall time limit: the tuner cannot give
        // up on its own when every sample is zero.
        val tuner = AutoTuner(ladder, 2)
        var t = 0L
        while (t < 2 * 60 * 60_000L) {
            assertFalse(tuner.onSample(0.0, t) is Step.Done)
            t += 1000
        }
    }
}
