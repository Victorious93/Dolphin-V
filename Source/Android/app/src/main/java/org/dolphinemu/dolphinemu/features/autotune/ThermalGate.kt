// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

/**
 * Victorious Framework: decides whether a speed sample taken at a given thermal status counts.
 *
 * Pure logic. The status values are Android's `PowerManager.THERMAL_STATUS_*` constants, copied
 * here so the gate can be unit tested without the Android framework.
 *
 * Light and moderate throttling are what a phone does in long play sessions, so measuring through
 * them gives a result that holds in real play. Severe throttling and above are short emergencies
 * that would make the tuner settle on a far lower rung than the phone sustains, so measurement
 * pauses until the phone cools and the interrupted window starts over.
 */
object ThermalGate {
    const val STATUS_UNKNOWN = -1
    const val STATUS_NONE = 0
    const val STATUS_LIGHT = 1
    const val STATUS_MODERATE = 2
    const val STATUS_SEVERE = 3
    const val STATUS_CRITICAL = 4
    const val STATUS_EMERGENCY = 5
    const val STATUS_SHUTDOWN = 6

    /** Samples at or above this status are discarded. */
    const val PAUSE_AT = STATUS_SEVERE

    fun shouldPause(status: Int): Boolean = status >= PAUSE_AT

    fun describe(status: Int): String = when (status) {
        STATUS_NONE -> "none"
        STATUS_LIGHT -> "light"
        STATUS_MODERATE -> "moderate"
        STATUS_SEVERE -> "severe"
        STATUS_CRITICAL -> "critical"
        STATUS_EMERGENCY -> "emergency"
        STATUS_SHUTDOWN -> "shutdown"
        else -> "unknown"
    }
}
