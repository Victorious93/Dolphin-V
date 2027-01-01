// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.widget.Toast
import org.dolphinemu.dolphinemu.NativeLibrary
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.features.settings.model.FloatSetting
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig
import org.dolphinemu.dolphinemu.utils.Log
import java.util.Locale

/**
 * Victorious Framework auto-tune controller. Runs on the main thread while a game is running.
 *
 * [onGameStarted] picks what to do with [AutoTuneLaunchPolicy]:
 *  - a tuning run measures emulation speed while the user plays and walks the host-side quality
 *    ladder with [AutoTuner], then stores the result for this game on this device. It starts when
 *    the user asks from the game's properties, or by itself in automatic mode when nothing
 *    current is saved for the game;
 *  - otherwise a stored result for this phone and system build is re-applied.
 *
 * Values are written to the runtime (current) config layer only. This class never touches the
 * game's INI file, and it refuses to run if any setting it controls is already set by the user,
 * a game INI, or a shipped game config.
 */
class AutoTuneController(private val context: Context, private val gameId: String) {
    private val handler = Handler(Looper.getMainLooper())
    private val profile = DeviceProfiler.profile(context)

    private var tuner: AutoTuner? = null
    private var running = false

    // Whether the current run started by itself, and how many automatic runs it makes.
    private var automaticRun = false
    private var automaticAttempts = 0

    // What was in effect before tuning wrote anything, so an interrupted run can put it back.
    private var originalLevel: TuneLevel? = null
    private var warnedUnjudgeableSpeed = false

    // Measurement is paused while the phone is severely throttled; see ThermalGate.
    private var thermalPaused = false
    private var thermalPauseToastShown = false
    private var tuningStartedAtMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            if (!running)
                return

            if (!NativeLibrary.IsRunning()) {
                stop()
                return
            }

            if (NativeLibrary.IsRunningAndUnpaused())
                onSample(NativeLibrary.GetEmulationSpeed())

            // The tuner cannot give up by itself when no usable samples ever arrive, for example
            // with an unlimited speed limit, so end a run that has gone on far too long.
            if (tuner != null &&
                SystemClock.elapsedRealtime() - tuningStartedAtMs > MAX_TUNING_MS
            ) {
                log("[AutoTune] $gameId: no result after ${MAX_TUNING_MS / 1000} s, giving up")
                abandonTuning(R.string.autotune_timed_out)
                return
            }

