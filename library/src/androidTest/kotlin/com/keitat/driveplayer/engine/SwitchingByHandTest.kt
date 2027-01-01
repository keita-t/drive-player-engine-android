package com.keitat.driveplayer.engine

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val TAG = "SwitchingByHand"

private const val RATE = 44_100

/** The notes from C to C, each for half a second. */
private val SCALE = doubleArrayOf(261.63, 293.66, 329.63, 349.23, 392.0, 440.0, 493.88, 523.25)
private const val NOTE_FRAMES = RATE / 2

/** A difference between two looks at the position that is more than how it is measured. */
private val JUMP = 30.milliseconds

/** For how long the position may wait before that is worth a word. */
private val STANDSTILL = 60.milliseconds

/** Ways for the sound of a call, which music never takes. */
private val FOR_CALLS = setOf(AudioDeviceInfo.TYPE_TELEPHONY, AudioDeviceInfo.TYPE_BLUETOOTH_SCO)

/**
 * **For someone who listens**, and not for a machine: a scale is played while they plug headphones in and out and connect
 * speakers (`./build.sh switch-test`). Where the sound skips a note is missing, and where it comes twice a note is repeated;
 * nobody but them can tell. What the engine says about the position meanwhile is written to the log.
 */
@RunWith(AndroidJUnit4::class)
class SwitchingByHandTest {

    private val arguments = InstrumentationRegistry.getArguments()
    private val begun = System.nanoTime()

    @Test
    fun aScaleIsPlayedWhileTheOutputIsSwitched() {
        assumeTrue("somebody has to listen", arguments.getString("byHand") == "true")
        val seconds = arguments.getString("seconds")?.toInt() ?: 60
        val streams = AtomicInteger()
        val output = AudioTrackOutput()
        val counted = object : AudioOutput by output {
            override fun open(sound: SoundSource): AudioStream {
                if (streams.incrementAndGet() > 1) say("the stream broke, and another one is opened")
                return output.open(sound)
            }
        }
        val audio = InstrumentationRegistry.getInstrumentation().targetContext
            .getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audio.registerAudioDeviceCallback(Devices(), Handler(Looper.getMainLooper()))

        val engine = PlayerEngine(counted, observer = { event ->
            if (event is EngineEvent.Failed) say("it failed: ${event.error}")
        })
        engine.use {
            engine.setVolume(arguments.getString("volume")?.toFloat() ?: 1f)
            // In two halves, so that there is a seam, too.
            val half = seconds / 2
            val first = engine.load(scale(0, half))
            engine.setNext(first, scale(half, seconds - half))
            say("a scale is played for $seconds seconds")
            val last = watch(engine) { playing -> if (playing == first) Duration.ZERO else half.seconds }
            say("it is over, with ${streams.get()} stream(s)")
            assertEquals(Phase.ENDED, last.phase)
        }
    }

    /** Looks at the position until playback is over, and tells of everything that is not as it should be. */
    private fun watch(engine: PlayerEngine, startOf: (PlayingId?) -> Duration): Snapshot {
        var last = engine.snapshot()
        var stoodSince: Long? = null
        while (true) {
            Thread.sleep(20)
            val now = engine.snapshot()
            if (now.phase == Phase.ENDED || now.phase == Phase.FAILED) return now
            val at = startOf(now.playing) + now.position
            if (now.phase != last.phase) say("${now.phase} at ${at.inSeconds()}")

            val jump = at - (startOf(last.playing) + last.positionAt(now.takenAtNanos))
            if (last.playing == now.playing && jump.absoluteValue >= JUMP) {
                say("the position jumps by ${jump.inWholeMilliseconds} ms, to ${at.inSeconds()}")
            }
            if (now.advancing) {
                val stood = stoodSince?.let { (now.takenAtNanos - it).nanoseconds } ?: Duration.ZERO
                if (stood >= STANDSTILL) say("the position stood still for ${stood.inWholeMilliseconds} ms, at ${at.inSeconds()}")
                stoodSince = null
            } else {
                stoodSince = stoodSince ?: now.takenAtNanos
            }
            last = now
        }
    }

    private fun Duration.inSeconds() = "%.2f s".format(inWholeMilliseconds / 1_000.0)

    private fun say(what: String) {
        Log.i(TAG, "%6.2f  %s".format((System.nanoTime() - begun) / 1e9, what))
    }

    private inner class Devices : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(devices: Array<AudioDeviceInfo>) = tell("there is", devices)
        override fun onAudioDevicesRemoved(devices: Array<AudioDeviceInfo>) = tell("gone is", devices)

        private fun tell(what: String, devices: Array<AudioDeviceInfo>) {
            devices.filter { it.isSink && it.type !in FOR_CALLS }.map(::nameOf).distinct().forEach { say("$what the $it") }
        }

        private fun nameOf(device: AudioDeviceInfo) = when (device.type) {
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "speaker"
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "headphones"
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB device"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth device"
            else -> "device of type ${device.type}"
        }
    }

    /** The scale from second [from] on, as a WAV file in memory. */
    private fun scale(from: Int, seconds: Int): ByteOrigin {
        val size = seconds * RATE * 4
        val file = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN)
        file.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16)
        file.putShort(1).putShort(2).putInt(RATE).putInt(RATE * 4).putShort(4).putShort(16)
        file.put("data".toByteArray()).putInt(size)
        for (frame in from * RATE until (from + seconds) * RATE) {
            val time = (frame % NOTE_FRAMES) / RATE.toDouble()
            // Each note begins softly enough not to click, and fades, so that one can be told from the next.
            val loudness = 0.4 * min(1.0, time / 0.005) * exp(-4 * time)
            val sample = (loudness * sin(2 * PI * SCALE[frame / NOTE_FRAMES % SCALE.size] * time) * 32_767).roundToInt()
            file.putShort(sample.toShort()).putShort(sample.toShort())
        }
        return ByteOrigin { InMemory(file.array()) }
    }

    private class InMemory(private val bytes: ByteArray) : ByteSource {
        override fun open(): Long = bytes.size.toLong()

        override fun readAt(position: Long, buffer: ByteBuffer): Int {
            val count = min(buffer.remaining(), bytes.size - position.toInt())
            buffer.put(bytes, position.toInt(), count)
            return count
        }
    }
}
