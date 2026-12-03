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

    data class Entry(
        val level: TuneLevel,
        val outcome: AutoTuner.Outcome,
        val fingerprint: String,
        val tunedAtMs: Long,
    )

    private fun prefs() = DolphinApplication.getAppContext()
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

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

    fun clear(gameId: String) {
        prefs().edit().remove(gameId).apply()
    }
}
