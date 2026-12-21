package com.viddown.engine.api

/**
 * Which sites belong together for ONE sign-in, and which hosts need the plain-Chrome User-Agent.
 *
 * A site's login is often spread over several registrable domains (x.com and twitter.com, youtube.com and google.com). The relation
 * is directional on purpose: a YouTube address may use google.com cookies, a google.com address (Drive, Docs...) does not get the
 * YouTube ones. Anything not listed here is its own site and only gets its own domain.
 */
object SiteFamilies {
    /** own registrable domain -> other registrable domains whose cookies the same sign-in needs. */
    private val related: Map<String, List<String>> = mapOf(
        "youtube.com" to listOf("google.com"),
        "youtu.be" to listOf("youtube.com", "google.com"),
        "youtube-nocookie.com" to listOf("youtube.com", "google.com"),
        "x.com" to listOf("twitter.com"),
        "twitter.com" to listOf("x.com"),
        "fb.watch" to listOf("facebook.com"),
        "fb.com" to listOf("facebook.com"),
        "tiktokv.com" to listOf("tiktok.com"),
        "b23.tv" to listOf("bilibili.com"),
        "nico.ms" to listOf("nicovideo.jp"),
        "dai.ly" to listOf("dailymotion.com"),
        "redd.it" to listOf("reddit.com"),
    )

    /** Registrable domains of Google's own sites: Google refuses to sign in inside what looks like an embedded WebView. */
    private val googleDomains = setOf(
        "youtube.com", "youtube-nocookie.com", "googlevideo.com", "ytimg.com", "ggpht.com", "gstatic.com", "googleapis.com",
        "googleusercontent.com",
    )

    /**
     * The registrable domains whose cookies a request to [host] may use, own domain first (no leading dot). Empty for an address
     * without a site domain (localhost, an IP address, a shared hosting suffix such as github.io): there only the host itself counts.
     */
    fun domainsFor(host: String): List<String> {
        val own = BrowserCookies.siteDomainOf(host.lowercase()) ?: return emptyList()
        val extra = related[own].orEmpty()
        return (listOf(own) + extra).distinct()
    }

    /** True for google.<anything> (google.com, google.co.in, google.com.bd...) and Google's other sites. */
    fun isGoogle(host: String): Boolean {
        val own = BrowserCookies.siteDomainOf(host.lowercase()) ?: return false
        return own.startsWith("google.") || own in googleDomains
    }

    private val facebookDomains = setOf("facebook.com", "fb.com", "fb.watch")

    /** True for Facebook's sites, which send a phone browser to the Facebook app (fb://) instead of showing the page. */
    fun isFacebook(host: String): Boolean = BrowserCookies.siteDomainOf(host.lowercase()) in facebookDomains

    /**
     * The address whose cookies the browser's store must be asked for [url]. youtu.be is only a short-link host that never holds a
     * cookie: the signed-in session lives on www.youtube.com. Every other address is asked as it is.
     */
    fun cookieLookupUrl(url: String): String {
        val host = SiteCookies.hostOf(url) ?: return url
        return if (host == "youtu.be") "https://www.youtube.com/" else url
    }
}

/** The User-Agent strings the app can say. Pure string work, shared by every engine and by the WebView. */
object UserAgents {
    const val FALLBACK_CHROME_MAJOR = 120

    private val chromeVersion = Regex("Chrome/(\\d+)")

    /**
     * A plain Android Chrome string for the Chrome major version found in [raw]: no "; wv", no "Version/4.0", no in-app marker.
     * This is what a signed-in browser looks like to Google, whose sign-in page refuses an embedded WebView. The same [raw] always
     * gives the same string.
     */
    fun plainChrome(raw: String): String {
        val major = majorOf(raw)
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
    }

    /** A desktop Chrome string of the same Chrome version: a desktop page never tries to open a phone app. */
    fun desktopChrome(raw: String): String =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${majorOf(raw)}.0.0.0 Safari/537.36"

    private fun majorOf(raw: String): Int =
        chromeVersion.find(raw)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: FALLBACK_CHROME_MAJOR
}
