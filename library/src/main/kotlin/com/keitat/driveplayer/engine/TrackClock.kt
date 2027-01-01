package com.keitat.driveplayer.engine

private const val NANOS_PER_SECOND = 1_000_000_000L

/** How long after a start the device may still not have said when its sound is heard, before it is taken never to. */
private const val SETTLING_NANOS = NANOS_PER_SECOND

/**
 * How long sound takes from the track to the speaker, as the device last stated it. It belongs to the device and the route
 * and not to a track, so it is known from the second track on. Until the first time it is what it usually is with a large
 * buffer. A guess that is too long only holds the position for a moment; one that is too short would announce sound that
 * nobody hears yet.
 */
internal class MeasuredLatency {
    @Volatile var nanos = 150 * NANOS_PER_SECOND / 1_000
}

/**
 * Says when what is written to a track next will be heard. All times are those of [System.nanoTime].
 *
 * What the device states is believed only once its position has moved since the start. Before that, devices answer with the
 * position they stand at and the present time, as if that frame were being heard, which says nothing about the sound that
 * is still on its way.
 */
internal class TrackClock(private val sampleRate: Int, private val latency: MeasuredLatency) {

    /** Frames written so far. */
    var written = 0L

    private var startedAt = Long.MAX_VALUE
    private var startedFrom = 0L
    private var isStated = false

    /** The track starts [now], for the first time or again, and the device states the position [from], or 0 if none. */
    fun started(now: Long, from: Long) {
        startedAt = now
        startedFrom = from
        isStated = false
    }

    /** Whether the device has said when its sound is heard since the track started, or is not going to. */
    fun isSettled(now: Long): Boolean = isStated || now - startedAt > SETTLING_NANOS

    /** The device states that it let [frame] be heard [at]. To be told before asking for [heardAt]. */
    fun stated(frame: Long, at: Long, now: Long, head: Int) {
        if (at < startedAt || frame <= startedFrom) return
        val late = at + framesToNanos(written - frame) - takenAt(now, head)
        // Some devices state nonsense now and then, and no device is that far behind.
        if (late in 0..NANOS_PER_SECOND) {
            latency.nanos = late
            isStated = true
        }
    }

    /** When the next frame written is heard, with the system having taken the sound up to [head] from the track. */
    fun heardAt(now: Long, head: Int): Long = takenAt(now, head) + latency.nanos

    /** When the system will have taken everything from the track. [head] is a 32-bit counter, which wraps around after a day. */
    private fun takenAt(now: Long, head: Int): Long = now + framesToNanos((written - head) and 0xffff_ffffL)

    private fun framesToNanos(frames: Long): Long = frames * NANOS_PER_SECOND / sampleRate
}
