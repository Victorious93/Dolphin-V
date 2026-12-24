// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.dolphinemu.dolphinemu.features.settings.model.StringSetting
import org.dolphinemu.dolphinemu.utils.GpuDriverHelper

/**
 * Victorious Framework device profiler: reads what Android tells us about this phone.
 */
object DeviceProfiler {
    data class Profile(
        val tier: DeviceTier,
        val totalRamMb: Long,
        val cpuCores: Int,
        /**
         * Identifies this phone, its system build, the video backend and the GPU driver (the
         * system one or a custom one picked in Dolphin). It changes when any of them changes,
         * so saved tuning results are not trusted across it. See [DeviceFingerprint].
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

        // The settings are read as currently active, which includes a game's own backend while
        // it runs. The system driver needs no extra entry: it changes with the system build.
        // Its exact version is only readable by loading Vulkan, which must not happen while a
        // game is using it.
        val customDriverLibrary = StringSetting.GFX_DRIVER_LIB_NAME.string
        val customDriverVersion = if (customDriverLibrary.isBlank())
            null
        else
            GpuDriverHelper.getInstalledDriverMetadata()?.driverVersion

        val fingerprint = DeviceFingerprint.compose(
            Build.MANUFACTURER,
            Build.MODEL,
            soc,
            Build.VERSION.SDK_INT,
            Build.FINGERPRINT,
            StringSetting.MAIN_GFX_BACKEND.string,
            customDriverLibrary,
            customDriverVersion
        )

        return Profile(DeviceTier.classify(totalRamMb, cpuCores), totalRamMb, cpuCores, fingerprint)
    }
}
