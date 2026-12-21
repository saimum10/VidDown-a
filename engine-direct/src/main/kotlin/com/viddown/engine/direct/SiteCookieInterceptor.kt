package com.viddown.engine.direct

import com.viddown.engine.api.RequestIdentity
import com.viddown.engine.api.SetCookieHeaders
import com.viddown.engine.api.SiteCookies
import com.viddown.engine.api.YoutubeAuth
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Says for one request who made its Cookie header: [originHost] is the host the request was first made for (a redirect target can
 * be another host); [manualIsBrowserCopy] is true when the header was taken from the browser's store, false when an engine brought
 * cookies of its own (the NewPipe extractor's consent cookie). Carried as a tag, so it survives redirects.
 *
 * [innerTubeClient] is set only for a call to YouTube's web API ("/youtubei/..."): the "clientName" of its body (WEB, ANDROID, IOS...).
 * A web-type client gets the browser's session (cookies and the SAPISIDHASH header, [YoutubeAuth]); a mobile-app client does not.
 */
class CookieScope(val originHost: String, val manualIsBrowserCopy: Boolean, val innerTubeClient: String? = null)

/**
 * A NETWORK interceptor, so it runs again for every redirect hop with that hop's own address. It replaces the Cookie header of each
 * hop by what [SiteCookies] allows for THAT address: the browser's cookies for exactly that site, plus (only on the host it was
 * made for) the cookies the request came with. A redirect to another site therefore never carries the first site's cookies, and a
 * request that arrives without a [CookieScope] carries nothing it brought with it.
 *
 * Two more things for a signed-in session: a call of a web-type YouTube client also gets the Authorization header that a signed-in
 * browser sends (the mobile-app clients get no browser cookies at all), and the cookies that a site sets in its answer are kept in the
 * browser's store, as a browser would, but only for a site the browser already has cookies for, and never a removal.
 */
class SiteCookieInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val scope = request.tag(CookieScope::class.java)
        val manual = request.headers("Cookie").joinToString("; ").ifBlank { null }
        val sameHost = scope != null && scope.originHost == request.url.host
        val mobileApp = YoutubeAuth.isMobileClient(scope?.innerTubeClient)
        val cookie = if (mobileApp) {
            // not a web session: only what the engine brought itself, on its own host
            if (sameHost) manual else null
        } else {
            SiteCookies.cookieFor(
                hopUrl = request.url.toString(),
                manual = manual,
                manualMayBeSent = sameHost,
                manualIsBrowserCopy = scope?.manualIsBrowserCopy ?: true,
            )
        }
        val builder = request.newBuilder().removeHeader("Cookie")
        if (cookie != null) builder.header("Cookie", cookie)
        if (cookie != null && scope?.innerTubeClient != null && !mobileApp) {
            val signIn = YoutubeAuth.authorizationHeaders(request.url.toString(), cookie, System.currentTimeMillis() / 1000)
            for ((name, value) in signIn) {
                if (request.header(name) == null) builder.header(name, value)
            }
        }
        val response = chain.proceed(builder.build())
        keepCookiesOfTheAnswer(request.url.toString(), response)
        return response
    }

    private fun keepCookiesOfTheAnswer(url: String, response: Response) {
        if (!RequestIdentity.hasCookieSource) return
        val lines = response.headers("Set-Cookie")
        if (lines.isEmpty()) return
        // only a site the browser already holds a session for: a download never creates a site's cookies out of nothing
        if (RequestIdentity.cookieHeaderFor(url) == null) return
        for (line in lines.take(MAX_SET_COOKIE_LINES)) {
            if (SetCookieHeaders.isRemoval(line)) continue
            RequestIdentity.storeCookie(url, line)
        }
    }

    private companion object {
        const val MAX_SET_COOKIE_LINES = 30
    }
}
