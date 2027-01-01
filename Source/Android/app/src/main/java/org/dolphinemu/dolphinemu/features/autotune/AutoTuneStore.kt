// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import android.content.Context
import org.dolphinemu.dolphinemu.DolphinApplication

/**
 * Victorious Framework auto-tune results, one entry per game ID.
 *
 * Kept in app preferences rather than the game's INI so that it can never overwrite settings the
 * user chose by hand, and so that Clear Game Settings does not silently delete a measured result.
 */
object AutoTuneStore {
    private const val PREFS_NAME = "victorious_autotune"
    private const val SEPARATOR = "|"

    // Kept apart from the results file, whose keys are game IDs.
    private const val SETTINGS_PREFS_NAME = "victorious_autotune_settings"
    private const val KEY_AUTOMATIC = "automatic"
    private const val ATTEMPTS_PREFIX = "attempts:"
    private const val KEY_LOG = "log"

    private val log = AutoTuneLog()
    private var logLoaded = false

    /** Automatic mode is on unless the user turns it off. */
    const val AUTOMATIC_DEFAULT = true

    data class Entry(
        val level: TuneLevel,
        val outcome: AutoTuner.Outcome,
        val fingerprint: String,
        val tunedAtMs: Long,
    )

    private fun prefs() = DolphinApplication.getAppContext()
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun settingsPrefs() = DolphinApplication.getAppContext()
        .getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)

    fun isAutomaticEnabled(): Boolean =
        settingsPrefs().getBoolean(KEY_AUTOMATIC, AUTOMATIC_DEFAULT)

    fun setAutomaticEnabled(enabled: Boolean) {
        settingsPrefs().edit().putBoolean(KEY_AUTOMATIC, enabled).apply()
    }

    fun resetAutomaticEnabled() {
        settingsPrefs().edit().remove(KEY_AUTOMATIC).apply()
    }

    /** Automatic runs started for this game on this phone and system build. */
    fun automaticAttempts(gameId: String, fingerprint: String): Int {
        val raw = settingsPrefs().getString(ATTEMPTS_PREFIX + gameId, null) ?: return 0
        val parts = raw.split(SEPARATOR, limit = 2)
        if (parts.size != 2 || parts[1] != fingerprint)
            return 0
        return parts[0].toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    /** Records one more automatic run and returns the new count. */
    fun recordAutomaticAttempt(gameId: String, fingerprint: String): Int {
        val count = automaticAttempts(gameId, fingerprint) + 1
        settingsPrefs().edit()
            .putString(ATTEMPTS_PREFIX + gameId, count.toString() + SEPARATOR + fingerprint)
            .apply()
        return count
    }

    fun save(gameId: String, entry: Entry) {
        val value = listOf(
            entry.level.efbScale,
            entry.level.msaa,
            entry.level.anisotropy,
            entry.outcome.name,
            entry.tunedAtMs,
            entry.fingerprint
        ).joinToString(SEPARATOR)
        prefs().edit().putString(gameId, value).apply()
    }

    /** Returns null for a missing or unparsable entry, or one whose values are out of range. */
    fun load(gameId: String): Entry? {
        val raw = prefs().getString(gameId, null) ?: return null
        val parts = raw.split(SEPARATOR, limit = 6)
        if (parts.size != 6)
            return null

        val efbScale = parts[0].toIntOrNull() ?: return null
        val msaa = parts[1].toIntOrNull() ?: return null
        val anisotropy = parts[2].toIntOrNull() ?: return null
        val outcome = AutoTuner.Outcome.entries.firstOrNull { it.name == parts[3] } ?: return null
        val tunedAtMs = parts[4].toLongOrNull() ?: return null

        val level = TuneLevel(efbScale, msaa, anisotropy)
        if (level !in TuneLadder.LEVELS)
            return null

        return Entry(level, outcome, parts[5], tunedAtMs)
    }

    /** Adds a line to the shareable Auto-Tune log, with the time it was written. */
    @Synchronized
    fun appendLog(line: String) {
        loadLogIfNeeded()
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
            .format(java.util.Date())
        log.add("$time $line")
    }

    /** Saves the log so it survives the app being closed. Called when a run ends. */
    @Synchronized
    fun saveLog() {
        loadLogIfNeeded()
        settingsPrefs().edit().putString(KEY_LOG, log.text()).apply()
    }

    @Synchronized
    fun logText(): String {
        loadLogIfNeeded()
        return log.text()
    }

    private fun loadLogIfNeeded() {
        if (logLoaded)
            return
        log.restore(settingsPrefs().getString(KEY_LOG, null))
        logLoaded = true
    }

    /** Removes the saved result and the automatic-run count, so automatic mode tries again. */
    fun clear(gameId: String) {
        prefs().edit().remove(gameId).apply()
        settingsPrefs().edit().remove(ATTEMPTS_PREFIX + gameId).apply()
    }
}
