package com.keitat.driveplayer.engine

import android.net.Uri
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
        val announced = System.nanoTime()
        val begun = heardSince()
        awaitPhase(Phase.ENDED)
        assertNear(680.milliseconds, (System.nanoTime() - begun).nanoseconds, within = 40.milliseconds)

        // The device says only later when the first sound was heard. Until then a guess has to do, which is rather too late
        // than too early.
        val late = (announced - begun).nanoseconds
        assertTrue("announced $late after it was heard", late in (-20).milliseconds..100.milliseconds)
    }

    @Test
    fun itemsFollowEachOtherAndTakeAsLongAsTheyAre() {
        val first = engine.load(fixture("flac-a.flac"))
        engine.setNext(first, fixture("flac-b.flac"))
        await<EngineEvent.Started>()
        val begun = heardSince()
        awaitPhase(Phase.ENDED)
        assertNear(1_184.milliseconds, (System.nanoTime() - begun).nanoseconds, within = 40.milliseconds)
    }

    @Test
    fun whatThePlatformOpensByItsUriIsPlayed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        engine.load(ContentOrigin(context.contentResolver, Uri.fromFile(file("flac-a.flac"))))
        assertEquals("flac", await<EngineEvent.Opened>().info.codec)
        awaitPhase(Phase.ENDED)

        engine.load(ContentOrigin(context.contentResolver, Uri.parse("content://nobody.has.this/1")))
        assertEquals(EngineException.Reason.BYTES, await<EngineEvent.Failed>().error.reason)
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
    fun thePositionAdvancesAgainOnceTheSoundAfterASeekIsHeard() {
        val playing = engine.load(fixture("wav-a.wav"))
        await<EngineEvent.Started>()
        SystemClock.sleep(200)
        assertTrue(engine.seek(playing, 100.milliseconds))
        val sought = System.nanoTime()
        assertEquals(false, engine.snapshot().advancing)
        while (!engine.snapshot().advancing) {
            assertTrue("it does not go on", System.nanoTime() - sought < 1_000_000_000)
            SystemClock.sleep(5)
        }
        val early = engine.snapshot()
        SystemClock.sleep(100)
        val late = engine.snapshot()
        // When the sound began is a guess until the device states it, which may be between the two. The guess is too late by up
        // to 60 ms on the device this was measured on, and the position then makes up for that.
        assertNear(early.positionAt(late.takenAtNanos), late.position, 70.milliseconds)
        awaitPhase(Phase.ENDED)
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

    /** When the item that just began was heard, which is known exactly once the device has stated it. */
    private fun heardSince(): Long {
        SystemClock.sleep(450)
        val now = engine.snapshot()
        return now.takenAtNanos - now.position.inWholeNanoseconds
    }

    private fun fixture(name: String): ByteOrigin = FileOrigin(file(name))

    /** A file of the engine's test media, copied out of the test app. */
    private fun file(name: String): File {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val file = File(instrumentation.targetContext.cacheDir, name)
        instrumentation.context.assets.open(name).use { from -> file.outputStream().use(from::copyTo) }
        return file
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
