package com.keitat.driveplayer.engine

import java.nio.ByteBuffer
import java.util.IdentityHashMap
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Everything the native half calls (`native/src/host.rs`), by name: an engine's way to the app that uses it.
 *
 * That the app's own classes are only called from here is what lets it rename them, and the interfaces they implement, as it
 * likes. This class and [Native] keep their names (`consumer-rules.pro`).
 */
@Suppress("unused")
internal class Bridge(private val output: AudioOutput, private val observer: EngineObserver) {

    // Bytes.

    fun newSource(origin: ByteOrigin): ByteSource = origin.source()
    fun openBytes(source: ByteSource): Long = source.open()
    fun readBytes(source: ByteSource, position: Long, buffer: ByteBuffer): Int = source.readAt(position, buffer)
    fun cancelBytes(source: ByteSource): Unit = source.cancel()
    fun closeBytes(source: ByteSource): Unit = source.close()

    // Output.

    private lateinit var spec: StreamSpec

    /** The sound source of each open stream, to be given back with it. */
    private val sounds = IdentityHashMap<AudioStream, SoundSource>()

    fun outputSpec(): LongArray {
        spec = output.spec()
        return longArrayOf(spec.sampleRate.toLong(), spec.channels.toLong(), spec.latency.inWholeNanoseconds)
    }

    fun openStream(address: Long): AudioStream {
        val sound = SoundSource(address, spec)
        try {
            return output.open(sound).also { sounds[it] = sound }
        } catch (error: Throwable) {
            sound.release()
            throw error
        }
    }

    // The native half knows the operations by their numbers.
    fun operateStream(stream: AudioStream, operation: Int): Unit = when (operation) {
        0 -> stream.start()
        1 -> stream.stop()
        2 -> stream.flush()
        else -> try {
            stream.close()
        } finally {
            sounds.remove(stream)?.release()
        }
    }

    // Events.

    fun opened(
        playing: Long,
        container: String,
        codec: String,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        bitRate: Long,
        frames: Long,
        exact: Boolean,
    ) {
        // Rounded up to the nanosecond, as the engine does it for the snapshots: the two are to be equal.
        fun durationOf(frames: Long) =
            (frames / sampleRate).seconds + ceilDiv(frames % sampleRate * 1_000_000_000, sampleRate).nanoseconds
        val info = MediaInfo(
            container = container,
            codec = codec,
            sampleRate = sampleRate,
            channels = channels,
            bitsPerSample = bitsPerSample.takeIf { it >= 0 },
            bitRate = bitRate.takeIf { it >= 0 },
            duration = frames.takeIf { it >= 0 }?.let(::durationOf),
            durationIsExact = exact,
        )
        tell(EngineEvent.Opened(PlayingId(playing), info))
    }

    private fun ceilDiv(a: Long, b: Int): Long = (a + b - 1) / b

    fun started(playing: Long): Unit = tell(EngineEvent.Started(PlayingId(playing)))

    fun ended(playing: Long): Unit = tell(EngineEvent.Ended(PlayingId(playing)))

    fun failed(playing: Long, reason: Int, message: String, cause: Throwable?) {
        val error = EngineException(EngineException.Reason.entries[reason], message, cause)
        tell(EngineEvent.Failed(PlayingId(playing), error))
    }

    fun stateChanged(phase: Int, playRequested: Boolean): Unit =
        tell(EngineEvent.StateChanged(Phase.entries[phase], playRequested))

    /** An observer that throws is a mistake in the app, which is to hear of it as of any other on a thread of its own. */
    private fun tell(event: EngineEvent) {
        try {
            observer.onEvent(event)
        } catch (error: Throwable) {
            val thread = Thread.currentThread()
            thread.uncaughtExceptionHandler?.uncaughtException(thread, error)
        }
    }
}
