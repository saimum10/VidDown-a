package com.viddown.app.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.viddown.app.AppIdentity
import com.viddown.core.ui.VidDownIcons
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Side of the square picture on a list card (Downloads and Library). */
internal val ThumbnailSize = 72.dp

/**
 * A small square picture for a list card. A saved file gives its own frame; otherwise the site's thumbnail address is used.
 * While nothing is available (or the picture is still loading) a plain placeholder with an icon is shown.
 */
@Composable
internal fun MediaThumbnail(
    url: String?,
    filePath: String?,
    modifier: Modifier = Modifier,
    @DrawableRes placeholderRes: Int = VidDownIcons.Library,
) {
    val context = LocalContext.current.applicationContext
    val bitmap by produceState<Bitmap?>(initialValue = ThumbnailLoader.cached(filePath, url), filePath, url) {
        if (value == null) value = ThumbnailLoader.load(context, filePath, url)
    }
    Box(
        modifier = modifier
            .size(ThumbnailSize)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val picture = bitmap
        if (picture != null) {
            Image(
                bitmap = picture.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                painter = painterResource(placeholderRes),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Loads and remembers the small pictures. Every failure ends in null (the placeholder); nothing here throws. */
internal object ThumbnailLoader {
    private const val MAX_SIDE = 320
    private const val MAX_DOWNLOAD_BYTES = 4 * 1024 * 1024
    private const val RETRY_AFTER_MILLIS = 60_000L

    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /** Key -> time of the last failed try, so a scrolling list does not hit a dead address again and again. */
    private val failedAt = ConcurrentHashMap<String, Long>()

    private fun key(filePath: String?, url: String?): String? =
        if (filePath.isNullOrBlank() && url.isNullOrBlank()) null else "${filePath.orEmpty()}|${url.orEmpty()}"

    fun cached(filePath: String?, url: String?): Bitmap? = key(filePath, url)?.let { cache.get(it) }

    suspend fun load(context: Context, filePath: String?, url: String?): Bitmap? = withContext(Dispatchers.IO) {
        val key = key(filePath, url) ?: return@withContext null
        cache.get(key)?.let { return@withContext it }
        val failed = failedAt[key]
        if (failed != null && System.currentTimeMillis() - failed < RETRY_AFTER_MILLIS) return@withContext null
        val bitmap = filePath?.takeIf { it.isNotBlank() }?.let { frameOf(context, it) }
            ?: url?.takeIf { it.isNotBlank() }?.let { download(it) }
        if (bitmap != null) {
            failedAt.remove(key)
            cache.put(key, bitmap)
        } else {
            failedAt[key] = System.currentTimeMillis()
        }
        bitmap
    }

    /** One frame of the saved video; null for audio, a missing file or anything the device cannot decode. */
    private fun frameOf(context: Context, location: String): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (location.contains("://")) retriever.setDataSource(context, Uri.parse(location)) else retriever.setDataSource(location)
            val frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.getFrameAtTime(-1L)
            frame?.let { shrink(it) }
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (e: Exception) {
                // nothing to do: the retriever is gone either way
            }
        }
    }

    private fun shrink(source: Bitmap): Bitmap {
        val longest = maxOf(source.width, source.height)
        if (longest <= MAX_SIDE) return source
        val scale = MAX_SIDE.toFloat() / longest
        return Bitmap.createScaledBitmap(source, (source.width * scale).toInt().coerceAtLeast(1), (source.height * scale).toInt().coerceAtLeast(1), true)
    }

    /** The site's thumbnail: plain http(s), capped in size, decoded at a small size. */
    private fun download(address: String): Bitmap? {
        if (!address.startsWith("http://") && !address.startsWith("https://")) return null
        return try {
            val connection = URL(address).openConnection() as? HttpURLConnection ?: return null
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            AppIdentity.requestHeaders(null, address).forEach { (name, value) -> connection.setRequestProperty(name, value) }
            try {
                if (connection.responseCode != 200) return null
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                connection.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (out.size() + n > MAX_DOWNLOAD_BYTES) return null
                        out.write(buffer, 0, n)
                    }
                }
                decode(out.toByteArray())
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
