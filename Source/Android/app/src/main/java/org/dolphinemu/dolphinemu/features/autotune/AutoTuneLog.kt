// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

/**
 * Victorious Framework: a bounded record of recent Auto-Tune log lines, so the user can share
 * them from the app without a computer or adb.
 *
 * Pure logic. [AutoTuneStore] saves and restores its text so it survives the app being closed.
 */
class AutoTuneLog(private val maxLines: Int = DEFAULT_MAX_LINES) {
    private val lines = ArrayDeque<String>()

    init {
        require(maxLines > 0) { "maxLines must be positive" }
    }

    val size: Int
        get() = lines.size

    fun add(line: String) {
        // One entry per line, so the bound counts what the user sees.
        for (part in line.split('\n')) {
            lines.addLast(part)
            while (lines.size > maxLines)
                lines.removeFirst()
        }
    }

    /** Replaces the contents with saved text, keeping only the newest [maxLines] lines. */
    fun restore(text: String?) {
        lines.clear()
        if (!text.isNullOrEmpty())
            add(text)
    }

    fun text(): String = lines.joinToString("\n")

    fun clear() = lines.clear()

    companion object {
        const val DEFAULT_MAX_LINES = 400
    }
}
