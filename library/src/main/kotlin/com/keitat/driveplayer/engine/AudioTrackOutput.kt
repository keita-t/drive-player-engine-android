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

/** How many small parts make a whole one. A stream is given small ones until its clock has settled. */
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
 *   be changed from about one and a half times this before the item's end.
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

    /** What the track holds, and twice how much it is given at a time. */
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
    private var clock = TrackClock(track.sampleRate, latency)
    private val timestamp = AudioTimestamp()

    private val thread = Thread(::feed, "engine-output").apply {
        part.limit(0)
        start()
    }

    override fun start() {
        clock.started(System.nanoTime(), from = if (track.getTimestamp(timestamp)) timestamp.framePosition else 0)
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
        clock = TrackClock(track.sampleRate, latency)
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
                val now = System.nanoTime()
                val head = track.playbackHeadPosition
                if (track.getTimestamp(timestamp)) clock.stated(timestamp.framePosition, timestamp.nanoTime, now, head)
                val frames = if (clock.isSettled(now)) partFrames else partFrames / SMALL_PARTS
                sound.fill(part, 0, frames, clock.heardAt(now, head))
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
