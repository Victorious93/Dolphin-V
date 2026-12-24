// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

/**
 * Victorious Framework auto-tune state machine.
 *
 * Pure logic, no Android or native dependencies. The caller feeds it emulation-speed samples
 * (1.0 = full speed) and applies whatever level it asks for. It walks [levels] one rung at a
 * time, measuring each rung over a window, and stops at the highest rung that holds full speed.
 */
class AutoTuner(
    private val levels: List<TuneLevel>,
    startIndex: Int,
    private val config: Config = Config(),
) {
    data class Config(
        /** Ignored time after boot (shader compilation, loading screens). */
        val initialWarmupMs: Long = 20_000,
        /** Ignored time after each level change while the video backend settles. */
        val settleMs: Long = 5_000,
        val windowMs: Long = 15_000,
        val minSamplesPerWindow: Int = 10,
        /** A window passes when its low-decile speed is at least this. */
        val passSpeed: Double = 0.95,
        /** Dropping a rung that gains less than this much median speed means it is not the bottleneck. */
        val plateauGain: Double = 0.03,
    )

    data class WindowStats(
        val median: Double,
        val low: Double,
        val samples: Int,
        val passed: Boolean,
    )

    /** What one finished measurement window saw, for logging and calibration. */
    data class WindowReport(val index: Int, val level: TuneLevel, val stats: WindowStats)

    enum class Outcome {
        /** A rung that holds full speed was found. */
        FITTED,

        /** No rung held full speed, or lowering quality stopped helping. */
        NOT_ACHIEVABLE,
    }

    data class Result(val index: Int, val level: TuneLevel, val outcome: Outcome)

    sealed interface Step {
        data object Continue : Step

        /** Switch to [level]. [report] is the window that led here, null for the first level. */
        data class Apply(val index: Int, val level: TuneLevel, val report: WindowReport? = null) :
            Step

        data class Done(val result: Result, val report: WindowReport) : Step
    }

    private val tested = LinkedHashMap<Int, WindowStats>()
    private val samples = ArrayList<Double>()
    private var currentIndex = startIndex.coerceIn(0, levels.size - 1)
    private var bestPassing: Int? = null
    private var phaseStartMs: Long? = null
    private var settleUntilMs: Long? = null
    private var finished = false

    val startLevelIndex: Int = currentIndex

    init {
        require(levels.isNotEmpty()) { "levels must not be empty" }
    }

    /** The level the caller should have applied before the first sample. */
    fun initialStep(): Step.Apply = Step.Apply(currentIndex, levels[currentIndex])

    fun onSample(speed: Double, nowMs: Long): Step {
        check(!finished) { "tuner already finished" }

        if (phaseStartMs == null) {
            phaseStartMs = nowMs
            settleUntilMs = nowMs + config.initialWarmupMs
        }
        if (nowMs < settleUntilMs!!)
            return Step.Continue

        // A zero speed means the core has not produced a measurement yet, not a slow game.
        if (speed > 0.0)
            samples.add(speed)

        val windowEnd = settleUntilMs!! + config.windowMs
        if (nowMs < windowEnd || samples.size < config.minSamplesPerWindow)
            return Step.Continue

        val stats = summarize(samples)
        samples.clear()
        tested[currentIndex] = stats
        val report = WindowReport(currentIndex, levels[currentIndex], stats)
        return decide(currentIndex, stats, nowMs, report).also {
            if (it is Step.Done)
                finished = true
        }
    }

    /**
     * Throws away the samples of the window in progress and waits [Config.settleMs] before
     * measuring the same rung again. Used after measurement was paused, for example while the
     * phone was severely throttled, so one window never mixes speeds from before and after.
     */
    fun restartWindow(nowMs: Long) {
        check(!finished) { "tuner already finished" }
        samples.clear()
        if (phaseStartMs == null)
            return
        settleUntilMs = maxOf(settleUntilMs!!, nowMs + config.settleMs)
    }

    private fun decide(index: Int, stats: WindowStats, nowMs: Long, report: WindowReport): Step {
        if (stats.passed) {
            val best = maxOf(bestPassing ?: index, index)
            bestPassing = best
            val next = index + 1
            return if (next < levels.size && next !in tested)
                moveTo(next, nowMs, report)
            else
                done(best, Outcome.FITTED, report)
        }

        val best = bestPassing
        // We climbed past a rung that worked and this one did not: keep the one that worked.
        if (best != null)
            return done(best, Outcome.FITTED, report)

        // Lowering quality barely helped, so the limit is not what these settings control.
        val higher = tested[index + 1]
        if (higher != null && stats.median - higher.median < config.plateauGain)
            return done(bestEffort(), Outcome.NOT_ACHIEVABLE, report)

        if (index == 0)
            return done(bestEffort(), Outcome.NOT_ACHIEVABLE, report)

        return moveTo(index - 1, nowMs, report)
    }

    /** Highest-quality rung whose median is within the plateau tolerance of the best median. */
    private fun bestEffort(): Int {
        val bestMedian = tested.values.maxOf { it.median }
        return tested.entries
            .filter { bestMedian - it.value.median <= config.plateauGain }
            .maxOf { it.key }
    }

    private fun moveTo(index: Int, nowMs: Long, report: WindowReport): Step {
        currentIndex = index
        settleUntilMs = nowMs + config.settleMs
        return Step.Apply(index, levels[index], report)
    }

    private fun done(index: Int, outcome: Outcome, report: WindowReport) =
        Step.Done(Result(index, levels[index], outcome), report)

    private fun summarize(values: List<Double>): WindowStats {
        val sorted = values.sorted()
        val median = sorted[sorted.size / 2]
        val low = sorted[(sorted.size * 0.10).toInt().coerceAtMost(sorted.size - 1)]
        return WindowStats(median, low, sorted.size, low >= config.passSpeed)
    }
}
