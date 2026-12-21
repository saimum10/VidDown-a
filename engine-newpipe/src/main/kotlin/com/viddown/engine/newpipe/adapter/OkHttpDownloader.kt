package com.viddown.engine.newpipe.adapter

import com.viddown.engine.api.RequestIdentity
import com.viddown.engine.api.YoutubeAuth
import com.viddown.engine.direct.CookieScope
import com.viddown.engine.newpipe.CancelToken
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request as ExtractorRequest
import org.schabi.newpipe.extractor.downloader.Response as ExtractorResponse
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException

/**
 * The extractor's HTTP stack, on OkHttp. TLS validation and host-name verification are OkHttp's defaults and nothing here weakens
 * them. VidDown never signs in anywhere itself, but it uses the in-app browser's cookie store like every other part of the app:
 * the client's cookie interceptor adds the browser's cookies for the address of each request (and only for that address' site) to
 * the cookies the extractor brings of its own. The User-Agent is the app's one User-Agent ([RequestIdentity]). Nothing is logged,
 * because request headers and bodies can carry tokens.
 *
 * The extractor calls [execute] synchronously on the caller's thread. [withCancel] ties every call made inside its block to a
 * [CancelToken], so cancelling the token aborts the call that is blocked right now.
 */
class OkHttpDownloader(
    private val client: OkHttpClient,
    /** Null = the app's one User-Agent ([RequestIdentity.userAgent]), read at request time. */
    private val userAgent: String? = null,
    /**
     * False (default): a User-Agent that the extractor itself puts on a request is kept. The extractor does this on purpose for the
     * mobile-app clients of YouTube's internal API, whose answer depends on it. True: the app's User-Agent replaces every one.
     */
    private val forceSharedUserAgent: Boolean = false,
) : Downloader() {

    private val current = ThreadLocal<CancelToken?>()

    fun <T> withCancel(token: CancelToken, block: () -> T): T {
        current.set(token)
        try {
            return block()
        } finally {
            current.remove()
        }
    }

    override fun execute(request: ExtractorRequest): ExtractorResponse {
        val token = current.get()
        if (token?.isCancelled == true) throw IOException("The request was cancelled")

        val url = request.url()
        val builder = okhttp3.Request.Builder()
        val built = try {
            builder.url(url)
            builder.header("User-Agent", userAgent ?: RequestIdentity.userAgentFor(url))
            // A call of YouTube's web API says which client it is in its body: a web-type client gets the browser's sign-in
            // (cookies + SAPISIDHASH), a mobile-app client does not (see SiteCookieInterceptor).
            val innerTubeClient = if (YoutubeAuth.isInnerTubeUrl(url)) YoutubeAuth.clientNameOf(request.dataToSend()) else null
            builder.tag(CookieScope::class.java, CookieScope(url.toHttpUrl().host, manualIsBrowserCopy = false, innerTubeClient = innerTubeClient))
            for ((name, values) in request.headers()) {
                if (forceSharedUserAgent && name.equals("User-Agent", ignoreCase = true)) continue
                builder.removeHeader(name)
                for (value in values) builder.addHeader(name, value)
            }
            val data = request.dataToSend()
            when (val method = request.httpMethod().uppercase()) {
                "GET" -> builder.get()
                "HEAD" -> builder.head()
                else -> builder.method(method, (data ?: ByteArray(0)).toRequestBody())
            }
            builder.build()
        } catch (e: IllegalArgumentException) {
            // Bad address or an illegal header value. The message never contains header values.
            throw IOException("The request could not be built", e)
        }

        val call = client.newCall(built)
        val unregister = token?.onCancel { call.cancel() }
        try {
            call.execute().use { response ->
                // The convention of NewPipe's own downloader: HTTP 429 is how sites ask for a captcha / slow down.
                if (response.code == 429) throw ReCaptchaException("The site asked for a captcha check (HTTP 429)", url)
                val body = response.body?.string()
                return ExtractorResponse(
                    response.code,
                    response.message,
                    response.headers.toMultimap(),
                    body,
                    response.request.url.toString(),
                )
            }
        } finally {
            unregister?.invoke()
        }
    }
}
