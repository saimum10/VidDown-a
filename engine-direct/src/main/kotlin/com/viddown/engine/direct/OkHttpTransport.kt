package com.viddown.engine.direct

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * The production transport. TLS validation, host-name verification and the platform trust store are OkHttp's defaults:
 * nothing here weakens them. No interceptor logs requests, because headers may carry cookies or tokens. [SiteCookieInterceptor]
 * decides the Cookie header of every hop (one cookie store for the whole app, never one site's cookies for another site).
 */
class OkHttpTransport(private val client: OkHttpClient = defaultClient()) : HttpTransport {

    override fun newCall(request: HttpRequest): HttpCall {
        val built = try {
            val builder = Request.Builder().url(request.url)
            for ((name, value) in request.headers) builder.header(name, value)
            if (request.method.equals("HEAD", ignoreCase = true)) builder.head() else builder.get()
            // A Cookie header that came with the request was taken from the browser's store for THIS host: the interceptor sends it
            // nowhere else and asks the store again for every hop.
            builder.tag(CookieScope::class.java, CookieScope(request.url.toHttpUrl().host, manualIsBrowserCopy = true))
            builder.build()
        } catch (e: IllegalArgumentException) {
            // Bad URL or an illegal header value. The message never contains header values.
            throw MalformedRequestException("The request could not be built", e)
        }
        return OkHttpCall(client.newCall(built))
    }

    override fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private class OkHttpCall(private val call: Call) : HttpCall {
        override fun execute(): HttpResponse = OkHttpResponse(call.execute())
        override fun cancel() = call.cancel()
    }

    private class OkHttpResponse(private val response: Response) : HttpResponse {
        override val code: Int get() = response.code
        override val finalUrl: String get() = response.request.url.toString()
        override fun header(name: String): String? = response.header(name)
        override val body: InputStream
            get() = response.body?.byteStream() ?: throw IOException("The response has no body")
        override fun close() = response.close()
    }

    companion object {
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS) // no overall limit: a large file may legitimately take a long time
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            // Cookies are decided per request and per redirect hop, from the browser's store, for that hop's own site only.
            .addNetworkInterceptor(SiteCookieInterceptor())
            .build()
    }
}
