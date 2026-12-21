package com.viddown.engine.api

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Hands the cookies that a download changed back to the in-app browser's store, the way a browser keeps the cookies that a site
 * sets in its answers (YouTube rotates its session cookies all the time; a copy that is never refreshed goes stale and signs out).
 *
 * Rules: only cookies that are new or have a new value come back; only for the site's own domains ([SiteFamilies]); a cookie is
 * never removed from the browser, however the download ended; nothing is written when the browser has no session for the site.
 */
object CookieWriteBack {
    private const val MAX_WRITES = 50

    /** The cookies of [after] that are not in [before] or whose value differs. */
    fun changed(before: List<StoredCookie>, after: List<StoredCookie>): List<StoredCookie> {
        val old = before.associateBy { it.key }
        return after.filter { a -> old[a.key]?.value != a.value }
    }

    /** True when [cookie] belongs to the site of [url] (its own domain or one of its [SiteFamilies]), and to no other site. */
    fun belongsToSiteOf(url: String, cookie: StoredCookie): Boolean {
        val host = SiteCookies.hostOf(url) ?: return false
        val domain = cookie.domain.trimStart('.').lowercase()
        val allowed = SiteFamilies.domainsFor(host).ifEmpty { listOf(host) }
        return allowed.any { domain == it || domain.endsWith(".$it") }
    }

    /** What to give the store for [cookies] changed by a download of [url]: (address, Set-Cookie line) pairs. */
    fun forStore(url: String, before: List<StoredCookie>, after: List<StoredCookie>, nowSeconds: Long): List<Pair<String, String>> =
        changed(before, after)
            .filter { belongsToSiteOf(url, it) }
            .take(MAX_WRITES)
            .map { storeUrl(it) to setCookieLine(it, nowSeconds) }

    /** The address a Set-Cookie line for [cookie] is given to (its host must match the cookie's domain). */
    fun storeUrl(cookie: StoredCookie): String = "https://" + cookie.domain.trimStart('.') + cookie.path

    fun setCookieLine(cookie: StoredCookie, nowSeconds: Long): String = buildString {
        append(cookie.name).append('=').append(cookie.value)
        if (cookie.includeSubdomains) append("; Domain=").append(cookie.domain.trimStart('.'))
        append("; Path=").append(cookie.path)
        if (cookie.secure) append("; Secure")
        if (cookie.httpOnly) append("; HttpOnly")
        if (cookie.expiresAtSeconds > nowSeconds) append("; Expires=").append(httpDate(cookie.expiresAtSeconds))
    }

    private fun httpDate(seconds: Long): String {
        val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("GMT")
        return format.format(Date(seconds * 1000))
    }
}

/** Reads the one thing about a Set-Cookie header that the store write-back needs: is it a removal? */
object SetCookieHeaders {
    private val maxAge = Regex("(?i)(?:^|;)\\s*max-age\\s*=\\s*(-?\\d+)")
    private val expires = Regex("(?i)(?:^|;)\\s*expires\\s*=\\s*([^;]+)")
    private val patterns = listOf(
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEE, dd-MMM-yyyy HH:mm:ss zzz",
        "EEE, dd-MMM-yy HH:mm:ss zzz",
        "EEE MMM dd HH:mm:ss yyyy",
    )

    /**
     * True for a header that deletes a cookie (empty value, Max-Age of 0 or less, an Expires time in the past) or that cannot be
     * read as a cookie at all. Such a header is never given to the browser's store: a download must not sign the browser out.
     */
    fun isRemoval(header: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        val first = header.substringBefore(';')
        val eq = first.indexOf('=')
        if (eq <= 0) return true
        if (first.substring(eq + 1).trim().isEmpty()) return true
        val age = maxAge.find(header)?.groupValues?.get(1)?.toLongOrNull()
        if (age != null) return age <= 0
        val text = expires.find(header)?.groupValues?.get(1)?.trim() ?: return false
        val time = parseDate(text) ?: return false
        return time <= nowMillis
    }

    private fun parseDate(text: String): Long? {
        for (pattern in patterns) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US)
                format.isLenient = false
                format.timeZone = TimeZone.getTimeZone("GMT")
                return format.parse(text)?.time
            } catch (e: java.text.ParseException) {
                // try the next shape
            }
        }
        return null
    }
}
