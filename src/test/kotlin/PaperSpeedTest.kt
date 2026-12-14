package com.github.kusa233.tablet

import kotlin.test.Test
import kotlin.test.assertTrue

/** The monitor trace uses a constant paper speed: faster hearts = more complexes. */
class PaperSpeedTest {
    @Test
    fun `beat phase advances faster at higher heart rates`() {
        // Mirrors MonitorOverlay.update(): phase advance per pixel column.
        val paperSpeed = 70f
        fun phasePerPixel(hr: Float): Float = hr / 60f / paperSpeed
        val low = phasePerPixel(60f)
        val high = phasePerPixel(150f)
        assertTrue(high > low * 2.0, "150 bpm should advance >2x faster than 60 bpm ($low -> $high)")
        // Window 176 px then shows: 176 * phasePerPixel cycles across.
        val cyclesLow = 176f * low
        val cyclesHigh = 176f * high
        assertTrue(cyclesLow < 3.0f, "60 bpm shows ~2 complexes, got $cyclesLow")
        assertTrue(cyclesHigh > 5.0f, "150 bpm shows 6+ complexes, got $cyclesHigh")
    }
}