// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

enum class DeviceTier {
    LOW,
    MID,
    HIGH;

    /**
     * Where the tuner starts on [TuneLadder]. This is only a starting guess; the measured result
     * always wins, so a wrong guess costs time, not correctness.
     */
    fun startIndex(ladderSize: Int): Int {
        val index = when (this) {
            LOW -> 0
            MID -> 2
            HIGH -> 3
        }
        return index.coerceIn(0, ladderSize - 1)
    }

    companion object {
        /**
         * Coarse heuristic from RAM and core count. It deliberately ignores SoC model names:
         * a name table would go stale and cannot be verified from here.
         *
         * Android reports somewhat less than the marketed RAM (an 8 GB phone shows roughly
         * 7.5 GB), so the thresholds sit below the round numbers.
         */
        fun classify(totalRamMb: Long, cpuCores: Int): DeviceTier = when {
            totalRamMb < 5000 || cpuCores < 6 -> LOW
            totalRamMb >= 7000 && cpuCores >= 8 -> HIGH
            else -> MID
        }
    }
}
