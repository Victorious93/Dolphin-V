// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Victorious Framework: what makes a saved Auto-Tune result stale. */
class DeviceFingerprintTest {
    private fun fp(
        build: String = "brand/device/1.0:user/release-keys",
        backend: String = "Vulkan",
        driverLib: String = "",
        driverVersion: String? = null,
    ) = DeviceFingerprint.compose(
        "Maker", "Phone 1", "SM8550", 34, build, backend, driverLib, driverVersion
    )

    @Test
    fun sameConditionsGiveTheSameFingerprint() {
        assertEquals(fp(), fp())
        assertEquals(fp(driverLib = "vulkan.custom.so", driverVersion = "1.2"),
            fp(driverLib = "vulkan.custom.so", driverVersion = "1.2"))
    }

    @Test
    fun systemUpdateChangesIt() {
        assertNotEquals(fp(build = "a"), fp(build = "b"))
    }

    @Test
    fun videoBackendChangesIt() {
        assertNotEquals(fp(backend = "Vulkan"), fp(backend = "OGL"))
    }

    @Test
    fun customDriverChangesIt() {
        val system = fp()
        val custom = fp(driverLib = "vulkan.custom.so", driverVersion = "1.2")
        val newer = fp(driverLib = "vulkan.custom.so", driverVersion = "1.3")
        assertNotEquals(system, custom)
        assertNotEquals(custom, newer)
    }

    @Test
    fun noCustomDriverMeansSystemDriver() {
        assertTrue(fp().endsWith("driver=${DeviceFingerprint.SYSTEM_DRIVER}"))
        // A version left over from an earlier package does not matter without a library.
        assertEquals(fp(), fp(driverLib = "  ", driverVersion = "9.9"))
    }
}
