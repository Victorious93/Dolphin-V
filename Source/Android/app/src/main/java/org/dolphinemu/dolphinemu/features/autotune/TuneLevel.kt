// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

/**
 * One rung of the Victorious Framework auto-tune ladder.
 *
 * Only host-side rendering values live here. Nothing in this file may describe or change how the
 * emulated console behaves; see AGENTS.md and Contributing.md.
 *
 * Value semantics match the existing settings UI: [efbScale] 1..6 is a multiple of native
 * resolution, [msaa] is a sample count (1 = off), [anisotropy] 0..4 is an index (0 = default).
 */
data class TuneLevel(val efbScale: Int, val msaa: Int, val anisotropy: Int) {
    override fun toString() = "${efbScale}x res, MSAA ${msaa}x, aniso idx $anisotropy"
}

object TuneLadder {
    /** Ordered from lowest quality (cheapest) at index 0 to highest quality (costliest). */
    val LEVELS: List<TuneLevel> = listOf(
        TuneLevel(efbScale = 1, msaa = 1, anisotropy = 0),
        TuneLevel(efbScale = 2, msaa = 1, anisotropy = 0),
        TuneLevel(efbScale = 2, msaa = 1, anisotropy = 2),
        TuneLevel(efbScale = 3, msaa = 1, anisotropy = 2),
        TuneLevel(efbScale = 3, msaa = 2, anisotropy = 2),
        TuneLevel(efbScale = 4, msaa = 2, anisotropy = 3),
    )
}
