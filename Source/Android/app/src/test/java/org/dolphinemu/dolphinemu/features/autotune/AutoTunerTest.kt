// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import org.dolphinemu.dolphinemu.features.autotune.AutoTuner.Outcome
import org.dolphinemu.dolphinemu.features.autotune.AutoTuner.Step
import org.junit.Assert
import org.junit.Test

private fun <T> assertEquals(expected: T, actual: T, message: String? = null) =
    Assert.assertEquals(message, expected, actual)

private fun assertTrue(condition: Boolean, message: String? = null) =
    Assert.assertTrue(message, condition)

/** Victorious Framework: behavior tests for the host-side auto-tune state machine. */
class AutoTunerTest {
    private val ladder = TuneLadder.LEVELS

    /** Simulates a device: [speedOf] maps the currently applied level to a speed ratio. */
    private fun run(startIndex: Int, speedOf: (Int) -> Double): Triple<AutoTuner.Result, Long, List<Int>> {
        val tuner = AutoTuner(ladder, startIndex)
        var current = tuner.initialStep().index
        val visited = mutableListOf(current)
        var t = 0L
        while (t < 30 * 60_000L) {
            when (val step = tuner.onSample(speedOf(current), t)) {
                is Step.Apply -> { current = step.index; visited += current }
                is Step.Done -> return Triple(step.result, t, visited)
                Step.Continue -> {}
            }
            t += 1000
        }
        error("tuner did not finish")
    }

    private fun cost(i: Int): Double {
        val l = ladder[i]
        return l.efbScale * l.efbScale * l.msaa * (1.0 + l.anisotropy * 0.05)
    }

    /** GPU-bound device: speed = capacity / cost, capped at 1.0. */
    private fun gpuBound(capacity: Double): (Int) -> Double = { i -> minOf(1.0, capacity / cost(i)) }

    @Test
    fun picksHighestRungThatHoldsFullSpeed() {
        // Capacity 12 -> rung 3 (cost 9*1.1=9.9) passes, rung 4 (cost 9*2*1.1=19.8) fails.
        val (result, _, _) = run(startIndex = 2, speedOf = gpuBound(12.0))
        assertEquals(Outcome.FITTED, result.outcome)
        assertEquals(3, result.index)
    }

    @Test
    fun descendsFromTooHighStart() {
        val (result, _, visited) = run(startIndex = 5, speedOf = gpuBound(5.0))
        assertEquals(Outcome.FITTED, result.outcome)
        assertTrue(result.index in 0..2, "got ${result.index}")
        assertTrue(visited.zipWithNext().all { (a, b) -> b == a - 1 }, "visited=$visited")
    }

    @Test
    fun fastDeviceClimbsToTop() {
        val (result, _, _) = run(startIndex = 3, speedOf = { 1.0 })
        assertEquals(Outcome.FITTED, result.outcome)
        assertEquals(ladder.lastIndex, result.index)
    }

    @Test
    fun cpuBoundGameIsReportedAndPictureIsNotNeedlesslyDowngraded() {
        // Speed ignores the level entirely: lowering resolution cannot help.
        val (result, _, visited) = run(startIndex = 3, speedOf = { 0.80 })
        assertEquals(Outcome.NOT_ACHIEVABLE, result.outcome)
        assertEquals(3, result.index, "should keep the starting quality")
        assertEquals(listOf(3, 2), visited, "plateau should stop after one step down")
    }

    @Test
    fun floorFailingButHelpedPicksBestMedian() {
        // Every rung is slow but lowering quality clearly helps; floor is the best effort.
        val speeds = doubleArrayOf(0.90, 0.80, 0.75, 0.70, 0.65, 0.60)
        val (result, _, _) = run(startIndex = 5, speedOf = { speeds[it] })
        assertEquals(Outcome.NOT_ACHIEVABLE, result.outcome)
        assertEquals(0, result.index)
    }

    @Test
    fun climbThatFailsKeepsLastGoodRung() {
        val speeds = doubleArrayOf(1.0, 1.0, 1.0, 0.7, 0.6, 0.5)
        val (result, _, _) = run(startIndex = 1, speedOf = { speeds[it] })
        assertEquals(Outcome.FITTED, result.outcome)
        assertEquals(2, result.index)
    }

    @Test
    fun zeroSamplesAreNotCountedAsSlow() {
        val tuner = AutoTuner(ladder, 3)
        var t = 0L
        // Core reports 0 for the first 60 s, then full speed. Must not fail the start rung.
        var done: AutoTuner.Result? = null
        while (done == null && t < 20 * 60_000L) {
            val speed = if (t < 60_000) 0.0 else 1.0
            val step = tuner.onSample(speed, t)
            if (step is Step.Done) done = step.result
            t += 1000
        }
        assertEquals(Outcome.FITTED, done!!.outcome)
        assertEquals(ladder.lastIndex, done.index)
    }

