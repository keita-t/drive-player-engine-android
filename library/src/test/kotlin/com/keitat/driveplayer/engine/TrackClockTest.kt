package com.keitat.driveplayer.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val RATE = 48_000
private const val MS = 1_000_000L

/** 20 ms, 280 ms and so on, in frames. */
private fun frames(ms: Long): Long = ms * RATE / 1_000

/** The numbers are those of a real device (SH-02M), whose system takes sound from the track in pieces of 280 ms. */
class TrackClockTest {

    private val latency = MeasuredLatency()
    private val clock = TrackClock(RATE, latency).apply { started(now = 1_000 * MS, from = 0) }

    @Test
    fun `before the device says anything the usual latency holds`() {
        clock.written = frames(100)
        assertEquals((1_010 + 100 + 150) * MS, clock.heardAt(1_010 * MS, head = 0))
        assertFalse(clock.isSettled(1_010 * MS))
    }

    @Test
    fun `what the device states about frames it let be heard is believed`() {
        clock.written = frames(500)
        clock.stated(frames(131), at = 1_241 * MS, now = 1_243 * MS, head = frames(280).toInt())
        assertTrue(clock.isSettled(1_243 * MS))
        // Frame 0 was heard at 1110, and so the next one is at 1610.
        assertEquals(1_610 * MS, clock.heardAt(1_243 * MS, head = frames(280).toInt()))
        // The latency is also known to the next track.
        assertEquals((1_610 - 1_243 - 220) * MS, latency.nanos)
    }

    @Test
    fun `a position that has not moved since the start says nothing`() {
        clock.written = frames(250)
        clock.stated(0, at = 1_012 * MS, now = 1_012 * MS, head = 0)
        assertFalse(clock.isSettled(1_012 * MS))
        assertEquals((1_012 + 250 + 150) * MS, clock.heardAt(1_012 * MS, head = 0))
    }

    @Test
    fun `nor does the position a paused track stood at`() {
        clock.written = frames(800)
        clock.started(now = 5_000 * MS, from = frames(400))
        clock.stated(frames(400), at = 5_003 * MS, now = 5_003 * MS, head = frames(400).toInt())
        assertEquals((5_003 + 400 + 150) * MS, clock.heardAt(5_003 * MS, head = frames(400).toInt()))

        // And what it said before the pause is out of date: time went on since, and the frames did not.
        clock.stated(frames(410), at = 4_990 * MS, now = 5_003 * MS, head = frames(400).toInt())
        assertFalse(clock.isSettled(5_003 * MS))
    }

    @Test
    fun `nonsense is passed over`() {
        clock.written = frames(500)
        clock.stated(frames(499), at = 1_100 * MS, now = 1_100 * MS, head = frames(100).toInt())
        clock.stated(frames(1), at = 3_000 * MS, now = 1_100 * MS, head = frames(100).toInt())
        assertEquals((1_100 + 400 + 150) * MS, clock.heardAt(1_100 * MS, head = frames(100).toInt()))
    }

    @Test
    fun `a device that never says anything is not waited for longer than a second`() {
        assertFalse(clock.isSettled(2_000 * MS))
        assertTrue(clock.isSettled(2_001 * MS))
    }

    @Test
    fun `the counter of the system wraps around`() {
        clock.written = (1L shl 32) + frames(100)
        assertEquals((1_000 + 100 + 150) * MS, clock.heardAt(1_000 * MS, head = 0))
        assertEquals((1_000 + 200 + 150) * MS, clock.heardAt(1_000 * MS, head = -frames(100).toInt()))
    }
}
