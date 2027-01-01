package com.keitat.driveplayer.engine

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The output on a real device: that it runs, stops and starts again, and says rightly when its sound is heard. Audible. */
@RunWith(AndroidJUnit4::class)
class AudioTrackOutputTest {

    private val events = LinkedBlockingQueue<EngineEvent>()
    private val engine = PlayerEngine(AudioTrackOutput(), observer = events::add)

    @After fun close() = engine.close()

    @Test
    fun anItemIsAnnouncedWhenItIsHeardAndOverWhenItWasHeard() {
        engine.load(fixture("wav-a.wav"))
        await<EngineEvent.Started>()
        val begun = System.nanoTime()
        awaitPhase(Phase.ENDED)
        assertNear(680.milliseconds, (System.nanoTime() - begun).nanoseconds, within = 60.milliseconds)
    }

    @Test
    fun itemsFollowEachOtherAndTakeAsLongAsTheyAre() {
        val first = engine.load(fixture("flac-a.flac"))
        await<EngineEvent.Started>()
        val begun = System.nanoTime()
        engine.setNext(first, fixture("flac-b.flac"))
        awaitPhase(Phase.ENDED)
        val took = (System.nanoTime() - begun).nanoseconds
        assertNear(1_184.milliseconds, took, within = 60.milliseconds)
    }

    @Test
    fun thePositionKeepsRealTime() {
        engine.load(fixture("wav-a.wav"))
        await<EngineEvent.Started>()
        SystemClock.sleep(150)
        val early = engine.snapshot()
        SystemClock.sleep(300)
        val late = engine.snapshot()
        assertTrue(late.advancing)
        assertNear((late.takenAtNanos - early.takenAtNanos).nanoseconds, late.position - early.position, 30.milliseconds)
    }

    @Test
    fun aPauseHoldsThePositionAndASeekMovesIt() {
        val playing = engine.load(fixture("wav-a.wav"))
        await<EngineEvent.Started>()
        SystemClock.sleep(200)
        engine.pause()
        val paused = engine.snapshot().position
        SystemClock.sleep(300)
        assertEquals(paused, engine.snapshot().position)

        assertTrue(engine.seek(playing, 400.milliseconds))
        engine.play()
        awaitPhase(Phase.ENDED)
        assertNear(680.milliseconds, engine.snapshot().position, 1.milliseconds)
    }

    /** A file of the engine's test media, copied out of the test app. */
    private fun fixture(name: String): ByteOrigin {
        val context = InstrumentationRegistry.getInstrumentation().context
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(target.cacheDir, name)
        context.assets.open(name).use { from -> file.outputStream().use(from::copyTo) }
        return FileOrigin(file)
    }

    private inline fun <reified T : EngineEvent> await(): T {
        while (true) {
            val event = events.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("no ${T::class.simpleName} came")
            if (event is T) return event
        }
    }

    private fun awaitPhase(phase: Phase) {
        while (await<EngineEvent.StateChanged>().phase != phase) Unit
    }

    private fun assertNear(expected: Duration, actual: Duration, within: Duration) =
        assertTrue("$actual instead of $expected", (actual - expected).absoluteValue <= within)
}
