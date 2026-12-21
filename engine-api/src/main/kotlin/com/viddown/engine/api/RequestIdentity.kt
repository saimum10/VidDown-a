package com.viddown.engine.api

/**
 * Answers one question: "which cookies does the in-app browser hold for exactly this address?". The browser's own store applies the
 * domain, path and Secure rules, so what comes back belongs to that address' site and to no other site.
 */
fun interface CookieSource {
    /** The "name=value; name2=value2" Cookie header for [url], or null when the browser holds nothing for it. Must not throw. */
    fun cookieHeaderFor(url: String): String?

    /**
     * Gives the browser's store one cookie that a download received (a Set-Cookie line, valid for [url]), as a browser keeps the
     * cookies a site sets. A store that cannot take cookies ignores it. Must not throw.
     */
    fun storeCookie(url: String, setCookie: String) {}
}

/**
 * The one identity of the whole app, for every request it makes (D78):
 *
 *  * ONE User-Agent: the one the in-app browser (WebView) sends. The browser, the page probes, yt-dlp, NewPipe and plain file
 *    transfers all read it from here, so a site sees the same client everywhere. One exception, per site and the same for every
 *    engine ([userAgentFor]): Google's own sites get a plain Chrome string, because Google refuses to sign in inside what looks like
 *    an embedded WebView, and a session that cannot be created cannot be used by any engine. Facebook gets a desktop Chrome string, because
 *    it sends a phone browser to its app (fb://) instead of showing the page.
 *  * ONE cookie store: the in-app browser's. Cookies are asked from the store at the moment a request is made (first try, retry
 *    after a failure, after the app was restarted), never copied once and kept. An address only ever gets the cookies the store
 *    holds for that address, so one site's cookies are never sent to another site (see [SiteCookies]).
 *
 * The app installs the real values at start-up. Until then (and in JVM tests) the fallback User-Agent is used and no cookie store
 * exists, in which case only an explicitly given Cookie header is used, and only for the host it was given for.
 */
object RequestIdentity {
    /** What a typical Android WebView says, with the marker of an in-app browser; used until the app installs the real string. */
    const val FALLBACK_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 10; K; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0.0.0 Mobile Safari/537.36 " +
            "[FB_IAB/FB4A;FBAV/450.0.0.38.108;]"

    private val lock = Any()

    @Volatile private var resolvedUserAgent: String? = null

    @Volatile private var userAgentSupplier: (() -> String)? = null

    @Volatile private var source: CookieSource? = null

    /** The User-Agent every request carries. Never blank, never contains a control character. */
    val userAgent: String
        get() {
            resolvedUserAgent?.let { return it }
            val supplier = userAgentSupplier ?: return FALLBACK_USER_AGENT
            synchronized(lock) {
                resolvedUserAgent?.let { return it }
                val value = try {
                    supplier()
                } catch (e: Throwable) {
                    null
                }?.trim()?.takeIf { it.isNotEmpty() && it.none { c -> c.code < 0x20 || c.code == 0x7f } }
                // A supplier that failed is asked again next time (the WebView may not have been ready); nothing is cached then.
                if (value != null) resolvedUserAgent = value
                return value ?: FALLBACK_USER_AGENT
            }
        }

    /**
     * The User-Agent for a request to [url]: [userAgent] for every site, except Google's own (google.*, youtube.com...), which get
     * the plain Chrome string of the same Chrome version ([UserAgents.plainChrome]). With no address, [userAgent].
     */
    fun userAgentFor(url: String?): String {
        val base = userAgent
        val host = url?.let { SiteCookies.hostOf(it) } ?: return base
        return when {
            SiteFamilies.isGoogle(host) -> UserAgents.plainChrome(base)
            SiteFamilies.isFacebook(host) -> UserAgents.desktopChrome(base)
            else -> base
        }
    }

    /** True once a cookie store is installed. Then the store is the only source of cookies. */
    val hasCookieSource: Boolean get() = source != null

    /** Installs the identity. [userAgent] is asked once, the first time a request needs it (reading a WebView's string can be slow). */
    fun install(userAgent: () -> String, cookies: CookieSource?) {
        synchronized(lock) {
            userAgentSupplier = userAgent
            resolvedUserAgent = null
            source = cookies
        }
    }

