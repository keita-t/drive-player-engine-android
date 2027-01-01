package com.keitat.driveplayer.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds

/** An output that takes sound as fast as it comes, and keeps it. */
internal class RecordingOutput : AudioOutput {

    /** Thrown instead of opening a stream. */
    @Volatile var failure: Exception? = null

    private val heard = ArrayList<Float>()

    fun heard(): FloatArray = synchronized(heard) { heard.toFloatArray() }

    override fun spec() = StreamSpec(44_100, 2, 10.milliseconds)

    override fun open(sound: SoundSource): AudioStream {
        failure?.let { throw it }
        return Stream(sound)
    }

    private inner class Stream(private val sound: SoundSource) : AudioStream {
        private val lock = Any()
        private var running = false
        @Volatile private var closed = false

        private val taking = thread(name = "recording") {
            val buffer = ByteBuffer.allocateDirect(441 * 2 * Float.SIZE_BYTES).order(ByteOrder.nativeOrder())
            while (!closed) {
                val frames = synchronized(lock) { if (running) sound.fill(buffer, 0, 441, System.nanoTime()) else 0 }
                synchronized(heard) { repeat(frames * 2) { heard += buffer.getFloat(it * Float.SIZE_BYTES) } }
                if (frames == 0) Thread.sleep(1)
            }
        }

        override fun start() = synchronized(lock) { running = true }
        override fun stop() = synchronized(lock) { running = false }
        override fun flush() = Unit
        override fun close() {
            closed = true
            taking.join()
        }
    }
}
