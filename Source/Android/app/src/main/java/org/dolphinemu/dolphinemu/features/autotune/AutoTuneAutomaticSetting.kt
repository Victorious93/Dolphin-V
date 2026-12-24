// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import org.dolphinemu.dolphinemu.features.settings.model.AbstractBooleanSetting
import org.dolphinemu.dolphinemu.features.settings.model.Settings

/**
 * Victorious Framework: the global "Auto-Tune games automatically" switch.
 *
 * Stored in app preferences by [AutoTuneStore], not in Dolphin's native config, so it never
 * reaches the emulated console's settings and is not part of any game INI.
 */
object AutoTuneAutomaticSetting : AbstractBooleanSetting {
    override val isOverridden: Boolean = false

    override val isRuntimeEditable: Boolean = true

    override fun delete(settings: Settings): Boolean {
        AutoTuneStore.resetAutomaticEnabled()
        return true
    }

    override val boolean: Boolean
        get() = AutoTuneStore.isAutomaticEnabled()

    override fun setBoolean(settings: Settings, newValue: Boolean) {
        AutoTuneStore.setAutomaticEnabled(newValue)
    }
}
