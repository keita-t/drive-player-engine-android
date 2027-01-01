package com.keitat.driveplayer.engine

import java.io.IOException
import java.nio.ByteBuffer

/**
 * Where the bytes of an item come from: makes a [ByteSource] for each playing of it.
 *
 * [FileOrigin] and [ContentOrigin] are for what Android itself can open. An app that gets its media from elsewhere, or
 * through a cache of its own, implements this.
 */
fun interface ByteOrigin {
    /** A new source for the item's bytes. It is not to connect to anything yet ([ByteSource.open] does). */
    fun source(): ByteSource
}

/**
 * The bytes of one media file, read by position.
 *
 * Everything that may take long happens in [open] and [readAt], on threads of the engine that wait for nothing else. So a
 * source may block for as long as its bytes need. What it throws is a failure and never the end: the engine stops at the
 * sound it has, and reports the playing as failed, with the exception as the cause.
 */
interface ByteSource {
    /** Connects to the bytes and says how many there are. Called once, before the first read. */
    @Throws(IOException::class)
    fun open(): Long

    /**
     * Reads from [position] on into [buffer], which is a direct one and may not be kept, and says how many bytes that was:
     * at least one, unless [position] is at the end. Called by one thread at a time.
     */
    @Throws(IOException::class)
    fun readAt(position: Long, buffer: ByteBuffer): Int

    /**
     * Makes the call that is waiting, and every later one, fail at once.
     *
     * Called from another thread than the one that reads, when the playing is not wanted any more, and possibly from the
     * main thread: it may not block. A source that can wait on a network has to answer it, since until the read returns the
     * item that replaces this one cannot be heard. One that reads from a local file has nothing to do.
     */
    fun cancel() {}

    /** Lets go of everything. Called once, after all other calls. */
    fun close() {}
}
