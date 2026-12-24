// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

/**
 * Victorious Framework: builds the string that ties a saved Auto-Tune result to the conditions it
 * was measured under. A result is only applied while the fingerprint is unchanged.
 *
 * Pure logic, so it is unit tested without Android.
 */
object DeviceFingerprint {
    /** Stands for the phone's own GPU driver, when no custom driver is selected. */
    const val SYSTEM_DRIVER = "system"

    fun compose(
        manufacturer: String,
        model: String,
        soc: String,
        sdkInt: Int,
        buildFingerprint: String,
        videoBackend: String,
        customDriverLibrary: String,
        customDriverVersion: String?,
    ): String {
        // A custom driver is identified by its library and its package's driver version, so
        // installing a newer package with the same library name still counts as a change.
        val driver = if (customDriverLibrary.isBlank())
            SYSTEM_DRIVER
        else
            "$customDriverLibrary@${customDriverVersion.orEmpty()}"

        return listOf(
            manufacturer,
            model,
            soc,
            sdkInt.toString(),
            Integer.toHexString(buildFingerprint.hashCode()),
            "gfx=$videoBackend",
            "driver=$driver"
        ).joinToString("|")
    }
}
