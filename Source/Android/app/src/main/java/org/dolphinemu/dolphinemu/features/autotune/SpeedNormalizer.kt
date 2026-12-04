// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

object SpeedNormalizer {
    /**
     * Converts a measured emulation speed into a ratio of the configured speed limit, so that
     * running at the limit reads as 1.0 whatever the limit is. With a 50% limit, a measured 0.5
     * is full speed, not lag.
     *
     * Returns null when the sample cannot be judged: an unlimited or invalid limit (the limit
     * then says nothing about what full speed is), or a measurement that is not a usable number.
     */
    fun normalize(measuredSpeed: Double, speedLimit: Double): Double? {
        if (!measuredSpeed.isFinite() || !speedLimit.isFinite() || speedLimit <= 0.0)
            return null

        return measuredSpeed / speedLimit
    }
}
