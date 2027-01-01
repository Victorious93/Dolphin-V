// SPDX-License-Identifier: GPL-2.0-or-later

package org.dolphinemu.dolphinemu.features.autotune

import org.junit.Assert.assertEquals
import org.junit.Test

/** Victorious Framework: the shareable Auto-Tune log. */
class AutoTuneLogTest {
    @Test
    fun keepsLinesInOrder() {
        val log = AutoTuneLog(10)
        log.add("a")
        log.add("b")
        assertEquals("a\nb", log.text())
    }

    @Test
    fun dropsTheOldestLinesPastTheLimit() {
        val log = AutoTuneLog(3)
        for (i in 1..5)
            log.add("line $i")
        assertEquals(3, log.size)
        assertEquals("line 3\nline 4\nline 5", log.text())
    }

    @Test
    fun countsEachLineOfAMultiLineEntry() {
        val log = AutoTuneLog(2)
        log.add("one\ntwo\nthree")
        assertEquals("two\nthree", log.text())
    }

    @Test
    fun restoreRoundTripsAndKeepsTheNewest() {
        val first = AutoTuneLog(3)
        for (i in 1..3)
            first.add("l$i")
        val second = AutoTuneLog(2)
        second.restore(first.text())
        assertEquals("l2\nl3", second.text())
        second.restore(null)
        assertEquals("", second.text())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsANonPositiveLimit() {
        AutoTuneLog(0)
    }
}
