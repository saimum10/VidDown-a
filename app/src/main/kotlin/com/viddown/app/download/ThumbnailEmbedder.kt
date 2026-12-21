package com.viddown.app.download

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.viddown.app.AppIdentity
import com.viddown.engine.api.DownloadTask
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Puts the video's thumbnail into the finished MP4. An extra: any failure leaves the video as it was downloaded. */
object ThumbnailEmbedder {
    private const val MAX_BYTES = 8 * 1024 * 1024
    private const val MAX_SIDE = 1280

    suspend fun embed(task: DownloadTask, video: File): Unit = withContext(Dispatchers.IO) {
        val url = task.thumbnailUrl ?: return@withContext
        if (video.extension.lowercase() !in setOf("mp4", "m4v", "mov")) return@withContext
        try {
            val jpeg = toJpeg(fetch(url, AppIdentity.requestHeaders(task.request.pageUrl ?: task.request.url, url)) ?: return@withContext)
            if (jpeg != null) Mp4Cover.write(video, jpeg)
        } catch (e: Exception) {
            Log.w("VidDown", "Thumbnail not embedded: ${e.javaClass.simpleName}")
        }
    }

    private fun fetch(url: String, headers: Map<String, String>): ByteArray? {
        val connection = URL(url).openConnection() as? HttpURLConnection ?: return null
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
        try {
            if (connection.responseCode != 200) return null
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (out.size() + n > MAX_BYTES) return null
                    out.write(buffer, 0, n)
                }
            }
            return out.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    /** Sites serve WebP too; cover art has to be JPEG. */
    private fun toJpeg(image: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(image, 0, image.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }
}
