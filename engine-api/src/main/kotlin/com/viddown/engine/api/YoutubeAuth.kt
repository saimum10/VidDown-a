package com.viddown.engine.api

import java.security.MessageDigest

/**
 * The sign-in header of YouTube's web API. A browser that is signed in does not rely on cookies alone: every call to /youtubei/
 * also carries "Authorization: SAPISIDHASH <time>_<sha1(time SAPISID origin)>", and YouTube treats a call without it as signed out.
 * The NewPipe extractor knows nothing about this, so the HTTP layer adds it, from the cookies the in-app browser holds.
 *
 * Which requests: only calls of the web-type clients (WEB, MWEB, TVHTML5...). The mobile-app clients (ANDROID*, IOS*) are not web
 * sessions: they get no browser cookies and no Authorization header, as yt-dlp does too. Nothing is signed in here: the secrets
 * are the browser's own cookies, only turned into the header the browser would send.
 */
object YoutubeAuth {
    private val clientName = Regex("\"clientName\"\\s*:\\s*\"([A-Za-z0-9_]+)\"")
    private const val SCAN_BYTES = 8192

    private val hosts = setOf("www.youtube.com", "m.youtube.com", "music.youtube.com")

    /** True for an address of the YouTube web API ("/youtubei/..." on www., m. or music.youtube.com). */
    fun isInnerTubeUrl(url: String): Boolean {
        val host = SiteCookies.hostOf(url) ?: return false
        if (host !in hosts) return false
        val rest = url.trim().substringAfter("://").substringAfter('/', "")
        return rest.startsWith("youtubei/")
    }

    /** The "clientName" of a /youtubei/ request body (WEB, ANDROID, IOS...), or null when the body has none. */
    fun clientNameOf(body: ByteArray?): String? {
        if (body == null || body.isEmpty()) return null
        val text = String(body, 0, minOf(body.size, SCAN_BYTES), Charsets.UTF_8)
        return clientName.find(text)?.groupValues?.get(1)
    }

    /** The mobile-app clients: they do not take a web session, so they get no browser cookies. */
    fun isMobileClient(name: String?): Boolean = name != null && (name.startsWith("ANDROID") || name.startsWith("IOS"))

    /**
     * Authorization, X-Origin and X-Goog-AuthUser for a /youtubei/ call at [url] that carries [cookieHeader], or an empty map when the
     * cookies hold no SAPISID (not signed in). [nowSeconds] is the Unix time that goes into the hash.
     */
    fun authorizationHeaders(url: String, cookieHeader: String, nowSeconds: Long): Map<String, String> {
        val host = SiteCookies.hostOf(url) ?: return emptyMap()
        if (host !in hosts) return emptyMap()
        val cookies = LinkedHashMap<String, String>()
        for ((name, value) in BrowserCookies.parseHeader(cookieHeader)) cookies[name] = value
        val plain = cookies["SAPISID"]
        val first = cookies["__Secure-1PAPISID"]
        val third = cookies["__Secure-3PAPISID"]
        val origin = "https://$host"
        val parts = ArrayList<String>()
        (plain ?: third)?.let { parts += "SAPISIDHASH ${sign(it, origin, nowSeconds)}" }
        first?.let { parts += "SAPISID1PHASH ${sign(it, origin, nowSeconds)}" }
        third?.let { parts += "SAPISID3PHASH ${sign(it, origin, nowSeconds)}" }
        if (parts.isEmpty()) return emptyMap()
        return linkedMapOf(
            "Authorization" to parts.joinToString(" "),
            "X-Origin" to origin,
            "X-Goog-AuthUser" to "0",
        )
    }

    private fun sign(secret: String, origin: String, nowSeconds: Long): String {
        val digest = MessageDigest.getInstance("SHA-1").digest("$nowSeconds $secret $origin".toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) hex.append("0123456789abcdef"[(b.toInt() shr 4) and 0xf]).append("0123456789abcdef"[b.toInt() and 0xf])
        return "${nowSeconds}_$hex"
    }
}
