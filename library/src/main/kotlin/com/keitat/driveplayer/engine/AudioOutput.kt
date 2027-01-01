package com.keitat.driveplayer.engine

import java.nio.ByteBuffer
import kotlin.time.Duration

/**
 * What sound an output takes, and how: interleaved floating-point samples, some time before they are heard.
 *
 * @property sampleRate frames per second.
 * @property channels samples per frame. Of more than two, the first two are left and right and the others stay silent.
 * @property latency how much sound the stream takes as it starts, before the first of it is heard. A playing does not begin
 *   before there is that much and some more: an output that finds less would begin with a hole.
 */
data class StreamSpec(val sampleRate: Int, val channels: Int, val latency: Duration)

/**
 * Something that plays sound at its own pace. [AudioTrackOutput] is the one for Android's own.
 *
 * The output decides the rate and the channels, and the engine converts whatever it plays to them: one stream lasts across
 * all items, which is what lets them follow each other without a gap even when their own rates and channels differ.
 *
 * All calls come from one thread of the engine's. An exception means that the output does not work.
 */
interface AudioOutput {
    /** What the next stream will take. */
    fun spec(): StreamSpec

    /** Opens a stream, not yet running, that takes its sound from [sound], which is as was just stated. */
    fun open(sound: SoundSource): AudioStream
}

/** An open stream of an [AudioOutput]. */
interface AudioStream {
    /** Begins, or goes on, taking sound and playing it. */
    fun start()

    /**
     * Stops playing and taking sound, and keeps what was taken but not heard for the next [start]. [SoundSource.fill] is
     * not called any more once this has returned.
     *
     * The engine stops a stream whenever there is nothing to hear, so a stopped one should use no power.
     */
    fun stop()

    /** Throws away what was taken but not heard. Called only while stopped. */
    fun flush()

    /** Lets go of the device. Called once, in any state, after all other calls. */
    fun close()
}

/** The engine's sound, for an [AudioStream] to take. */
class SoundSource internal constructor(private var address: Long, val spec: StreamSpec) {

    /**
     * Puts the next [frames] frames into [buffer], a direct one in native byte order, from [offset] bytes on, and says how
     * many of them there were: the rest is silence. Neither the buffer's position nor its limit matters or changes.
     *
     * [heardAtNanos] is when the first of these frames will leave the speaker, on [System.nanoTime]. It is the only thing
     * that ties the engine's positions to real time, so they are as good as it is.
     */
    fun fill(buffer: ByteBuffer, offset: Int, frames: Int, heardAtNanos: Long): Int = synchronized(this) {
        if (address == 0L) 0 else Native.fill(address, buffer, offset, frames, heardAtNanos - System.nanoTime())
    }

    /**
     * Says that the stream stopped working on its own. The engine closes it, opens a new one, and goes on about where the
     * listener was: a little of the sound may be skipped or come twice, at most as much as the stream had taken.
     */
    fun streamLost(): Unit = synchronized(this) { if (address != 0L) Native.streamLost(address) }

    internal fun release() {
        val releasing = synchronized(this) { address.also { address = 0L } }
        if (releasing != 0L) Native.releaseSound(releasing)
    }
}
