package com.keitat.driveplayer.engine

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.os.Process
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val CHANNELS = 2
private const val FRAME_BYTES = CHANNELS * Float.SIZE_BYTES
private const val NANOS_PER_SECOND = 1_000_000_000L

/** How long a stream is at most given small parts after it began, while the device does not say when its sound is heard. */
private const val SETTLING_NANOS = NANOS_PER_SECOND

/** How many small parts make a whole one. */
private const val SMALL_PARTS = 10

/**
 * Plays on Android's own output, through an [AudioTrack].
 *
 * An audio track follows the route by itself when headphones are plugged in or a speaker connects, and it has a mode for
 * sound that may take its time, which lets the processor sleep between two fillings of a large buffer. That makes it the
 * better fit here than AAudio, which is made for the opposite and breaks its streams on every change of route.
 *
 * @param attributes what the sound is for. Media and music unless said otherwise.
 * @param sessionId the audio session the sound is in, for effects such as an equalizer
 *   ([AudioManager.generateAudioSessionId] makes one). By default the system picks one, and another after every seek.
 * @param sampleRate the rate of the stream. By default that of the device, so that nobody converts after the engine.
 * @param buffer how much sound the track holds. It is refilled twice per length of it. What follows an item can no longer
 *   be changed within this time of the item's end.
 */
class AudioTrackOutput(
    private val attributes: AudioAttributes = MUSIC,
    private val sessionId: Int? = null,
    private val sampleRate: Int = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC),
    private val buffer: Duration = 500.milliseconds,
) : AudioOutput {

    private val latency = MeasuredLatency()

    private val format = AudioFormat.Builder()
        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
        .setSampleRate(sampleRate)
        .build()

    /** What the track holds, and how much it is given at a time. */
    private val bufferFrames: Int
        get() {
            val least = AudioTrack.getMinBufferSize(sampleRate, format.channelMask, format.encoding) / FRAME_BYTES
            return maxOf(least, (sampleRate * buffer.inWholeMilliseconds / 1_000).toInt())
        }

    // The track is full when it begins, and the next part waits in front of it.
    override fun spec() =
        StreamSpec(sampleRate, CHANNELS, latency = (bufferFrames + bufferFrames / 2).toDouble().seconds / sampleRate)

    override fun open(sound: SoundSource): AudioStream = AudioTrackStream(sound, bufferFrames / 2, latency, ::newTrack)

    private fun newTrack() = AudioTrack.Builder()
        .setAudioAttributes(attributes)
        .setAudioFormat(format)
        .apply { sessionId?.let(::setSessionId) }
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(bufferFrames * FRAME_BYTES)
        .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
        .build()

    private companion object {
        val MUSIC: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
}

/**
 * Feeds an [AudioTrack] from a thread of its own, [partFrames] at a time. The thread spends its time waiting in the track's
 * `write`, or, while the stream is stopped, for the next [start].
 */
private class AudioTrackStream(
    private val sound: SoundSource,
    private val partFrames: Int,
    private val latency: MeasuredLatency,
    private val newTrack: () -> AudioTrack,
) : AudioStream {

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    // Guarded by the lock.
    private var running = false
    private var closed = false

    /** Whether the thread is waiting for [running], and touches nothing. */
    private var idle = false

    // The thread's own while it is not idle, and everyone else's while it is.
    private var track = newTrack()
    private val part: ByteBuffer = ByteBuffer.allocateDirect(partFrames * FRAME_BYTES).order(ByteOrder.nativeOrder())
    private var clock = TrackClock(track, latency)

    private val thread = Thread(::feed, "engine-output").apply {
        part.limit(0)
        start()
    }

    override fun start() {
        clock.started()
        track.play()
        lock.withLock {
            running = true
            changed.signalAll()
        }
    }

    override fun stop() {
        lock.withLock { running = false }
        // This also ends a write that is waiting for room.
        track.pause()
        lock.withLock { while (!idle) changed.await() }
    }

    /**
     * A new track holds nothing of the old sound. Flushing the old one would do in theory, but what its counters say
     * afterwards is not the same on all devices.
     */
    override fun flush() {
        track.release()
        track = newTrack()
        clock = TrackClock(track, latency)
        part.limit(0)
    }

    override fun close() {
        lock.withLock {
            closed = true
            running = false
            changed.signalAll()
        }
        track.pause()
        thread.join()
        track.release()
    }

    private fun feed() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        while (awaitRunning()) {
            if (!part.hasRemaining()) {
                // Each part is also a chance to say better when the sound is heard, which the device knows only a moment after
                // it began.
                val heardAt = clock.heardAtNanos()
                val frames = if (clock.isSettled) partFrames else partFrames / SMALL_PARTS
                sound.fill(part, 0, frames, heardAt)
                part.position(0).limit(frames * FRAME_BYTES)
            }
            // Advances the buffer by what it took, which is less than everything when the track is paused meanwhile.
            val taken = track.write(part, part.remaining(), AudioTrack.WRITE_BLOCKING)
            if (taken >= 0) {
                clock.written += taken / FRAME_BYTES
            } else {
                lock.withLock { running = false }
                sound.streamLost()
            }
        }
    }

    /** Waits until the stream runs. False once it is closed. */
    private fun awaitRunning(): Boolean = lock.withLock {
        while (!running && !closed) {
            idle = true
            changed.signalAll()
            changed.await()
        }
        idle = closed
        changed.signalAll()
        !closed
    }
}

/**
 * How long sound takes from the track to the speaker, as the device last stated it. It belongs to the device and the route
 * and not to a track, so it is known from the second track on. Until the first time it is what it usually is with a large
 * buffer. A guess that is too long only holds the position for a moment; one that is too short would announce sound that
 * nobody hears yet.
 */
private class MeasuredLatency {
    @Volatile var nanos = 150 * NANOS_PER_SECOND / 1_000
}

/** Says when what is written to a [track] next will be heard. */
private class TrackClock(private val track: AudioTrack, private val latency: MeasuredLatency) {

    /** Frames written so far. */
    var written = 0L

    private val timestamp = AudioTimestamp()

    /** Timestamps from before this are of no use: time went on since, and the frames did not. */
    private var startedAt = Long.MAX_VALUE

    private var isStated = false

    /** Whether the device has said when its sound is heard since the track started, or is not going to. */
    val isSettled: Boolean get() = isStated || System.nanoTime() - startedAt > SETTLING_NANOS

    fun started() {
        startedAt = System.nanoTime()
        isStated = false
    }

    /**
     * From the time the device says it played some frame at. For the first moments after a start it says nothing, and then it
     * is the time the system will have taken everything from the track, and the latency from there.
     */
    fun heardAtNanos(): Long {
        val now = System.nanoTime()
        // A 32-bit counter, which wraps around after a day.
        val ahead = (written - track.playbackHeadPosition) and 0xffff_ffffL
        val taken = now + ahead * NANOS_PER_SECOND / track.sampleRate
        if (track.getTimestamp(timestamp) && timestamp.nanoTime >= startedAt) {
            val stated = timestamp.nanoTime + (written - timestamp.framePosition) * NANOS_PER_SECOND / track.sampleRate
            // Some devices state nonsense now and then, and no device is that far behind.
            if (stated - taken in 0..NANOS_PER_SECOND) {
                latency.nanos = stated - taken
                isStated = true
            }
        }
        return taken + latency.nanos
    }
}
