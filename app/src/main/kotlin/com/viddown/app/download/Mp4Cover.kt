package com.viddown.app.download

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Writes a JPEG as the cover art (moov/udta/meta/ilst/covr) of an MP4 file, in place and without touching the media data:
 * the rebuilt "moov" goes to the end of the file and the old one becomes "free" space, so no chunk offset changes.
 */
object Mp4Cover {
    private class Box(val type: String, val start: Long, val size: Long)

    private const val MAX_MOOV = 64L * 1024 * 1024

    /** False (and the file unchanged) for anything that is not a plain, unfragmented MP4. */
    fun write(file: File, jpeg: ByteArray): Boolean = RandomAccessFile(file, "rw").use { raf ->
        val length = raf.length()
        val boxes = mutableListOf<Box>()
        var at = 0L
        while (at + 8 <= length) {
            raf.seek(at)
            var size = raf.readInt().toLong() and 0xFFFFFFFFL
            val type = ByteArray(4).also { raf.readFully(it) }.toString(Charsets.ISO_8859_1)
            if (size == 1L) size = raf.readLong()
            if (size < 8 || size > length - at) return false
            boxes += Box(type, at, size)
            at += size
        }
        if (at != length || boxes.any { it.type == "moof" }) return false
        val moov = boxes.singleOrNull { it.type == "moov" } ?: return false
        if (moov.size > MAX_MOOV) return false
        val old = ByteArray(moov.size.toInt()).also { raf.seek(moov.start); raf.readFully(it) }
        if (ByteBuffer.wrap(old).int != old.size) return false // 64-bit header: not produced for a moov in practice
        val rebuilt = rebuild(old.copyOfRange(8, old.size), jpeg) ?: return false
        try {
            raf.seek(length)
            raf.write(box("moov", rebuilt))
        } catch (e: java.io.IOException) {
            raf.setLength(length)
            throw e
        }
        // Last step: until here the old index is still the one that counts.
        raf.seek(moov.start + 4)
        raf.write("free".toByteArray(Charsets.ISO_8859_1))
        true
    }

    private fun rebuild(moov: ByteArray, jpeg: ByteArray): ByteArray? {
        val cover = box("covr", box("data", int(13) + int(0) + jpeg)) // 13 = JPEG
        return replaceChild(moov, "udta") { udta ->
            replaceChild(udta ?: ByteArray(0), "meta") { meta ->
                // ISO "meta" starts with version/flags; the QuickTime form goes straight to "hdlr".
                val quickTime = meta != null && meta.size >= 8 && String(meta, 4, 4, Charsets.ISO_8859_1) == "hdlr"
                val head = if (quickTime) ByteArray(0) else int(0)
                val children = meta?.copyOfRange(head.size, meta.size) ?: box(
                    "hdlr",
                    int(0) + int(0) + "mdirappl".toByteArray(Charsets.ISO_8859_1) + ByteArray(9),
                )
                replaceChild(children, "ilst") { ilst -> replaceChild(ilst ?: ByteArray(0), "covr") { cover.copyOfRange(8, cover.size) } }
                    ?.let { head + it }
            }
        }
    }

    /** [parent]'s children with the payload of the child [type] replaced (or appended). Null when [parent] cannot be read. */
    private fun replaceChild(parent: ByteArray, type: String, change: (ByteArray?) -> ByteArray?): ByteArray? {
        val out = ByteArrayOutputStream()
        var at = 0
        var done = false
        while (at + 8 <= parent.size) {
            val size = ByteBuffer.wrap(parent, at, 4).int
            if (size < 8 || size > parent.size - at) return null
            if (!done && String(parent, at + 4, 4, Charsets.ISO_8859_1) == type) {
                out.write(box(type, change(parent.copyOfRange(at + 8, at + size)) ?: return null))
                done = true
            } else {
                out.write(parent, at, size)
            }
            at += size
        }
        // QuickTime allows a few zero bytes after the last child of "udta"; they are dropped.
        if (!done) out.write(box(type, change(null) ?: return null))
        return out.toByteArray()
    }

    private fun int(value: Int): ByteArray = ByteBuffer.allocate(4).putInt(value).array()

    private fun box(type: String, payload: ByteArray): ByteArray =
        int(payload.size + 8) + type.toByteArray(Charsets.ISO_8859_1) + payload
}
