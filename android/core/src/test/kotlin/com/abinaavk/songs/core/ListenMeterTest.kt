package com.abinaavk.songs.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class ListenMeterTest {
    @Test fun countsOnlyHeardTime() {
        var t = 0L
        val m = ListenMeter { t }
        m.begin(1)
        m.run(); t = 10_000; m.stop()      // 10 s, then loading
        t = 25_000; m.run(); t = 30_000     // 5 s more; a seek to the end adds nothing
        assertEquals(15_000, m.current()?.ms)
        val ended = m.begin(2)
        assertEquals(1L, ended?.trackId)
        assertEquals(15_000, ended?.ms)
    }

    @Test fun eachPlayHasItsOwnNumber() {
        val m = ListenMeter { 0 }
        m.begin(1)
        val first = m.begin(1)
        val second = m.begin(null)
        assertNotEquals(first?.occ, second?.occ)
        assertNull(m.current())
    }

    @Test fun shortSongsNeedHalfTheirLength() {
        val t = Track(id = 1, title = "x", duration_ms = 40_000)
        assertEquals(false, SyncMath.countsAsPlay(t, 15_000))
        assertEquals(true, SyncMath.countsAsPlay(t, 20_000))
    }
}
