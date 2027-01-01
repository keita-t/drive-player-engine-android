package com.keitat.driveplayer.engine

import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Kotlin API and the way through the native half and back, with an output that keeps the sound. What the engine makes of
 * all this is tested with the engine itself.
 */
class PlayerEngineTest {

    private val output = RecordingOutput()
    private val events = LinkedBlockingQueue<EngineEvent>()
    private val engine = PlayerEngine(output, observer = events::add)

    @After fun close() = engine.close()

    @Test
    fun `two halves of a recording are heard as one`() {
        val first = engine.load(Fixture("flac-a.flac"))
        val opened = await<EngineEvent.Opened>()
        assertEquals(first, opened.playing)
        assertEquals(MediaInfo("flac", "flac", 44_100, 2, 16, opened.info.bitRate, opened.info.duration, true), opened.info)
        assertEquals(FIRST_HALF_LENGTH, opened.info.duration)

        val second = engine.setNext(first, Fixture("flac-b.flac"))
        assertNotNull(second)
        assertEquals(first, await<EngineEvent.Started>().playing)
        assertEquals(first, await<EngineEvent.Ended>().playing)
        assertEquals(second, await<EngineEvent.Started>().playing)
        awaitPhase(Phase.ENDED)

        val heard = output.heard()
        assertEquals((FIRST_HALF + SECOND_HALF) * 2, heard.size)
        // The left channel, as fixtures/generate.py of the engine has it.
        val worst = (0 until heard.size / 2).maxOf { frame ->
            val t = frame / 44_100.0
            val expected = 0.4 * sin(2 * PI * (300 * t + 1_500 * t * t)) + 0.2 * sin(2 * PI * 110 * t)
            abs(heard[frame * 2] - expected)
        }
        assertTrue("off by $worst", worst < 1.0 / 32_768)
    }

    @Test
    fun `a command holds when it returns`() {
        val playing = engine.load(Fixture("wav-a.wav"), start = 100.milliseconds, play = false)
        assertEquals(playing, engine.snapshot().playing)
        assertFalse(engine.snapshot().playRequested)
        awaitPhase(Phase.READY)
        assertEquals(100.milliseconds, engine.snapshot().position)
        assertEquals(FIRST_HALF_LENGTH, engine.snapshot().duration)

        assertTrue(engine.seek(playing, 500.milliseconds))
        val snapshot = engine.snapshot()
        assertEquals(500.milliseconds, snapshot.position)
        assertFalse(snapshot.advancing)
        assertEquals(snapshot.position, snapshot.positionAt(snapshot.takenAtNanos + 1_000_000_000))

        engine.stop()
        assertEquals(Phase.IDLE, engine.snapshot().phase)
        assertNull(engine.snapshot().playing)
    }

    @Test
    fun `a command about another playing is refused`() {
        val gone = engine.load(Fixture("wav-a.wav"), play = false)
        val playing = engine.load(Fixture("wav-a.wav"), play = false)
        assertNull(engine.setNext(gone, Fixture("wav-b.wav")))
        assertFalse(engine.clearNext(gone))
        assertFalse(engine.seek(gone, 1.seconds))
        assertTrue(engine.clearNext(playing))
    }

    @Test
    fun `what the app throws comes back to it`() {
        val thrown = FileNotFoundException("gone")
        val playing = engine.load({ FailingSource(onOpen = { throw thrown }) })
        val failed = await<EngineEvent.Failed>()
        assertEquals(playing, failed.playing)
        assertEquals(EngineException.Reason.BYTES, failed.error.reason)
        assertSame(thrown, failed.error.cause)

        val atOrigin = IllegalStateException("no source")
        engine.load({ throw atOrigin })
        assertSame(atOrigin, await<EngineEvent.Failed>().error.cause)
    }

    @Test
    fun `what is no media is unsupported`() {
        engine.load(Fixture("manifest.txt"))
        val error = await<EngineEvent.Failed>().error
        assertEquals(EngineException.Reason.UNSUPPORTED, error.reason)
        assertNull(error.cause)
    }

    @Test
    fun `an output that does not work fails the playing, and can be tried again`() {
        val thrown = UnsupportedOperationException("no device")
        output.failure = thrown
        val playing = engine.load(Fixture("wav-a.wav"))
        val error = await<EngineEvent.Failed>().error
        assertEquals(EngineException.Reason.OUTPUT, error.reason)
        assertSame(thrown, error.cause)

        output.failure = null
        assertTrue(engine.seek(playing, 0.seconds))
        assertEquals(playing, await<EngineEvent.Started>().playing)
    }

    @Test
    fun `bytes that are not wanted any more are cancelled and closed once`() {
        val stuck = StuckSource()
        engine.load({ stuck })
        assertTrue(stuck.reading.await(10, TimeUnit.SECONDS))
        engine.load(Fixture("wav-a.wav"))
        await<EngineEvent.Started>()
        awaitPhase(Phase.ENDED)
        engine.close()
        assertEquals(1, stuck.cancelled.get())
        assertEquals(1, stuck.closed.get())
    }

    @Test
    fun `the observer may close the engine, and nothing happens afterwards`() {
        val closed = CountDownLatch(1)
        lateinit var closing: PlayerEngine
        closing = PlayerEngine(RecordingOutput()) { event ->
            if (event is EngineEvent.Started) {
                closing.close()
                closed.countDown()
            }
        }
        closing.load(Fixture("wav-a.wav"))
        assertTrue(closed.await(10, TimeUnit.SECONDS))
        assertNull(closing.snapshot().playing)
        assertNull(closing.setNext(PlayingId(1), Fixture("wav-b.wav")))
        closing.play()
        closing.close()
    }

    /** The next event of a kind, past any others. */
    private inline fun <reified T : EngineEvent> await(): T {
        while (true) {
            val event = events.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("no ${T::class.simpleName} came")
            if (event is T) return event
        }
    }

    private fun awaitPhase(phase: Phase) {
        while (await<EngineEvent.StateChanged>().phase != phase) Unit
    }

    private companion object {
        // Of every recording in the engine's fixtures, in frames.
        const val FIRST_HALF = 30_011
        const val SECOND_HALF = 22_222
        val FIRST_HALF_LENGTH = 680_521_542.nanoseconds
    }
}

/** A file of the engine's test media. */
private class Fixture(private val name: String) : ByteOrigin {
    override fun source() = object : ByteSource {
        private lateinit var file: RandomAccessFile

        override fun open(): Long {
            file = RandomAccessFile(File(System.getProperty("fixtures"), name), "r")
            return file.length()
        }

        override fun readAt(position: Long, buffer: ByteBuffer): Int = file.channel.read(buffer, position)

        override fun close() {
            if (::file.isInitialized) file.close()
        }
    }
}

private class FailingSource(private val onOpen: () -> Long) : ByteSource {
    override fun open() = onOpen()
    override fun readAt(position: Long, buffer: ByteBuffer) = throw IOException("it is not open")
}

/** Bytes that never come, until they are cancelled. */
private class StuckSource : ByteSource {
    val reading = CountDownLatch(1)
    val cancelled = AtomicInteger()
    val closed = AtomicInteger()
    private val release = CountDownLatch(1)

    override fun open() = 1_000L

    override fun readAt(position: Long, buffer: ByteBuffer): Int {
        reading.countDown()
        release.await()
        throw IOException("cancelled")
    }

    override fun cancel() {
        cancelled.incrementAndGet()
        release.countDown()
    }

    override fun close() {
        closed.incrementAndGet()
    }
}
