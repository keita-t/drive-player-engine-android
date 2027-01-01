package com.keitat.driveplayer.engine

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Duration.Companion.seconds

/**
 * **Plays one item after the other, without a gap between them.**
 *
 * There is a *current* playing, and there can be a *next* one: [load] makes an item the current one, and [setNext] says
 * what follows it. When the current one has been heard to its end, the next one is already being heard, and is the current
 * one from then on; the [observer][EngineObserver] is told ([EngineEvent.Started]) and says what comes next again. Lists,
 * their order, shuffling and repeating are the app's.
 *
 * ### What a call promises
 *
 * Every call takes effect before it returns: a [snapshot] right after a [seek] is at the target, and a [setNext] that
 * returned a playing decides what is heard. No call waits for bytes, for a decoder or for the output, so all of them may
 * come from the main thread, and from within the observer.
 *
 * ### What it leaves to the app
 *
 * Audio focus, the noisy broadcast, a media session and a service that keeps the process alive. They are policies of an
 * app, and each of them comes down to [play] and [pause] here.
 *
 * An engine has to be [closed][close]. It opens the output when there is something to play, and not before.
 */
class PlayerEngine(
    output: AudioOutput,
    config: EngineConfig = EngineConfig(),
    observer: EngineObserver,
) : AutoCloseable {

    /** Guards [address]: the engine must not go away under a call, and a call is never long. */
    private val lock = Any()

    private var address = Native.create(
        Bridge(output, observer),
        config.buffer.inWholeNanoseconds,
        config.startBuffer.inWholeNanoseconds,
        config.resumeBuffer.inWholeNanoseconds,
        config.prepareAhead.inWholeNanoseconds,
    )

    /** Calls the engine, or answers [closed] once there is none any more. */
    private inline fun <T> call(closed: T, call: (Long) -> T): T =
        synchronized(lock) { if (address == 0L) closed else call(address) }

    /**
     * Makes an item the current one, in place of everything there was, and says which playing that is. With [play] it is
     * heard as soon as it can be; without, it gets ready and waits.
     *
     * It begins at [start], or at its head if that lies past its end.
     */
    fun load(origin: ByteOrigin, start: Duration = Duration.ZERO, play: Boolean = true): PlayingId =
        PlayingId(call(0L) { Native.load(it, origin, start.inWholeNanoseconds, play) })

    /**
     * Says what follows the playing [after], which has to be the current one, and which playing that will be.
     *
     * It replaces what was said before. That is possible until the very end of [after], even though the sound of what was
     * to follow has long been prepared. Once that is being played this is refused with null, and the observer hears that
     * [after] is over. After a playing that has [ended][Phase.ENDED] the item follows at once.
     */
    fun setNext(after: PlayingId, origin: ByteOrigin, start: Duration = Duration.ZERO): PlayingId? =
        call(0L) { Native.setNext(it, after.value, origin, start.inWholeNanoseconds) }.takeIf { it != 0L }?.let(::PlayingId)

    /** Lets nothing follow the playing [after]. False under the conditions under which [setNext] is refused. */
    fun clearNext(after: PlayingId): Boolean = call(false) { Native.clearNext(it, after.value) }

    /** Plays whatever is current, as soon as it can be heard. */
    fun play(): Unit = call(Unit) { Native.play(it) }

    /** Keeps whatever is current from being heard. What comes next waits, too. */
    fun pause(): Unit = call(Unit) { Native.pause(it) }

    /**
     * Goes on with the playing [playing] from [position], or from its end if that is past it. A playing that failed is
     * tried again from there. False, and without effect, if it is not the current one (any more).
     */
    fun seek(playing: PlayingId, position: Duration): Boolean =
        call(false) { Native.seek(it, playing.value, position.inWholeNanoseconds) }

    /** Lets go of everything there is to play. */
    fun stop(): Unit = call(Unit) { Native.stop(it) }

    /** Plays at [volume]: 1 is the sound as it is, 0 is silence. Applies to everything until it is set again. */
    fun setVolume(volume: Float): Unit = call(Unit) { Native.setVolume(it, volume) }

    /** Where playback is now. */
    fun snapshot(): Snapshot {
        val values = LongArray(Native.SNAPSHOT_SIZE)
        call(Unit) { Native.snapshot(it, values) }
        val now = System.nanoTime()
        return Snapshot(
            playing = values[Native.PLAYING].takeIf { it != 0L }?.let(::PlayingId),
            phase = Phase.entries[values[Native.PHASE].toInt()],
            playRequested = values[Native.PLAY_REQUESTED] != 0L,
            position = values[Native.POSITION].nanoseconds,
            advancing = values[Native.ADVANCING] != 0L,
            buffered = values[Native.BUFFERED].nanoseconds,
            duration = values[Native.DURATION].takeIf { it > 0L }?.nanoseconds,
            takenAtNanos = now - values[Native.AGE],
        )
    }

    /**
     * Ends playback and lets go of the output and of every byte source. Returns when all of it is done and the observer is
     * not called any more, unless the observer itself is the caller. Calls after this do nothing.
     */
    override fun close() {
        val closing = synchronized(lock) { address.also { address = 0L } }
        // Outside the lock: the observer may be in the middle of a call.
        if (closing != 0L) Native.destroy(closing)
    }
}