    @Test
    fun terminatesWithinLadderSizeWindows() {
        for (start in ladder.indices) {
            for (capacity in listOf(1.0, 3.0, 6.0, 12.0, 30.0, 100.0)) {
                val (_, t, visited) = run(start, gpuBound(capacity))
                assertTrue(visited.size <= ladder.size, "start=$start cap=$capacity visited=$visited")
                // warmup 20s + per-window (15s window) + 5s settle per extra step, plus slack.
                assertTrue(t <= 20_000 + 15_000 + (ladder.size - 1) * 20_000 + 2_000, "t=$t")
            }
        }
    }

    @Test
    fun tierClassification() {
        assertEquals(DeviceTier.LOW, DeviceTier.classify(3_000, 8))
        assertEquals(DeviceTier.LOW, DeviceTier.classify(8_000, 4))
        assertEquals(DeviceTier.LOW, DeviceTier.classify(3_700, 8))
        assertEquals(DeviceTier.MID, DeviceTier.classify(5_500, 8))
        assertEquals(DeviceTier.MID, DeviceTier.classify(6_000, 8))
        assertEquals(DeviceTier.HIGH, DeviceTier.classify(7_600, 8))
        assertEquals(DeviceTier.HIGH, DeviceTier.classify(12_000, 8))
        assertEquals(0, DeviceTier.LOW.startIndex(ladder.size))
        assertTrue(DeviceTier.HIGH.startIndex(ladder.size) in ladder.indices)
        assertEquals(1, DeviceTier.HIGH.startIndex(2))
    }

    @Test
    fun ladderIsStrictlyOrderedByCost() {
        val costs = ladder.indices.map { cost(it) }
        assertEquals(costs.sorted(), costs)
        assertTrue(ladder.all { it.efbScale in 1..6 && it.msaa in listOf(1, 2, 4, 8) && it.anisotropy in 0..4 })
    }

    @Test
    fun normalizerScalesByTheSpeedLimit() {
        assertEquals(1.0, SpeedNormalizer.normalize(0.5, 0.5)!!)
        assertTrue(Math.abs(SpeedNormalizer.normalize(0.45, 0.5)!! - 0.9) < 1e-9)
        assertTrue(Math.abs(SpeedNormalizer.normalize(1.0, 2.0)!! - 0.5) < 1e-9)
    }

    @Test
    fun normalizerRejectsSamplesItCannotJudge() {
        assertEquals(null, SpeedNormalizer.normalize(1.0, 0.0), "unlimited speed")
        assertEquals(null, SpeedNormalizer.normalize(1.0, -1.0), "negative limit")
        assertEquals(null, SpeedNormalizer.normalize(1.0, Double.NaN))
        assertEquals(null, SpeedNormalizer.normalize(Double.NaN, 1.0))
        assertEquals(null, SpeedNormalizer.normalize(Double.POSITIVE_INFINITY, 1.0))
    }

    @Test
    fun halfSpeedLimitIsNotMistakenForLag() {
        // A device that holds full speed at its 50% limit reads 0.5 raw. Normalized it must fit
        // exactly like the same device at a 100% limit; unnormalized it looks hopelessly slow.
        val limit = 0.5
        val normalized = run(startIndex = 2) { i ->
            SpeedNormalizer.normalize(limit * gpuBound(12.0)(i), limit)!!
        }.first
        assertEquals(Outcome.FITTED, normalized.outcome)
        assertEquals(3, normalized.index)

        val raw = run(startIndex = 2) { i -> limit * gpuBound(12.0)(i) }.first
        assertEquals(Outcome.NOT_ACHIEVABLE, raw.outcome, "this is the bug normalization fixes")
    }

    @Test
    fun everyLevelChangeAndTheEndCarryTheWindowThatCausedIt() {
        val tuner = AutoTuner(ladder, 2)
        val first = tuner.initialStep()
        assertEquals(null, first.report, "no window has been measured yet")

        var current = first.index
        var t = 0L
        val steps = mutableListOf<Step>()
        while (steps.none { it is Step.Done } && t < 30 * 60_000L) {
            val step = tuner.onSample(gpuBound(12.0)(current), t)
            if (step !is Step.Continue)
                steps += step
            if (step is Step.Apply)
                current = step.index
            t += 1000
        }

        assertTrue(steps.last() is Step.Done)
        for (step in steps) {
            val report = when (step) {
                is Step.Apply -> step.report
                is Step.Done -> step.report
                Step.Continue -> null
            }
            assertTrue(report != null, "step $step has no report")
            assertTrue(report!!.stats.samples >= AutoTuner.Config().minSamplesPerWindow)
            assertEquals(ladder[report.index], report.level)
        }
    }
}
