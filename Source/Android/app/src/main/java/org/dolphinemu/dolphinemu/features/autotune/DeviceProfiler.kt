// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import android.app.ActivityManager
import android.content.Context
import android.os.Build

/**
 * Victorious Framework device profiler: reads what Android tells us about this phone.
 */
object DeviceProfiler {
    data class Profile(
        val tier: DeviceTier,
        val totalRamMb: Long,
        val cpuCores: Int,
        /**
         * Identifies this phone plus its system build. It changes when the OS updates, which is
         * when GPU drivers usually change, so saved tuning results are not trusted across it.
         */
        val fingerprint: String,
    )

    fun profile(context: Context): Profile {
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)

        val totalRamMb = memoryInfo.totalMem / (1024 * 1024)
        val cpuCores = Runtime.getRuntime().availableProcessors()

        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            Build.SOC_MODEL
        else
            Build.HARDWARE

        val fingerprint = listOf(
            Build.MANUFACTURER,
            Build.MODEL,
            soc,
            Build.VERSION.SDK_INT.toString(),
            Integer.toHexString(Build.FINGERPRINT.hashCode())
        ).joinToString("|")

        return Profile(DeviceTier.classify(totalRamMb, cpuCores), totalRamMb, cpuCores, fingerprint)
    }
}
