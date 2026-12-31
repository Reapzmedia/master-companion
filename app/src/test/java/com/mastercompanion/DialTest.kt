package com.mastercompanion

import com.mastercompanion.ui.dial.dither
import com.mastercompanion.ui.dial.firstRow
import com.mastercompanion.ui.dial.litHoles
import com.mastercompanion.ui.dial.shortestTurn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DialTest {
    @Test fun `the dial doesn't jump where the angle wraps around`() {
        assertEquals(10f, shortestTurn(175f, -175f), 0.01f)
        assertEquals(-10f, shortestTurn(-175f, 175f), 0.01f)
        assertEquals(20f, shortestTurn(-10f, 10f), 0.01f)
    }

    @Test fun `every time fits the speaker holes`() {
        for (h in 0..23) for (m in 0..59) assertTrue(litHoles("%2d:%02d".format(h, m)).all { it in 0 until 9 * 38 })
        assertTrue(litHoles(" 9:05").size < litHoles("19:05").size)
    }

    @Test fun `the chosen row stays in view`() {
        for (count in 0..12) for (row in 0 until count) {
            val first = firstRow(row, count, 5)
            assertTrue(row in first until first + 5)
            assertTrue(first == 0 || first + 5 <= count)
        }
    }

    @Test fun `covers become dots, also dark ones`() {
        val size = 48
        val dark = IntArray(size * size) { val g = it % size / 2; 0xFF000000.toInt() or (g shl 16) or (g shl 8) or g }
        val day = dither(dark, size, light = false)
        val ink = day.count { it != 0 }
        assertTrue(ink in size * size / 4..size * size * 3 / 4)
        val night = dither(dark, size, light = true)
        assertTrue((1 until size - 1).all { x -> (day[size * 5 + x] == 0) != (night[size * 5 + x] == 0) })
    }
}
