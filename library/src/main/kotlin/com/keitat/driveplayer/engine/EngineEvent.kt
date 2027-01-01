package com.keitat.driveplayer.engine

import kotlin.time.Duration

/** Is told what happens. Called on a thread of the engine's, one event at a time and in their order. */
fun interface EngineObserver {
    fun onEvent(event: EngineEvent)
}

/**
 * Something that happened. Where a playing is is not among the events, since it changes all the time:
 * [PlayerEngine.snapshot] says it whenever someone wants to know.
 */
sealed interface EngineEvent {

    /**
     * The media of a playing has been opened, the current one's or the next one's. Once more when it had to be opened again:
     * after a failure, and for the next one after a seek that came when its sound was being prepared already.
     */
    data class Opened(val playing: PlayingId, val info: MediaInfo) : EngineEvent

    /** The first sound of a playing is being heard, and it is the current one now. Once per playing. */
    data class Started(val playing: PlayingId) : EngineEvent

    /**
     * The last sound of a playing has been heard. If another one was to follow, that one's [Started] comes right after.
     */
    data class Ended(val playing: PlayingId) : EngineEvent

    /**
     * A playing cannot go on: the current one, after everything there was of it has been heard, or the one that was to come
     * next, which then does not come. That is told as soon as it is known, so that something else can come instead.
     */
    data class Failed(val playing: PlayingId, val error: EngineException) : EngineEvent

    /** The state changed, as in [Snapshot.phase] and [Snapshot.playRequested]. */
    data class StateChanged(val phase: Phase, val playRequested: Boolean) : EngineEvent
}

/**
 * What a media turned out to be once it was opened.
 *
 * @property container / [codec] by the names FFmpeg has for them.
 * @property sampleRate / [channels] as they come out of the decoder.
 * @property bitsPerSample the size of a sample as it was coded, where that means anything: a lossy codec has none.
 * @property bitRate bits per second, where the media states it or it follows from the size.
 * @property duration how long it is, or null while that is not known.
 * @property durationIsExact whether the media states its length. Otherwise it is estimated, and can be off by seconds.
 */
data class MediaInfo(
    val container: String,
    val codec: String,
    val sampleRate: Int,
    val channels: Int,
    val bitsPerSample: Int?,
    val bitRate: Long?,
    val duration: Duration?,
    val durationIsExact: Boolean,
)

/**
 * Why a playing failed.
 *
 * @property cause what the app's own [ByteSource] or [AudioOutput] threw, if it comes from there.
 */
class EngineException internal constructor(val reason: Reason, message: String, cause: Throwable?) :
    Exception(message, cause) {

    // The native half knows these by their order (`host::reason`).
    enum class Reason {
        /** The bytes could not be read. */
        BYTES,

        /** The media is not in a format that is played, or has no audio. */
        UNSUPPORTED,

        /** The bytes are not what their format says they are. */
        DAMAGED,

        /** There is no output to play on. */
        OUTPUT,
    }
}
