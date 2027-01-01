package com.keitat.driveplayer.engine

import android.content.ContentResolver
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** The bytes of a file the app can open by its path. */
class FileOrigin(private val file: File) : ByteOrigin {
    override fun source(): ByteSource = DescriptorSource {
        Window(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, -1)
    }
}

/**
 * The bytes behind a URI that the platform resolves: `content://`, `android.resource://` or `file://`.
 *
 * The provider has to hand out a file it can be read at any position of, as the media store and local document providers
 * do. Media that a provider streams as it is fetched needs a [ByteSource] of its own.
 */
class ContentOrigin(private val resolver: ContentResolver, private val uri: Uri) : ByteOrigin {
    override fun source(): ByteSource = DescriptorSource {
        val asset = resolver.openAssetFileDescriptor(uri, "r") ?: throw IOException("the provider has nothing for $uri")
        // An asset can be a part of a larger file.
        Window(asset.parcelFileDescriptor, asset.startOffset, asset.declaredLength)
    }
}

/** A part of an open file, or all of it from [start] on when [length] is negative. */
private class Window(val file: ParcelFileDescriptor, val start: Long, val length: Long)

/** Reads from a file descriptor by position, which leaves the descriptor's own position alone. */
private class DescriptorSource(private val openWindow: () -> Window) : ByteSource {

    private var window: Window? = null

    override fun open(): Long {
        val window = openWindow()
        this.window = window
        if (window.length >= 0) return window.length
        val size = window.file.statSize
        if (size < 0) throw IOException("the file has no size: it cannot be read at any position")
        return size - window.start
    }

    override fun readAt(position: Long, buffer: ByteBuffer): Int {
        val window = window ?: throw IOException("the file is not open")
        try {
            return Os.pread(window.file.fileDescriptor, buffer, window.start + position)
        } catch (error: ErrnoException) {
            throw IOException(error)
        }
    }

    override fun close() {
        window?.file?.close()
        window = null
    }
}