/**
 * One playing of one item. The same item played again, by a repeat or because it is in a list twice, is another playing.
 * Commands and events that are about a playing name it, so that neither can be taken for another one's when items follow
 * each other while they are on their way.
 */
@JvmInline
value class PlayingId internal constructor(val value: Long)

/**
 * How much is prepared in advance, and when. More in advance means fewer wake-ups and more memory: a second of stereo sound
 * at 48 kHz takes 384 kB.
 *
 * @property buffer how much finished sound is kept at least. It is refilled in one go when half of it is used up, and in
 *   between no decoder runs.
 * @property startBuffer how much of it has to be there for a playing to begin.
 * @property resumeBuffer how much of it has to be there to go on after the bytes did not keep up.
 * @property prepareAhead how long before the end of an item the next one is opened.
 */
data class EngineConfig(
    val buffer: Duration = 5.seconds,
    val startBuffer: Duration = 200.milliseconds,
    val resumeBuffer: Duration = 1.seconds,
    val prepareAhead: Duration = 20.seconds,
)

/** What state the current playing is in. Whether it is heard also depends on [Snapshot.playRequested]. */
// The native half knows these by their order (`host::phase_number`).
enum class Phase {
    /** There is none. */
    IDLE,

    /** It cannot be heard yet, or not for the moment: it is being opened, or its bytes do not keep up. */
    BUFFERING,

    /** It can be heard. */
    READY,

    /** It has been heard to its end, and nothing followed it. */
    ENDED,

    /** It cannot go on. [PlayerEngine.seek] tries again. */
    FAILED,
}

/**
 * Where playback is, at one moment.
 *
 * @property playing the current playing.
 * @property phase the state it is in.
 * @property playRequested whether it is to be heard whenever it can be: between a [PlayerEngine.play] and a
 *   [PlayerEngine.pause].
 * @property position the position in the media that was heard at that moment. After a seek it is the target until sound
 *   comes from there.
 * @property advancing whether the position moves on from here with real time ([positionAt]): sound of the current playing is
 *   being heard right now, and not only about to be.
 * @property buffered the position up to which the sound is ready to be heard, whatever happens to the bytes.
 * @property duration how long the media is, as far as is known.
 * @property takenAtNanos the moment, on [System.nanoTime].
 */
data class Snapshot(
    val playing: PlayingId?,
    val phase: Phase,
    val playRequested: Boolean,
    val position: Duration,
    val advancing: Boolean,
    val buffered: Duration,
    val duration: Duration?,
    val takenAtNanos: Long,
) {
    /**
     * The position at another moment, if nothing happens until then. With this a progress bar can be drawn for every frame
     * of the display from one snapshot, as long as it is [advancing] and the observer is not told anything.
     *
     * If it is not, although the playing is [Phase.READY] and to be heard, its sound is about to come: after a start, a
     * seek, a pause or an interruption. No event tells when that is, so ask for another snapshot shortly.
     */
    fun positionAt(nanoTime: Long): Duration {
        if (!advancing) return position
        val moved = position + (nanoTime - takenAtNanos).nanoseconds
        return if (duration != null) minOf(moved, duration) else moved
    }
}
