package com.keitat.driveplayer.engine

import java.nio.ByteBuffer

/**
 * The functions of the native half (`native/src/native.rs`). Times are in nanoseconds, a playing of 0 is none.
 *
 * The first argument of each is the address of an engine or of a sound source. Whoever passes one sees to it that it was
 * not given back to [destroy] or [releaseSound].
 */
internal object Native {

    init {
        System.loadLibrary("drive_player_engine_jni")
    }

    @JvmStatic
    external fun create(bridge: Bridge, buffer: Long, startBuffer: Long, resumeBuffer: Long, prepareAhead: Long): Long
    @JvmStatic external fun destroy(engine: Long)
    @JvmStatic external fun load(engine: Long, origin: ByteOrigin, start: Long, play: Boolean): Long
    @JvmStatic external fun setNext(engine: Long, after: Long, origin: ByteOrigin, start: Long): Long
    @JvmStatic external fun clearNext(engine: Long, after: Long): Boolean
    @JvmStatic external fun seek(engine: Long, playing: Long, position: Long): Boolean
    @JvmStatic external fun play(engine: Long)
    @JvmStatic external fun pause(engine: Long)
    @JvmStatic external fun stop(engine: Long)
    @JvmStatic external fun setVolume(engine: Long, volume: Float)
    @JvmStatic external fun snapshot(engine: Long, into: LongArray)

    @JvmStatic external fun fill(sound: Long, buffer: ByteBuffer, offset: Int, frames: Int, heardIn: Long): Int
    @JvmStatic external fun streamLost(sound: Long)
    @JvmStatic external fun releaseSound(sound: Long)

    // What [snapshot] puts where.
    const val PLAYING = 0
    const val PHASE = 1
    const val PLAY_REQUESTED = 2
    const val POSITION = 3
    const val ADVANCING = 4
    const val BUFFERED = 5
    const val DURATION = 6
    const val AGE = 7
    const val SNAPSHOT_SIZE = 8
}
