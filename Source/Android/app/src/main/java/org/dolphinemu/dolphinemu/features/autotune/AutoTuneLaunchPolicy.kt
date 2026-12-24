// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

/**
 * Victorious Framework: decides what Auto-Tune does when a game finishes booting.
 *
 * Pure logic with no Android dependencies, so it is covered by JVM unit tests.
 */
object AutoTuneLaunchPolicy {
    /**
     * Automatic runs per game and device fingerprint. An automatic run that ends early (rotation,
     * timeout, closing the game) counts, so a game that never finishes a run is not retuned on
     * every launch. Running Auto-Tune from the game's properties is never limited.
     */
    const val MAX_AUTOMATIC_ATTEMPTS = 2

    enum class Saved {
        /** No usable result is saved for this game. */
        NONE,

        /** A result is saved for this phone and system build. */
        CURRENT,

        /** A result is saved, but for another phone or system build. */
        STALE,
    }

    enum class Action {
        /** The user asked for a run from the game's properties. */
        TUNE_REQUESTED,

        /** Automatic mode starts a run because nothing current is saved. */
        TUNE_AUTOMATIC,

        /** Apply the saved result. */
        APPLY_SAVED,

        /** Tell the user once that the saved result is stale and was not applied. */
        REPORT_STALE,

        /** Do nothing. */
        NONE,
    }

    fun decide(
        requested: Boolean,
        automaticEnabled: Boolean,
        saved: Saved,
        automaticAttempts: Int,
    ): Action = when {
        requested -> Action.TUNE_REQUESTED
        saved == Saved.CURRENT -> Action.APPLY_SAVED
        automaticEnabled && automaticAttempts < MAX_AUTOMATIC_ATTEMPTS -> Action.TUNE_AUTOMATIC
        saved == Saved.STALE -> Action.REPORT_STALE
        else -> Action.NONE
    }

    /** True when an automatic run that ends early leaves at least one more automatic try. */
    fun canRetryAutomatically(attemptsIncludingThisOne: Int): Boolean =
        attemptsIncludingThisOne < MAX_AUTOMATIC_ATTEMPTS
}
