package com.viddown.engine.ytdlp

import java.io.ByteArrayOutputStream
import java.util.Locale

/** Turns SRT/VTT text into a Matroska subtitle file, which the bundled FFmpeg can stream-copy (it cannot read SRT or VTT). */
internal object SubtitleMks {
    private val timing = Regex("""((?:\d+:)?\d\d:\d\d[.,]\d{3})\s*-->\s*((?:\d+:)?\d\d:\d\d[.,]\d{3})""")
    private val tag = Regex("<[^>]*>")

    private fun millis(t: String): Long {
        val p = t.replace(',', '.').split(':')
        return p.dropLast(1).fold(0L) { a, v -> a * 60 + v.toLong() } * 60_000 + Math.round(p.last().toDouble() * 1000)
    }

    /** null when [text] holds no usable cue. */
    fun convert(text: String, lang: String): ByteArray? {
        val clusters = ByteArrayOutputStream()
        for (block in text.replace("\r", "").split(Regex("\n[ \t]*\n"))) {
            val lines = block.lines()
            val at = lines.indexOfFirst { timing.containsMatchIn(it) }
            if (at < 0) continue
            val m = timing.find(lines[at]) ?: continue
            val start = millis(m.groupValues[1])
            val length = millis(m.groupValues[2]) - start
            val body = lines.drop(at + 1).joinToString("\n") { it.replace(tag, "") }
                .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ").replace("&amp;", "&").trim()
            if (body.isEmpty() || length <= 0) continue
            val frame = byteArrayOf(0x81.toByte(), 0, 0, 0) + body.toByteArray()
            clusters.write(el(0x1F43B675, num(0xE7, start) + el(0xA0, el(0xA1, frame) + num(0x9B, length))))
        }
        if (clusters.size() == 0) return null
        val iso = runCatching { Locale(lang.substringBefore('-')).isO3Language }.getOrNull()?.ifEmpty { null } ?: "und"
        val header = el(0x1A45DFA3, num(0x4286, 1) + num(0x42F7, 1) + num(0x42F2, 4) + num(0x42F3, 8) +
            str(0x4282, "matroska") + num(0x4287, 4) + num(0x4285, 2))
        val info = el(0x1549A966, num(0x2AD7B1, 1_000_000) + str(0x4D80, "VidDown") + str(0x5741, "VidDown"))
        val track = el(0xAE, num(0xD7, 1) + num(0x73C5, 1) + num(0x83, 0x11) + str(0x86, "S_TEXT/UTF8") + str(0x22B59C, iso))
        return header + el(0x18538067, info + el(0x1654AE6B, track) + clusters.toByteArray())
    }

    private fun bytes(v: Long): ByteArray {
        var n = 1
        while (n < 8 && (v ushr (8 * n)) != 0L) n++
        return ByteArray(n) { (v ushr (8 * (n - 1 - it))).toByte() }
    }

    /** One EBML element with an 8-byte size field. */
    private fun el(id: Long, data: ByteArray): ByteArray =
        bytes(id) + ByteArray(8) { if (it == 0) 1 else (data.size.toLong() ushr (8 * (7 - it))).toByte() } + data

    private fun num(id: Long, v: Long) = el(id, bytes(v))
    private fun str(id: Long, v: String) = el(id, v.toByteArray())
}
