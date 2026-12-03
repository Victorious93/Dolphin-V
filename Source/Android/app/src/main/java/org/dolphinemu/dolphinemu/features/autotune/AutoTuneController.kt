// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import org.dolphinemu.dolphinemu.NativeLibrary
import org.dolphinemu.dolphinemu.R
import org.dolphinemu.dolphinemu.features.settings.model.IntSetting
import org.dolphinemu.dolphinemu.features.settings.model.NativeConfig
import org.dolphinemu.dolphinemu.utils.Log

/**
 * Victorious Framework auto-tune controller. Runs on the main thread while a game is running.
 *
 * Two modes:
 *  - [startTuning] measures emulation speed while the user plays and walks the host-side quality
 *    ladder with [AutoTuner], then stores the result for this game on this device.
 *  - [applySaved] re-applies a stored result at the start of a later session.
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

            if (running)
                handler.postDelayed(this, SAMPLE_INTERVAL_MS)
        }
    }

    fun startTuning() {
        if (running)
            return

        if (controlledSettingsAlreadySet()) {
            toast(R.string.autotune_blocked_custom)
            return
        }

        val newTuner = AutoTuner(
            TuneLadder.LEVELS,
            profile.tier.startIndex(TuneLadder.LEVELS.size)
        )
        tuner = newTuner
        apply(newTuner.initialStep().level)

        Log.info("[AutoTune] $gameId: ${profile.tier} tier, starting at ${newTuner.initialStep().level}")
        toast(R.string.autotune_started)

        running = true
        handler.postDelayed(tick, SAMPLE_INTERVAL_MS)
    }

    fun applySaved() {
        val entry = AutoTuneStore.load(gameId) ?: return

        if (entry.fingerprint != profile.fingerprint) {
            Log.info("[AutoTune] $gameId: saved result is for a different system build, ignoring")
            toast(R.string.autotune_stale)
            return
        }

        if (controlledSettingsAlreadySet())
            return

        Log.info("[AutoTune] $gameId: applying saved ${entry.level}")
        apply(entry.level)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
    }

    private fun onSample(speed: Double) {
        val activeTuner = tuner ?: return

        when (val step = activeTuner.onSample(speed, SystemClock.elapsedRealtime())) {
            AutoTuner.Step.Continue -> {}
            is AutoTuner.Step.Apply -> {
                Log.info("[AutoTune] $gameId: trying ${step.level}")
                apply(step.level)
            }
            is AutoTuner.Step.Done -> finish(step.result)
        }
    }

    private fun finish(result: AutoTuner.Result) {
        stop()
        tuner = null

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

        Log.info("[AutoTune] $gameId: finished with ${result.level} (${result.outcome})")

        val messageId = when (result.outcome) {
            AutoTuner.Outcome.FITTED -> R.string.autotune_fitted
            AutoTuner.Outcome.NOT_ACHIEVABLE -> R.string.autotune_not_achievable
        }
        toast(messageId, result.level.toString())
    }

    private fun controlledSettingsAlreadySet(): Boolean =
        CONTROLLED_SETTINGS.any { it.isOverridden }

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

        private val CONTROLLED_SETTINGS = listOf(
            IntSetting.GFX_EFB_SCALE,
            IntSetting.GFX_MSAA,
            IntSetting.GFX_ENHANCE_MAX_ANISOTROPY
        )
    }
}