    fun install(userAgent: String, cookies: CookieSource?) = install({ userAgent }, cookies)

    /** The cookies of the browser's store for [url] (live, never cached here), or null. A youtu.be link is asked as youtube.com. */
    fun cookieHeaderFor(url: String): String? {
        val s = source ?: return null
        return try {
            s.cookieHeaderFor(SiteFamilies.cookieLookupUrl(url))?.takeIf { it.isNotBlank() }
        } catch (e: Throwable) {
            null
        }
    }

    /**
     * Every cookie the browser's store holds for the site of [url] and for the other domains of its sign-in, with the attributes
     * rebuilt by [CookieProbe]. Live, never cached. Empty when there is no store or nothing is stored.
     */
    fun storedCookiesFor(url: String, expiresAtSeconds: Long): List<StoredCookie> {
        val s = source ?: return emptyList()
        return try {
            CookieProbe.collect(url, expiresAtSeconds) { asked ->
                try {
                    s.cookieHeaderFor(asked)?.takeIf { it.isNotBlank() }
                } catch (e: Throwable) {
                    null
                }
            }
        } catch (e: Throwable) {
            emptyList()
        }
    }

    /** Gives the browser's store a cookie that a download received (see [CookieSource.storeCookie]). Never throws. */
    fun storeCookie(url: String, setCookie: String) {
        val s = source ?: return
        try {
            s.storeCookie(url, setCookie)
        } catch (e: Throwable) {
            // keeping a cookie is a convenience: it must never fail a download
        }
    }

    /** Back to the start-up state. For tests. */
    fun reset() {
        synchronized(lock) {
            userAgentSupplier = null
            resolvedUserAgent = null
            source = null
        }
    }
}

/**
 * Decides which Cookie header one HTTP request (one hop, so each redirect is decided again) may carry. The rule is the same for every
 * engine: the browser's store is asked for THAT address, and a cookie header that was handed in earlier is only ever sent to the host
 * it was handed in for.
 */
object SiteCookies {
    /**
     * @param hopUrl the address this very request goes to (after redirects: the redirect target)
     * @param manual a Cookie header that came with the request, or null
     * @param manualMayBeSent true only when [hopUrl] has the same host as the address [manual] was made for
     * @param manualIsBrowserCopy true when [manual] was itself taken from the browser's store (then the store is asked again and
     *   wins: a cookie the user has since removed is not sent); false for cookies an engine brings of its own (a consent cookie),
     *   which are kept and completed with the browser's cookies for the address.
     */
    fun cookieFor(hopUrl: String, manual: String?, manualMayBeSent: Boolean, manualIsBrowserCopy: Boolean): String? {
        val fresh = RequestIdentity.cookieHeaderFor(hopUrl)
        val own = if (manualMayBeSent) manual?.takeIf { it.isNotBlank() } else null
        val out = when {
            manualIsBrowserCopy -> if (RequestIdentity.hasCookieSource) fresh else own
            own == null -> fresh
            fresh == null -> own
            else -> merge(own, fresh)
        }
        return out?.takeIf { it.isNotBlank() }
    }

    /** [base] and [override] as one header; a name in both takes the value of [override]. Order: first appearance. */
    fun merge(base: String, override: String): String {
        val map = LinkedHashMap<String, String>()
        for (header in listOf(base, override)) {
            for (part in header.split(';')) {
                val pair = part.trim()
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                map[pair.substring(0, eq).trim()] = pair.substring(eq + 1).trim()
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    /** The lower-case host of an http(s) address, or null (no host, an IPv6 literal, or no scheme). */
    fun hostOf(url: String): String? {
        val text = url.trim()
        val schemeEnd = text.indexOf("://")
        if (schemeEnd < 1) return null
        var start = schemeEnd + 3
        var end = start
        while (end < text.length && text[end] != '/' && text[end] != '?' && text[end] != '#' && text[end] != '\\') end++
        val at = text.lastIndexOf('@', end - 1)
        if (at >= start) start = at + 1
        if (start < end && text[start] == '[') return null
        val colon = text.indexOf(':', start)
        if (colon in start until end) end = colon
        while (end > start && text[end - 1] == '.') end--
        return text.substring(start, end).lowercase().takeIf { it.isNotEmpty() }
    }
}
