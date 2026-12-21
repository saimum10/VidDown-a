package com.viddown.app

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import com.viddown.browser.BrowserUserAgent
import com.viddown.app.browser.CookieFlush
import com.viddown.browser.UrlPolicy
import com.viddown.engine.api.CookieSource
import com.viddown.engine.api.RequestIdentity

/**
 * Installs the app's one identity (see [RequestIdentity]):
 *  * User-Agent: the in-app browser's string (the WebView's own plus the in-app marker). The WebView, the page probes, NewPipe,
 *    yt-dlp and plain file transfers all send exactly this, except to Google's own sites, which get a plain Chrome string
 *    ([RequestIdentity.userAgentFor]) because Google refuses to sign in inside what looks like an embedded WebView.
 *  * Cookies: the in-app browser's own store ([CookieManager]), asked per address at the moment a request is made. The store only
 *    answers with the cookies that belong to that address' site.
 */
object AppIdentity {
    @Volatile
    private var installed = false

    /** Safe to call from anywhere, any number of times. Reading the WebView's string is delayed until a request needs it. */
    fun install(context: Context) {
        if (installed) return
        synchronized(this) {
            if (installed) return
            val app = context.applicationContext
            RequestIdentity.install(
                userAgent = {
                    try {
                        BrowserUserAgent.facebookInApp(WebSettings.getDefaultUserAgent(app))
                    } catch (e: Throwable) {
                        BrowserUserAgent.facebookInApp("")
                    }
                },
                cookies = object : CookieSource {
                    override fun cookieHeaderFor(url: String): String? = browserCookies(url)

                    override fun storeCookie(url: String, setCookie: String) = storeInBrowser(url, setCookie)
                },
            )
            installed = true
        }
    }

    private fun browserCookies(url: String): String? {
        if (!UrlPolicy.isHttp(url)) return null
        return try {
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }
        } catch (e: Throwable) {
            null
        }
    }

    /** A cookie that a download received goes into the browser's store, as the browser would keep it. Any thread. */
    private fun storeInBrowser(url: String, setCookie: String) {
        if (!UrlPolicy.isHttp(url)) return
        try {
            CookieManager.getInstance().setCookie(url, setCookie)
            CookieFlush.soon()
        } catch (e: Throwable) {
            // keeping a cookie is a convenience
        }
    }

    /** User-Agent, Referer (when [pageUrl] is a web page) and the browser's cookies for [url] only, exactly as the page would send them. */
    fun requestHeaders(pageUrl: String?, url: String): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = RequestIdentity.userAgentFor(url)
        if (pageUrl != null && UrlPolicy.isHttp(pageUrl)) headers["Referer"] = pageUrl
        RequestIdentity.cookieHeaderFor(url)?.let { headers["Cookie"] = it }
        return headers
    }
}