            if (running)
                handler.postDelayed(this, SAMPLE_INTERVAL_MS)
        }
    }

    /**
     * Called once after a successful boot. [requested] is true when the user started the game
     * with Auto-Tune Performance from its properties.
     */
    fun onGameStarted(requested: Boolean) {
        if (gameId.isBlank())
            return

        val entry = AutoTuneStore.load(gameId)
        val saved = when {
            entry == null -> AutoTuneLaunchPolicy.Saved.NONE
            entry.fingerprint == profile.fingerprint -> AutoTuneLaunchPolicy.Saved.CURRENT
            else -> AutoTuneLaunchPolicy.Saved.STALE
        }
        val automatic = AutoTuneStore.isAutomaticEnabled()
        val attempts = AutoTuneStore.automaticAttempts(gameId, profile.fingerprint)

        when (AutoTuneLaunchPolicy.decide(requested, automatic, saved, attempts)) {
            AutoTuneLaunchPolicy.Action.TUNE_REQUESTED -> startTuning(automatic = false)
            AutoTuneLaunchPolicy.Action.TUNE_AUTOMATIC -> {
                if (saved == AutoTuneLaunchPolicy.Saved.STALE)
                    log("[AutoTune] $gameId: saved result is for a different system build, retuning")
                startTuning(automatic = true)
            }
            AutoTuneLaunchPolicy.Action.APPLY_SAVED -> applySaved(entry!!)
            AutoTuneLaunchPolicy.Action.REPORT_STALE -> {
                log("[AutoTune] $gameId: saved result is for a different system build, ignoring")
                if (staleNotified.add(gameId))
                    toast(R.string.autotune_stale)
            }
            AutoTuneLaunchPolicy.Action.NONE -> {}
        }
    }

    private fun startTuning(automatic: Boolean) {
        if (running)
            return

        if (controlledSettingsAlreadySet()) {
            // An automatic run stays quiet: the user did not ask for it, and the skip repeats
            // on every launch of that game.
            if (automatic)
                log("[AutoTune] $gameId: settings already set elsewhere, automatic run skipped")
            else
                toast(R.string.autotune_blocked_custom)
            return
        }

        automaticRun = automatic
        if (automatic)
            automaticAttempts = AutoTuneStore.recordAutomaticAttempt(gameId, profile.fingerprint)

        val newTuner = AutoTuner(
            TuneLadder.LEVELS,
            profile.tier.startIndex(TuneLadder.LEVELS.size)
        )
        originalLevel = currentLevel()
        tuningStartedAtMs = SystemClock.elapsedRealtime()
        tuner = newTuner
        apply(newTuner.initialStep().level)

        log(
            "[AutoTune] $gameId: ${profile.tier} tier, starting at ${newTuner.initialStep().level}" +
                if (automatic) " (automatic, attempt $automaticAttempts)" else ""
        )
        log(
            "[AutoTune] $gameId: device ${profile.fingerprint}, " +
                "${profile.totalRamMb} MB RAM, ${profile.cpuCores} cores"
        )
        toast(if (automatic) R.string.autotune_started_automatic else R.string.autotune_started)

        running = true
        handler.postDelayed(tick, SAMPLE_INTERVAL_MS)
    }

    private fun applySaved(entry: AutoTuneStore.Entry) {
        if (controlledSettingsAlreadySet())
            return

        log("[AutoTune] $gameId: applying saved ${entry.level}")
        apply(entry.level)
    }

    /**
     * Stops sampling. If a tuning run was still in progress while the game keeps running, which
     * happens when the activity is recreated (for example by rotating the phone), the settings
     * from before the run are restored; otherwise the game would stay on whatever rung was being
     * tried, with no result saved.
     */
    fun stop() {
        if (tuner != null) {
            val retries = automaticRun &&
                AutoTuneLaunchPolicy.canRetryAutomatically(automaticAttempts)
            abandonTuning(
                if (retries) R.string.autotune_interrupted_automatic
                else R.string.autotune_interrupted
            )
        }

        running = false
        handler.removeCallbacks(tick)
        AutoTuneStore.saveLog()
    }

    /** Ends an unfinished run and, if the game is still running, puts the old settings back. */
    private fun abandonTuning(messageId: Int) {
        tuner = null
        running = false
        handler.removeCallbacks(tick)
        AutoTuneStore.saveLog()

        if (NativeLibrary.IsRunning()) {
            originalLevel?.let { apply(it) }
            log("[AutoTune] $gameId: abandoned, restored $originalLevel")
            toast(messageId)
        }
    }

    private fun onSample(measuredSpeed: Double) {
        val activeTuner = tuner ?: return

        val thermalStatus = thermalStatus()
        if (ThermalGate.shouldPause(thermalStatus)) {
            if (!thermalPaused) {
                thermalPaused = true
                log(
                    "[AutoTune] $gameId: thermal status ${ThermalGate.describe(thermalStatus)}, " +
                        "pausing measurement"
                )
                if (!thermalPauseToastShown) {
                    thermalPauseToastShown = true
                    toast(R.string.autotune_thermal_paused)
                }
            }
            return
        }
        if (thermalPaused) {
            thermalPaused = false
            log(
                "[AutoTune] $gameId: thermal status ${ThermalGate.describe(thermalStatus)}, " +
                    "measuring this level again"
            )
            activeTuner.restartWindow(SystemClock.elapsedRealtime())
        }

        // Judge speed against the configured limit, not against a fixed 100%.
        val speedLimit = FloatSetting.MAIN_EMULATION_SPEED.float.toDouble()
        val speed = SpeedNormalizer.normalize(measuredSpeed, speedLimit)
        if (speed == null) {
            if (!warnedUnjudgeableSpeed) {
                warnedUnjudgeableSpeed = true
                log(
                    "[AutoTune] $gameId: waiting, speed limit $speedLimit gives no target to judge by"
                )
            }
            return
        }
        warnedUnjudgeableSpeed = false

        val step = activeTuner.onSample(speed, SystemClock.elapsedRealtime())
        when (step) {
            AutoTuner.Step.Continue -> {}
            is AutoTuner.Step.Apply -> {
                logWindow(step.report)
                log("[AutoTune] $gameId: trying ${step.level}")
                apply(step.level)
            }
            is AutoTuner.Step.Done -> {
                logWindow(step.report)
                finish(step.result)
            }
        }
    }

    private fun logWindow(report: AutoTuner.WindowReport?) {
        report ?: return
        val stats = report.stats
        log(
            "[AutoTune] $gameId: window level=${report.index} (${report.level}) " +
                String.format(
                    Locale.ROOT,
                    "median=%.3f low=%.3f samples=%d passed=%b",
                    stats.median,
                    stats.low,
                    stats.samples,
                    stats.passed
                ) +
                " thermal=${ThermalGate.describe(thermalStatus())}"
        )
    }

    private fun finish(result: AutoTuner.Result) {
        // Clear the tuner first so stop() does not treat a finished run as interrupted.
        tuner = null
        stop()

        apply(result.level)
        AutoTuneStore.save(
            gameId,
            AutoTuneStore.Entry(
                result.level,
                result.outcome,
                profile.fingerprint,
                System.currentTimeMillis()
            )
        )

        log("[AutoTune] $gameId: finished with ${result.level} (${result.outcome})")

        val messageId = when (result.outcome) {
            AutoTuner.Outcome.FITTED -> R.string.autotune_fitted
            AutoTuner.Outcome.NOT_ACHIEVABLE -> R.string.autotune_not_achievable
        }
        toast(messageId, result.level.toString())
    }

    /** Android's current thermal status, or [ThermalGate.STATUS_UNKNOWN] before Android 10. */
    private fun thermalStatus(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
            return ThermalGate.STATUS_UNKNOWN
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return ThermalGate.STATUS_UNKNOWN
        return powerManager.currentThermalStatus
    }

    /** Writes to logcat and to the log the user can share from the game's properties. */
    private fun log(message: String) {
        Log.info(message)
        AutoTuneStore.appendLog(message)
    }

    private fun controlledSettingsAlreadySet(): Boolean =
        CONTROLLED_SETTINGS.any { it.isOverridden }

    private fun currentLevel() = TuneLevel(
        IntSetting.GFX_EFB_SCALE.int,
        IntSetting.GFX_MSAA.int,
        IntSetting.GFX_ENHANCE_MAX_ANISOTROPY.int
    )

    private fun apply(level: TuneLevel) {
        IntSetting.GFX_EFB_SCALE.setInt(NativeConfig.LAYER_CURRENT, level.efbScale)
        IntSetting.GFX_MSAA.setInt(NativeConfig.LAYER_CURRENT, level.msaa)
        IntSetting.GFX_ENHANCE_MAX_ANISOTROPY.setInt(NativeConfig.LAYER_CURRENT, level.anisotropy)
    }

    private fun toast(messageId: Int, vararg formatArgs: Any) {
        Toast.makeText(context, context.getString(messageId, *formatArgs), Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val SAMPLE_INTERVAL_MS = 1000L

        // A normal run takes about two and a half minutes; this leaves room for pausing.
        private const val MAX_TUNING_MS = 15 * 60 * 1000L

        // Games whose stale result was already announced since the app process started.
        private val staleNotified = HashSet<String>()

        private val CONTROLLED_SETTINGS = listOf(
            IntSetting.GFX_EFB_SCALE,
            IntSetting.GFX_MSAA,
            IntSetting.GFX_ENHANCE_MAX_ANISOTROPY
        )
    }
}
